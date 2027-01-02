import com.relang.RuntimeIdentity;
import com.google.protobuf.ByteString;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.ActionBinding;
import com.relang.nodes.ReLangFailure;
import com.relang.proto.StepProtos.NoEffect;
import com.relang.proto.RunnerProtos.DeliveryAttempt;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import com.relang.proto.StepProtos.Control;
import com.relang.proto.StepProtos.Tick;
import com.relang.proto.StepProtos.TimerFired;
import com.relang.proto.StepProtos.SignalAccepted;
import com.relang.proto.StepProtos.SignalMatched;
import com.relang.proto.StepProtos.StepTimer;
import com.relang.proto.StepProtos.StepTimerOrBuilder;
import com.relang.proto.StepProtos.PolicyError;
import com.relang.proto.StepProtos.ResourceDiagnostic;
import com.relang.proto.StepProtos.ActionTimeout;
import com.relang.proto.StepProtos.StartRecord;
import com.relang.proto.StepProtos.StepState;
import com.relang.nodes.ExecutionDescription;
import com.relang.nodes.StateValueCodec;
import com.relang.bytecode.StepException;
import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepWire;
import com.relang.proto.RunnerProtos.Journal;
import com.relang.proto.RunnerProtos.Publication;
import com.relang.proto.RunnerProtos.QueuedReply;
import com.relang.proto.StepProtos.SetBlockers;
import com.relang.proto.StepProtos.StepOperation;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One platform thread and one writer per store. A default is needed only for new executions.
 * No native handle or deployment path is persisted.
 */
public final class WorkflowRunner implements AutoCloseable {
    static final int SNAPSHOT_FORMAT = 7;
    private static final String DEFAULT_BINDINGS = "echo(T):T@1;fail(String):Failure@1;external(String,T):T@1;"
            + ActionBinding.version("payments.charge") + ";" + ActionBinding.version("http.get");

    /** The caller supplies the complete canonical signature and version manifest for its handlers. */
    public record Identity(int snapshotFormat, String semantics, String bindings, String codeVersion) {
        static Identity of(String moduleId, String bindings) {
            var semantics = RuntimeIdentity.VERSION;
            var input = "relang-code/1:" + moduleId + ":" + semantics + ":" + bindings;
            return new Identity(SNAPSHOT_FORMAT, semantics, bindings,
                    WorkflowStore.digest(input.getBytes(StandardCharsets.UTF_8)));
        }
    }

    public record RuntimeId(int abi, RuntimeVersion version, String sha256) {}
    /** Scheduler responses list all unacknowledged commands. Signal receipts carry only the state and ID. */
    public record Execution(RuntimeId startedWith, RuntimeId runtime, StepResponse response) {}

    // Native module handles are scoped to a single isolate, even for identical bytecode.
    private record Loaded(Runner runner, Map<String, Long> modules) {}

    private final Thread owner = Thread.currentThread();
    private final WorkflowStore store;
    private final String bindings;
    private final WorkflowStore.Lease lease;
    private final Map<String, Loaded> runtimes = new HashMap<>();
    // Queue admission precedes the native step, even for replies to a closed root.
    private final Map<String, StepProgram> moduleValidators = new HashMap<>();
    private RuntimeId defaultRuntime;
    private List<ActionTimeout> deadlines = List.of();

    public void setDeadlines(List<ActionTimeout> values) {
        checkOpen();
        deadlines = List.copyOf(values);
    }

    private IntegerProfile defaultProfile = IntegerLimits.defaults();

    public void setDefaultProfile(IntegerProfile profile) {
        checkOpen();
        defaultProfile = IntegerLimits.validate(profile);
    }
    private final String writer = UUID.randomUUID().toString();
    private boolean publishing;
    private boolean closed;

    public WorkflowRunner(Path directory) throws IOException {
        this(directory, DEFAULT_BINDINGS);
    }

    public WorkflowRunner(Path directory, String bindings) throws IOException {
        if (bindings == null || bindings.isBlank()) throw new IllegalArgumentException("Empty binding manifest");
        this.bindings = bindings;
        if (owner.isVirtual()) throw new IllegalStateException("Use a platform thread");
        store = new WorkflowStore(directory);
        lease = store.claim();
    }

    /** Register a trusted build for this and future runner processes. */
    public RuntimeId installRuntime(Path library) throws Throwable {
        checkOpen();
        var digest = store.installLibrary(library);
        var loaded = runtime(digest);
        requireSemantics(loaded.runner());
        var id = new RuntimeId(Runner.ABI, RuntimeVersion.parse(loaded.runner().version()), digest);
        store.register(id);
        return id;
    }

    /** Select a release line for new workflows. Existing workflows keep their original line. */
    public void setDefaultRuntime(Path library) throws Throwable {
        defaultRuntime = installRuntime(library);
    }

    public Execution start(String id, Path module, long nowMillis) throws Throwable {
        return start(id, module, nowMillis, java.util.List.of());
    }

    public Execution start(String id, Path module, long nowMillis, Collection<LocalValue> arguments) throws Throwable {
        return start(id, module, nowMillis, arguments, List.of(), false);
    }

    /** Persist the checked entry without executing it. Resume explicitly after clearing host blockers. */
    public Execution create(String id, Path module, long nowMillis, Collection<LocalValue> arguments,
                            List<String> blockers) throws Throwable {
        return start(id, module, nowMillis, arguments, blockers, true);
    }

    private Execution start(String id, Path module, long nowMillis, Collection<LocalValue> arguments,
                            List<String> blockers, boolean defer) throws Throwable {
        checkOpen();
        var inputs = List.copyOf(arguments);
        var reasons = List.copyOf(blockers);
        checkOpen();
        store.requireNew(id);
        if (defaultRuntime == null) throw new IllegalStateException("No default runtime for new executions");
        var pin = store.select(defaultRuntime);
        var moduleId = store.installModule(module);
        var program = program(pin, moduleId);
        var start = StepRequest.newBuilder().setStart(id).addAllArguments(inputs)
                .setNowMillis(nowMillis).setIntegerProfile(defaultProfile).build();
        var validation = StepWire.request(start.toBuilder().setValidateOnly(true).build());
        var checked = StepWire.response(program.runner().step(program.handle(), validation));
        if (checked.hasResourceLimit()) throw new IntegerLimits.Breach(checked.getResourceLimit());
        if (!checked.getValidated()) throw new IOException("Start was not validated");
        var state = StepState.newBuilder().setRandomCounter(0).setStart(StartRecord.newBuilder().addAllArguments(inputs))
                .setCreatedAt(nowMillis).setExecutionId(id).setModuleId(moduleId).setIntegerProfile(defaultProfile)
                .addAllBlockers(reasons).build();
        program.runner().validate(program.handle(), state.toByteArray());
        var journal = Journal.newBuilder().setGeneration(1).setStartPending(true)
                .setStartFrame(ByteString.copyFrom(StepWire.request(start))).addAllBlockers(reasons);
        if (reasons.contains("ResourceLimit")) recordHostLimit(journal, defaultProfile);
        var admitted = save(id, pin, pin, moduleId, StepResponse.newBuilder().setState(state).build(), journal);
        if (defer || !reasons.isEmpty()) return admitted;
        return resume(id, nowMillis);
    }

    public Execution complete(String id, Completion completion, long nowMillis) throws Throwable {
        return advance(id, StepRequest.newBuilder().setCompletion(completion).setNowMillis(nowMillis), false);
    }

    /** Commit a pure local effect's reply and remove its command in the same store write. */
    Execution completeLocal(String id, Completion completion, long nowMillis) throws Throwable {
        return advance(id, StepRequest.newBuilder().setCompletion(completion).setNowMillis(nowMillis), true);
    }

    private static void recordHostLimit(Journal.Builder journal, IntegerProfile profile) {
        journal.addDiagnostics(IntegerLimits.diagnostic("snapshot", profile.getSnapshotBytes(), "host", "suspend"));
    }

    private static void archive(Journal.Builder journal, ResourceDiagnostic diagnostic) {
        if (diagnostic.getLocation().equals("host")) {
            archive(journal, diagnostic, null);
            return;
        }
        archive(journal, diagnostic, journal.getInboxCount() == 0 ? null : journal.getInbox(0));
    }

    private static void archive(Journal.Builder journal, ResourceDiagnostic diagnostic, QueuedReply event) {
        journal.addArchived(diagnostic).addArchivedDeliveryIds(event == null ? "" : WorkflowStore.deliveryId(event))
                .addArchivedOperationIds(event == null ? "" : WorkflowStore.operationId(event));
    }

    /** Change limits in a fenced revision. A profile increase never executes a reply or sends work. */
    public Execution migrate(String id, IntegerProfile profile) throws Throwable {
        var admitted = admit(id);
        var saved = admitted.saved();
        var state = admitted.response().getState();
        var old = state.getIntegerProfile();
        IntegerLimits.validate(profile);
        if (state.hasPanic() || state.hasCanceled() || state.hasResult() || profile.equals(old)
                || profile.getSnapshotBytes() < old.getSnapshotBytes()
                || profile.getMagnitudeBits() < old.getMagnitudeBits()
                || profile.getNumericInputBytes() < old.getNumericInputBytes()) {
            throw new IllegalArgumentException("Expected a live execution and increased profile");
        }
        var journal = saved.journal().toBuilder().setGeneration(Math.incrementExact(saved.journal().getGeneration()));
        var successor = state.toBuilder().setIntegerProfile(profile);
        if (!journal.getCheckpointFrame().isEmpty()) {
            var image = StepWire.response(journal.getCheckpointFrame().toByteArray()).toBuilder();
            image.getStateBuilder().setIntegerProfile(profile);
            var frame = StepWire.frame(image.build());
            if (frame.length > profile.getSnapshotBytes()) throw new IllegalArgumentException("Snapshot cannot fit");
            journal.setCheckpointFrame(ByteString.copyFrom(frame));
        }
        if (journal.getDiagnosticsCount() > 0 || journal.getInboxList().stream().anyMatch(QueuedReply::hasRetained)) {
            var prior = List.copyOf(journal.getDiagnosticsList());
            journal.clearDiagnostics();
            for (var diagnostic : prior) {
                var bound = switch (diagnostic.getKind()) {
                    case "bits" -> profile.getMagnitudeBits();
                    case "input" -> profile.getNumericInputBytes();
                    case "snapshot" -> profile.getSnapshotBytes();
                    default -> throw new IOException("Unknown resource diagnostic");
                };
                if (bound <= diagnostic.getBound()) journal.addDiagnostics(diagnostic);
                else archive(journal, diagnostic);
            }
            for (int i = 0; i < journal.getInboxCount(); i++) {
                var event = journal.getInbox(i);
                if (!event.hasRetained()) continue;
                try {
                    IntegerLimits.checkValue(event.getCompletion().getValue(), profile, "completion.value", "retain");
                    archive(journal, event.getRetained(), event);
                    journal.getInboxBuilder(i).clearRetained();
                } catch (IntegerLimits.Breach breach) {
                    journal.getInboxBuilder(i).setRetained(breach.diagnostic());
                }
            }
            if (journal.getDiagnosticsCount() == 0 && journal.getInboxList().stream().noneMatch(QueuedReply::hasRetained)) {
                var remaining = state.getBlockersList().stream().filter(reason -> !reason.equals("ResourceLimit")).toList();
                successor.clearBlockers().addAllBlockers(remaining);
                journal.clearBlockers().addAllBlockers(remaining);
            }
        }
        var checked = successor.build();
        admitted.program().runner().validate(admitted.program().handle(), checked.toByteArray());
        var next = admitted.response().toBuilder().setState(checked).build();
        return save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), next, journal);
    }

    public Execution resume(String id, long nowMillis) throws Throwable {
        return advance(id, StepRequest.newBuilder().setResume(Continue.getDefaultInstance()).setNowMillis(nowMillis), false);
    }

    public Execution cancel(String id, long nowMillis) throws Throwable {
        return advance(id, StepRequest.newBuilder().setCancel(Continue.getDefaultInstance()).setNowMillis(nowMillis), false);
    }

    public Execution setBlockers(String id, List<String> blockers) throws Throwable {
        return advance(id, StepRequest.newBuilder().setSetBlockers(SetBlockers.newBuilder().addAllBlockers(blockers)), false);
    }

    /** The operator supplies replacement settings. Re-entry checks them at the original event time. */
    public Execution revalidatePolicy(String id, List<ActionTimeout> replacements) throws Throwable {
        var admitted = admit(id);
        var saved = admitted.saved();
        var journal = saved.journal().toBuilder();
        if (!journal.hasPolicy()) throw new IllegalStateException("No deployment policy to revalidate");
        var state = admitted.response().getState();
        var time = journal.getStartPending() ? state.getCreatedAt() : journal.getInbox(0).getNowMillis();
        var names = new java.util.HashSet<String>();
        for (var entry : replacements) {
            if (entry.getActionName().isBlank() || !names.add(entry.getActionName()) || entry.hasTimeoutMillis()
                    && (entry.getTimeoutMillis() <= 0 || time > Long.MAX_VALUE - entry.getTimeoutMillis())) {
                throw new IllegalArgumentException("Invalid action deadline");
            }
            int attempts = entry.hasMaxAttempts() ? entry.getMaxAttempts() : 1;
            if (!entry.getUnknownFields().asMap().isEmpty() || attempts < 1
                    || !StepProgram.validDelay(attempts, entry.getDelayMillis())
                    || (entry.hasMaxAttempts() || entry.hasDelayMillis())
                    && !ActionBinding.policyKey(entry.getActionName())) {
                throw new IllegalArgumentException("Invalid delivery policy");
            }
        }
        setDeadlines(replacements);
        var reasons = state.getBlockersList().stream().filter(reason -> !reason.equals("InvalidPolicy")).toList();
        journal.addArchivedPolicies(journal.getPolicy()).clearPolicy().clearBlockers().addAllBlockers(reasons);
        var next = admitted.response().toBuilder().setState(state.toBuilder().clearBlockers().addAllBlockers(reasons));
        return save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), next.build(), journal);
    }

    /** Accept without evaluating. A replacement writer always sees the oldest reply first. */
    public void enqueue(String id, Completion completion, long nowMillis) throws Throwable {
        enqueue(id, completion, nowMillis, false);
    }

    private void enqueue(String id, Completion completion, long nowMillis, boolean local) throws Throwable {
        enqueue(id, completion, nowMillis, local, "", "");
    }

    /** The pinned adapter has verified this provider receipt for this exact attempt. */
    public void confirm(String id, String attemptId, Completion completion, String receipt, long nowMillis) throws Throwable {
        if (attemptId.isBlank() || receipt.isBlank()) throw new IllegalArgumentException("Expected provider receipt");
        enqueue(id, completion, nowMillis, false, attemptId, receipt);
    }

    private void enqueue(String id, Completion completion, long nowMillis, boolean local,
                         String attemptId, String receipt) throws Throwable {
        var admitted = admit(id);
        var saved = admitted.saved();
        var previous = admitted.response();
        var operation = operation(previous, completion.getOperationId());
        if (operation.getQueued()) throw new IllegalArgumentException("Action has not been admitted");
        if (local && !locallyEligible(id, completion.getOperationId(), nowMillis)) {
            throw new IllegalStateException("Local command is no longer available");
        }
        var attempts = attempts(saved.journal(), completion.getOperationId());
        if (!attempts.isEmpty() && !local) {
            var latest = attempts.getLast();
            // Interrupted publication and retries require explicit attempt evidence.
            if (attemptId.isEmpty() && attempts.size() == 1
                    && saved.journal().getPublicationOrThrow(completion.getOperationId()) != Publication.SENDING) {
                attemptId = latest.getAttemptId();
                receipt = "direct";
            }
            if (!latest.getAttemptId().equals(attemptId) || latest.hasFencedAt()) {
                throw new IllegalArgumentException("Stale or ambiguous attempt");
            }
        } else if (!attemptId.isEmpty()) throw new IllegalArgumentException("Unknown attempt");
        for (var event : saved.journal().getConsumedList()) {
            if (event.hasCompletion() && event.getCompletion().getOperationId().equals(completion.getOperationId())
                    && (!attemptId.equals(event.getAttemptId()) || !receipt.equals(event.getReceipt()))) {
                throw new IllegalArgumentException("Conflicting provider receipt");
            }
        }
        // The journal was validated on open. A retry of an admitted receipt
        // keeps its original budget, even if a later join has formed.
        for (var pending : saved.journal().getInboxList()) {
            if (pending.hasCompletion() && pending.getCorrectable().isEmpty()
                    && pending.getCompletion().equals(completion)) {
                if (!attemptId.equals(pending.getAttemptId()) || !receipt.equals(pending.getReceipt())) {
                    throw new IllegalArgumentException("Conflicting queued receipt");
                }
                return;
            }
        }
        String reason = "";
        try {
            validateInput(admitted, completion, nowMillis);
            checkBinding(operation, completion);
        } catch (StepException invalid) {
            if (!local || !DEFAULT_BINDINGS.equals(bindings) || !operation.getCommand().getAction().equals("echo")
                    || !completion.hasValue() || !completion.getUnknownFields().asMap().isEmpty()) throw invalid;
            var validation = validateReply(admitted, completion, nowMillis);
            if (validation.getInvalidReply().isEmpty()) throw invalid;
            reason = validation.getInvalidReply();
        }
        if (!operation.getReplyDigest().isEmpty()) {
            if (!operation.getReplyDigest().equals(StepProgram.replyDigest(completion.getValue()))) {
                throw new IllegalArgumentException("Conflicting completion");
            }
            return;
        }
        for (var pending : saved.journal().getInboxList()) {
            if (pending.getCompletion().getOperationId().equals(completion.getOperationId())) {
                if (pending.getCompletion().equals(completion)) return;
                throw new IllegalArgumentException("Conflicting queued completion");
            }
        }
        if (!attemptId.isEmpty() && previous.getState().hasCheckpoint()) {
            var validation = validateReply(admitted, completion, nowMillis);
            if (!validation.getValidated() && !validation.hasResourceLimit()) {
                throw new IllegalArgumentException("Invalid provider verdict");
            }
        }
        var ordinal = saved.journal().getConsumedCount() + saved.journal().getInboxCount();
        var journal = saved.journal().toBuilder().addInbox(QueuedReply.newBuilder()
                .setCompletion(completion).setNowMillis(nowMillis).setAcceptedAt(nowMillis)
                .setOrdinal(ordinal).setEventId("reply/" + ordinal).setLocal(local).setCorrectable(reason)
                .setAttemptId(attemptId).setReceipt(receipt));
        var state = previous.getState();
        if (reason.isEmpty() && (state.hasStart() || state.hasCheckpoint())) {
            try {
                IntegerLimits.checkValue(completion.getValue(), state.getIntegerProfile(), "completion.value", "retain");
            } catch (IntegerLimits.Breach breach) {
                journal.getInboxBuilder(journal.getInboxCount() - 1).setRetained(breach.diagnostic());
                if (!state.getBlockersList().contains("ResourceLimit")) {
                    journal.addBlockers("ResourceLimit");
                    previous = previous.toBuilder().setState(state.toBuilder().addBlockers("ResourceLimit")).build();
                }
            }
        }
        save(id, saved.startedWith(), saved.runtime(), saved.moduleId(), previous, journal);
    }

    private static List<DeliveryAttempt> attempts(Journal journal, String key) {
        return journal.getAttemptsList().stream().filter(a -> a.getOperationId().equals(key)).toList();
    }

    /** The provider must invalidate all delayed sends as well as attest that nothing applied. */
    public record Fence(String attemptId, boolean noEffect, boolean fenced, String evidence) {}

    /** Return the command to the outbox or reserve exactly one terminal verdict. */
    public void invalidate(String id, String key, Fence proof, long now, ReLangFailure exhausted) throws Throwable {
        var admitted = admit(id);
        var saved = admitted.saved();
        var op = operation(admitted.response(), key);
        var attempts = attempts(saved.journal(), key);
        if (!proof.noEffect() || !proof.fenced() || proof.evidence().isBlank() || attempts.isEmpty()
                || !proof.attemptId().equals(attempts.getLast().getAttemptId())) {
            throw new IllegalArgumentException("Missing or stale no-effect proof");
        }
        var latest = attempts.getLast();
        if (latest.hasFencedAt()) {
            if (!latest.getEvidence().equals(proof.evidence())) throw new IllegalArgumentException("Conflicting fence");
            var reserved = java.util.stream.Stream.concat(saved.journal().getConsumedList().stream(),
                    saved.journal().getInboxList().stream()).filter(item -> item.getAttemptId().equals(proof.attemptId()))
                    .findFirst();
            // Only bound action exhaustion takes its terminal failure from the provider.
            var failure = reserved.map(item -> item.getCompletion().getValue())
                    .filter(value -> value.getFailure().getTypeName().equals("ActionFailed"));
            if (ActionBinding.supports(op.getCommand().getAction()) && failure.isPresent()
                    && (exhausted == null || !failure.get().equals(StateValueCodec.toProto(exhausted)))) {
                throw new IllegalArgumentException("Conflicting verdict");
            }
            return;
        }
        var journal = saved.journal().toBuilder();
        if (journal.getPublicationOrDefault(key, Publication.UNSENT) != Publication.SENDING
                || !op.getReplyDigest().isEmpty() || journal.getInboxList().stream()
                .anyMatch(item -> item.getCompletion().getOperationId().equals(key))) {
            throw new IllegalArgumentException("Attempt already settled or reserved");
        }
        journal.getAttemptsBuilder(journal.getAttemptsList().indexOf(latest)).setEvidence(proof.evidence()).setFencedAt(now);
        var command = op.getCommand();
        if (!op.getCancellationRequested() && (!command.hasDeadlineMillis() || now < command.getDeadlineMillis())
                && attempts.size() < command.getMaxAttempts()) {
            journal.putPublication(key, Publication.UNSENT);
        } else {
            var failure = StepProgram.noEffectFailure(id, op, now, exhausted);
            if (ActionBinding.supports(command.getAction()) && failure.getMessage().equals("ActionFailed")) {
                if (!failure.equals(exhausted)) throw new IllegalArgumentException("Conflicting action proof");
                moduleValidator(saved.moduleId()).validateReply(Completion.newBuilder().setOperationId(key)
                        .setValue(StateValueCodec.toProto(failure)).build(), admitted.response().getState(), command);
            }
            int ordinal = journal.getConsumedCount() + journal.getInboxCount();
            journal.addInbox(QueuedReply.newBuilder().setOrdinal(ordinal).setEventId("fenced/" + store.nextLedgerSequence(id))
                    .setAcceptedAt(now).setNowMillis(now).setAttemptId(proof.attemptId()).setReceipt(proof.evidence())
                    .setNoEffect(true).setCompletion(Completion.newBuilder().setOperationId(key)
                            .setValue(StateValueCodec.toProto(failure))));
        }
        save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), admitted.response(), journal);
    }

    private static NoEffect verdict(StepOperation op, QueuedReply item) {
        var value = item.getCompletion().getValue();
        var reserved = op.getCancellationReason().equals("owner")
                && !value.getFailure().getTypeName().equals("ActionCanceled");
        return NoEffect.newBuilder().setOperationId(item.getCompletion().getOperationId())
                .setFailure(value).setReservedBeforeClosure(reserved).build();
    }

    private StepResponse validateReply(Admission admitted, Completion reply, long now) throws Throwable {
        var state = admitted.response().getState();
        var journal = admitted.saved().journal();
        var request = StepRequest.newBuilder().setCompletion(reply).setNowMillis(now).setState(state)
                .setIntegerProfile(state.getIntegerProfile()).setControl(
                        projection(state, journal.getGeneration(), journal.getRevision()).toBuilder()
                                .addAllUncertainOperationIds(uncertain(state, journal)))
                .setValidateOnly(true).build();
        var program = admitted.program();
        return StepWire.response(program.runner().step(program.handle(), StepWire.frame(request)));
    }

    /** Acceptance commits the typed value without executing the caller. A retry only returns its receipt. */
    public Execution signal(String id, String signalId, String type, LocalValue value, long nowMillis) throws Throwable {
        var admitted = admit(id);
        var saved = admitted.saved();
        var previous = admitted.response();
        var state = previous.getState();
        var signal = SignalAccepted.newBuilder().setExecutionId(id).setSignalId(signalId)
                .setType(type).setValue(value).build();
        var journal = saved.journal().toBuilder();
        var request = StepRequest.newBuilder().setState(state).setSignalAccepted(signal).setNowMillis(nowMillis)
                .setIntegerProfile(state.getIntegerProfile())
                .setControl(projection(state, journal.getGeneration(), journal.getRevision()).toBuilder()
                        .addAllUncertainOperationIds(uncertain(state, saved.journal()))).build();
        var program = admitted.program();
        var next = StepWire.response(program.runner().step(program.handle(), StepWire.frame(request)));
        if (next.hasResourceLimit()) throw new IntegerLimits.Breach(next.getResourceLimit());
        if (!next.getEventRefused().isEmpty()) throw new IllegalArgumentException(next.getEventRefused());
        if (!next.hasState() || signalId.isBlank() || !signalId.equals(next.getAcceptedSignalId())) {
            throw new IOException("Missing signal receipt");
        }
        if (next.getState().equals(state)) return new Execution(saved.startedWith(), saved.runtime(), next);
        var ordinal = journal.getConsumedCount() + journal.getInboxCount();
        journal.addConsumed(QueuedReply.newBuilder().setSignalAccepted(signal).setOrdinal(ordinal)
                .setEventId("signal/" + ordinal).setAcceptedAt(nowMillis).setNowMillis(nowMillis));
        // No checkpoint frame exists while the validated start is still pending.
        if (state.hasCheckpoint()) {
            var image = next.toBuilder().clearAcceptedSignalId().build();
            journal.setCheckpointFrame(ByteString.copyFrom(StepWire.frame(image)));
        }
        var batch = previous.toBuilder().setState(next.getState()).build();
        save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), batch, journal);
        // Only the stored scheduler batch may include outstanding commands and timers.
        return new Execution(saved.startedWith(), admitted.pin(), next);
    }

    /** Persist the chosen pair and event clock before running guest code. Consume it only with the new state. */
    public Execution match(String id, String signalId, String operationId, long nowMillis) throws Throwable {
        var admitted = admit(id);
        var saved = admitted.saved();
        var state = admitted.response().getState();
        var match = SignalMatched.newBuilder().setSignalId(signalId).setOperationId(operationId).build();
        if (!operationId.isBlank() && state.getSignalsList().stream()
                .anyMatch(s -> s.getId().equals(signalId) && s.getConsumedBy().equals(operationId))) {
            return new Execution(saved.startedWith(), saved.runtime(), admitted.response());
        }
        if (!saved.journal().getFault().isEmpty() || !match.equals(StepProgram.nextSignal(state))) {
            throw new IllegalArgumentException("Expected the first eligible signal and receive");
        }
        var journal = saved.journal().toBuilder();
        if (journal.getInboxCount() == 0) {
            var ordinal = journal.getConsumedCount();
            journal.addInbox(QueuedReply.newBuilder().setSignalMatched(match).setOrdinal(ordinal)
                    .setEventId("match/" + ordinal).setAcceptedAt(nowMillis).setNowMillis(nowMillis));
            save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), admitted.response(), journal);
        } else if (!journal.getInbox(0).getSignalMatched().equals(match)) {
            throw new IllegalStateException("Process the oldest queued event first");
        }
        return processNext(id);
    }

    /** Journal a scheduler observation before attempting delivery. Replays keep the original emission clock. */
    public void enqueueTimer(String id, String operation, long firedAt, long emittedAt) throws Throwable {
        var admitted = admit(id);
        var saved = admitted.saved();
        var timer = admitted.response().getState().getTimersList().stream()
                .filter(item -> item.getCommand().getOperationId().equals(operation)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown timer"));
        if (timer.hasFiredAt() && timer.getFiredAt() == firedAt) return;
        if (!live(timer) || firedAt < timer.getCommand().getDeadlineMillis()) {
            throw new IllegalArgumentException("Timer is closed or not due");
        }
        var journal = saved.journal().toBuilder();
        for (var item : journal.getInboxList()) {
            if (item.hasTimerFired() && item.getTimerFired().getOperationId().equals(operation)) {
                if (item.getTimerFired().getFiredAt() == firedAt) return;
                throw new IllegalArgumentException("Conflicting timer observation");
            }
        }
        int ordinal = journal.getConsumedCount() + journal.getInboxCount();
        journal.addInbox(QueuedReply.newBuilder().setOrdinal(ordinal).setEventId("timer/" + ordinal)
                .setAcceptedAt(firedAt).setNowMillis(emittedAt)
                .setTimerFired(TimerFired.newBuilder().setOperationId(operation).setFiredAt(firedAt)));
        save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), admitted.response(), journal);
    }

    static boolean live(StepTimerOrBuilder timer) {
        return !timer.getWithdrawn() && !timer.hasFiredAt() && !timer.hasCanceledAt();
    }

    /** Freeze exclusions at observation, even if a blocked owner evaluates this tick later. */
    public void enqueueTick(String id, long firedAt, long emittedAt) throws Throwable {
        var admitted = admit(id);
        var saved = admitted.saved();
        var journal = saved.journal().toBuilder();
        var tick = Tick.newBuilder().setFiredAt(firedAt);
        var excluded = new java.util.TreeSet<String>();
        journal.getInboxList().stream().filter(QueuedReply::hasCompletion)
                .map(item -> item.getCompletion().getOperationId()).forEach(excluded::add);
        journal.getPublicationMap().forEach((key, status) -> {
            if (status == Publication.SENDING || status == Publication.SENT || status == Publication.ACKNOWLEDGED) {
                excluded.add(key);
            }
        });
        tick.addAllExcludedOperationIds(excluded);
        int ordinal = journal.getConsumedCount() + journal.getInboxCount();
        journal.addInbox(QueuedReply.newBuilder().setTick(tick).setAcceptedAt(firedAt).setNowMillis(emittedAt)
                .setOrdinal(ordinal).setEventId("tick/" + ordinal));
        save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), admitted.response(), journal);
    }

    // A reply to a later wait may be stored before its destination type is evaluated.
    private void checkBinding(StepOperation operation, Completion completion) {
        var command = operation.getCommand();
        var value = completion.getValue();
        if (operation.getReplyDigest().isEmpty() && DEFAULT_BINDINGS.equals(bindings) && command.getAction().equals("echo")
                && !value.hasFailure()
                && !value.equals(command.getArgument())) {
            throw new IllegalArgumentException("Invalid echo reply for " + command.getOperationId());
        }
    }

    private static Control projection(StepState state, long generation, long revision) {
        var control = Control.newBuilder().setGeneration(generation).setRevision(revision).setLifecycle("Running");
        state.getOperationsList().stream().filter(StepOperation::getCancellationRequested)
                .map(op -> op.getCommand().getOperationId()).sorted().forEach(control::addCanceledOperationIds);
        return control.build();
    }

    // Only the journal writer can attest that a committed command has not left the
    // outbox. The eventual commit rechecks the revision, including intervening sends.
    private static Control stepControl(StepState state, Journal journal, long revision, Tick tick) {
        var control = projection(state, journal.getGeneration(), revision);
        if (!state.hasCheckpoint()) return control;
        var queued = new java.util.HashSet<String>();
        for (var item : journal.getInboxList()) {
            if (item.hasCompletion()) queued.add(item.getCompletion().getOperationId());
        }
        var builder = control.toBuilder();
        uncertain(state, journal).forEach(builder::addUncertainOperationIds);
        state.getOperationsList().stream()
                .filter(op -> !op.getQueued() && op.getReplyDigest().isEmpty() && !op.getCancellationRequested())
                .map(StepOperation::getCommand)
                // The current tick settles due actions before guest code can cancel them.
                .filter(cmd -> tick == null || !cmd.hasDeadlineMillis() || cmd.getDeadlineMillis() > tick.getFiredAt())
                .map(Dispatch::getOperationId)
                .filter(id -> journal.getPublicationOrDefault(id, Publication.UNSENT) == Publication.UNSENT
                        && !queued.contains(id))
                .sorted().forEach(builder::addWithdrawableOperationIds);
        return builder.build();
    }

    private void validateInput(Admission admitted, Completion completion, long nowMillis) throws IOException {
        var state = admitted.response().getState();
        var journal = admitted.saved().journal();
        // The inbox commit advances the revision before delivery. Reserve its full varint width.
        var request = StepRequest.newBuilder().setState(state).setCompletion(completion)
                .setIntegerProfile(state.getIntegerProfile()).setNowMillis(nowMillis)
                .setControl(stepControl(state, journal, Long.MAX_VALUE, null));
        if (state.hasStart() || state.hasCheckpoint()) request.addAllActionTimeouts(deadlines);
        long size = request.build().getSerializedSize() + 8L;
        if (state.hasCanceled() || state.hasPanic() || state.hasResult()) {
            // Earlier replies can replace tiny arguments with two 32-byte digests. Allow for
            // both tags and lengths, order, failure, resolution count and nested varints.
            long pending = 0;
            for (var item : journal.getInboxList()) {
                if (item.hasTick() && state.hasResult()) {
                    pending = state.getOperationsList().stream().filter(op -> op.getReplyDigest().isEmpty()).count();
                    break;
                }
                if (item.hasCompletion()) pending++;
            }
            size += 96L * pending;
        }
        if (size > StepProgram.MAX_REQUEST_BYTES) {
            throw new IllegalArgumentException("Oversized queued completion");
        }
        moduleValidator(admitted.saved().moduleId()).validateReply(completion, state,
                operation(admitted.response(), completion.getOperationId()).getCommand());
    }

    private StepProgram moduleValidator(String moduleId) throws IOException {
        var program = moduleValidators.get(moduleId);
        if (program == null) {
            program = StepProgram.load(store.verifiedModule(moduleId));
            moduleValidators.put(moduleId, program);
        }
        return program;
    }

    /** Replace a permanently rejected head only by committing its correction at the original clock. */
    public Execution correctNext(String id, Completion rejected, Completion replacement) throws Throwable {
        var admitted = admit(id);
        var inbox = admitted.saved().journal().getInboxList();
        if (inbox.isEmpty() || !inbox.getFirst().getCompletion().equals(rejected)
                || !rejected.getOperationId().equals(replacement.getOperationId())) {
            throw new IllegalArgumentException("Correction does not match the first queued reply");
        }
        var now = inbox.getFirst().getNowMillis();
        validateInput(admitted, replacement, now);
        var event = StepRequest.newBuilder().setNowMillis(now).setCompletion(rejected);
        var state = admitted.response().getState();
        var op = operation(admitted.response(), rejected.getOperationId());
        var journal = admitted.saved().journal();
        if (!inbox.getFirst().getLocal() || inbox.getFirst().getCorrectable().isEmpty()
                || !journal.getFault().isEmpty() || state.getBlockersCount() != 0 || !state.hasCheckpoint()
                || !op.getReplyDigest().isEmpty() || op.getCancellationRequested()
                || journal.getPublicationOrDefault(rejected.getOperationId(), Publication.UNSENT) != Publication.UNSENT
                || !DEFAULT_BINDINGS.equals(bindings) || !op.getCommand().getAction().equals("echo")
                || !replacement.getValue().equals(op.getCommand().getArgument())
                || rejected.getValue().equals(replacement.getValue())) {
            throw new IllegalStateException("Cannot replace a valid reply or an unproven rejection");
        }
        var validation = validateReply(admitted, rejected, now);
        if (!validation.getInvalidReply().equals(inbox.getFirst().getCorrectable())) {
            throw new IllegalStateException("Cannot reproduce the original rejection");
        }
        return prepare(id, admitted, event.setCompletion(replacement), true, true).commit();
    }

    /** Consume at most one accepted reply, keeping the original event clock across retries. */
    public Execution processNext(String id) throws Throwable {
        return prepareNext(id).commit();
    }

    /** Preparation is private to the writer. Only commit exposes the response and its commands. */
    @FunctionalInterface
    interface PendingCommit {
        Execution commit() throws IOException;
    }

    PendingCommit prepareNext(String id) throws Throwable {
        var admitted = admit(id);
        var saved = admitted.saved();
        if (saved.journal().getInboxCount() == 0 || !saved.journal().getFault().isEmpty() && !admitted.response().getState().hasCanceled()
                || admitted.response().getState().getBlockersCount() != 0) {
            return () -> new Execution(saved.startedWith(), saved.runtime(), admitted.response());
        }
        var event = saved.journal().getInbox(0);
        if (!event.getCorrectable().isEmpty() || saved.journal().getStartPending()) {
            return () -> new Execution(saved.startedWith(), saved.runtime(), admitted.response());
        }
        var request = StepRequest.newBuilder().setNowMillis(event.getNowMillis());
        if (event.getNoEffect()) {
            request.setNoEffect(verdict(operation(admitted.response(), event.getCompletion().getOperationId()), event));
        } else if (event.hasCompletion()) request.setCompletion(event.getCompletion());
        else if (event.hasSignalMatched()) request.setSignalMatched(event.getSignalMatched());
        else if (event.hasTimerFired()) request.setTimerFired(event.getTimerFired());
        else if (event.hasTick()) request.setTick(event.getTick());
        else request.setResume(Continue.getDefaultInstance());
        return prepare(id, admitted, request, event.getLocal(), true);
    }

    boolean hasQueuedReply(String id) throws IOException {
        checkOpen();
        return store.read(id).journal().getInboxCount() != 0;
    }

    boolean locallyEligible(String id, String key, long nowMillis) throws Throwable {
        var admitted = admit(id);
        var candidate = delivery(admitted, operation(admitted.response(), key), nowMillis);
        // A replayable local handler commits its result in the guest transition itself.
        return admitted.response().getState().getBlockersCount() == 0
                && candidate.eligible() && candidate.publication() == Publication.UNSENT
                && admitted.saved().journal().getInboxCount() == 0;
    }

    public record Delivery(Dispatch command, Publication publication, boolean eligible, boolean resolved,
                           boolean cancellationRequested) {}

    /** Interrupted sends require a verified receipt or a fenced no-effect verdict. */
    public List<Delivery> deliveries(String id) throws Throwable {
        var admitted = admit(id);
        return admitted.response().getState().getOperationsList().stream()
                .map(op -> delivery(admitted, op)).toList();
    }

    private static Delivery delivery(Admission admitted, StepOperation op) {
        return delivery(admitted, op, System.currentTimeMillis());
    }

    private static Delivery delivery(Admission admitted, StepOperation op, long now) {
        var journal = admitted.saved().journal();
        var key = op.getCommand().getOperationId();
        var status = journal.getPublicationOrDefault(key, Publication.UNSENT);
        var resolved = !op.getReplyDigest().isEmpty();
        var eligible = !op.getQueued() && !admitted.response().getState().getReconciliationReady()
                && status == Publication.UNSENT && !resolved && retryReady(journal, op.getCommand(), now) && (!op.getCommand().hasDeadlineMillis()
                || op.getCommand().getDeadlineMillis() > now)
                && journal.getFault().isEmpty() && !admitted.response().getState().hasPanic()
                && !op.getCancellationRequested()
                && journal.getInboxList().stream().noneMatch(q -> q.getCompletion().getOperationId().equals(key)
                || q.hasTick() && op.getCommand().hasDeadlineMillis()
                && q.getTick().getFiredAt() >= op.getCommand().getDeadlineMillis());
        var command = resolved && status != Publication.ACKNOWLEDGED && status != Publication.LOCAL
                ? admitted.response().getCommandsList().stream()
                        .filter(c -> c.getOperationId().equals(key)).findFirst().orElseThrow()
                : op.getCommand();
        return new Delivery(command, status, eligible, resolved, op.getCancellationRequested());
    }

    private static boolean retryReady(Journal journal, Dispatch command, long now) {
        var attempts = attempts(journal, command.getOperationId());
        if (attempts.isEmpty()) return true;
        var last = attempts.getLast();
        long delay = command.getDelayMillis();
        return last.hasFencedAt() && attempts.size() < command.getMaxAttempts()
                && last.getFencedAt() <= Long.MAX_VALUE - delay && now >= last.getFencedAt() + delay;
    }

    static List<String> unresolved(StepState state, Journal journal) {
        var reserved = new java.util.HashSet<String>();
        for (var item : journal.getInboxList()) {
            if (!item.getAttemptId().isEmpty()) reserved.add(item.getCompletion().getOperationId());
        }
        return uncertain(state, journal).stream().filter(key -> !reserved.contains(key)).toList();
    }

    // Earlier events must still see the pending set before a later reservation is consumed.
    private static List<String> uncertain(StepState state, Journal journal) {
        return state.getOperationsList().stream().filter(op -> op.getReplyDigest().isEmpty())
                .map(op -> op.getCommand().getOperationId())
                .filter(key -> journal.getPublicationOrDefault(key, Publication.UNSENT) == Publication.SENDING)
                .sorted().toList();
    }

    /** An interrupted attempt requires reconciliation before any further action. */
    public boolean publish(String id, String key, Consumer<Dispatch> publish) throws Throwable {
        java.util.Objects.requireNonNull(publish, "Missing provider");
        return publishAttempt(id, key, (attempt, command) -> publish.accept(command));
    }

    public boolean publishAttempt(String id, String key,
                                  java.util.function.BiConsumer<String, Dispatch> publish) throws Throwable {
        java.util.Objects.requireNonNull(publish, "Missing provider");
        var admitted = admit(id);
        var startedAt = System.currentTimeMillis();
        var delivery = delivery(admitted, operation(admitted.response(), key), startedAt);
        if (!delivery.eligible()) {
            var command = delivery.command();
            if (command.hasDeadlineMillis() && startedAt >= command.getDeadlineMillis()
                    && delivery.publication() == Publication.UNSENT && !delivery.resolved()
                    && !operation(admitted.response(), key).getCancellationRequested()
                    && admitted.saved().journal().getInboxCount() == 0) {
                enqueueTick(id, startedAt, startedAt);
                processNext(id);
            }
            return false;
        }
        var saved = admitted.saved();
        var attemptId = UUID.randomUUID().toString();
        var journal = saved.journal().toBuilder().putPublication(key, Publication.SENDING)
                .addAttempts(DeliveryAttempt.newBuilder().setAttemptId(attemptId).setOperationId(key)
                        .setStartedAt(startedAt));
        save(id, saved.startedWith(), saved.runtime(), saved.moduleId(), admitted.response(), journal);
        var command = delivery.command();
        var now = System.currentTimeMillis();
        if (command.hasDeadlineMillis() && now >= command.getDeadlineMillis()) {
            // This writer has not called the provider. A crash before this write leaves a fenced attempt.
            invalidate(id, key, new Fence(attemptId, true, true, "Expired before provider call"), now, null);
            processNext(id);
            return false;
        }
        publishing = true;
        try {
            publish.accept(attemptId, command);
        } finally {
            publishing = false;
        }
        save(id, saved.startedWith(), saved.runtime(), saved.moduleId(), admitted.response(),
                journal.putPublication(key, Publication.SENT));
        return true;
    }

    /** Forget only matching commands after durable publication, even on redelivery. */
    public Execution acknowledge(String id, Collection<Dispatch> published) throws Throwable {
        checkOpen();
        var confirmed = java.util.Set.copyOf(published);
        var admitted = admit(id);
        var saved = admitted.saved();
        var previous = admitted.response();
        var journal = saved.journal().toBuilder();
        var remaining = previous.getCommandsList().stream().filter(c -> !confirmed.contains(c)).toList();
        if (remaining.size() == previous.getCommandsCount()) {
            return new Execution(saved.startedWith(), saved.runtime(), previous);
        }
        for (var command : previous.getCommandsList()) {
            if (!confirmed.contains(command)) continue;
            var key = command.getOperationId();
            if ((journal.getPublicationOrDefault(key, Publication.UNSENT) == Publication.SENDING
                    || journal.getPublicationOrDefault(key, Publication.UNSENT) == Publication.UNSENT
                    && !attempts(saved.journal(), key).isEmpty()) && operation(previous, key).getReplyDigest().isEmpty()) {
                throw new IllegalStateException("Cannot acknowledge an uncertain attempt");
            }
            journal.putPublication(key, Publication.ACKNOWLEDGED);
        }
        return save(id, saved.startedWith(), saved.runtime(), saved.moduleId(),
                previous.toBuilder().clearCommands().addAllCommands(remaining).build(), journal);
    }

    private static StepOperation operation(StepResponse response, String key) {
        return response.getState().getOperationsList().stream()
                .filter(op -> op.getCommand().getOperationId().equals(key)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Foreign operation ID"));
    }

    private static void checkAttempts(Journal journal, StepResponse response) throws IOException {
        var seen = new java.util.HashSet<String>();
        var latest = new HashMap<String, DeliveryAttempt>();
        var counts = new HashMap<String, Integer>();
        for (var attempt : journal.getAttemptsList()) {
            var key = attempt.getOperationId();
            var command = operation(response, key).getCommand();
            var prior = latest.put(key, attempt);
            if (!attempt.getUnknownFields().asMap().isEmpty() || attempt.getAttemptId().isBlank()
                    || command.hasDeadlineMillis() && attempt.getStartedAt() >= command.getDeadlineMillis()
                    || !seen.add(attempt.getAttemptId()) || attempt.hasFencedAt() != !attempt.getEvidence().isBlank()
                    || !attempt.hasFencedAt() && !attempt.getEvidence().isEmpty()
                    || counts.merge(key, 1, Integer::sum) > Math.max(1, command.getMaxAttempts())
                    || prior != null && (!prior.hasFencedAt() || prior.getFencedAt() > Long.MAX_VALUE - command.getDelayMillis()
                    || prior.getFencedAt() + command.getDelayMillis() > attempt.getStartedAt())) {
                throw new IOException("Invalid attempt history");
            }
        }
        var receipts = new java.util.HashSet<String>();
        for (var item : java.util.stream.Stream.concat(journal.getConsumedList().stream(),
                journal.getInboxList().stream()).toList()) {
            var key = item.getCompletion().getOperationId();
            var attempt = latest.get(key);
            if (item.getAttemptId().isEmpty()) {
                if (!item.getReceipt().isEmpty() || item.getNoEffect() || attempt != null && !item.getLocal()) {
                    throw new IOException("Missing attempt identity");
                }
                continue;
            }
            if (attempt == null || !attempt.getAttemptId().equals(item.getAttemptId()) || item.getReceipt().isBlank()
                    || item.getLocal() || !item.getRejection().isEmpty() || !receipts.add(key)
                    || item.getNoEffect() != attempt.hasFencedAt()) {
                throw new IOException("Invalid provider reservation");
            }
            if (item.getNoEffect()) {
                var op = operation(response, key);
                if (verdict(op, item).getReservedBeforeClosure()) {
                    op = op.toBuilder().clearCancellationReason().clearCancellationRequested().build();
                }
                var value = StateValueCodec.fromProto(item.getCompletion().getValue(), null);
                if (!item.getReceipt().equals(attempt.getEvidence()) || item.getNowMillis() != attempt.getFencedAt()
                        || !(value instanceof ReLangFailure failure)
                        || !StepProgram.noEffectFailure(response.getState().getExecutionId(), op,
                                item.getNowMillis(), failure).equals(failure)) {
                    throw new IOException("Invalid no-effect verdict");
                }
            }
        }
        for (var op : response.getState().getOperationsList()) {
            var key = op.getCommand().getOperationId();
            var attempt = latest.get(key);
            var publication = journal.getPublicationOrDefault(key, Publication.UNSENT);
            if (op.getQueued() && (attempt != null || publication != Publication.UNSENT)) {
                throw new IOException("Queued action has publication evidence");
            }
            if ((publication == Publication.SENDING || publication == Publication.SENT) && attempt == null
                    || attempt != null && !attempt.hasFencedAt() && (publication == Publication.UNSENT || publication == Publication.LOCAL)
                    || attempt != null && attempt.hasFencedAt() && !receipts.contains(key)
                    && (publication == Publication.SENDING || publication == Publication.SENT
                    || op.getReplyDigest().isEmpty() && counts.get(key) >= op.getCommand().getMaxAttempts())) {
                throw new IOException("Inconsistent publication evidence");
            }
        }
    }

    private void checkJournal(Journal journal, StepResponse response) throws IOException {
        // This provider outbox has no child store or creation fence. Never publish a spawn as an action.
        if (response.getState().getOperationsList().stream().anyMatch(op -> op.getCommand().getIsSpawn())) {
            throw new IOException("Child creation requires a spawn-capable host");
        }
        checkAttempts(journal, response);
        var keys = new java.util.HashSet<String>();
        int outstanding = 0;
        for (var op : response.getState().getOperationsList()) {
            var key = op.getCommand().getOperationId();
            keys.add(key);
            var publication = journal.getPublicationOrDefault(key, Publication.UNSENT);
            if (publication == Publication.UNRECOGNIZED ||
                    publication == Publication.LOCAL && op.getReplyDigest().isEmpty()) {
                throw new IOException("Invalid publication status");
            }
            if (!op.getQueued() && publication != Publication.ACKNOWLEDGED && publication != Publication.LOCAL
                    && !(response.getState().hasPanic() && publication == Publication.UNSENT
                    && op.getCancellationRequested())) {
                if (outstanding >= response.getCommandsCount()
                        || !StepProgram.matchesCommand(op, response.getCommands(outstanding++))) {
                    throw new IOException("Invalid committed command");
                }
            }
        }
        if (journal.getRevision() <= 0 || journal.getWriter().isBlank()
                || !journal.getUnknownFields().asMap().isEmpty()
                || !keys.containsAll(journal.getPublicationMap().keySet())
                || outstanding != response.getCommandsCount()) {
            throw new IOException("Invalid committed command batch");
        }
        for (var queued : journal.getInboxList()) {
            if (!queued.getUnknownFields().asMap().isEmpty() || !queued.getRejection().isEmpty()
                    || queued.getSettlementsCount() != 0 || queued.hasCompletion() && queued.hasTick()) {
                throw new IOException("Malformed pending event");
            }
            if (!queued.hasCompletion()) {
                if (queued.getLocal() || !queued.getCorrectable().isEmpty()
                        || queued.hasTick() && queued.getTick().getFiredAt() != queued.getAcceptedAt()) {
                    throw new IOException("Invalid pending clock or resume");
                }
                continue;
            }
            var reply = queued.getCompletion();
            if (operation(response, reply.getOperationId()).getQueued()) throw new IOException("Reply for queued action");
            if (!queued.getCorrectable().isEmpty()) {
                var op = operation(response, reply.getOperationId());
                if (queued != journal.getInbox(0) || !queued.getLocal() || !queued.getCorrectable().equals("INVALID_VALUE")
                        || !DEFAULT_BINDINGS.equals(bindings) || !op.getCommand().getAction().equals("echo")
                        || !op.getReplyDigest().isEmpty() || !keys.remove(reply.getOperationId())
                        || journal.getPublicationOrDefault(reply.getOperationId(), Publication.UNSENT) != Publication.UNSENT) {
                    throw new IOException("Invalid correction request");
                }
                continue;
            }
            try {
                var request = operation(response, reply.getOperationId());
                if (!queued.getNoEffect()) moduleValidator(response.getState().getModuleId()).validateQueuedReply(
                        reply, response.getState(), request.getCommand());
                checkBinding(request, reply);
            } catch (StepException invalid) {
                throw new IOException("Invalid inbox value", invalid);
            }
            if (!keys.remove(reply.getOperationId())) {
                throw new IOException("Invalid inbox");
            }
        }
    }

    public record CapturedPolicy(String family, String action, String binding, int maxAttempts, long delayMillis,
                                 long deadline, String repeat) {
        static CapturedPolicy from(Dispatch command) {
            if (!ActionBinding.supports(command.getAction())) return null;
            return new CapturedPolicy(ActionBinding.family(command.getAction(), "dispatch"), command.getAction(),
                    command.getBindingVersion(), command.getMaxAttempts(), command.getDelayMillis(),
                    command.getDeadlineMillis(), "proof");
        }
    }

    public record Attempt(String id, long startedAt, Long fencedAt) {}

    public record Operation(String id, long ordinal, Publication publication, boolean eligible,
                            boolean cancellationRequested, String cancellationReason, long resolutionOrder, String outcome,
                            CapturedPolicy policy, List<Attempt> attempts) {}

    public record Limit(String kind, long bound, String disposition, String location) {
        static Limit from(ResourceDiagnostic value) {
            return new Limit(value.getKind(), value.getBound(), value.getDisposition(),
                    value.hasLocation() ? value.getLocation() : null);
        }
    }

    public record Policy(String family, String operation, String setting, String location) {
        static Policy from(PolicyError value) {
            return new Policy(value.getFamily(), value.getOperation(), value.getSetting(),
                    value.hasLocation() ? value.getLocation() : null);
        }
    }

    public record Signal(String signalId, String type, String consumedBy) {}

    public record Receive(String operationId, String type, long resolutionOrder, boolean withdrawn) {}

    public record Timer(String operationId, long deadlineMillis, boolean queued) {}

    public record TimerDecision(String operationId, long deadlineMillis, long firedAt, long resolutionOrder) {}

    public record Description(String executionId, String codeVersion, long createdAt, String state,
                              List<String> reasons, List<String> diagnostics, List<String> waitIds, List<Timer> timers,
                              List<TimerDecision> firedTimers, List<Signal> signals, List<Receive> receives,
                              List<Operation> decisions, List<Operation> outstanding, List<String> causeIds,
                              List<Limit> limits, List<Limit> archived, Policy policy,
                              List<Policy> archivedPolicies, String correction, String panicId) {}

    /** Validated diagnostics. No arguments, handler payloads, result values or failure messages. */
    public Description describe(String id) throws Throwable {
        var admitted = admit(id);
        var state = admitted.response().getState();
        var reasons = new java.util.ArrayList<>(state.getBlockersList());
        var checkpoint = state.getCheckpoint();
        var waits = checkpoint.hasAwaitedHandleId() ? List.of(checkpoint.getAwaitedHandleId()) : List.<String>of();
        var unresolved = unresolved(state, admitted.saved().journal());
        if (state.hasCheckpoint()) {
            if (!unresolved.isEmpty()) reasons.addFirst("OutcomeUnknown");
            else if (!state.getReconciliationReady()) reasons.add("Wait");
        }
        if (!admitted.saved().journal().getFault().isEmpty()) reasons.add(admitted.saved().journal().getFault());
        var status = switch (state.getPositionCase()) {
            case CANCELED -> "Canceled";
            case PANIC -> "Panicked";
            case RESULT -> state.getResult().hasFailure() ? "Failed" : "Completed";
            case START, CHECKPOINT -> reasons.isEmpty() ? "Running" : "Suspended";
            default -> throw new IOException("Unknown execution position");
        };
        var operations = state.getOperationsList().stream().map(op -> {
            var delivery = delivery(admitted, op);
            return new Operation(op.getCommand().getOperationId(), op.getOrdinal(), delivery.publication(),
                    delivery.eligible(), op.getCancellationRequested(), op.getCancellationReason(), op.getResolutionOrder(),
                    !delivery.resolved() ? (unresolved.contains(op.getCommand().getOperationId()) ? "OutcomeUnknown" : "Pending") : op.getFailed() ? "Failed" : "Succeeded",
                    CapturedPolicy.from(op.getCommand()), attempts(admitted.saved().journal(),
                            op.getCommand().getOperationId()).stream().map(a -> new Attempt(a.getAttemptId(),
                                    a.getStartedAt(), a.hasFencedAt() ? a.getFencedAt() : null)).toList());
        }).toList();
        var journal = admitted.saved().journal();
        var queuedTimers = new java.util.HashSet<String>();
        for (var item : journal.getInboxList()) {
            if (item.hasTimerFired()) queuedTimers.add(item.getTimerFired().getOperationId());
        }
        var timers = admitted.response().getTimersList().stream()
                .map(t -> new Timer(t.getOperationId(), t.getDeadlineMillis(), queuedTimers.contains(t.getOperationId())))
                .toList();
        var firedTimers = state.getTimersList().stream().filter(t -> t.hasFiredAt())
                .map(t -> new TimerDecision(t.getCommand().getOperationId(), t.getCommand().getDeadlineMillis(),
                        t.getFiredAt(), t.getResolutionOrder()))
                .sorted(java.util.Comparator.comparingLong(TimerDecision::resolutionOrder)).toList();
        return new Description(id, admitted.saved().identity().codeVersion(), state.getCreatedAt(), status,
                List.copyOf(reasons), ExecutionDescription.diagnostics(reasons), waits, timers, firedTimers,
                state.getSignalsList().stream().map(s -> new Signal(s.getId(), s.getType(), s.getConsumedBy())).toList(),
                state.getReceivesList().stream().map(r -> new Receive(r.getOperationId(), r.getType(),
                        r.getResolutionOrder(), r.getWithdrawn())).toList(),
                operations.stream().filter(op -> op.resolutionOrder() > 0)
                        .sorted(java.util.Comparator.comparingLong(Operation::resolutionOrder)).toList(),
                operations.stream().filter(op -> op.resolutionOrder() == 0).toList(),
                state.getResult().hasFailure()
                        ? ExecutionDescription.causes(StateValueCodec.fromProto(state.getResult(), null)) : List.of(),
                java.util.stream.Stream.concat(journal.getDiagnosticsList().stream(),
                        journal.getInboxList().stream().filter(QueuedReply::hasRetained).map(QueuedReply::getRetained))
                        .map(Limit::from).toList(),
                journal.getArchivedList().stream().map(Limit::from).toList(),
                journal.hasPolicy() ? Policy.from(journal.getPolicy()) : null,
                journal.getArchivedPoliciesList().stream().map(Policy::from).toList(),
                journal.getInboxCount() == 0 ? "" : journal.getInbox(0).getCorrectable(),
                state.hasPanic() ? state.getPanic().getPanicId() : null);
    }

    /** Inspect stored status only. Use ready() before publishing commands. */
    public Execution read(String id) throws IOException {
        checkOpen();
        var saved = store.read(id);
        return new Execution(saved.startedWith(), saved.runtime(), response(id, saved.moduleId(), saved.response()));
    }

    private record Program(Runner runner, long handle) {}
    private record Admission(WorkflowStore.Saved saved, StepResponse response, RuntimeId pin, Program program) {}

    /** Validate the committed outbox before handing even a single command to a handler. */
    public Execution ready(String id) throws Throwable {
        var admitted = admit(id);
        return new Execution(admitted.saved().startedWith(), admitted.saved().runtime(), admitted.response());
    }

    private Admission admit(String id) throws Throwable {
        checkOpen();
        try {
            var saved = store.read(id);
            if (saved.identity().snapshotFormat() != SNAPSHOT_FORMAT) {
                throw new WorkflowStore.UnsupportedSnapshotFormat(Integer.toString(saved.identity().snapshotFormat()));
            }
            if (!Identity.of(saved.moduleId(), bindings).equals(saved.identity())) {
                throw new IOException("Module, language semantics or binding manifest mismatch");
            }
            var origin = saved.startedWith();
            var last = saved.runtime();
            if (origin.abi() != Runner.ABI || last.abi() != Runner.ABI
                    || !(origin.equals(last) || last.version().newerPatchThan(origin.version()))) {
                throw new IOException("Incompatible runtime history");
            }
            var previous = response(id, saved.moduleId(), saved.response());
            var pin = store.select(last);
            if (!origin.equals(last)) verifiedRuntime(origin);
            if (!last.equals(pin)) verifiedRuntime(last);
            var program = program(pin, saved.moduleId());
            program.runner().validate(program.handle(), previous.getState().toByteArray());
            checkJournal(saved.journal(), previous);
            return new Admission(saved, previous, pin, program);
        } catch (WorkflowStore.UnsupportedSnapshotFormat | WorkflowStore.UnknownExecution diagnostic) {
            throw diagnostic;
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            throw admissionFailure(failure);
        }
    }

    static IOException admissionFailure(Exception failure) {
        if (failure instanceof Runner.Rejection rejection && rejection.code == -7) throw rejection;
        return new IOException("IncompatibleCode: " + failure.getMessage(), failure);
    }

    private Execution advance(String id, StepRequest.Builder event, boolean local) throws Throwable {
        var admitted = admit(id);
        var state = admitted.response().getState();
        var resumesCode = event.hasResume() && state.hasCheckpoint() && state.getBlockersCount() == 0
                && (!state.getCheckpoint().hasAwaitedHandleId() || state.getReconciliationReady());
        if (admitted.saved().journal().getInboxCount() != 0 && (event.hasCompletion() || resumesCode)) {
            throw new IllegalStateException("Process the oldest queued reply first");
        }
        if (event.hasCompletion()) {
            var completion = event.getCompletion();
            enqueue(id, completion, event.getNowMillis(), local);
            var staged = admit(id);
            if (staged.saved().journal().getInboxCount() == 0) {
                return new Execution(staged.saved().startedWith(), staged.saved().runtime(), staged.response());
            }
            if (!staged.saved().journal().getInbox(0).getCorrectable().isEmpty()) {
                throw new IllegalArgumentException("Invalid local reply awaiting correction");
            }
            return prepare(id, staged, event, local, true).commit();
        }
        if (resumesCode && admitted.saved().journal().getFault().isEmpty()) {
            var saved = admitted.saved();
            var journal = saved.journal().toBuilder();
            int ordinal = journal.getConsumedCount();
            journal.addInbox(QueuedReply.newBuilder().setOrdinal(ordinal).setEventId("resume/" + ordinal)
                    .setAcceptedAt(event.getNowMillis()).setNowMillis(event.getNowMillis()));
            save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), admitted.response(), journal);
            return processNext(id);
        }
        return prepare(id, admitted, event, local, false).commit();
    }

    private PendingCommit prepare(String id, Admission admitted, StepRequest.Builder event,
                              boolean local, boolean queued) throws Throwable {
        var saved = admitted.saved();
        var previous = admitted.response();
        if (event.hasCompletion()) {
            var reply = event.getCompletion();
            checkBinding(operation(previous, reply.getOperationId()), reply);
        }
        var state = previous.getState();
        var journal = saved.journal().toBuilder();
        var closed = state.hasCanceled() || state.hasResult() || state.hasPanic();
        StepResponse next;
        if (event.hasCancel() || event.hasSetBlockers()) {
            if (closed) return () -> new Execution(saved.startedWith(), saved.runtime(), previous);
            var control = state.toBuilder().clearBlockers();
            if (event.hasCancel()) {
                control.clearReconciliationReady().setCanceled(Continue.getDefaultInstance());
                for (var timer : control.getTimersBuilderList()) {
                    if (live(timer)) timer.setWithdrawn(true);
                }
                for (var receive : control.getReceivesBuilderList()) {
                    if (receive.getResolutionOrder() == 0) receive.setWithdrawn(true);
                }
                for (var diagnostic : journal.getDiagnosticsList()) archive(journal, diagnostic);
                for (int i = 0; i < journal.getInboxCount(); i++) {
                    var item = journal.getInbox(i);
                    if (item.hasRetained()) {
                        archive(journal, item.getRetained(), item);
                        journal.getInboxBuilder(i).clearRetained();
                    }
                }
                if (journal.hasPolicy()) journal.addArchivedPolicies(journal.getPolicy()).clearPolicy();
                journal.clearBlockers().setStartPending(false).clearDiagnostics();
                // A canceled owner cannot resume or correct local work. Keep the original input for audit.
                if (journal.getInboxCount() > 0) {
                    var head = journal.getInbox(0);
                    if (!head.hasCompletion() && !head.hasTick() && !head.hasTimerFired() || !head.getCorrectable().isEmpty()) {
                        journal.addConsumed(head.toBuilder().clearCorrectable().setRejection("CANCELED")).removeInbox(0);
                    }
                }
                for (var operation : control.getOperationsBuilderList()) {
                    if (operation.getReplyDigest().isEmpty() && !operation.getCancellationRequested()) {
                        operation.setCancellationRequested(true).setCancellationReason("owner");
                    }
                }
            } else {
                var reasons = event.getSetBlockers().getBlockersList();
                if (state.getBlockersList().contains("ResourceLimit") && !reasons.contains("ResourceLimit")) {
                    throw new IllegalArgumentException("Profile migration required");
                }
                if (journal.hasPolicy() && !reasons.contains("InvalidPolicy")) {
                    throw new IllegalStateException("Revalidate the deployment policy first");
                }
                if (reasons.contains("ResourceLimit") && !state.getBlockersList().contains("ResourceLimit")) {
                    recordHostLimit(journal, state.getIntegerProfile());
                }
                control.addAllBlockers(reasons);
                journal.clearBlockers().addAllBlockers(reasons);
            }
            admitted.program().runner().validate(admitted.program().handle(), control.build().toByteArray());
            next = StepResponse.newBuilder().setState(control).build();
        } else {
            if (state.getBlockersCount() > 0 || !state.hasCanceled() && !journal.getFault().isEmpty()
                    || closed && !event.hasCompletion() && !event.hasNoEffect() && !event.hasTick() && !event.hasTimerFired()) {
                return () -> new Execution(saved.startedWith(), saved.runtime(), previous);
            }
            var control = stepControl(state, saved.journal(), journal.getRevision(),
                    event.hasTick() ? event.getTick() : null);
            // Replaying the original start would discard signals accepted before the first instruction.
            var request = event.setState(state);
            if (journal.getStartPending()) request.setNowMillis(state.getCreatedAt());
            request.setControl(control).setIntegerProfile(state.getIntegerProfile());
            if (!closed) request.addAllActionTimeouts(deadlines);
            var program = admitted.program();
            try {
                next = StepWire.response(program.runner().step(program.handle(), StepWire.frame(request.build())));
            } catch (Runner.Rejection failure) {
                if (failure.code != -4 && failure.code != -8) throw failure;
                journal.setFault(failure.code == -4 ? "PROGRAM_FAILED" : "TRANSPORT_LIMIT");
                if (queued) journal.setFaultOrdinal(journal.getInbox(0).getOrdinal());
                return () -> {
                    save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), previous, journal);
                    throw failure;
                };
            }
            if (next.hasInvalidPolicy()) {
                journal.setPolicy(next.getInvalidPolicy()).addBlockers("InvalidPolicy");
                var blocked = previous.toBuilder().setState(state.toBuilder().addBlockers("InvalidPolicy")).build();
                return () -> save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), blocked, journal);
            }
            if (next.hasResourceLimit()) {
                if (closed && queued && (event.hasCompletion() || event.hasNoEffect())) {
                    var reply = journal.getInbox(0).getCompletion();
                    var item = journal.getInbox(0);
                    if (journal.getArchivedDeliveryIdsList().stream().noneMatch(item.getEventId()::equals)) {
                        archive(journal, next.getResourceLimit());
                    }
                    journal.addConsumed(item).removeInbox(0);
                    var evidence = StepResponse.newBuilder().setState(state).addSettledActions(reply).build();
                    var result = settleArchived(saved.moduleId(), previous, evidence);
                    return () -> save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), result, journal);
                }
                journal.addDiagnostics(next.getResourceLimit()).addBlockers("ResourceLimit");
                var blocked = previous.toBuilder().setState(state.toBuilder().addBlockers("ResourceLimit")).build();
                return () -> save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), blocked, journal);
            }
            if (!next.getEventRefused().isEmpty()) {
                if (!queued) throw new Runner.Rejection(-5, next.getEventRefused());
                if (!journal.getInbox(0).getAttemptId().isEmpty()) throw new IOException("Reserved verdict refused");
                journal.addConsumed(journal.getInbox(0).toBuilder().setRejection(next.getEventRefused())
                        .clearCorrectable()).removeInbox(0);
                return () -> save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), previous, journal);
            }
            if (!next.getInvalidReply().isEmpty()) throw new IllegalArgumentException(next.getInvalidReply());
            var settlements = next.getSettledActionsList();
            if (next.hasTerminalPanic()) {
                var terminal = moduleValidator(saved.moduleId()).closePanic(state, next);
                next = StepResponse.newBuilder().setState(terminal).build();
            } else {
                if (!next.hasState()) throw new IOException("Unexpected step response");
                if (closed) {
                    next = next.toBuilder().setState(moduleValidator(saved.moduleId()).settleClosed(state, next)).build();
                } else {
                    var checkpoint = next.toBuilder().clearSettledActions().build();
                    journal.setCheckpointFrame(ByteString.copyFrom(StepWire.frame(checkpoint)));
                }
            }
            if (!next.getState().getExecutionId().equals(id) || !next.getState().getModuleId().equals(saved.moduleId())) {
                throw new IOException("Foreign step result");
            }
            journal.setStartPending(false);
            if (queued) {
                var consumed = journal.getInbox(0).toBuilder().clearCorrectable();
                if (event.hasCompletion()) consumed.setCompletion(event.getCompletion());
                if (event.hasTick()) consumed.addAllSettlements(settlements);
                journal.addConsumed(consumed).removeInbox(0);
            } else if (event.hasCompletion()) {
                int ordinal = journal.getConsumedCount();
                journal.addConsumed(QueuedReply.newBuilder().setOrdinal(ordinal).setEventId("reply/" + ordinal)
                        .setAcceptedAt(event.getNowMillis()).setNowMillis(event.getNowMillis()).setCompletion(event.getCompletion()));
            }
        }
        if (!queued && next.getState().equals(state)) return () -> new Execution(saved.startedWith(), saved.runtime(), previous);
        if (local) journal.putPublication(event.getCompletion().getOperationId(), Publication.LOCAL);
        // A same-step withdrawal or a local request error never reached the provider.
        // Late receipts for previously requested work must retain their publication evidence.
        for (int i = 0; i < next.getState().getOperationsCount(); i++) {
            var op = next.getState().getOperations(i);
            boolean localError = i >= state.getOperationsCount() && op.getFailed()
                    && ActionBinding.supports(op.getCommand().getAction());
            boolean withdrawn = op.getCancellationReason().equals("requested")
                    && (i >= state.getOperationsCount() || !state.getOperations(i).getCancellationRequested());
            boolean expiredInQueue = i < state.getOperationsCount() && state.getOperations(i).getQueued();
            if ((localError || withdrawn || expiredInQueue) && !op.getReplyDigest().isEmpty()) {
                var key = op.getCommand().getOperationId();
                if (journal.getPublicationOrDefault(key, Publication.UNSENT) != Publication.UNSENT || !op.getFailed()) {
                    throw new IOException("Invalid withdrawal");
                }
                journal.putPublication(key, Publication.LOCAL);
            }
        }
        // A fenced retry is known unsent. Commit its cancellation with any unsuccessful
        // closure, leaving surviving commands on successful owners eligible for dispatch.
        var outcome = next.getState();
        if (outcome.hasCanceled() || outcome.hasPanic() || outcome.getResult().hasFailure()) {
            for (var operation : outcome.getOperationsList()) {
                var key = operation.getCommand().getOperationId();
                if (!operation.getReplyDigest().isEmpty() || !operation.getCancellationRequested()
                        || journal.getPublicationOrDefault(key, Publication.UNSENT) != Publication.UNSENT
                        || attempts(saved.journal(), key).isEmpty()) continue;
                var verdict = StepProgram.noEffectFailure(id, operation, event.getNowMillis(), null);
                journal.putPublication(key, Publication.LOCAL);
                var ordinal = journal.getConsumedCount() + journal.getInboxCount();
                journal.addInbox(QueuedReply.newBuilder().setEventId("cancel/" + ordinal).setOrdinal(ordinal)
                        .setAcceptedAt(event.getNowMillis()).setNowMillis(event.getNowMillis()).setLocal(true)
                        .setCompletion(Completion.newBuilder().setOperationId(key)
                                .setValue(StateValueCodec.toProto(verdict))));
            }
        }
        var outstanding = previous.getCommandsList().stream()
                .filter(c -> journal.getPublicationOrDefault(c.getOperationId(), Publication.UNSENT) != Publication.LOCAL)
                .toList();
        if (next.getState().hasPanic()) {
            var terminal = next;
            outstanding = outstanding.stream().filter(command ->
                    journal.getPublicationOrDefault(command.getOperationId(), Publication.UNSENT) != Publication.UNSENT
                            || !operation(terminal, command.getOperationId()).getCancellationRequested()).toList();
        }
        // The core emits deltas. Reconstruct the scheduler's complete set after every commit.
        var timers = next.getState().getTimersList().stream().filter(WorkflowRunner::live)
                .map(StepTimer::getCommand).toList();
        var withdrawn = new java.util.ArrayList<String>();
        for (int i = 0; i < state.getTimersCount(); i++) {
            if (live(state.getTimers(i)) && next.getState().getTimers(i).getWithdrawn()) {
                withdrawn.add(state.getTimers(i).getCommand().getOperationId());
            }
        }
        var batch = mergeCommands(next.toBuilder().clearSettledActions().clearSettledTimer().clearSettledSignal()
                .clearWithdrawnTimerIds().addAllWithdrawnTimerIds(withdrawn)
                .clearTimers().addAllTimers(timers).clearCommands().addAllCommands(outstanding),
                next.getCommandsList());
        return () -> {
            checkOpen();
            var current = store.read(id).journal();
            if (current.getRevision() != saved.journal().getRevision() ||
                    !current.getWriter().equals(saved.journal().getWriter())) {
                throw new IllegalStateException("Stale workflow revision");
            }
            return save(id, saved.startedWith(), admitted.pin(), saved.moduleId(), batch, journal);
        };
    }

    // A refill can admit an older action than one still in the outbox. Keep
    // original command arguments for settled actions until their acknowledgement.
    private static StepResponse mergeCommands(StepResponse.Builder batch, List<Dispatch> delta) {
        if (batch.getCommandsCount() == 0 || delta.isEmpty()) return batch.addAllCommands(delta).build();
        var order = new HashMap<String, Long>();
        for (var op : batch.getState().getOperationsList()) order.put(op.getCommand().getOperationId(), op.getOrdinal());
        var commands = batch.addAllCommands(delta).getCommandsList().stream()
                .sorted(java.util.Comparator.comparingLong(c -> order.get(c.getOperationId()))).toList();
        return batch.clearCommands().addAllCommands(commands).build();
    }

    private StepResponse settleArchived(String moduleId, StepResponse previous, StepResponse evidence) throws IOException {
        var state = moduleValidator(moduleId).settleClosed(previous.getState(), evidence);
        return mergeCommands(previous.toBuilder().setState(state), StepProgram.newCommands(previous.getState(), state));
    }

    private Execution save(String id, RuntimeId origin, RuntimeId pin, String moduleId, StepResponse response,
                           Journal.Builder journal) throws IOException {
        checkOpen();
        // Commit already verified provider receipts atomically with closure. Never enter guest code.
        var state = response.getState();
        if (state.hasCanceled() || state.hasPanic() || state.hasResult()) {
            var pending = List.copyOf(journal.getInboxList());
            journal.clearInbox();
            for (var item : pending) {
                if (item.getAttemptId().isEmpty() && !(item.getLocal() && item.getEventId().startsWith("cancel/"))) {
                    journal.addInbox(item);
                    continue;
                }
                try {
                    IntegerLimits.checkValue(item.getCompletion().getValue(), state.getIntegerProfile(),
                            item.getNoEffect() ? "no_effect.failure" : "completion.value", "retain");
                } catch (IntegerLimits.Breach breach) {
                    if (!journal.getArchivedDeliveryIdsList().contains(item.getEventId())) {
                        archive(journal, breach.diagnostic(), item);
                    }
                }
                var ledger = StepResponse.newBuilder().setState(state).addSettledActions(item.getCompletion()).build();
                response = settleArchived(moduleId, response, ledger);
                state = response.getState();
                journal.addConsumed(item.toBuilder().clearRetained());
            }
        }
        journal.setResponse(response.toByteString()).setWriter(writer)
                .setRevision(Math.incrementExact(journal.getRevision()));
        var committed = journal.build();
        checkJournal(committed, response);
        store.save(id, new WorkflowStore.Saved(origin, pin, moduleId, Identity.of(moduleId, bindings), committed));
        return new Execution(origin, pin, response);
    }

    private Loaded runtime(String digest) throws Throwable {
        var library = store.verifiedLibrary(digest);
        var loaded = runtimes.get(digest);
        if (loaded == null) {
            loaded = new Loaded(new Runner(library), new HashMap<>());
            runtimes.put(digest, loaded);
        }
        return loaded;
    }

    private static void requireSemantics(Runner runner) throws IOException {
        if (!RuntimeIdentity.VERSION.equals(runner.semantics())) {
            throw new IOException("IncompatibleCode: language semantics mismatch");
        }
    }

    private Loaded verifiedRuntime(RuntimeId pin) throws Throwable {
        var loaded = runtime(pin.sha256());
        requireSemantics(loaded.runner());
        if (!loaded.runner().version().equals(pin.version().toString())) throw new IOException("Runtime version mismatch");
        return loaded;
    }

    private Program program(RuntimeId pin, String moduleId) throws Throwable {
        var bytes = store.verifiedModule(moduleId);
        var loaded = verifiedRuntime(pin);
        var handle = loaded.modules().get(moduleId);
        if (handle == null) {
            handle = loaded.runner().load(bytes);
            loaded.modules().put(moduleId, handle);
        }
        return new Program(loaded.runner(), handle);
    }

    private static StepResponse response(String id, String moduleId, byte[] bytes) throws IOException {
        var response = StepResponse.parseFrom(bytes);
        var state = response.getState();
        if (!id.equals(state.getExecutionId()) || !moduleId.equals(state.getModuleId())
                || !(state.hasCheckpoint() || state.hasResult() || state.hasStart() || state.hasCanceled() || state.hasPanic())) {
            throw new IOException("Step response does not match the execution");
        }
        return response;
    }

    private void checkOpen() {
        if (owner != Thread.currentThread()) throw new IllegalStateException("Wrong runner thread");
        if (closed || !lease.isOpen()) throw new IllegalStateException("Runner closed");
        if (publishing) throw new IllegalStateException("Cannot reenter a publishing runner");
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        checkOpen();
        closed = true;
        try (lease) {
            RuntimeException failure = null;
            for (var loaded : runtimes.values()) {
                try {
                    loaded.runner().close();
                } catch (RuntimeException e) {
                    if (failure == null) failure = e;
                    else failure.addSuppressed(e);
                }
            }
            runtimes.clear();
            if (failure != null) throw failure;
        }
    }
}
