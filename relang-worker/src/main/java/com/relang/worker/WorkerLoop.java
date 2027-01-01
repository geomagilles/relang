package com.relang.worker;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import com.relang.bytecode.StepException;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Control;
import com.relang.proto.StepProtos.Dispatch;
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

    public WorkerLoop(WorkerDatabase db, byte[] module) throws IOException, SQLException {
        this.db = db;
        this.module = ByteString.copyFrom(module);
        engine = WorkerEngine.load(module);
        store = new WorkerStore(db);
        new WorkerJournal(db).bind(engine.moduleId());
        outbox = new WorkerOutbox(db);
    }

    /** The worker supplies the authoritative checkpoint and first emission time. */
    public static Envelope event(String execution, String id, StepRequest request) {
        if (!request.hasStart() && (request.getArgumentsCount() != 0 || request.getBlockersCount() != 0
                || request.getDeferStart() || request.hasIntegerProfile())) {
            throw new IllegalArgumentException("Unexpected start fields");
        }
        if (request.hasState() || request.getNowMillis() != 0 || request.hasControl()
                || request.getValidateOnly() || request.hasChild() || request.getCanceledByParent()
                || request.getActionTimeoutsCount() != 0 || request.getChildTimeoutsCount() != 0
                || !request.getUnknownFields().asMap().isEmpty()) {
            throw new IllegalArgumentException("Unexpected host fields");
        }
        String operation = switch (request.getEventCase()) {
            case START -> {
                if (!request.getStart().equals(execution)) throw new IllegalArgumentException("Wrong execution");
                yield "";
            }
            case COMPLETION -> request.getCompletion().getOperationId();
            case SET_BLOCKERS, RESUME, CANCEL -> "";
            default -> throw new IllegalArgumentException("Unsupported input");
        };
        return new Envelope(Envelope.Kind.EVENT, execution, id, operation, request.toByteString());
    }

    private static StepRequest decode(Envelope input) {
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
        if (!isControl(request)) throw new IllegalArgumentException("Expected a host control");
        return admit(input, receivedAt, true);
    }

    private static boolean isControl(StepRequest request) {
        return request.hasSetBlockers() || request.hasResume() || request.hasCancel();
    }

    private boolean admit(Envelope input, long receivedAt, boolean control) throws SQLException {
        return db.transaction(connection -> {
            WorkerJournal.check(connection);
            boolean fresh = WorkerInbox.admit(connection, input.executionId(),
                    new Entry(input.messageId(), input.encode()), receivedAt, control);
            if (fresh && !control) {
                var request = decode(input);
                if (request.hasCompletion()) {
                    var snapshot = store.load(connection, input.executionId())
                            .orElseThrow(() -> new IllegalArgumentException("Unknown execution"));
                    engine.validateReply(request.getCompletion(), snapshot.state());
                }
            }
            return fresh;
        });
    }

    /** Confirm transport delivery after durable storage, independently of Core progress. */
    public void receive(Transport.Delivery delivery, long receivedAt) throws IOException {
        Handoff.receive(delivery, Envelope.Kind.EVENT, new Handoff.Sink() {
            public void accept(Envelope input) throws IOException {
                try {
                    if (isControl(decode(input))) throw new IllegalArgumentException("Untrusted control");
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

    private Optional<Entry> select(String execution, long nowMillis) throws SQLException {
        WorkerStore.checkId(execution);
        return db.transaction(connection -> {
            WorkerJournal.check(connection);
            WorkerInbox.lock(connection, execution);
            var head = WorkerInbox.pending(connection, execution, true);
            if (head.isEmpty()) return Optional.empty();
            var entry = head.getFirst().input();
            var request = decode(Envelope.decode(entry.payload()));
            if (!isControl(request) && store.load(connection, execution)
                    .map(snapshot -> snapshot.state().getBlockersCount() != 0).orElse(false)) {
                return Optional.empty();
            }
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
            var head = WorkerInbox.pending(connection, execution, true);
            if (head.isEmpty() || !head.getFirst().input().equals(input)) return Optional.empty();
            var snapshot = store.load(connection, execution);
            var request = decode(Envelope.decode(input.payload()));
            // A priority control can commit between selection and this transaction.
            if (!isControl(request) && snapshot.isPresent() && snapshot.get().state().getBlockersCount() != 0) {
                return Optional.empty();
            }
            if (request.hasStart() == snapshot.isPresent()) {
                return reject(connection, execution, input, "Missing or duplicate execution");
            }
            var builder = request.toBuilder().setNowMillis(WorkerJournal.emission(connection, execution, input.id()));
            snapshot.ifPresent(saved -> builder.setState(saved.state()));
            if (builder.getState().hasCheckpoint() && !request.hasCancel() && !request.hasSetBlockers()) {
                supplyWithdrawalProof(connection, snapshot.orElseThrow(), builder);
            }
            StepResponse result;
            try {
                result = engine.step(builder.build());
            } catch (StepException invalid) {
                return switch (invalid.kind()) {
                    case INVALID_REQUEST, REJECTED_COMPLETION -> reject(connection, execution, input, invalid.kind().name());
                    case TOO_LARGE, TRANSPORT_LIMIT -> isControl(request) || request.hasStart()
                            ? reject(connection, execution, input, invalid.kind().name()) : Optional.empty();
                    case PROGRAM_FAILED -> {
                        if (request.hasStart() || request.hasResume()) {
                            yield reject(connection, execution, input, invalid.kind().name());
                        }
                        throw invalid;
                    }
                    default -> throw invalid;
                };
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
                if (isControl(request)) return reject(connection, execution, input, "Control exceeds resource limit");
                return Optional.empty();
            }
            if (!result.hasState() && !result.hasTerminalPanic()) {
                return reject(connection, execution, input, "Refused worker event");
            }
            var state = position(builder.build(), result);
            if (result.getTimersCount() != 0 || state.getReceivesCount() != 0
                    || result.getCommandsList().stream().anyMatch(command -> !supported(command))) {
                if (!request.hasStart() && !request.hasResume()) throw new SQLException("Unsupported worker command family");
                return reject(connection, execution, input, "Unsupported worker command family");
            }
            var intents = new ArrayList<Entry>();
            for (var command : result.getCommandsList()) {
                String operation = command.getOperationId();
                String key = commandId(execution, input.id(), intents.size());
                var frame = new Envelope(Envelope.Kind.COMMAND, execution, key, operation, command.toByteString());
                intents.add(new Entry(key, frame.encode()));
            }
            var change = new WorkerStore.Commit(snapshot.map(WorkerStore.Snapshot::revision).orElse(0L),
                    module, state, input, List.of(new Entry(input.id(), result.toByteString())), intents);
            if (!store.commit(connection, change)) return Optional.empty();
            WorkerOutbox.append(connection, execution, intents);
            WorkerOutbox.withdraw(connection, state);
            return Optional.of(result);
        });
    }

    /** Called under the same owner lock as outbox claims and inbox admission. */
    private static void supplyWithdrawalProof(Connection connection, WorkerStore.Snapshot snapshot,
                                              StepRequest.Builder request) throws SQLException {
        var state = snapshot.state();
        var execution = state.getExecutionId();
        var ids = WorkerOutbox.unsent(connection, execution);
        if (ids.isEmpty()) return;
        for (var operation : state.getOperationsList()) {
            if (operation.getCancellationRequested() || !operation.getReplyDigest().isEmpty()) {
                ids.remove(operation.getCommand().getOperationId());
            }
        }
        for (var pending : WorkerInbox.pending(connection, execution, false)) {
            var input = decode(Envelope.decode(pending.input().payload()));
            if (input.hasCompletion()) ids.remove(input.getCompletion().getOperationId());
        }
        if (!ids.isEmpty()) {
            request.setControl(Control.newBuilder().setGeneration(1).setRevision(snapshot.revision())
                    .setLifecycle("Running").addAllWithdrawableOperationIds(ids));
        }
    }

    static String commandId(String execution, String eventId, int index) {
        // RFC 008 keys are scoped to this deployment. Neither identifier can contain NUL.
        return "cmd-" + WorkerJournal.digest(ByteString.copyFromUtf8(execution + "\0" + eventId + "\0" + index));
    }

    private StepState position(StepRequest request, StepResponse result) {
        if (result.hasTerminalPanic()) {
            var previous = request.hasState() ? request.getState()
                    : engine.initialPosition(request);
            return engine.closePanic(previous, result);
        }
        var previous = request.getState();
        if (previous.hasCanceled() || previous.hasResult() || previous.hasPanic()) {
            return engine.settleClosed(previous, result);
        }
        return result.getState();
    }

    private static Optional<StepResponse> reject(Connection connection, String execution, Entry input, String reason)
            throws SQLException {
        WorkerJournal.quarantine(connection, input.payload(), reason);
        WorkerInbox.reject(connection, execution, input);
        return Optional.empty();
    }

    public boolean relay(String execution, Transport commands, long nowMillis) throws SQLException, IOException {
        return outbox.relay(execution, commands, nowMillis);
    }

    /** Includes parked and leased work. No clock reads, claims or evaluation. */
    public List<String> pendingExecutions() throws SQLException {
        return db.transaction(connection -> {
            WorkerJournal.check(connection);
            try (var sql = connection.createStatement(); var rows = sql.executeQuery("""
                    SELECT execution_id FROM worker_inbox WHERE rejected = 0
                    UNION SELECT execution_id FROM worker_outbox WHERE sent = 0 AND withdrawn = 0
                    ORDER BY execution_id
                    """)) {
                var ids = new ArrayList<String>();
                while (rows.next()) ids.add(rows.getString(1));
                return List.copyOf(ids);
            }
        });
    }

    private static boolean supported(Dispatch command) {
        return !command.getIsSpawn() && command.getAction().equals("echo") && !command.hasTimeoutMillis();
    }

    /** Pure echo fixture. Never use transport retries as permission to repeat a provider effect. */
    public static Envelope echo(Envelope command) throws IOException {
        var dispatch = Dispatch.parseFrom(command.payload());
        if (command.kind() != Envelope.Kind.COMMAND || !supported(dispatch)
                || !command.operationId().equals(dispatch.getOperationId())) {
            throw new IOException("Expected a correlated echo command");
        }
        var reply = Completion.newBuilder().setOperationId(command.operationId()).setValue(dispatch.getArgument());
        return event(command.executionId(), "echo-" + WorkerJournal.digest(command.encode()),
                StepRequest.newBuilder().setCompletion(reply).build());
    }
}
