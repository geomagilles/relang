import com.relang.RuntimeIdentity;
import com.relang.nodes.ExecutionDescription;
import com.relang.nodes.StateValueCodec;
import com.relang.bytecode.StepException;
import com.relang.bytecode.StepProgram;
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
    private static final int SNAPSHOT_FORMAT = 3;
    private static final String DEFAULT_BINDINGS = "echo(T):T@1;fail(String):Failure@1;external(String,T):T@1";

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
    /** The response lists every command that the host has not acknowledged, including those of earlier steps. */
    public record Execution(RuntimeId startedWith, RuntimeId runtime, StepResponse response) {}

    // Native module handles are scoped to a single isolate, even for identical bytecode.
    private record Loaded(Runner runner, Map<String, Long> modules) {}

    private final Thread owner = Thread.currentThread();
    private final WorkflowStore store;
    private final String bindings;
    private final WorkflowStore.Lease lease;
    private final Map<String, Loaded> runtimes = new HashMap<>();
    private RuntimeId defaultRuntime;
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
        var response = step(program, moduleId, id, StepRequest.newBuilder().setStart(id)
                .addAllBlockers(reasons).setDeferStart(defer).addAllArguments(inputs).setNowMillis(nowMillis).build());
        return save(id, pin, pin, moduleId, response, Journal.newBuilder());
    }

    public Execution complete(String id, Completion completion, long nowMillis) throws Throwable {
        return advance(id, StepRequest.newBuilder().setCompletion(completion).setNowMillis(nowMillis), false);
    }

    /** Commit a pure local effect's reply and remove its command in the same store write. */
    Execution completeLocal(String id, Completion completion, long nowMillis) throws Throwable {
        return advance(id, StepRequest.newBuilder().setCompletion(completion).setNowMillis(nowMillis), true);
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

    /** Accept without evaluating. A replacement writer always sees the oldest reply first. */
    public void enqueue(String id, Completion completion, long nowMillis) throws Throwable {
        var admitted = admit(id);
        var saved = admitted.saved();
        var previous = admitted.response();
        var operation = operation(previous, completion.getOperationId());
        validateInput(previous, completion, nowMillis);
        checkBinding(operation, completion);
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
        var journal = saved.journal().toBuilder().addInbox(QueuedReply.newBuilder()
                .setCompletion(completion).setNowMillis(nowMillis));
        save(id, saved.startedWith(), saved.runtime(), saved.moduleId(), previous, journal);
    }

    // A reply to a later wait may be stored before its destination type is evaluated.
    private void checkBinding(StepOperation operation, Completion completion) {
        var command = operation.getCommand();
        var value = completion.getValue();
        if (operation.getReplyDigest().isEmpty() && DEFAULT_BINDINGS.equals(bindings) && command.getAction().equals("echo")
                && !value.hasFailure() && !value.hasFailureMessage()
                && !value.equals(command.getArgument())) {
            throw new IllegalArgumentException("Invalid echo reply for " + command.getOperationId());
        }
    }

    private static void validateInput(StepResponse previous, Completion completion, long nowMillis) {
        var request = StepRequest.newBuilder().setState(previous.getState()).setCompletion(completion)
                .setNowMillis(nowMillis).build();
        if (request.getSerializedSize() > StepProgram.MAX_REQUEST_BYTES) {
            throw new IllegalArgumentException("Oversized queued completion");
        }
        StepProgram.validateCompletion(completion);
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
        validateInput(admitted.response(), replacement, now);
        var event = StepRequest.newBuilder().setNowMillis(now).setCompletion(rejected);
        try {
            prepare(id, admitted, event, false, true);
            throw new IllegalStateException("A valid reply cannot be replaced");
        } catch (Runner.Rejection error) {
            if (error.code != -2 && error.code != -4 && error.code != -6) throw error;
        }
        return prepare(id, admitted, event.setCompletion(replacement), false, true).commit();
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
        if (saved.journal().getInboxCount() == 0) {
            return () -> new Execution(saved.startedWith(), saved.runtime(), admitted.response());
        }
        var event = saved.journal().getInbox(0);
        return prepare(id, admitted, StepRequest.newBuilder().setCompletion(event.getCompletion())
                .setNowMillis(event.getNowMillis()), false, true);
    }

    boolean hasQueuedReply(String id) throws IOException {
        checkOpen();
        return store.read(id).journal().getInboxCount() != 0;
    }

    boolean locallyEligible(String id, String key) throws Throwable {
        var admitted = admit(id);
        var candidate = delivery(admitted, operation(admitted.response(), key));
        // A replayable local handler commits its result in the guest transition itself.
        return admitted.response().getState().getBlockersCount() == 0
                && candidate.eligible() && candidate.publication() == Publication.UNSENT
                && admitted.saved().journal().getInboxCount() == 0;
    }

    public record Delivery(Dispatch command, Publication publication, boolean eligible, boolean resolved) {}

    /** A recorded send stays pending until acknowledged. A crash during send requires idempotent retry. */
    public List<Delivery> deliveries(String id) throws Throwable {
        var admitted = admit(id);
        return admitted.response().getState().getOperationsList().stream()
                .map(op -> delivery(admitted, op)).toList();
    }

    private static Delivery delivery(Admission admitted, StepOperation op) {
        var journal = admitted.saved().journal();
        var key = op.getCommand().getOperationId();
        var status = journal.getPublicationOrDefault(key, Publication.UNSENT);
        var resolved = !op.getReplyDigest().isEmpty();
        var eligible = !op.getCancellationRequested()
                && !resolved && (status == Publication.UNSENT || status == Publication.SENDING)
                && journal.getInboxList().stream().noneMatch(q -> q.getCompletion().getOperationId().equals(key));
        var command = resolved && status != Publication.ACKNOWLEDGED && status != Publication.LOCAL
                ? admitted.response().getCommandsList().stream()
                        .filter(c -> c.getOperationId().equals(key)).findFirst().orElseThrow()
                : op.getCommand();
        return new Delivery(command, status, eligible, resolved);
    }

    /** The receiver must deduplicate by operation ID if the process dies inside publish. */
    public boolean publish(String id, String key, Consumer<Dispatch> publish) throws Throwable {
        var admitted = admit(id);
        var delivery = delivery(admitted, operation(admitted.response(), key));
        if (!delivery.eligible()) return false;
        var saved = admitted.saved();
        var journal = saved.journal().toBuilder().putPublication(key, Publication.SENDING);
        save(id, saved.startedWith(), saved.runtime(), saved.moduleId(), admitted.response(), journal);
        publishing = true;
        try {
            publish.accept(delivery.command());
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
            if (confirmed.contains(command)) journal.putPublication(command.getOperationId(), Publication.ACKNOWLEDGED);
        }
        return save(id, saved.startedWith(), saved.runtime(), saved.moduleId(),
                previous.toBuilder().clearCommands().addAllCommands(remaining).build(), journal);
    }

    private static StepOperation operation(StepResponse response, String key) {
        return response.getState().getOperationsList().stream()
                .filter(op -> op.getCommand().getOperationId().equals(key)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Foreign operation ID"));
    }

    private void checkJournal(Journal journal, StepResponse response) throws IOException {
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
            if (publication != Publication.ACKNOWLEDGED && publication != Publication.LOCAL) {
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
            var reply = queued.getCompletion();
            try {
                StepProgram.validateCompletion(reply);
                checkBinding(operation(response, reply.getOperationId()), reply);
            } catch (StepException invalid) {
                throw new IOException("Invalid inbox value", invalid);
            }
            if (!keys.remove(reply.getOperationId()) || !queued.getUnknownFields().asMap().isEmpty()
                    || !operation(response, reply.getOperationId()).getReplyDigest().isEmpty()) {
                throw new IOException("Invalid inbox");
            }
        }
    }

    public record Operation(String id, long ordinal, Publication publication, boolean eligible,
                            boolean cancellationRequested, long resolutionOrder, String outcome) {}

    public record Description(String executionId, String codeVersion, long createdAt, String state,
                              List<String> reasons, List<String> diagnostics, List<String> waitIds,
                              List<Operation> decisions, List<Operation> outstanding, List<String> causeIds) {}

    /** Validated diagnostics. No arguments, handler payloads, result values or failure messages. */
    public Description describe(String id) throws Throwable {
        var admitted = admit(id);
        var state = admitted.response().getState();
        var reasons = new java.util.ArrayList<>(state.getBlockersList());
        var checkpoint = state.getCheckpoint();
        var waits = checkpoint.hasAwaitedHandleId() ? List.of(checkpoint.getAwaitedHandleId()) : List.<String>of();
        if (state.hasCheckpoint()) reasons.add(waits.isEmpty() ? "Checkpoint" : "Wait");
        var status = switch (state.getPositionCase()) {
            case CANCELED -> "Canceled";
            case RESULT -> state.getResult().hasFailure() || state.getResult().hasFailureMessage() ? "Failed" : "Completed";
            case START, CHECKPOINT -> reasons.isEmpty() ? "Running" : "Suspended";
            default -> throw new IOException("Unknown execution position");
        };
        var operations = state.getOperationsList().stream().map(op -> {
            var delivery = delivery(admitted, op);
            return new Operation(op.getCommand().getOperationId(), op.getOrdinal(), delivery.publication(),
                    delivery.eligible(), op.getCancellationRequested(), op.getResolutionOrder(),
                    !delivery.resolved() ? "Pending" : op.getFailed() ? "Failed" : "Succeeded");
        }).toList();
        return new Description(id, admitted.saved().identity().codeVersion(), state.getCreatedAt(), status,
                List.copyOf(reasons), ExecutionDescription.diagnostics(reasons), waits,
                operations.stream().filter(op -> op.resolutionOrder() > 0)
                        .sorted(java.util.Comparator.comparingLong(Operation::resolutionOrder)).toList(),
                operations.stream().filter(op -> op.resolutionOrder() == 0).toList(),
                state.getResult().hasFailure()
                        ? ExecutionDescription.causes(StateValueCodec.fromProto(state.getResult(), null)) : List.of());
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
                && !state.getCheckpoint().hasAwaitedHandleId();
        if (admitted.saved().journal().getInboxCount() != 0 && (event.hasCompletion() || resumesCode)) {
            throw new IllegalStateException("Process the oldest queued reply first");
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
        var next = step(admitted.program(), saved.moduleId(), id, event.setState(previous.getState()).build());
        if (next.getState().equals(previous.getState())) {
            return () -> new Execution(saved.startedWith(), saved.runtime(), previous);
        }
        var journal = saved.journal().toBuilder();
        if (queued) journal.removeInbox(0);
        if (local) journal.putPublication(event.getCompletion().getOperationId(), Publication.LOCAL);
        var outstanding = local ? previous.getCommandsList().stream()
                .filter(c -> !c.getOperationId().equals(event.getCompletion().getOperationId())).toList()
                : previous.getCommandsList();
        var batch = next.toBuilder().clearCommands().addAllCommands(outstanding)
                .addAllCommands(next.getCommandsList()).build();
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

    private Execution save(String id, RuntimeId origin, RuntimeId pin, String moduleId, StepResponse response,
                           Journal.Builder journal) throws IOException {
        checkOpen();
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

    private static StepResponse step(Program program, String moduleId, String id, StepRequest request) throws Throwable {
        return response(id, moduleId, program.runner().step(program.handle(), request.toByteArray()));
    }

    private static StepResponse response(String id, String moduleId, byte[] bytes) throws IOException {
        var response = StepResponse.parseFrom(bytes);
        var state = response.getState();
        if (!id.equals(state.getExecutionId()) || !moduleId.equals(state.getModuleId())
                || !(state.hasCheckpoint() || state.hasResult() || state.hasStart() || state.hasCanceled())) {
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
