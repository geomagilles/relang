package com.relang.nodes;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.nodes.CheckpointStore.Loaded;
import com.relang.nodes.CheckpointStore.View;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangTypeChecker;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

/** Managed ABI 3. No file lock, open context or caller-owned buffer survives a call. */
public final class RunnerSession {
    public static final class Fault extends RuntimeException {
        private final int code;

        Fault(int code, String message) {
            super(message);
            this.code = code;
        }

        public int code() { return code; }
    }

    private final RunnerJson.Options options;
    private final String build;
    private final ValueTypeCheck types;
    private final ManagedPayloads payloads;
    private final CheckpointStore store;
    private final DurableWorker worker;

    public static RunnerSession open(byte[] json) {
        return open(json, ignored -> {});
    }

    public static RunnerSession open(byte[] json, Consumer<String> hook) {
        return checked(() -> new RunnerSession(RunnerJson.options(json), hook));
    }

    private RunnerSession(RunnerJson.Options options, Consumer<String> hook) throws IOException {
        this.options = options;
        try {
            var script = com.oracle.truffle.api.source.Source.newBuilder("relang", options.source(), "script.re").build();
            var checked = ReLangTypeChecker.parseAndCheck(script);
            NumericRequirements.check(checked, options.profile());
            // Checked expressions include parsed interpolations and function bodies.
            if (checked.types().keySet().stream().anyMatch(ReLangParser.ExprReceiveContext.class::isInstance)) {
                throw new Fault(-3, "Managed ABI 3 cannot deliver signals to receive expressions");
            }
            if (checked.types().keySet().stream().anyMatch(node ->
                    node instanceof ReLangParser.ExprCallContext call && call.SPAWN() != null)) {
                throw new Fault(-3, "Managed ABI 3 cannot admit child executions");
            }
            types = new ValueTypeCheck(new ReLangTypeChecker().collectTypes(checked.tree()), false);
        } catch (Fault unsupported) {
            throw unsupported;
        } catch (RuntimeException invalid) {
            throw new Fault(-2, "Invalid ReLang script: " + invalid.getMessage());
        }
        build = ResumableState.codeVersion(ResumableState.computeSourceHash(options.source()), options.bindings());
        store = new CheckpointStore(options.path(), "protobuf", hook, options.profile());
        payloads = new ManagedPayloads(Source.create("relang", options.source()), () -> types);
        worker = new DurableWorker(store, payloads, options.bindings(),
                System::currentTimeMillis, ignored -> {});
        inspect(null);
    }

    public byte[] call(byte[] json) {
        var input = RunnerJson.call(json, types);
        return checked(() -> {
            try {
                return invoke(input).toString().getBytes(StandardCharsets.UTF_8);
            } catch (PaymentBinding.InvalidPolicy invalid) {
                var current = inspect(null);
                if (!current.policyRetry()) throw new Fault(-2, invalid.getMessage());
                return describe(current, null).toString().getBytes(StandardCharsets.UTF_8);
            } catch (IntegerLimits.Breach breach) {
                var current = inspect(null);
                if (!current.limited()) throw new Fault(-2, breach.getMessage());
                return describe(current, null).toString().getBytes(StandardCharsets.UTF_8);
            }
        });
    }

    private View inspect(RunnerJson.Call input) throws IOException {
        var file = options.path();
        if (file.getParent() == null || !Files.isDirectory(file.getParent())) throw storage();
        checkPath(file);
        checkPath(file.resolveSibling(file.getFileName() + ".inbox"));
        checkPath(file.resolveSibling(file.getFileName() + ".lock"));
        return store.inspect(build, loaded -> {
            if (loaded != null) {
                loaded.state().verify(options.source(), options.bindings());
                payloads.validate(loaded.state());
                if (!loaded.state().header().getIntegerProfile().equals(options.profile())) {
                    throw new Fault(-3, "Incompatible integer profile");
                }
                if (loaded.state().header().hasStartEntry()) throw new Fault(-3, "Expected a script checkpoint");
            }
            if (input != null && input.execution() != null && !(loaded == null && input.revision() == 0) && (loaded == null
                    || !input.execution().equals(loaded.revision().executionId())
                    || input.revision() != loaded.revision().version())) {
                throw conflict("Stale execution or revision");
            }
        });
    }

    private static void checkPath(Path file) {
        if (Files.isSymbolicLink(file) || Files.exists(file) && !Files.isRegularFile(file)) throw storage();
    }

    private JsonObject invoke(RunnerJson.Call input) throws IOException {
        var view = inspect(input);
        var current = view.loaded();
        if (input.execution() != null && current == null && (input.revision() != 0 || view.pending() == null
                || !input.execution().equals(view.pending().input().executionId()))) throw conflict("Stale start");
        if (input.op().equals("status")) return describe(view, null);
        if (view.replayBlocked() && input.op().equals("resume")) {
            if (current == null) return describe(view, null);
            worker.run(current);
            return describe(inspect(input), null);
        }
        if (view.limited() && input.op().equals("start")) throw conflict("Execution blocked");
        if (view.limited() && input.operation() != null) {
            for (var item : view.blockers()) {
                var block = item.getAsJsonObject();
                if (block.get("reason").getAsString().equals("ResourceLimit") && !block.get("operationId").isJsonNull()
                        && input.operation().equals(block.get("operationId").getAsString())) {
                    throw conflict("An input for this operation is retained pending profile migration");
                }
            }
        }
        if (current == null && input.op().equals("cancel") && view.pending() != null) {
            worker.cancelStart(view.pending());
            return describe(inspect(null), null);
        }
        if (current == null && !input.op().equals("start")) throw conflict("No checkpoint");

        if (input.op().equals("resume") || input.op().equals("poll")) {
            var action = recovery(view);
            if ("CANCEL".equals(action)) {
                throw conflict("Input is parked. Cancel the execution. ABI 3 cannot correct a parked input");
            }
            if (input.op().equals("poll") && "RESUME".equals(action)) {
                throw conflict("Resume the admitted event or ready continuation before polling, or cancel");
            }
        }

        Loaded result;
        String work = null;
        Event event = input.event();
        switch (input.op()) {
            case "start" -> {
                if (current != null) throw conflict("Execution already exists");
                result = worker.run(null);
            }
            case "resume" -> {
                if (view.pending() != null) event = view.pending().input().event();
                result = current.state().closed() ? worker.fireTimers(current) : worker.run(current);
            }
            case "cancel" -> result = worker.submit(current, event);
            case "poll" -> {
                var handle = request(view, input.operation());
                if (!handle.isPending() || handle.cancellationRequested()
                        || !current.state().getAwaitableTable().dispatchLimits().admitted(input.operation())) {
                    throw conflict("Request unavailable");
                }
                if (handle.operation().uncertain()) throw conflict("Reconcile the uncertain attempt before polling");
                result = worker.beginPoll(current, input.operation());
                work = input.operation();
            }
            case "success", "failure", "reconcile" -> {
                var handle = request(view, input.operation());
                var op = handle.operation();
                if (!input.key().equals(view.dispatchKeys().get(input.operation()))) {
                    throw conflict("Mismatched command key");
                }
                if (input.op().equals("failure")) {
                    var time = failureTime(view, input, handle);
                    var failure = ActionBinding.supports(op.name())
                            ? ActionBinding.failure(input.execution(), input.operation(), time, op.name(), input.failureMessage())
                            : ReLangFailure.host(input.execution(), input.operation(), time, op.name(), input.failureMessage());
                    event = new Confirmed(input.operation(), input.attempt(), StateValueCodec.toProto(
                            failure.withParent(current.state().getAwaitableTable().parentId())), input.evidence());
                }
                if (op.uncertain() && op.attempts().getLast().id().equals(input.attempt())) {
                    if (input.op().equals("success")) RunnerJson.checkJoins(current.state(), (Confirmed) event);
                    result = worker.submit(current, event);
                } else {
                    // A process can die between committing the receipt and acknowledging publication.
                    // Validate replay against the original verdict without admitting a second event.
                    var saved = current.state().toProto();
                    if (!(ManagedProtocol.project(saved, event, saved) instanceof Applied<?>)) {
                        throw conflict("Stale attempt or conflicting receipt");
                    }
                    result = current;
                }
            }
            default -> throw new Fault(-2, "Unsupported managed operation");
        }
        if (event instanceof Confirmed receipt) store.acknowledge(result.revision(), receipt.operationId());
        var committed = inspect(null);
        if (committed.loaded() == null || !committed.loaded().revision().equals(result.revision())) {
            throw conflict("Execution advanced during call. Inspect status before proceeding");
        }
        return describe(committed, work);
    }

    private long failureTime(View view, RunnerJson.Call input, AwaitableHandle handle) throws IOException {
        if (handle.getResult() instanceof ReLangFailure previous) return failedAt(previous);
        // Before checkpoint commit the original observation exists only in the pending or retained inbox.
        if (view.pending() != null) {
            for (var delivery : store.verdictEnvelopesAt(view.loaded().revision())) {
                var event = delivery.event();
                if (event instanceof Confirmed receipt && receipt.operationId().equals(input.operation())
                        && receipt.attemptId().equals(input.attempt()) && receipt.value().hasFailure()) {
                    return failedAt((ReLangFailure) StateValueCodec.fromProto(receipt.value(), null));
                }
            }
        }
        return System.currentTimeMillis();
    }

    private static long failedAt(ReLangFailure failure) {
        var meta = (ReLangRecord) failure.member("meta");
        return ((ReLangTimestamp) meta.getField("failedAt")).toEpochMillis();
    }

    private static AwaitableHandle request(View view, String id) {
        var handle = view.loaded().state().getAwaitableTable().get(id);
        if (handle == null || handle.operation().kind() != Operation.Kind.REQUEST
                || !view.dispatchKeys().containsKey(id)) throw conflict("Unknown request");
        return handle;
    }

    private static String recovery(View view) {
        if (view.replayBlocked()) return null;
        var pending = view.pending();
        if (pending != null) {
            if (pending.parked()) return "CANCEL";
            return view.loaded() == null ? "START" : "RESUME";
        }
        if (view.loaded() == null) return null;
        var state = view.loaded().state();
        return TransitionEngine.advance(state.getAwaitableTable(), state.getAwaitedHandleId(), state.closed(),
                state.hostBlocked(), TransitionEngine.Trigger.RESUME, () -> "RESUME", () -> null);
    }

    private static JsonObject describe(View view, String work) {
        var response = new JsonObject();
        var requests = new JsonArray();
        response.add("requests", requests);
        response.add("blockers", view.blockers());
        response.add("archived", view.archived());
        var action = recovery(view);
        if (action != null) response.addProperty("recovery", action);
        if (view.loaded() == null) {
            var pending = view.pending();
            if (pending == null) throw conflict("No execution. Start the script first");
            response.addProperty("executionId", pending.input().executionId());
            response.addProperty("revision", "0");
            response.addProperty("lifecycle", view.limited() || view.policyRetry() ? "SUSPENDED" : "STARTING");
            response.addProperty("createdAt", Long.toString(pending.input().timestamp()));
            return response;
        }
        var state = view.loaded().state();
        var header = state.header();
        if (action == null) DurableWorker.nextWakeAt(state, view.queuedTimers()).ifPresent(
                deadline -> response.addProperty("nextWakeAt", Long.toString(deadline)));
        response.addProperty("executionId", header.getExecutionId());
        response.addProperty("revision", Long.toString(header.getStateVersion()));
        response.addProperty("lifecycle", view.limited() || view.policyRetry() ? "SUSPENDED" : header.getLifecycle());
        if (header.hasPanic()) response.add("panic", SnapshotCodec.panic(header.getPanic()));
        response.addProperty("createdAt", Long.toString(header.getCreatedAt()));
        if (state.terminalResult() != null) response.addProperty("result", RunnerJson.encode(state.terminalResult()));
        for (var handle : state.getAwaitableTable().getAll().values()) {
            var op = handle.operation();
            if (op.kind() != Operation.Kind.REQUEST || !handle.isPending()) continue;
            if (!op.uncertain() && (handle.cancellationRequested() || !ManagedTransition.eligible(state, handle)
                    || !state.getAwaitableTable().dispatchLimits().admitted(handle.getId()))) continue;
            var key = view.dispatchKeys().get(handle.getId());
            if (key == null) throw storage();
            var item = new JsonObject();
            item.addProperty("operationId", handle.getId());
            item.addProperty("commandKey", key);
            item.addProperty("name", op.name());
            item.addProperty("argument", RunnerJson.encode(op.argument()));
            item.addProperty("deadline", Long.toString(op.deadline()));
            if (op.uncertain()) item.addProperty("attemptId", op.attempts().getLast().id());
            requests.add(item);
            if (handle.getId().equals(work)) {
                if (!op.uncertain() || System.currentTimeMillis() >= op.deadline()) throw storage();
                response.add("work", item);
            }
        }
        if (work != null && !response.has("work")) throw storage();
        return response;
    }

    private static Fault storage() {
        return new Fault(-5, "Storage failure or indeterminate commit. Check status and recover before retrying");
    }

    private static Fault conflict(String message) { return new Fault(-4, message); }

    @FunctionalInterface
    private interface Checked<T> { T run() throws IOException; }

    private static <T> T checked(Checked<T> action) {
        try {
            return action.run();
        } catch (StateCodeMismatchException e) {
            throw new Fault(-3, e.getMessage());
        } catch (SnapshotException e) {
            var message = e.getMessage();
            if (message.contains("Stale") || message.contains("before dispatch")) throw conflict(message);
            if (message.contains("Incompatible") || message.contains("Unsupported snapshot version")) {
                throw new Fault(-3, message);
            }
            throw storage();
        } catch (PolyglotException | CheckpointStore.Unpersistable e) {
            throw new Fault(-6, "Guest failure. A receipt may already have committed. "
                    + "Check status before deciding how to recover. Do not retry blindly. " + e.getMessage());
        } catch (IOException | SecurityException e) {
            throw storage();
        } catch (IllegalStateException | IllegalArgumentException e) {
            throw conflict(e.getMessage());
        }
    }
}
