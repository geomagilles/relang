package com.relang.worker;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import com.relang.bytecode.StepException;
import com.relang.proto.StepProtos.ActionTimeout;
import com.relang.proto.StepProtos.ChildTimeout;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Control;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.PolicyError;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import com.relang.worker.WorkerStore.Entry;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** One trusted deployment. Polling, explicit admission, stepping and publication are independent. */
public final class WorkerLoop {
    private final WorkerDatabase db;
    private final WorkerStore store;
    private final WorkerEngine engine;
    private final ByteString module;
    private final WorkerOutbox outbox;
    private final long echoTimeoutMillis;
    private final List<ActionTimeout> policies;

    private final List<ChildTimeout> childPolicies;

    public WorkerChildren children() {
        return new WorkerChildren(db, store, engine, module);
    }

    public WorkerActions actions() {
        return new WorkerActions(db, store, engine);
    }

    public WorkerLoop(WorkerDatabase db, byte[] module) throws IOException, SQLException {
        this(db, module, 0L);
    }

    public WorkerLoop(WorkerDatabase db, byte[] module, long echoTimeoutMillis) throws IOException, SQLException {
        this(db, module, echoTimeoutMillis, List.of());
    }

    public WorkerLoop(WorkerDatabase db, byte[] module, long echoTimeoutMillis,
                      List<ActionTimeout> policies) throws IOException, SQLException {
        this(db, module, echoTimeoutMillis, policies, List.of());
    }

    public WorkerLoop(WorkerDatabase db, byte[] module, long echoTimeoutMillis,
                      List<ActionTimeout> policies, List<ChildTimeout> children) throws IOException, SQLException {
        this.childPolicies = List.copyOf(children);
        WorkerPolicy.validateChildren(childPolicies);
        this.policies = List.copyOf(policies);
        validatePolicies(this.policies);
        if (echoTimeoutMillis < 0) throw new IllegalArgumentException("Negative echo timeout");
        this.echoTimeoutMillis = echoTimeoutMillis;
        this.db = db;
        this.module = ByteString.copyFrom(module);
        engine = WorkerEngine.load(module);
        store = new WorkerStore(db);
        new WorkerJournal(db).bind(engine.moduleId() + "/" + echoTimeoutMillis + "/"
                + WorkerJournal.digest(StepRequest.newBuilder().addAllActionTimeouts(this.policies)
                        .addAllChildTimeouts(childPolicies).build().toByteString()));
        outbox = new WorkerOutbox(db);
    }

    private static void validatePolicies(List<ActionTimeout> policies) {
        var names = new java.util.HashSet<String>();
        for (var policy : policies) {
            if (!com.relang.nodes.ActionBinding.policyKey(policy.getActionName())
                    || policy.hasMaxAttempts() && policy.getMaxAttempts() < 1
                    || policy.hasTimeoutMillis() && policy.getTimeoutMillis() <= 0
                    || !com.relang.bytecode.StepProgram.validDelay(policy.hasMaxAttempts()
                            ? policy.getMaxAttempts() : com.relang.nodes.PaymentBinding.DEFAULT.maxAttempts(), policy.getDelayMillis())
                    || !names.add(policy.getActionName()) || !policy.getUnknownFields().asMap().isEmpty()) {
                throw new IllegalArgumentException("Invalid linked action policy");
            }
        }
    }

    /** The worker supplies the authoritative checkpoint and first emission time. */
    public static Envelope event(String execution, String id, StepRequest request) {
        if (!request.hasStart() && (request.getArgumentsCount() != 0 || request.getBlockersCount() != 0
                || request.getDeferStart() || request.hasIntegerProfile())) {
            throw new IllegalArgumentException("Unexpected start fields");
        }
        if (request.hasState() || request.getNowMillis() != 0 || request.hasControl()
                || request.getValidateOnly() || request.hasChild() || request.getCanceledByParent() && !request.hasCancel()
                || request.getActionTimeoutsCount() != 0 || request.getChildTimeoutsCount() != 0
                || request.getCancel().getSerializedSize() != 0 || request.getResume().getSerializedSize() != 0
                || !request.getUnknownFields().asMap().isEmpty()) {
            throw new IllegalArgumentException("Unexpected host fields");
        }
        String operation = switch (request.getEventCase()) {
            case START -> {
                if (!request.getStart().equals(execution)) throw new IllegalArgumentException("Wrong execution");
                yield "";
            }
            case SIGNAL_ACCEPTED -> {
                var signal = request.getSignalAccepted();
                if (!execution.equals(signal.getExecutionId())) throw new IllegalArgumentException("Wrong signal target");
                WorkerStore.checkId(signal.getSignalId());
                yield "";
            }
            case SIGNAL_MATCHED -> request.getSignalMatched().getOperationId();
            case CHILD_REPORTED -> request.getChildReported().getOperationId();
            case NO_EFFECT -> request.getNoEffect().getOperationId();
            case COMPLETION -> request.getCompletion().getOperationId();
            case TIMER_FIRED -> request.getTimerFired().getOperationId();
            case TICK -> "";
            case SET_BLOCKERS, RESUME, CANCEL -> "";
            default -> throw new IllegalArgumentException("Unsupported input");
        };
        return new Envelope(Envelope.Kind.EVENT, execution, id, operation, request.toByteString());
    }

    static StepRequest decode(Envelope input) {
        try {
            var request = StepRequest.parseFrom(input.payload());
            if (!event(input.executionId(), input.messageId(), request).equals(input)) {
                throw new IllegalArgumentException("Inconsistent event envelope");
            }
            return request;
        } catch (InvalidProtocolBufferException malformed) {
            throw new IllegalArgumentException("Invalid worker event", malformed);
        }
    }

    /** Trusted host controls take priority over blocked replies. */
    public boolean control(Envelope input, long receivedAt) throws SQLException {
        var request = decode(input);
        if (!isControl(request) || request.getCanceledByParent()) throw new IllegalArgumentException("Expected a host control");
        return admit(input, receivedAt, true);
    }

    public Optional<com.relang.proto.StepProtos.ResourceDiagnostic> resourceLimit(String execution) throws SQLException {
        WorkerStore.checkId(execution);
        return db.transaction(c -> {
            WorkerJournal.check(c);
            return WorkerJournal.limit(c, execution);
        });
    }

    public Optional<PolicyError> invalidPolicy(String execution) throws SQLException {
        WorkerStore.checkId(execution);
        return db.transaction(connection -> {
            WorkerJournal.check(connection);
            return WorkerPolicy.error(connection, execution);
        });
    }

    /** Manually allow another attempt under the corrected deployment setting. */
    public void resumePolicy(String execution, long timeoutMillis) throws SQLException {
        resumePolicy(execution, timeoutMillis, null);
    }

    public void resumePolicy(String execution, long timeoutMillis, List<ActionTimeout> corrected) throws SQLException {
        resumePolicy(execution, timeoutMillis, corrected, null);
    }

    public void resumePolicy(String execution, long timeoutMillis, List<ActionTimeout> corrected,
                             List<ChildTimeout> children) throws SQLException {
        WorkerStore.checkId(execution);
        var childOverride = children == null ? null : List.copyOf(children);
        if (childOverride != null) WorkerPolicy.validateChildren(childOverride);
        var replacement = corrected == null ? null : List.copyOf(corrected);
        if (replacement != null) validatePolicies(replacement);
        if (timeoutMillis < 0) throw new IllegalArgumentException("Negative echo timeout");
        db.transaction(connection -> {
            WorkerJournal.check(connection);
            WorkerInbox.lock(connection, execution);
            WorkerPolicy.clear(connection, execution, timeoutMillis);
            if (childOverride != null) WorkerPolicy.repairChildren(connection, execution, childOverride);
            if (replacement != null) WorkerPolicy.repair(connection, execution, replacement);
            return null;
        });
    }

    private static boolean isControl(StepRequest request) {
        return request.hasSetBlockers() || request.hasResume() || request.hasCancel();
    }

    private boolean admit(Envelope input, long receivedAt, boolean control) throws SQLException {
        return db.transaction(connection -> {
            WorkerJournal.check(connection);
            WorkerInbox.lock(connection, input.executionId());
            if (WorkerSignals.replayed(connection, input)) return false;
            if (control) {
                if (!decode(input).hasCancel() && WorkerSignals.stalled(connection, input.executionId())) {
                    throw new SQLException("Stalled execution requires cancellation");
                }
                if (!decode(input).hasCancel() && WorkerJournal.limit(connection, input.executionId()).isPresent()) {
                    throw new SQLException("Resource limit requires migration or cancellation");
                }
                var failure = WorkerPolicy.error(connection, input.executionId());
                if (failure.isPresent()) {
                    if (!decode(input).hasCancel()) throw new SQLException("Repair the policy or cancel");
                    materializeBlockedStart(connection, input.executionId(), failure.get());
                }
            }
            boolean fresh = WorkerInbox.admit(connection, input.executionId(),
                    new Entry(input.messageId(), input.encode()), receivedAt, control);
            if (fresh && !control) {
                var request = decode(input);
                if (request.hasSignalAccepted() && store.load(connection, input.executionId()).isEmpty()) {
                    WorkerJournal.quarantine(connection, input.encode(), "Unknown signal target");
                    WorkerInbox.rejectSelected(connection, input.executionId(), new Entry(input.messageId(), input.encode()));
                    return false;
                }
                if (WorkerChildren.reservedId(input.executionId()) && (request.hasStart()
                        || store.load(connection, input.executionId()).isEmpty())) {
                    throw new IllegalArgumentException("Reserved child execution identity");
                }
                if (request.hasCompletion()) {
                    var snapshot = store.load(connection, input.executionId())
                            .orElseThrow(() -> new IllegalArgumentException("Unknown execution"));
                    if (WorkerActions.linked(WorkerActions.operation(snapshot.state(), input.operationId()))) {
                        throw new IllegalArgumentException("Linked outcomes require runner evidence");
                    }
                    engine.validateReply(request.getCompletion(), snapshot.state());
                }
            }
            return fresh;
        });
    }

    private void materializeBlockedStart(Connection connection, String execution, PolicyError error) throws SQLException {
        var head = WorkerInbox.pending(connection, execution, true).getFirst().input();
        var request = decode(Envelope.decode(head.payload()));
        if (request.hasStart()) {
            // Materialize the previously uncommitted admission so a cancel has a position to close.
            long time = WorkerJournal.emission(connection, execution, head.id());
            var start = engine.initialPosition(request.toBuilder().setNowMillis(time).build());
            var diagnostic = StepResponse.newBuilder().setInvalidPolicy(error).build();
            store.commit(connection, new WorkerStore.Commit(0, module, start, head,
                    List.of(new Entry(head.id(), diagnostic.toByteString())), List.of()));
        }
    }

    private boolean selectCancellation(Connection connection, String execution) throws SQLException {
        var preceding = new ArrayList<Entry>();
        for (var pending : WorkerInbox.pending(connection, execution, false)) {
            var control = decode(Envelope.decode(pending.input().payload()));
            if (!isControl(control)) break;
            if (control.hasCancel()) {
                for (var entry : preceding) reject(connection, execution, entry, "Canceled policy retry");
                if (WorkerPolicy.error(connection, execution).isPresent()) {
                    WorkerPolicy.clear(connection, execution, WorkerPolicy.timeout(connection, execution, echoTimeoutMillis));
                }
                return true;
            }
            preceding.add(pending.input());
        }
        return false;
    }

    /** Confirm transport delivery after durable storage, independently of Core progress. */
    public void receive(Transport.Delivery delivery, long receivedAt) throws IOException {
        Handoff.receive(delivery, Envelope.Kind.EVENT, new Handoff.Sink() {
            public void accept(Envelope input) throws IOException {
                try {
                    var request = decode(input);
                    if (isControl(request) || request.hasTick() || request.hasNoEffect()
                            || request.hasChildReported() || request.hasSignalMatched()) throw new IllegalArgumentException("Untrusted control");
                    admit(input, receivedAt, false);
                } catch (StepException permanent) {
                    quarantine(input.encode(), permanent.kind().name());
                } catch (IllegalArgumentException | WorkerStore.InputConflict permanent) {
                    quarantine(input.encode(), permanent.getMessage());
                } catch (SQLException failure) {
                    throw new IOException("Worker admission failed", failure);
                }
            }

            public void quarantine(ByteString frame, String reason) throws IOException {
                try {
                    db.transaction(connection -> {
                        WorkerJournal.check(connection);
                        WorkerJournal.quarantine(connection, frame, reason);
                        return null;
                    });
                } catch (SQLException failure) {
                    throw new IOException("Worker quarantine failed", failure);
                }
            }
        });
    }

    /** Persist the time in a separate transaction before asking Core to evaluate the event. */
    public boolean prepare(String execution, long nowMillis) throws SQLException {
        return select(execution, nowMillis).isPresent();
    }

    /** A parked transition cannot prevent FIFO acceptance of unrelated signal offers. */
    private Optional<Entry> eligible(Connection c, String execution) throws SQLException {
        var head = WorkerInbox.pending(c, execution, true);
        if (head.isEmpty()) return Optional.empty();
        var entry = head.getFirst().input();
        boolean parked = WorkerSignals.stalled(c, execution) || WorkerPolicy.error(c, execution).isPresent() || WorkerJournal.limit(c, execution).isPresent();
        if (parked && selectCancellation(c, execution)) {
            return Optional.of(WorkerInbox.pending(c, execution, true).getFirst().input());
        }
        if (!parked && (WorkerInbox.priority(c, execution, entry) || store.load(c, execution)
                .map(saved -> saved.state().getBlockersCount() == 0).orElse(true))) {
            return Optional.of(entry);
        }
        return WorkerInbox.pending(c, execution, false).stream().map(WorkerStore.Pending::input)
                .filter(item -> decode(Envelope.decode(item.payload())).hasSignalAccepted()).findFirst();
    }

    private Optional<Entry> select(String execution, long nowMillis) throws SQLException {
        WorkerStore.checkId(execution);
        return db.transaction(connection -> {
            WorkerJournal.check(connection);
            WorkerInbox.lock(connection, execution);
            var candidate = eligible(connection, execution);
            if (candidate.isEmpty()) return Optional.empty();
            var entry = candidate.get();
            WorkerJournal.pin(connection, execution, entry.id(), nowMillis);
            return Optional.of(entry);
        });
    }

    public Optional<StepResponse> advance(String execution, long nowMillis) throws SQLException {
        var selected = select(execution, nowMillis);
        if (selected.isEmpty()) return Optional.empty();
        return advanceSelected(execution, selected.get());
    }

    Optional<StepResponse> advanceSelected(String execution, Entry input) throws SQLException {
        return db.transaction(connection -> {
            WorkerJournal.check(connection);
            WorkerInbox.lock(connection, execution);
            if (eligible(connection, execution).filter(input::equals).isEmpty()) return Optional.empty();
            var snapshot = store.load(connection, execution);
            var request = decode(Envelope.decode(input.payload()));
            boolean hostControl = WorkerInbox.priority(connection, execution, input);
            if (request.hasStart() == snapshot.isPresent()) {
                return reject(connection, execution, input, "Missing or duplicate execution");
            }
            var builder = request.toBuilder().setNowMillis(WorkerJournal.emission(connection, execution, input.id()));
            snapshot.ifPresent(saved -> builder.setState(saved.state()));
            long timeout = WorkerPolicy.timeout(connection, execution, echoTimeoutMillis);
            builder.addAllChildTimeouts(WorkerPolicy.children(connection, execution, childPolicies));
            builder.addAllActionTimeouts(WorkerPolicy.linked(connection, execution, policies));
            if (request.hasNoEffect() && builder.getState().hasCanceled()
                    && !request.getNoEffect().getFailure().getFailure().getTypeName().equals("ActionCanceled")) {
                builder.getNoEffectBuilder().setReservedBeforeClosure(true);
            }
            if (timeout > 0) {
                builder.addActionTimeouts(ActionTimeout.newBuilder().setActionName("echo")
                        .setTimeoutMillis(timeout));
            }
            if (snapshot.isPresent() && !request.hasCancel() && !request.hasSetBlockers()) {
                supplyWithdrawalProof(connection, snapshot.orElseThrow(), builder);
            }
            boolean childInput = request.hasChildReported()
                    || request.hasResume() && builder.getState().hasChild() && builder.getState().hasStart();
            StepResponse result;
            try {
                result = engine.step(builder.build());
            } catch (StepException invalid) {
                if (request.hasSignalAccepted() && invalid.kind() != StepException.Kind.WRONG_MODULE) {
                    return reject(connection, execution, input, invalid.kind().name());
                }
                if (childInput && invalid.kind() != StepException.Kind.WRONG_MODULE) {
                    WorkerChildren.fault(connection, execution, input, request, invalid.kind().name());
                    return reject(connection, execution, input, invalid.kind().name());
                }
                return switch (invalid.kind()) {
                    case INVALID_REQUEST, REJECTED_COMPLETION -> reject(connection, execution, input, invalid.kind().name());
                    case TOO_LARGE, TRANSPORT_LIMIT, PROGRAM_FAILED -> hostControl || request.hasStart()
                            || closed(builder.getState())
                            ? reject(connection, execution, input, invalid.kind().name())
                            : WorkerSignals.park(connection, execution, input, invalid.kind().name());
                    default -> throw invalid;
                };
            }
            if (request.hasSignalAccepted() && result.hasResourceLimit()) {
                return reject(connection, execution, input, "Signal exceeds " + result.getResourceLimit().getKind());
            }
            if (request.hasSignalAccepted() && !result.getAcceptedSignalId().isEmpty()
                    && result.getState().getSignalsCount() == builder.getState().getSignalsCount()) {
                return Optional.of(WorkerSignals.replay(connection, execution, input, result.getAcceptedSignalId()));
            }
            if (result.hasInvalidPolicy()) {
                if (request.hasStart()) {
                    var initial = engine.initialPosition(builder.build());
                    var image = StepResponse.newBuilder().setState(initial).build();
                    if (image.getSerializedSize() + 8L > initial.getIntegerProfile().getSnapshotBytes()) {
                        return reject(connection, execution, input, "Policy start exceeds snapshot budget");
                    }
                    try {
                        engine.validate(initial);
                    } catch (StepException invalid) {
                        return reject(connection, execution, input, "Start cannot be retained");
                    }
                }
                WorkerPolicy.block(connection, execution, result.getInvalidPolicy(), timeout);
                return Optional.of(result);
            }
            if (result.hasResourceLimit() && !"reject".equals(result.getResourceLimit().getDisposition())) {
                if (request.hasStart()) {
                    var initial = engine.initialPosition(builder.build()).toBuilder();
                    if (!initial.getBlockersList().contains("ResourceLimit")) initial.addBlockers("ResourceLimit");
                    var blocked = initial.build();
                    var image = StepResponse.newBuilder().setState(blocked).build();
                    if (image.getSerializedSize() + 8L > blocked.getIntegerProfile().getSnapshotBytes()) {
                        return reject(connection, execution, input, "Blocked start exceeds snapshot budget");
                    }
                    try {
                        engine.validate(blocked);
                    } catch (StepException invalid) {
                        return reject(connection, execution, input, "Start cannot be retained");
                    }
                    var change = new WorkerStore.Commit(0, module, blocked, input,
                            List.of(new Entry(input.id(), result.toByteString())), List.of());
                    return store.commit(connection, change) ? Optional.of(result) : Optional.empty();
                }
                if (hostControl) {
                    return reject(connection, execution, input, "Control exceeds resource limit");
                }
                var prior = builder.getState();
                boolean active = !closed(prior);
                WorkerJournal.retain(connection, execution, input.id(), result.getResourceLimit(), active);
                if (!active) return reject(connection, execution, input, "Closed owner retained oversized evidence");
                return Optional.empty();
            }
            if (!result.hasState() && !result.hasTerminalPanic()) {
                return reject(connection, execution, input, "Refused worker event");
            }
            var state = position(builder.build(), result);
            // Validate queued actions now so an unsupported refill cannot strand a committed batch.
            if (result.getCommandsList().stream().anyMatch(command -> !supported(command))
                    || state.getOperationsList().stream().anyMatch(op -> op.getQueued() && !op.getCancellationRequested()
                    && !supported(op.getCommand()))) {
                if (childInput) {
                    WorkerChildren.fault(connection, execution, input, request, "UNSUPPORTED_COMMAND");
                    return reject(connection, execution, input, "Unsupported worker command family");
                }
                if (!request.hasStart() && !hostControl) {
                    return WorkerSignals.park(connection, execution, input, "UNSUPPORTED_COMMAND");
                }
                return reject(connection, execution, input, "Unsupported worker command family");
            }
            var intents = new ArrayList<Entry>();
            var external = new ArrayList<Entry>();
            for (var command : result.getCommandsList()) {
                String operation = command.getOperationId();
                String key = commandId(execution, input.id(), intents.size());
                var frame = new Envelope(Envelope.Kind.COMMAND, execution, key, operation, command.toByteString());
                var intent = new Entry(key, frame.encode());
                intents.add(intent);
                if (!command.getIsSpawn()) external.add(intent);
            }
            var change = new WorkerStore.Commit(snapshot.map(WorkerStore.Snapshot::revision).orElse(0L),
                    module, state, input, List.of(new Entry(input.id(), result.toByteString())), intents);
            if (!store.commit(connection, change, request.hasSignalAccepted())) return Optional.empty();
            if (state.hasCanceled() && request.hasCancel()) {
                WorkerJournal.retireLimit(connection, execution);
                WorkerSignals.release(connection, execution);
                var remaining = WorkerInbox.pending(connection, execution, true);
                if (!remaining.isEmpty()) {
                    var next = remaining.getFirst().input();
                    if (decode(Envelope.decode(next.payload())).hasResume()) {
                        reject(connection, execution, next, "Continuation superseded by cancellation");
                    }
                }
            }
            WorkerOutbox.append(connection, execution, external);
            WorkerChildren.project(connection, state, builder.getNowMillis());
            WorkerSignals.project(connection, state, input, result);
            WorkerActions.retire(connection, state);
            WorkerOutbox.withdraw(connection, state);
            WorkerTimers.refresh(connection, state);
            return Optional.of(result);
        });
    }

    /** Called under the same owner lock as outbox claims and inbox admission. */
    private static void supplyWithdrawalProof(Connection connection, WorkerStore.Snapshot snapshot,
                                              StepRequest.Builder request) throws SQLException {
        var state = snapshot.state();
        var execution = state.getExecutionId();
        if (request.hasTick()) {
            request.getTickBuilder().addAllExcludedOperationIds(WorkerChildren.prevented(connection, execution));
        }
        var ids = WorkerOutbox.unsent(connection, execution);
        var reserved = WorkerActions.reserved(connection, execution);
        for (var op : state.getOperationsList()) {
            if (!op.getQueued() && WorkerActions.linked(op)) ids.add(op.getCommand().getOperationId());
            if (!op.getReplyDigest().isEmpty()) reserved.remove(op.getCommand().getOperationId());
        }
        ids.removeAll(reserved);
        if (!state.hasCheckpoint()) ids.clear();
        for (var operation : state.getOperationsList()) {
            if (operation.getCancellationRequested() || !operation.getReplyDigest().isEmpty()
                    || request.hasTick() && operation.getCommand().hasDeadlineMillis()
                    && operation.getCommand().getDeadlineMillis() <= request.getTick().getFiredAt()) {
                ids.remove(operation.getCommand().getOperationId());
            }
        }
        for (var pending : WorkerInbox.pending(connection, execution, false)) {
            var input = decode(Envelope.decode(pending.input().payload()));
            if (input.hasCompletion()) ids.remove(input.getCompletion().getOperationId());
        }
        if (!ids.isEmpty() || !reserved.isEmpty() || state.getReconciliationReady()) {
            request.setControl(Control.newBuilder().setGeneration(1).setRevision(snapshot.revision())
                    .setLifecycle("Running").addAllWithdrawableOperationIds(ids).addAllUncertainOperationIds(reserved));
        }
    }

    static String commandId(String execution, String eventId, int index) {
        // RFC 008 keys are scoped to this deployment. Neither identifier can contain NUL.
        return "cmd-" + WorkerJournal.digest(ByteString.copyFromUtf8(execution + "\0" + eventId + "\0" + index));
    }

    private static boolean closed(StepState state) {
        return state.hasCanceled() || state.hasPanic() || state.hasResult();
    }

    private StepState position(StepRequest request, StepResponse result) {
        if (result.hasTerminalPanic()) {
            var previous = request.hasState() ? request.getState()
                    : engine.initialPosition(request);
            return engine.closePanic(previous, result);
        }
        var previous = request.getState();
        if (closed(previous)) {
            return engine.settleClosed(previous, result);
        }
        return result.getState();
    }

    private static Optional<StepResponse> reject(Connection connection, String execution, Entry input, String reason)
            throws SQLException {
        WorkerJournal.quarantine(connection, input.payload(), reason);
        WorkerInbox.rejectSelected(connection, execution, input);
        WorkerTimers.rejected(connection, execution, input.id());
        return Optional.empty();
    }

    public boolean relay(String execution, Transport commands, long nowMillis) throws SQLException, IOException {
        return outbox.relay(execution, commands, nowMillis);
    }

    /** Observe deadlines and queue explicit inputs. Never evaluate a step here. */
    public int enqueueDue(long observedAtMillis, int limit) throws SQLException {
        return WorkerTimers.enqueueDue(db, observedAtMillis, limit);
    }

    /** Return the original acceptance, independent of later consumption or closure. */
    public Optional<StepResponse> signalReceipt(String execution, String signalId) throws SQLException {
        WorkerStore.checkId(execution);
        WorkerStore.checkId(signalId);
        return db.transaction(c -> {
            WorkerJournal.check(c);
            return WorkerSignals.receipt(c, execution, signalId);
        });
    }

    /** Request one match. Only a separate advance can deliver it. */
    public boolean enqueueMatch(String execution, long nowMillis) throws SQLException {
        WorkerStore.checkId(execution);
        return db.transaction(c -> WorkerSignals.enqueue(c, store, execution, nowMillis));
    }

    /** Includes parked and leased work. No clock reads, claims or evaluation. */
    public List<String> pendingExecutions() throws SQLException {
        return db.transaction(connection -> {
            WorkerJournal.check(connection);
            try (var sql = connection.createStatement(); var rows = sql.executeQuery("""
                    SELECT execution_id FROM worker_inbox WHERE rejected = 0
                    UNION SELECT execution_id FROM worker_outbox WHERE sent = 0 AND withdrawn = 0
                    UNION SELECT execution_id FROM worker_action WHERE status IN ('READY','UNKNOWN')
                    UNION SELECT execution_id FROM worker_match_ready
                    UNION SELECT parent_id FROM worker_spawn s LEFT JOIN worker_child_terminal t USING(child_id)
                          WHERE s.status='WAITING' OR (s.status='RUNNING' AND t.child_id IS NOT NULL)
                    ORDER BY execution_id
                    """)) {
                var ids = new ArrayList<String>();
                while (rows.next()) ids.add(rows.getString(1));
                return List.copyOf(ids);
            }
        });
    }

    private static boolean supported(Dispatch command) {
        return command.getIsSpawn() || command.getAction().equals("echo") || !command.getBindingVersion().isEmpty();
    }

    /** Pure echo fixture. Never use transport retries as permission to repeat a provider effect. */
    public static Envelope echo(Envelope command) throws IOException {
        var dispatch = Dispatch.parseFrom(command.payload());
        if (command.kind() != Envelope.Kind.COMMAND || dispatch.getIsSpawn() || !dispatch.getAction().equals("echo")
                || !command.operationId().equals(dispatch.getOperationId())) {
            throw new IOException("Expected a correlated echo command");
        }
        var reply = Completion.newBuilder().setOperationId(command.operationId()).setValue(dispatch.getArgument());
        return event(command.executionId(), "echo-" + WorkerJournal.digest(command.encode()),
                StepRequest.newBuilder().setCompletion(reply).build());
    }
}
