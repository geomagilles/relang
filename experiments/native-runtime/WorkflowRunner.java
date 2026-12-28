import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * One platform thread and one writer per store. A default is needed only for new executions.
 * No native handle or deployment path is persisted.
 */
public final class WorkflowRunner implements AutoCloseable {
    public record RuntimeId(int abi, RuntimeVersion version, String sha256) {}
    /** The response lists every command that the host has not acknowledged, including those of earlier steps. */
    public record Execution(RuntimeId startedWith, RuntimeId runtime, StepResponse response) {}

    // Native module handles are scoped to a single isolate, even for identical bytecode.
    private record Loaded(Runner runner, Map<String, Long> modules) {}

    private final Thread owner = Thread.currentThread();
    private final WorkflowStore store;
    private final FileChannel lease;
    private final Map<String, Loaded> runtimes = new HashMap<>();
    private RuntimeId defaultRuntime;
    private boolean closed;

    public WorkflowRunner(Path directory) throws IOException {
        if (owner.isVirtual()) throw new IllegalStateException("Use a platform thread");
        store = new WorkflowStore(directory);
        lease = store.claim();
    }

    /** Register a trusted build for this and future runner processes. */
    public RuntimeId installRuntime(Path library) throws Throwable {
        checkOpen();
        var digest = store.installLibrary(library);
        var loaded = runtime(digest);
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
        checkOpen();
        store.requireNew(id);
        if (defaultRuntime == null) throw new IllegalStateException("No default runtime for new executions");
        var pin = store.select(defaultRuntime);
        var moduleId = store.installModule(module);
        var response = step(pin, moduleId, id, StepRequest.newBuilder().setStart(id)
                .addAllArguments(arguments).setNowMillis(nowMillis).build());
        return save(id, pin, pin, moduleId, response);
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

    /**
     * Forget commands after durably publishing them. Until then each response repeats them, so a crash
     * or a redelivered event cannot lose one. Publish by operation ID, since a command can appear twice.
     */
    public Execution acknowledge(String id, Collection<Dispatch> published) throws IOException {
        checkOpen();
        var saved = store.read(id);
        var previous = response(id, saved.moduleId(), saved.response());
        var ids = published.stream().map(Dispatch::getOperationId).collect(Collectors.toSet());
        var remaining = previous.getCommandsList().stream().filter(c -> !ids.contains(c.getOperationId())).toList();
        if (remaining.size() == previous.getCommandsCount()) {
            return new Execution(saved.startedWith(), saved.runtime(), previous);
        }
        return save(id, saved.startedWith(), saved.runtime(), saved.moduleId(),
                previous.toBuilder().clearCommands().addAllCommands(remaining).build());
    }

    /** Recover the last committed response without replaying a step or loading native code. */
    public Execution read(String id) throws IOException {
        checkOpen();
        var saved = store.read(id);
        return new Execution(saved.startedWith(), saved.runtime(), response(id, saved.moduleId(), saved.response()));
    }

    private Execution advance(String id, StepRequest.Builder event, boolean local) throws Throwable {
        checkOpen();
        var saved = store.read(id);
        var origin = saved.startedWith();
        var last = saved.runtime();
        if (origin.abi() != Runner.ABI || last.abi() != Runner.ABI
                || !(origin.equals(last) || last.version().newerPatchThan(origin.version()))) {
            throw new IOException("Incompatible runtime history");
        }
        var previous = response(id, saved.moduleId(), saved.response());
        if (previous.getState().hasResult()) {
            return new Execution(origin, last, previous);
        }
        var pin = store.select(last);
        var next = step(pin, saved.moduleId(), id, event.setState(previous.getState()).build());
        // A redelivered reply changes nothing. Keep the record and its unacknowledged commands.
        if (next.getState().equals(previous.getState())) return new Execution(origin, last, previous);
        var outstanding = local ? previous.getCommandsList().stream()
                .filter(c -> !c.getOperationId().equals(event.getCompletion().getOperationId())).toList()
                : previous.getCommandsList();
        return save(id, origin, pin, saved.moduleId(), next.toBuilder().clearCommands()
                .addAllCommands(outstanding).addAllCommands(next.getCommandsList()).build());
    }

    private Execution save(String id, RuntimeId origin, RuntimeId pin, String moduleId, StepResponse response)
            throws IOException {
        store.save(id, new WorkflowStore.Saved(origin, pin, moduleId, response.toByteArray()));
        return new Execution(origin, pin, response);
    }

    private Loaded runtime(String digest) throws Throwable {
        var loaded = runtimes.get(digest);
        if (loaded == null) {
            loaded = new Loaded(new Runner(store.verifiedLibrary(digest)), new HashMap<>());
            runtimes.put(digest, loaded);
        }
        return loaded;
    }

    private StepResponse step(RuntimeId pin, String moduleId, String id, StepRequest request) throws Throwable {
        var loaded = runtime(pin.sha256());
        if (!loaded.runner().version().equals(pin.version().toString())) throw new IOException("Runtime version mismatch");
        var handle = loaded.modules().get(moduleId);
        if (handle == null) {
            handle = loaded.runner().load(store.verifiedModule(moduleId));
            loaded.modules().put(moduleId, handle);
        }
        return response(id, moduleId, loaded.runner().step(handle, request.toByteArray()));
    }

    private static StepResponse response(String id, String moduleId, byte[] bytes) throws IOException {
        var response = StepResponse.parseFrom(bytes);
        var state = response.getState();
        if (!id.equals(state.getExecutionId()) || !moduleId.equals(state.getModuleId())
                || !(state.hasCheckpoint() || state.hasResult())) {
            throw new IOException("Step response does not match the execution");
        }
        return response;
    }

    private void checkOpen() {
        if (owner != Thread.currentThread()) throw new IllegalStateException("Wrong runner thread");
        if (closed) throw new IllegalStateException("Runner closed");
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
