import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.Strictness;
import com.google.protobuf.TextFormat;
import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepWire;
import com.relang.bytecode.StepException;
import com.relang.module.ModuleBundle;
import com.relang.nodes.HttpBinding;
import com.relang.nodes.PaymentBinding;
import com.relang.nodes.ReLangBytes;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangJson;
import com.relang.nodes.ReLangList;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.StateValueCodec;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.nodes.ReLangDuration;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.ActionTimeout;
import com.relang.proto.RunnerProtos.Publication;
import com.relang.conformance.EventScenario;
import com.relang.proto.StepProtos.StepResponse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Run the public CLI in a new JVM after each commit and compare its state to the JVM step API. */
public record CheckReference(Path store, String library) {
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    record Expected(String result, int suspensions, List<JsonElement> warnings) {}
    private static void check(boolean ok, Object detail) {
        if (!ok) throw new AssertionError(detail);
    }

    // Gson normally ignores unknown fields and fills in absent primitives. Require an exact schema.
    private static <T> T read(Path file, Class<T> type) throws Exception {
        var text = Files.readString(file);
        var value = JSON.fromJson(text, type);
        check(value != null && JSON.toJsonTree(value).equals(JSON.fromJson(text, JsonElement.class)), file);
        return value;
    }

    private String output(String id, String... args) throws Exception {
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--enable-native-access=ALL-UNNAMED", "-Drelang.nowMillis=0", "-cp", System.getProperty("java.class.path"),
                "ReferenceRunner", store.toString(), id));
        command.addAll(List.of(args));
        var output = store.resolve("output.txt");
        var process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT)
                .redirectOutput(output.toFile()).start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError(command);
        }
        check(process.exitValue() == 0, command);
        return Files.readString(output);
    }

    private StepResponse cli(String id, String... args) throws Exception {
        var builder = StepResponse.newBuilder();
        TextFormat.getParser().merge(output(id, args), builder);
        return builder.build();
    }

    private static void pending(StepResponse response, List<Long> expected) {
        var values = response.getCommandsList().stream().map(command -> {
            check(command.getAction().equals("echo") && command.getArgument().hasLongValue(), command);
            return command.getArgument().getLongValue();
        }).toList();
        check(values.equals(expected), response);
    }

    private void queued(EventScenario scenario) throws Throwable {
        for (int order = 0; order < scenario.orders().size(); order++) {
            var id = scenario.id() + "-" + order;
            StepResponse current = null;
            for (var transition : scenario.trace(order, id)) {
                var request = transition.request();
                if (request.hasStart()) {
                    current = cli(id, "start", scenario.directory().resolve("program.re").toString(), library);
                } else if (request.getCompletion().getValue().hasFailure()) {
                    // The fixture supplies the typed provider failure instead of the local echo handler.
                    try (var host = new WorkflowRunner(store)) {
                        current = host.completeLocal(id, request.getCompletion(), request.getNowMillis()).response();
                    }
                } else {
                    current = cli(id, "next", request.getCompletion().getOperationId());
                }
                check(current.getState().equals(transition.response().getState()), current);
                check(current.getCommandsList().equals(transition.pending()), current);
            }
            check(cli(id, "status").equals(current), current);
        }
    }

    private void rejectsWrongEchoReply(Path directory) throws Throwable {
        var id = "queued-wrong-reply";
        var before = cli(id, "start", directory.resolve("program.re").toString(), library);
        var action = before.getCommands(0);
        var wrong = Completion.newBuilder().setOperationId(action.getOperationId())
                .setValue(LocalValue.newBuilder().setDoubleValue(7.5)).build();
        try (var host = new WorkflowRunner(store)) {
            try {
                host.completeLocal(id, wrong, 0);
                throw new AssertionError("Wrong echo reply reached the next command");
            } catch (IllegalArgumentException expected) {
                check(expected.getMessage().contains("Invalid echo reply"), expected);
                check(before.equals(host.read(id).response()), "Rejected reply changed the committed state or outbox");
            }
        }
        pending(cli(id, "next", action.getOperationId()), List.of(5L, 700L));
    }

    private static String floatProduct(LocalValue value) {
        if (value.hasDoubleValue()) return Double.toString(value.getDoubleValue());
        var pair = value.getProductValue();
        check(pair.getComponentsCount() == 2, value);
        return "(" + floatProduct(pair.getComponents(0)) + " & " + floatProduct(pair.getComponents(1)) + ")";
    }

    private void fixture(String name, LocalValue.ValueCase type) throws Exception {
        var directory = Path.of("../../conformance", name);
        var expected = read(directory.resolve("expected.json"), Expected.class);
        var source = directory.resolve("program.re");
        if (expected.warnings() != null) {
            check(expected.warnings().isEmpty(), expected);
            var warnings = new ArrayList<ReLangDiagnostic>();
            StepProgram.compile(Files.readString(source), warnings::add);
            check(warnings.isEmpty(), warnings);
        }
        var id = name.replace('/', '-');
        var current = cli(id, "start", source.toString(), library);
        check(expected.suspensions() >= 0, expected);
        for (int i = 0; i < expected.suspensions(); i++) {
            check(current.getState().hasCheckpoint(), current);
            check(current.getTimersCount() == 1 && current.getTimers(0).getDeadlineMillis() == 0, current);
            check(cli(id, "fire", current.getTimers(0).getOperationId(), "0").equals(current), current);
            current = cli(id, "next");
        }
        var result = current.getState().getResult();
        check(current.getCommandsCount() == 0 && result.getValueCase() == type, current);
        var actual = switch (type) {
            case LONG_VALUE -> Long.toString(result.getLongValue());
            case DOUBLE_VALUE -> {
                check(result.getDoubleValue() == 9_007_199_254_740_992.0, current);
                yield Double.toString(result.getDoubleValue());
            }
            case STRING_VALUE -> result.getStringValue();
            case JSON_TEXT -> result.getJsonText();
            case PRODUCT_VALUE -> floatProduct(result);
            case DURATION_MILLIS -> {
                check(result.getDurationMillis() == 600_000L, current);
                yield new ReLangDuration(result.getDurationMillis()).toString();
            }
            default -> throw new AssertionError(type);
        };
        check(actual.equals(expected.result()), current);
    }

    private StepResponse start(String id, String source) throws Throwable {
        var file = Files.writeString(store.resolve(id + ".re"), source);
        return ReferenceRunner.run(10, store.toString(), id, "start", file.toString(), library);
    }

    private StepResponse next(String id) throws Throwable {
        return ReferenceRunner.run(11, store.toString(), id, "next");
    }

    private void locatedDiagnostics() throws Throwable {
        try {
            start("bad-type", Files.readString(Path.of("../../conformance/diagnostics/type/program.re")));
            throw new AssertionError("Invalid annotation reached the runtime");
        } catch (ReLangTypeCheckException expected) {
            var error = expected.getErrors().getFirst();
            check(error.code().equals("RL2001") && error.sourceSnippet().equals("\"oops\""), error);
            check(expected.getMessage().contains("module.re:1:14\n"), expected);
            new WorkflowStore(store).requireNew("bad-type");
        }
        var text = Files.readString(Path.of("../../conformance/diagnostics/divide-zero/program.re"));
        var closed = start("zero", text);
        var panic = closed.getState().getPanic();
        check(panic.getCode().equals("INTEGER_ZERO_DIVISOR") && panic.getModule().equals("module.re"), closed);
        check(panic.getStartUtf16() == text.indexOf('/') && panic.getEndUtf16() == text.indexOf('/') + 1, panic);
        check(cli("zero", "resume").equals(closed), "Panic changed after restarting");
        var script = "let n = await dispatch(\"echo\", 0);\r\n(1 / n);";
        var pending = start("zero-reply", script);
        pending(pending, List.of(0L));
        var after = next("zero-reply");
        check(after.getState().getPanic().getStartUtf16() == script.indexOf('/'), after);
        check(after.getState().getResolutionCount() == 1 && after.getCommandsCount() == 0, after);
        check(cli("zero-reply", "status").equals(after), "Committed panic lost across restart");

        var cast = "type Row { id: Int } await dispatch(\"echo\", 1); ({ \"id\": false }) as Row";
        pending(start("record-error", cast), List.of(1L));
        var failed = next("record-error");
        var detail = "$.id expected Int observed boolean";
        var outcome = failed.getState().getPanic();
        check(outcome.getCode().equals("INVALID_RECORD_CAST") && outcome.getRecordError().equals(detail), outcome);
        check(outcome.getStartUtf16() == cast.indexOf("as Row") && failed.getCommandsCount() == 0, failed);
        check(cli("record-error", "status").equals(failed), "Record mismatch changed after restart");
        var saved = CheckManifest.readManifest(store, "record-error").getAsJsonObject("panic");
        check(saved.get("recordError").getAsString().equals(detail), saved);
    }

    private static void loseReply(WorkflowRunner host, String id, String key) throws Throwable {
        var lost = new IllegalStateException("Lost provider reply");
        try {
            host.publish(id, key, command -> { throw lost; });
            throw new AssertionError("Expected an interrupted send");
        } catch (IllegalStateException expected) {
            if (expected != lost) throw expected;
        }
    }

    private static String attempt(WorkflowRunner host, String id, String key) throws Throwable {
        var info = host.describe(id);
        return java.util.stream.Stream.concat(info.decisions().stream(), info.outstanding().stream())
                .filter(operation -> operation.id().equals(key)).findFirst().orElseThrow().attempts().getLast().id();
    }

    private static StepResponse reconcile(WorkflowRunner host, String id, Completion reply, long time) throws Throwable {
        host.confirm(id, attempt(host, id, reply.getOperationId()), reply, "verified", time);
        return host.processNext(id).response();
    }

    private void reconciliation() throws Throwable {
        var id = "lost-pair";
        var first = start(id, """
                let a = dispatch("echo", 1)
                dispatch("echo", 2)
                let due = timer(1ms)
                await (a or due)
                now()
                """);
        var a = first.getCommands(0);
        var b = first.getCommands(1);
        var timer = first.getTimers(0).getOperationId();
        try (var host = new WorkflowRunner(store)) {
            for (var direct : List.of(false, true)) {
                try {
                    if (direct) host.publish(id, a.getOperationId(), null);
                    else host.publishAttempt(id, a.getOperationId(), null);
                    throw new AssertionError("Missing sender accepted");
                } catch (NullPointerException expected) {
                    check(host.describe(id).outstanding().getFirst().attempts().isEmpty(), id);
                }
            }
            loseReply(host, id, a.getOperationId());
            loseReply(host, id, b.getOperationId());
            host.enqueueTimer(id, timer, 20, 21);
        }
        var decided = cli(id, "next").getState();
        check(decided.hasCheckpoint() && decided.getJoins(0).getWinner().equals(timer), decided);
        try (var host = new WorkflowRunner(store)) {
            check(host.describe(id).reasons().getFirst().equals("OutcomeUnknown"), host.describe(id));
            check(reconcile(host, id, echo(a), 23).getState().hasCheckpoint(), "premature resume");
        }
        try (var host = new WorkflowRunner(store)) {
            var done = reconcile(host, id, echo(b), 24).getState();
            check(done.getResult().getTimestampMillis() == 24 && done.getJoins(0).getWinner().equals(timer), done);
            check(reconcile(host, id, echo(a), 25).getState().equals(done), "duplicate changed result");
        }
    }

    private void fencedVerdicts() throws Throwable {
        for (var mode : List.of("cancel", "expiry", "exhausted", "both", "reserved", "verified")) {
            var id = "fence-" + mode;
            var module = Files.write(store.resolve(id + ".rbc"), StepProgram.compile("await dispatch(\"echo\", 7)"));
            String key;
            WorkflowRunner.Fence proof;
            try (var host = new WorkflowRunner(store)) {
                host.setDefaultRuntime(Path.of(library));
                var limits = com.relang.nodes.IntegerLimits.defaults();
                host.setDefaultProfile(limits.toBuilder().setSnapshotBytes(limits.getSnapshotBytes() - 1).build());
                if (!mode.equals("exhausted")) host.setDeadlines(List.of(ActionTimeout.newBuilder()
                        .setActionName("echo").setTimeoutMillis(Long.MAX_VALUE).build()));
                var command = host.start(id, module, 0).response().getCommands(0);
                key = command.getOperationId();
                loseReply(host, id, key);
                var attempt = attempt(host, id, key);
                proof = new WorkflowRunner.Fence(attempt, true, true, "absent and fenced");
                for (var weak : List.of(new WorkflowRunner.Fence(attempt, false, true, "fence only"),
                        new WorkflowRunner.Fence(attempt, true, false, "absent only"))) {
                    try {
                        host.invalidate(id, key, weak, 1, null);
                        throw new AssertionError("Incomplete proof accepted");
                    } catch (IllegalArgumentException expected) {
                        check(!host.publish(id, key, ignored -> { throw new AssertionError(id); }), id);
                    }
                }
                if (mode.equals("cancel") || mode.equals("both")) host.cancel(id, 1);
                if (mode.equals("verified")) {
                    host.setBlockers(id, List.of("ResourceLimit"));
                    host.enqueueTick(id, Long.MAX_VALUE, Long.MAX_VALUE);
                    try {
                        host.confirm(id, attempt, echo(command).toBuilder().clearValue().build(), "invalid", 3);
                        throw new AssertionError("Invalid receipt accepted");
                    } catch (StepException expected) {
                        check(host.describe(id).reasons().contains("OutcomeUnknown"), id);
                    }
                    host.confirm(id, attempt, echo(command), "receipt", 4);
                    var profile = host.read(id).response().getState().getIntegerProfile();
                    host.migrate(id, profile.toBuilder().setSnapshotBytes(profile.getSnapshotBytes() + 1).build());
                    check(host.processNext(id).response().getState().getResolutionCount() == 0, "retroactive timeout");
                    continue;
                }
                long time = mode.equals("cancel") ? 2 : Long.MAX_VALUE;
                var supplied = mode.equals("exhausted") ? com.relang.nodes.ReLangFailure.dispatch(
                        id, key, time, "echo", "ignored provider text") : null;
                host.invalidate(id, key, proof, time, supplied);
                host.invalidate(id, key, proof, time, supplied);
                if (mode.equals("reserved")) host.cancel(id, 3);
            }
            try (var host = new WorkflowRunner(store)) {
                var done = host.processNext(id).response().getState();
                check(!host.hasQueuedReply(id) && done.getResolutionCount() == 1
                        && host.describe(id).outstanding().isEmpty(), done);
                var outcome = new WorkflowStore(store).read(id).journal().getConsumedList().getLast();
                var expected = switch (mode) {
                    case "cancel", "both" -> "ActionCanceled";
                    case "exhausted" -> "ActionFailed";
                    default -> "ActionTimedOut";
                };
                check(outcome.getNoEffect() && outcome.getCompletion().getValue().getFailure().getTypeName().equals(expected), outcome);
                check(!host.publish(id, key, command -> { throw new AssertionError(command); }), done);
            }
        }
        check(cli("fence-verified", "next").getState().getResult().getLongValue() == 7, "lost reserved receipt");
    }

    private void unsuccessfulRetryClosure() throws Throwable {
        var payments = Files.readString(Path.of("../../examples/bindings/payments.relang"));
        for (boolean panic : List.of(false, true)) {
            var id = panic ? "retry-panic" : "retry-failure";
            var source = """
                    import * as payments from payments
                    import Order, ChargeResult from payments
                    fn run(): %s {
                        let a = payments.charge(Order("first", 1))
                        payments.charge(Order("second", 2))
                        await a
                        %s
                    }
                    """.formatted(panic ? "Int" : "ChargeResult | Failure", panic ? "let zero = 0; 1 / zero" : "");
            var bundle = new ModuleBundle("shop", Map.of("shop", source, "payments", payments));
            var module = Files.write(store.resolve(id + ".rbc"), StepProgram.compileModule(bundle, "shop.run"));
            String retry;
            try (var host = new WorkflowRunner(store)) {
                host.setDefaultRuntime(Path.of(library));
                host.setDeadlines(List.of(ActionTimeout.newBuilder().setActionName("payments")
                        .setTimeoutMillis(Long.MAX_VALUE).setMaxAttempts(2).build()));
                var first = host.start(id, module, 0).response();
                var primary = first.getCommands(0).getOperationId();
                retry = first.getCommands(1).getOperationId();
                loseReply(host, id, retry);
                var proof = new WorkflowRunner.Fence(attempt(host, id, retry), true, true, "fenced");
                host.invalidate(id, retry, proof, 1, null);
                check(host.deliveries(id).getLast().eligible(), retry);
                host.enqueue(id, Completion.newBuilder().setOperationId(primary).setValue(StateValueCodec.toProto(
                        PaymentBinding.failure(id, primary, 2, "payments.charge", "offline"))).build(), 2);
                host.enqueueTick(id, 3, 3);
                var closed = host.processNext(id).response().getState();
                check(panic ? closed.hasPanic() : closed.getResult().hasFailure(), closed);
            }
            try (var host = new WorkflowRunner(store)) {
                var info = host.describe(id);
                check(info.outstanding().isEmpty() && info.decisions().size() == 2, info);
                var journal = new WorkflowStore(store).read(id).journal();
                var canceled = journal.getConsumedList().getLast().getCompletion();
                check(canceled.getOperationId().equals(retry) && canceled.getValue().getFailure()
                        .getTypeName().equals("ActionCanceled") && journal.getInbox(0).hasTick(), journal);
                check(info.decisions().getLast().cancellationReason().equals("owner"), info);
                check(!host.publish(id, retry, command -> { throw new AssertionError(command); }), retry);
                host.processNext(id);
                check(!host.hasQueuedReply(id) && host.describe(id).decisions().equals(info.decisions()), info);
            }
        }
    }

    private void displacedExhaustion() throws Throwable {
        var id = "displaced-failure";
        var payments = Files.readString(Path.of("../../examples/bindings/payments.relang"));
        var module = Files.write(store.resolve(id + ".rbc"),
                StepProgram.compileModule(new ModuleBundle("shop", Map.of("payments", payments, "shop", """
                        import * as payments from payments
                        import Order, ChargeResult from payments
                        fn run(): ChargeResult | Failure { await payments.charge(Order("order", 1)) }
                        """)), "shop.run"));
        try (var host = new WorkflowRunner(store)) {
            host.setDefaultRuntime(Path.of(library));
            host.setDeadlines(List.of(ActionTimeout.newBuilder().setActionName("payments")
                    .setTimeoutMillis(Long.MAX_VALUE).build()));
            var key = host.start(id, module, 0).response().getCommands(0).getOperationId();
            loseReply(host, id, key);
            var proof = new WorkflowRunner.Fence(attempt(host, id, key), true, true, "fenced");
            var failure = PaymentBinding.failure(id, key, Long.MAX_VALUE, "payments.charge", "offline");
            host.invalidate(id, key, proof, Long.MAX_VALUE, failure);
            host.invalidate(id, key, proof, Long.MAX_VALUE, failure);
            var result = host.processNext(id).response().getState();
            check(result.getResult().getFailure().getTypeName().equals("ActionTimedOut"), result);
            host.invalidate(id, key, proof, Long.MAX_VALUE, failure);
            check(!host.hasQueuedReply(id) && host.read(id).response().getState().equals(result), id);

            var charge = "exhausted-payment";
            var operation = host.start(charge, module, 0).response().getCommands(0).getOperationId();
            loseReply(host, charge, operation);
            var fence = new WorkflowRunner.Fence(attempt(host, charge, operation), true, true, "fenced");
            var original = PaymentBinding.failure(charge, operation, 10, "payments.charge", "offline");
            host.invalidate(charge, operation, fence, 10, original);
            host.invalidate(charge, operation, fence, 11, original);
            for (var replacement : java.util.Arrays.asList(null,
                    PaymentBinding.failure(charge, operation, 10, "payments.charge", "different"))) {
                try {
                    host.invalidate(charge, operation, fence, 12, replacement);
                    throw new AssertionError("Conflicting payment proof accepted");
                } catch (IllegalArgumentException expected) {
                    check(expected.getMessage().equals("Conflicting verdict"), expected);
                }
            }
            check(host.processNext(charge).response().getState().getResult()
                    .equals(StateValueCodec.toProto(original)) && !host.hasQueuedReply(charge), charge);
        }
    }

    private void retryAfterFence() throws Throwable {
        var payments = Files.readString(Path.of("../../examples/bindings/payments.relang"));
        var source = """
                import * as payments from payments
                import Order from payments
                fn run(): Int {
                    payments.charge(Order("order", 1))
                    42
                }
                """;
        var bundle = new ModuleBundle("shop", Map.of("shop", source, "payments", payments));
        var module = Files.write(store.resolve("notify-payment.rbc"), StepProgram.compileModule(bundle, "shop.run"));
        var live = Files.write(store.resolve("live-payment.rbc"),
                StepProgram.compileModule(new ModuleBundle("shop", Map.of("payments", payments, "shop", """
                        import * as payments from payments
                        import Order, ChargeResult from payments
                        fn run(): ChargeResult | Failure { await payments.charge(Order("order", 1)) }
                        """)), "shop.run"));
        try (var host = new WorkflowRunner(store)) {
            host.setDefaultRuntime(Path.of(library));
            host.setDeadlines(List.of(ActionTimeout.newBuilder().setActionName("payments")
                    .setTimeoutMillis(Long.MAX_VALUE).setMaxAttempts(2).build()));
            var command = host.start("abort-retry", live, 0).response().getCommands(0);
            var operation = command.getOperationId();
            loseReply(host, "abort-retry", operation);
            var proof = new WorkflowRunner.Fence(attempt(host, "abort-retry", operation), true, true, "fenced");
            host.invalidate("abort-retry", operation, proof, 1, null);
        }
        try (var host = new WorkflowRunner(store)) {
            host.enqueueTick("abort-retry", 1, 1);
            host.cancel("abort-retry", 2);
            var aborted = host.describe("abort-retry");
            check(aborted.outstanding().isEmpty() && aborted.decisions().getFirst().outcome().equals("Failed"), aborted);
        }
        try (var host = new WorkflowRunner(store)) {
            var journal = new WorkflowStore(store).read("abort-retry").journal();
            check(journal.getInbox(0).getOrdinal() == 0 && journal.getConsumed(0).getOrdinal() == 1, journal);
            check(host.processNext("abort-retry").response().getState().hasCanceled(), journal);
            check(!host.hasQueuedReply("abort-retry") && host.describe("abort-retry").decisions().size() == 1, journal);
        }
        try (var host = new WorkflowRunner(store)) {
            var forged = "late-attempt";
            host.setDefaultRuntime(Path.of(library));
            var command = host.start(forged, live, 0).response().getCommands(0);
            var disk = new WorkflowStore(store);
            var before = disk.read(forged);
            var journal = before.journal().toBuilder().setRevision(before.journal().getRevision() + 1)
                    .putPublication(command.getOperationId(), Publication.SENDING);
            journal.addAttemptsBuilder().setAttemptId("too-late").setOperationId(command.getOperationId())
                    .setStartedAt(command.getDeadlineMillis());
            disk.save(forged, new WorkflowStore.Saved(before.startedWith(), before.runtime(), before.moduleId(),
                    before.identity(), journal.build()));
            try {
                host.describe(forged);
                throw new AssertionError("Accepted attempt at deadline");
            } catch (java.io.IOException expected) {
                check(expected.getMessage().contains("Invalid attempt history"), expected);
            }
        }
        var id = "closed-retry";
        String key;
        String old;
        try (var host = new WorkflowRunner(store)) {
            host.setDefaultRuntime(Path.of(library));
            host.setDeadlines(List.of(ActionTimeout.newBuilder().setActionName("payments")
                    .setTimeoutMillis(Long.MAX_VALUE).setMaxAttempts(2).build()));
            var result = host.start(id, module, 0).response();
            key = result.getCommands(0).getOperationId();
            loseReply(host, id, key);
            old = attempt(host, id, key);
            host.invalidate(id, key, new WorkflowRunner.Fence(old, true, true, "lost before send"), 1, null);
        }
        try (var host = new WorkflowRunner(store)) {
            var effects = new ArrayList<String>();
            check(host.publishAttempt(id, key, (attempt, command) -> effects.add(attempt)), id);
            var active = effects.getFirst();
            check(!active.equals(old), active);
            var reply = Completion.newBuilder().setOperationId(key).setValue(StateValueCodec.toProto(
                    new ReLangRecord("payments.Receipt", Map.of("id", "r1")))).build();
            try {
                host.confirm(id, old, reply, "stale", 2);
                throw new AssertionError("Stale receipt settled newer attempt");
            } catch (IllegalArgumentException expected) {
                check(host.describe(id).outstanding().size() == 1, id);
            }
            host.confirm(id, active, reply, "receipt", 3);
            host.confirm(id, active, reply, "receipt", 4);
            try {
                host.confirm(id, active, reply, "re-signed", 5);
                throw new AssertionError("Re-signed receipt accepted");
            } catch (IllegalArgumentException expected) {
                var info = host.describe(id);
                check(info.outstanding().isEmpty() && info.decisions().getFirst().attempts().size() == 2, info);
                check(host.read(id).response().getState().getResult().getLongValue() == 42, info);
            }
        }
    }

    private void timers() throws Throwable {
        var before = start("minute-timer", "let t = timer(1m); ((await t) & now())");
        var command = before.getTimers(0);
        var key = command.getOperationId();
        check(command.getDeadlineMillis() == 60_010, command);
        check(cli("minute-timer", "status").equals(before), before);
        var described = JSON.fromJson(output("minute-timer", "describe"), WorkflowRunner.Description.class);
        check(described.timers().equals(List.of(new WorkflowRunner.Timer(key, 60_010, false))), described);
        try (var host = new WorkflowRunner(store)) {
            try {
                host.enqueueTimer("minute-timer", key, 60_009, 80_000);
                throw new AssertionError("Early firing accepted");
            } catch (IllegalArgumentException expected) {
                check(!host.hasQueuedReply("minute-timer"), expected);
            }
        }
        check(cli("minute-timer", "fire", key, "60011", "80000").equals(before), before);
        cli("minute-timer", "fire", key, "60011", "90000");
        check(cli("minute-timer", "status").equals(before), before);
        try (var host = new WorkflowRunner(store)) {
            check(host.describe("minute-timer").timers().getFirst().queued(), before);
            try {
                host.enqueueTimer("minute-timer", key, 60_012, 90_000);
                throw new AssertionError("Conflicting firing accepted");
            } catch (IllegalArgumentException expected) {
                check(host.hasQueuedReply("minute-timer"), expected);
            }
            host.prepareNext("minute-timer"); // Lose the writer after evaluation, before commit.
        }
        var disk = new WorkflowStore(store);
        var original = disk.read("minute-timer");
        var corrupt = original.journal().toBuilder().setRevision(original.journal().getRevision() + 1);
        corrupt.getInboxBuilder(0).getTimerFiredBuilder().setFiredAt(60_012);
        try {
            disk.save("minute-timer", new WorkflowStore.Saved(original.startedWith(), original.runtime(),
                    original.moduleId(), original.identity(), corrupt.build()));
            throw new AssertionError("Mismatched firing body committed");
        } catch (java.io.IOException expected) {
            check(disk.read("minute-timer").equals(original), expected);
        }
        var done = cli("minute-timer", "next");
        var pair = done.getState().getResult().getProductValue();
        check(pair.getComponents(0).getTimestampMillis() == 60_011
                && pair.getComponents(1).getTimestampMillis() == 80_000 && done.getTimersCount() == 0, done);
        check(cli("minute-timer", "fire", key, "60011", "100000").equals(done), done);
        var inputs = CheckManifest.readManifest(store, "minute-timer").getAsJsonArray("inputs");
        check(inputs.size() == 1 && inputs.get(0).getAsJsonObject().get("kind").getAsString().equals("timer"), inputs);

        for (int first = 0; first < 2; first++) {
            var id = "timer-order-" + first;
            var two = start(id, "let a = timer(0ms); let b = timer(at: now()); await a; await b");
            check(two.getTimersCount() == 2 && next(id).equals(two), two);
            for (int i : List.of(first, 1 - first)) {
                cli(id, "fire", two.getTimers(i).getOperationId(), "20", "20");
            }
            var one = cli(id, "next");
            var afterFirst = JSON.fromJson(output(id, "describe"), WorkflowRunner.Description.class);
            check(afterFirst.firedTimers().equals(List.of(new WorkflowRunner.TimerDecision(
                    two.getTimers(first).getOperationId(), 10, 20, 1))), afterFirst);
            check(one.getState().getTimers(first).getResolutionOrder() == 1
                    && one.getTimersList().equals(List.of(two.getTimers(1 - first))), one);
            check(cli(id, "status").equals(one), one);
            var both = cli(id, "next");
            check(both.getState().getTimers(1 - first).getResolutionOrder() == 2
                    && both.getState().getResult().getTimestampMillis() == 20, both);
        }

        var pending = start("timer-withdraw", "await timer(1ms)");
        cli("timer-withdraw", "fire", pending.getTimers(0).getOperationId(), "12", "13");
        var canceled = cli("timer-withdraw", "cancel");
        check(canceled.getTimersCount() == 0 && canceled.getState().getTimers(0).getWithdrawn()
                && canceled.getWithdrawnTimerIdsList().equals(List.of(pending.getTimers(0).getOperationId())), canceled);
        check(cli("timer-withdraw", "next").equals(canceled), canceled);
        check(new WorkflowStore(store).read("timer-withdraw").journal().getInboxCount() == 0, canceled);

        var overflow = start("timer-overflow", "await timer(9223372036854775807ms)");
        check(overflow.getState().hasPanic() && overflow.getTimersCount() == 0
                && overflow.getState().getTimersCount() == 0 && cli("timer-overflow", "status").equals(overflow), overflow);
    }

    private void boundaries() throws Throwable {
        check(start("pure", "42;").getState().getResult().getLongValue() == 42, "pure");
        try {
            start("bad-interpolation", "fn send() = dispatch(\"echo\", 1); \"${send()@}\"");
            throw new AssertionError("Invalid interpolation reached execution");
        } catch (ReLangTypeCheckException expected) {
            var error = expected.getErrors().getFirst();
            check(error.code().equals("RL2014") && error.sourceSnippet().equals("@"), error);
            new WorkflowStore(store).requireNew("bad-interpolation");
        }
        timers();
        var waiting = start("payload", """
                type Packet { items: [Int] }
                await dispatch("remote", 1)
                """);
        var reply = Completion.newBuilder().setOperationId(waiting.getCommands(0).getOperationId());
        var journal = new WorkflowStore(store);
        var original = journal.read("payload").journal();
        try (var host = new WorkflowRunner(store)) {
            var wrong = new ReLangRecord("Packet", java.util.Map.of("items", new ReLangList(List.of(42.0))));
            try {
                host.enqueue("payload", reply.setValue(StateValueCodec.toProto(wrong)).build(), 10);
                throw new AssertionError("Wrong numeric alternative reached inbox");
            } catch (StepException expected) {
                check(expected.kind() == StepException.Kind.INVALID_REQUEST, expected);
                check(journal.read("payload").journal().equals(original), "Rejected reply changed the journal");
            }
            var valid = new ReLangRecord("Packet", java.util.Map.of("items", new ReLangList(List.of(42L))));
            host.enqueue("payload", reply.setValue(StateValueCodec.toProto(valid)).build(), 11);
        }
        try (var host = new WorkflowRunner(store)) {
            var result = host.processNext("payload").response().getState().getResult();
            check(result.equals(reply.getValue()), result);
        }
        var idle = start("idle", "await dispatch(\"remote\", 1);");
        check(next("idle").equals(idle), "idle");
        try {
            ReferenceRunner.run(11, store.toString(), "idle", "next", "unknown");
            throw new AssertionError("unknown operation accepted");
        } catch (IllegalArgumentException expected) {
            check(next("idle").equals(idle), "unknown changed state");
        }
        start("failure", "await dispatch(\"fail\", \"offline\");");
        check(next("failure").getState().getResult().getFailure().getTypeName().equals("ActionFailed"), "failure");
        start("propagate", """
                fn load(): !Int = await dispatch("fail", "offline")
                let count = load() catch { original ->
                    await dispatch("echo", 42)
                    original
                } catch return
                await dispatch("unexpected", count)
                """);
        var handling = next("propagate");
        pending(handling, List.of(42L));
        var originalFailure = handling.getState().getCheckpoint().getFrames(0).getLocalsOrThrow("original");
        check(originalFailure.hasFailure(), handling);
        var propagated = next("propagate");
        check(propagated.getCommandsCount() == 0 && propagated.getState().getResult().equals(originalFailure), propagated);
        check(next("propagate").equals(propagated), "Repeated propagation after restart");
        start("late", "let a = dispatch(\"echo\", 1); let b = dispatch(\"echo\", 2); await a;");
        var done = next("late");
        check(done.getState().getResult().getLongValue() == 1 && done.getCommandsCount() == 1, done);
        var late = next("late");
        check(late.getState().getResult().equals(done.getState().getResult()) && late.getCommandsCount() == 0, late);
        check(next("late").equals(late), "late delivery repeated");
        start("failed-owner", "let a = dispatch(\"fail\", \"offline\"); let b = dispatch(\"echo\", 2); await a;");
        var failed = next("failed-owner");
        check(failed.getState().getResult().hasFailure() && failed.getCommandsCount() == 1, failed);
        check(next("failed-owner").equals(failed), "Delivered after failed closure");
        try (var host = new WorkflowRunner(store)) {
            check(!host.publish("failed-owner", failed.getCommands(0).getOperationId(), command -> {
                throw new AssertionError("Sent after failed closure");
            }), failed);
        }
        var unwrapCode = "let saved: !(Int?) = none; await dispatch(\"echo\", 2); saved! catch 0";
        pending(start("unwrap", unwrapCode), List.of(2L));
        var absent = next("unwrap");
        var panicSite = absent.getState().getPanic();
        check(panicSite.getCode().equals("ABSENT_OPTIONAL") && absent.getCommandsCount() == 0, absent);
        check(panicSite.getStartUtf16() == unwrapCode.lastIndexOf('!')
                && panicSite.getEndUtf16() == unwrapCode.lastIndexOf('!') + 1, panicSite);
        check(cli("unwrap", "status").equals(absent), absent);
        start("kept-failure", "let value: !(Int?) = await dispatch(\"fail\", \"offline\"); value! catch 42");
        var kept = next("kept-failure");
        check(kept.getState().getResult().getLongValue() == 42 && kept.getCommandsCount() == 0, kept);
        start("sequence", "let x = await dispatch(\"echo\", 2); await dispatch(\"echo\", x + 3);");
        pending(next("sequence"), List.of(5L));
        check(next("sequence").getState().getResult().getLongValue() == 5, "sequence");
        var paused = start("paused", "await dispatch(\"echo\", 9);");
        pending(paused, List.of(9L));
        check(cli("paused", "resume").equals(paused), paused);
        check(next("paused").getState().getResult().getLongValue() == 9, "next");
    }

    private static Completion echo(com.relang.proto.StepProtos.Dispatch action) {
        return Completion.newBuilder().setOperationId(action.getOperationId()).setValue(action.getArgument()).build();
    }

    private void positionalCancellation() throws Throwable {
        var id = "positional-cancellation";
        var started = start(id, """
                let a = dispatch("echo", 21)
                let b = dispatch("echo", 22)
                a.cancel()
                await [a, a, b]
                """);
        pending(started, List.of(22L));
        var a = started.getState().getOperations(0).getCommand().getOperationId();
        var b = started.getCommands(0);
        check(started.getState().getCheckpoint().getAwaitedHandleId().equals(b.getOperationId()), started);
        check(cli(id, "status").equals(started), "Withdrawal changed after restart");
        var sends = new ArrayList<String>();
        try (var host = new WorkflowRunner(store)) {
            check(!host.publish(id, a, c -> sends.add(c.getOperationId())), a);
            check(host.publish(id, b.getOperationId(), c -> sends.add(c.getOperationId())), b);
        }
        try (var host = new WorkflowRunner(store)) {
            check(!host.publish(id, b.getOperationId(), c -> sends.add(c.getOperationId())), b);
            check(sends.equals(List.of(b.getOperationId())), sends);
            var done = host.complete(id, echo(b), 12).response();
            var results = done.getState().getResult().getListValue().getElementsList();
            check(results.size() == 3 && results.get(0).equals(results.get(1))
                    && results.get(0).getFailure().getTypeName().equals("ActionCanceled")
                    && results.get(2).equals(b.getArgument()), done);
            var failure = (com.relang.nodes.ReLangFailure) StateValueCodec.fromProto(results.get(0), null);
            check(failure.sourceId().equals(a) && done.getState().getResolutionCount() == 2, done);
        }
    }

    private void raceRecovery() throws Throwable {
        var id = "mixed-race";
        var first = start(id, """
                let a = dispatch("echo", 1)
                let b = dispatch("echo", 2)
                let c = dispatch("echo", 3)
                let d = dispatch("echo", 4)
                let inner = c or d
                let pair = b and inner
                let outer = a or pair
                let direct = wait outer catch return
                let source = wait inner catch return
                if direct == pair and source == c { await outer } else { 0 }
                """);
        var c = first.getCommands(2).getOperationId();
        var early = cli(id, "next", c);
        pending(early, List.of(1L, 2L, 4L));
        check(early.getState().getJoins(0).getWinner().equals(c), early);
        var won = cli(id, "next", first.getCommands(1).getOperationId());
        var state = won.getState();
        check(state.getJoinsCount() == 3 && state.getJoins(2).getWinner().equals(state.getJoins(1).getId())
                && state.getResolutionCount() == 2, state);
        check(StateValueCodec.fromProto(state.getResult(), null).toString().equals("(2 & 3)"), state);
        pending(won, List.of(1L, 4L));
        for (int i = 0; i < 2; i++) {
            var late = cli(id, "next");
            check(late.getState().getResult().equals(state.getResult())
                    && late.getState().getJoinsList().equals(state.getJoinsList()), late);
            check(late.getCommandsCount() == 1 - i, late);
        }

        var cancel = start("cancel-loser", """
                let a = dispatch("echo", 1)
                let b = dispatch("echo", 2)
                let race = a or b
                let result = await race
                race.cancel()
                result
                """);
        var withdrawn = cli("cancel-loser", "next", cancel.getCommands(1).getOperationId());
        check(withdrawn.getCommandsCount() == 0 && withdrawn.getState().getResult().getLongValue() == 2
                && withdrawn.getState().getOperations(0).getCancellationReason().equals("requested"), withdrawn);
        check(next("cancel-loser").equals(withdrawn), "Republished canceled loser");
    }

    private void joinRecovery() throws Throwable {
        var queued = start("later-join", """
                let a = dispatch("remote", 1)
                let b = dispatch("echo", 2)
                let c = dispatch("echo", 3)
                await b
                await (a and c)
                42
                """);
        var nested = new ReLangList(List.of());
        for (int i = 0; i < 47; i++) nested = new ReLangList(List.of(nested));
        var receipt = Completion.newBuilder().setOperationId(queued.getCommands(0).getOperationId())
                .setValue(StateValueCodec.toProto(nested)).build();
        try (var host = new WorkflowRunner(store)) {
            host.enqueue("later-join", echo(queued.getCommands(1)), 11);
            host.enqueue("later-join", receipt, 12);
            var pending = host.processNext("later-join").response().getState();
            check(pending.getJoinsCount() == 1 && pending.hasCheckpoint(), pending);
        }
        try (var host = new WorkflowRunner(store)) {
            host.enqueue("later-join", receipt, 13);
            var parked = host.processNext("later-join").response().getState();
            check(parked.hasCheckpoint() && !host.hasQueuedReply("later-join"), parked);
            host.enqueue("later-join", receipt, 14);
            check(!host.hasQueuedReply("later-join"), "Duplicate reply entered the inbox");
            host.enqueue("later-join", echo(queued.getCommands(2)), 15);
            var result = host.processNext("later-join").response().getState().getResult();
            check(result.getLongValue() == 42, result);
        }

        var first = start("join-recovery", """
                let a = dispatch("fail", "offline")
                let b = dispatch("echo", 2)
                let group = a and b
                let result = await group
                await dispatch("echo", 3)
                group.cancel()
                result
                """);
        var a = first.getCommands(0);
        var b = first.getCommands(1);
        var failed = cli("join-recovery", "next", a.getOperationId());
        var decision = failed.getState().getJoins(0);
        check(decision.getWinner().equals(a.getOperationId()) && decision.getResolutionOrder() == 2, decision);
        pending(failed, List.of(2L, 3L));
        try (var host = new WorkflowRunner(store)) {
            var sibling = host.deliveries("join-recovery").get(1);
            check(sibling.eligible() && sibling.command().equals(b), sibling);
        }
        var gate = failed.getCommands(1);
        var closed = cli("join-recovery", "next", gate.getOperationId());
        var state = closed.getState();
        check(state.getJoins(0).equals(decision) && state.getOperations(1).getCancellationReason().equals("requested")
                && state.getOperations(1).getFailed() && closed.getCommandsCount() == 0
                && state.getResult().getFailure().getTypeName().equals("AndFailed"), closed);
        check(next("join-recovery").equals(closed), "Reopened a failed join");
    }

    private void explicitCancellation() throws Throwable {
        var source = """
                let gate = dispatch("echo", 1)
                let work = dispatch("echo", 2)
                await gate
                work.cancel()
                await work
                """;
        var first = start("withdraw", source);
        var withdrawn = cli("withdraw", "next", first.getCommands(0).getOperationId());
        check(withdrawn.getCommandsCount() == 0
                && withdrawn.getState().getResult().getFailure().getTypeName().equals("ActionCanceled"), withdrawn);
        check(next("withdraw").equals(withdrawn), "Withdrawn work escaped after restart");
        try (var host = new WorkflowRunner(store)) {
            var decision = host.describe("withdraw").decisions().getLast();
            check(decision.id().equals(first.getCommands(1).getOperationId())
                    && decision.publication() == Publication.LOCAL && decision.cancellationReason().equals("requested"), decision);
            check(!host.publish("withdraw", decision.id(), c -> { throw new AssertionError(c); }), decision);
        }
        // A send racing a prepared withdrawal invalidates that proof. A queued
        // reply by itself must also prevent the runner from claiming no effect.
        for (var sent : List.of(true, false)) {
            var id = sent ? "send-wins" : "reply-wins";
            var start = start(id, source);
            var gate = start.getCommands(0);
            var work = start.getCommands(1);
            try (var host = new WorkflowRunner(store)) {
                host.enqueue(id, echo(gate), 11);
                var prepared = host.prepareNext(id);
                if (sent) check(host.publish(id, work.getOperationId(), c -> check(c.equals(work), c)), work);
                host.enqueue(id, echo(work), 12);
                try {
                    prepared.commit();
                    throw new AssertionError("Stale withdrawal committed");
                } catch (IllegalStateException expected) {
                    check(expected.getMessage().contains("Stale workflow revision"), expected);
                }
                var wait = host.processNext(id).response().getState();
                check(wait.getCheckpoint().getAwaitedHandleId().equals(work.getOperationId())
                        && wait.getOperations(1).getCancellationReason().equals("requested"), wait);
            }
            var done = cli(id, "next");
            check(done.getState().getResult().equals(work.getArgument())
                    && done.getState().getResolutionCount() == 2, done);
            check(next(id).equals(done), "Duplicate queued outcome");
        }
        // Publication alone fences withdrawal, even before a work receipt exists.
        for (var publication : List.of(Publication.SENT, Publication.SENDING)) {
            var id = "cancel-after-" + publication;
            var start = start(id, source);
            var work = start.getCommands(1);
            var key = work.getOperationId();
            try (var host = new WorkflowRunner(store)) {
                var interruption = new IllegalStateException("interrupted send");
                try {
                    check(host.publish(id, key, command -> {
                        check(command.equals(work), command);
                        if (publication == Publication.SENDING) throw interruption;
                    }), work);
                    check(publication == Publication.SENT, publication);
                } catch (IllegalStateException failure) {
                    if (failure != interruption) throw failure;
                }
                host.enqueue(id, echo(start.getCommands(0)), 11);
                var wait = host.processNext(id).response().getState();
                check(!host.hasQueuedReply(id) && wait.getOperations(1).getReplyDigest().isEmpty(), wait);
                if (publication == Publication.SENDING) {
                    check(wait.getReconciliationReady() && !wait.getOperations(1).getCancellationRequested(), wait);
                } else {
                    check(wait.getCheckpoint().getAwaitedHandleId().equals(key)
                            && wait.getOperations(1).getCancellationReason().equals("requested"), wait);
                }
                check(host.deliveries(id).getLast().publication() == publication, wait);
            }
            try (var host = new WorkflowRunner(store)) {
                var pending = host.describe(id).outstanding().getFirst();
                var reason = publication == Publication.SENDING ? "" : "requested";
                check(pending.id().equals(key) && pending.publication() == publication
                        && pending.cancellationReason().equals(reason) && !pending.eligible(), pending);
                check(!host.publish(id, key, c -> { throw new AssertionError(c); }), pending);
                var done = reconcile(host, id, echo(work), 12).getState();
                check(done.getResult().equals(work.getArgument()) && done.getResolutionCount() == 2
                        && done.getOperations(1).getCancellationReason().equals(reason), done);
            }
        }
        var completed = start("survive", """
                let stopped = dispatch("echo", 1)
                stopped.cancel()
                dispatch("notify", 2)
                42
                """);
        check(completed.getCommandsCount() == 1 && completed.getState().getResult().getLongValue() == 42, completed);
        var survivor = completed.getCommands(0);
        try (var host = new WorkflowRunner(store)) {
            try {
                host.publish("survive", survivor.getOperationId(), c -> {
                    check(c.equals(survivor), c);
                    throw new IllegalStateException("interrupted");
                });
                throw new AssertionError("Surviving work was not sent");
            } catch (IllegalStateException expected) {
                check(expected.getMessage().equals("interrupted"), expected);
            }
        }
        try (var host = new WorkflowRunner(store)) {
            var delivery = host.deliveries("survive").getLast();
            check(delivery.command().equals(survivor) && delivery.publication() == Publication.SENDING, delivery);
            check(!host.publish("survive", survivor.getOperationId(), c -> { throw new AssertionError(c); }), delivery);
            var done = reconcile(host, "survive", echo(survivor), 14).getState();
            check(done.getResult().equals(completed.getState().getResult()) && done.getNextOperation() == 2, done);
        }
        var module = Files.write(store.resolve("expired.rbc"), StepProgram.compile("dispatch(\"notify\", 2); 42"));
        try (var host = new WorkflowRunner(store)) {
            host.setDefaultRuntime(Path.of(library));
            host.setDeadlines(List.of(ActionTimeout.newBuilder().setActionName("notify").setTimeoutMillis(1).build()));
            host.start("expired", module, 10);
        }
        var expired = next("expired");
        check(expired.getState().getResult().getLongValue() == 42 && expired.getState().getOperations(0).getFailed()
                && expired.getState().getResolutionCount() == 1, expired);
        check(next("expired").equals(expired), "Repeated expired work");
    }

    private void lateBeforeAck() throws Throwable {
        var id = "late-before-ack";
        var started = start(id, "let a = dispatch(\"echo\", 1); let b = dispatch(\"echo\", 2); await a;");
        var a = started.getCommands(0);
        var b = started.getCommands(1);
        var sent = new ArrayList<String>();
        StepResponse done;
        try (var host = new WorkflowRunner(store)) {
            check(host.publish(id, a.getOperationId(), c -> sent.add(c.getOperationId())), a);
            done = host.complete(id, echo(a), 12).response();
            check(done.getState().getResult().getLongValue() == 1 && done.getCommandsCount() == 2, done);
        }
        try (var host = new WorkflowRunner(store)) {
            var info = host.describe(id);
            check(info.state().equals("Completed") && info.decisions().getFirst().id().equals(a.getOperationId())
                    && info.outstanding().getFirst().id().equals(b.getOperationId()), info);
            for (var command : List.of(a, b, b)) {
                host.publish(id, command.getOperationId(), c -> sent.add(c.getOperationId()));
            }
            check(sent.equals(List.of(a.getOperationId(), b.getOperationId())), sent);
            check(host.cancel(id, 13).response().equals(done), "Cancellation overwrote a success");
        }
    }

    private void lifecycle() throws Throwable {
        var limited = "limited-start";
        var id = "deferred";
        var file = Files.writeString(store.resolve("notify.relang"),
                "fn send(x: String): String { return await dispatch(\"echo\", x); }");
        cli(limited, "create", file.toString(), library, store.toString(), "notify.send", "[\"private\"]");
        try (var host = new WorkflowRunner(store)) {
            host.setBlockers(limited, List.of("ResourceLimit"));
        }
        var description = output(limited, "describe");
        var infoOnRestart = JSON.fromJson(description, WorkflowRunner.Description.class);
        check(infoOnRestart.state().equals("Suspended") && infoOnRestart.reasons().equals(List.of("ResourceLimit"))
                && infoOnRestart.diagnostics().getFirst().contains("profile")
                && infoOnRestart.waitIds().isEmpty() && !description.contains("private"), description);
        check(cli(limited, "cancel").getState().hasCanceled(), limited);
        var created = cli(id, "create", file.toString(), library, store.toString(), "notify.send", "[\"secret\"]");
        check(created.getState().hasStart() && created.getCommandsCount() == 0, created);
        check(created.getState().hasRandomCounter() && created.getState().getRandomCounter() == 0, created);
        Files.delete(file);
        try (var host = new WorkflowRunner(store)) {
            check(host.describe(id).state().equals("Running"), id);
            host.setBlockers(id, List.of("InvalidPolicy"));
        }
        var blocked = cli(id, "resume");
        check(blocked.getState().hasStart() && blocked.getCommandsCount() == 0, blocked);
        try (var host = new WorkflowRunner(store)) {
            var info = host.describe(id);
            check(info.state().equals("Suspended") && info.reasons().equals(List.of("InvalidPolicy"))
                    && info.diagnostics().getFirst().contains("policy")
                    && info.waitIds().isEmpty() && info.createdAt() == 0 && !info.codeVersion().isBlank(), info);
            host.setBlockers(id, List.of());
        }
        var waiting = cli(id, "resume");
        var command = waiting.getCommands(0);
        check(command.getArgument().getStringValue().equals("secret") && cli(id, "resume").equals(waiting), waiting);
        var json = output(id, "describe");
        check(!json.contains("secret") && JSON.fromJson(json, WorkflowRunner.Description.class)
                .waitIds().equals(List.of(command.getOperationId())), json);
        try (var host = new WorkflowRunner(store)) {
            host.enqueue(id, echo(command), 11);
            host.setBlockers(id, List.of("ResourceLimit", "InvalidPolicy"));
            check(host.describe(id).reasons().equals(List.of("ResourceLimit", "InvalidPolicy", "Wait")), id);
            var suspended = host.read(id).response();
            check(host.resume(id, 12).response().equals(suspended), id);
        }
        var canceled = cli(id, "cancel");
        check(canceled.getState().hasCanceled() && cli(id, "cancel").equals(canceled), canceled);
        var reconciled = cli(id, "next");
        check(reconciled.getState().hasCanceled() && reconciled.getState().getOperations(0).getCancellationRequested()
                && reconciled.getState().getOperations(0).getResolutionOrder() > 0, reconciled);
        check(cli(id, "resume").equals(reconciled), reconciled);

        var request = start("causes", "await dispatch(\"echo\", 1);").getCommands(0);
        var failure = com.relang.nodes.ReLangFailure.dispatch("causes", request.getOperationId(), 30,
                "echo", "privateName");
        try (var host = new WorkflowRunner(store)) {
            host.complete("causes", echo(request).toBuilder()
                    .setValue(com.relang.nodes.StateValueCodec.toProto(failure)).build(), 31);
        }
        var failed = output("causes", "describe");
        var info = JSON.fromJson(failed, WorkflowRunner.Description.class);
        check(!failed.contains("privateName") && info.state().equals("Failed")
                && info.causeIds().equals(com.relang.nodes.ExecutionDescription.causes(failure))
                && info.causeIds().size() == 1, failed);

        var held = start("held", "await dispatch(\"echo\", 7);").getCommands(0);
        try (var host = new WorkflowRunner(store)) {
            host.setBlockers("held", List.of("InvalidPolicy"));
            check(host.publish("held", held.getOperationId(), c -> check(c.equals(held), c)), held);
            host.enqueue("held", echo(held), 12);
            check(ReferenceRunner.next(host, "held", null, 13).getState().hasCheckpoint(), "premature resume");
            host.setBlockers("held", List.of());
            check(host.processNext("held").response().getState().getResult().getLongValue() == 7, held);
        }
        var pending = start("stop", "await dispatch(\"echo\", 42);");
        cli("stop", "cancel");
        try (var host = new WorkflowRunner(store)) {
            check(!host.publish("stop", pending.getCommands(0).getOperationId(), c -> {
                throw new AssertionError("Sent after cancellation");
            }), pending);
            check(host.describe("stop").outstanding().getFirst().cancellationRequested(), pending);
        }
    }

    private void namedEntry() throws Throwable {
        var file = store.resolve("orders.relang");
        var prices = Files.writeString(store.resolve("prices.relang"), """
                private fn load(x: Int): Int { (await dispatch("echo", x)) + 2 }
                fn add(x: Int): Int = load(x)
                """);
        var taxes = Files.writeString(store.resolve("taxes.relang"), """
                private fn load(): Int { await dispatch("echo", 3) }
                fn amount(): Int = load()
                """);
        Files.writeString(file, """
                import add from prices
                import amount from taxes
                type Batch { prices: [Float] }
                fn hold(items: [Batch]): [Batch] { await dispatch("echo", 1); items }
                fn total(x: Int): Int = add(x) + amount()
                fn log(x: Float): Float { return await dispatch("echo", x); }
                """);
        var path = file.toString();
        var root = store.toString();
        var pending = cli("orders", "start", path, library, root, "orders.total", "[37]");
        check(pending.getState().hasCheckpoint(), pending);
        pending(pending, List.of(37L));
        var echo = cli("decimal", "start", path, library, root, "orders.log", "[42.0]");
        check(echo.getCommandsCount() == 1 && echo.getCommands(0).getArgument().hasDoubleValue(), echo);
        for (var entry : List.of("orders.total", "orders.log")) {
            try {
                ReferenceRunner.run(0, root, "wrong", "start", path, library, root, entry,
                        entry.endsWith("total") ? "[42.0]" : "[42]");
                throw new AssertionError("Wrong numeric tag accepted");
            } catch (Runner.Rejection expected) {
                check(expected.getMessage().contains("Argument 1 requires"), expected);
                new WorkflowStore(store).requireNew("wrong");
            }
        }
        var items = """
                [[{"$type":"orders.Batch","prices":[1.5,42.0]}]]
                """;
        try {
            ReferenceRunner.run(0, root, "nested", "start", path, library, root, "orders.hold",
                    items.replace("42.0", "42"));
            throw new AssertionError("Int accepted in nested Float list");
        } catch (Runner.Rejection expected) {
            check(expected.getMessage().contains("Argument 1 requires"), expected);
            new WorkflowStore(store).requireNew("nested");
        }
        pending(cli("nested", "start", path, library, root, "orders.hold", items), List.of(1L));
        var result = cli("nested", "next").getState().getResult().getListValue().getElements(0).getRecordValue();
        var returnedPrices = result.getFields(0).getValue().getListValue().getElementsList();
        check(result.getTypeName().equals("orders.Batch") && returnedPrices.equals(List.of(
                LocalValue.newBuilder().setDoubleValue(1.5).build(),
                LocalValue.newBuilder().setDoubleValue(42.0).build())), result);
        Files.delete(file);
        Files.delete(prices);
        Files.delete(taxes);
        var second = cli("orders", "next");
        check(second.getState().hasCheckpoint(), second);
        pending(second, List.of(3L));
        check(cli("orders", "next").getState().getResult().getLongValue() == 42, pending);
        check(cli("decimal", "next").getState().getResult().getDoubleValue() == 42.0, echo);
    }

    private static ReLangRecord httpError(StepResponse response) {
        var failure = (ReLangFailure) StateValueCodec.fromProto(response.getState().getResult(), null);
        check(failure.getMessage().equals("ActionFailed") && failure.member("actionType").equals("http")
                && failure.member("actionName").equals("http.get"), response);
        return (ReLangRecord) failure.member("actionError");
    }

    private static LocalValue signal(String type, String field, Object value) {
        return StateValueCodec.toProto(new ReLangRecord(type, Map.of(field, value)));
    }

    private void earlyApproval() throws Throwable {
        var root = Path.of("../../examples/signals");
        var file = root.resolve("approval.relang").toString();
        var id = "early-approval";
        var approval = """
                {"$type":"Approval","approved":true,"reviewer":"Sam"}
                """;
        var input = StateValueCodec.toProto(new ReLangRecord("Approval", Map.of("approved", true, "reviewer", "Sam")));
        var before = cli(id, "create", file, library, root.toString(), "approval.decide", "[]");
        var manifest = CheckManifest.readManifest(store, id);
        try (var host = new WorkflowRunner(store)) {
            try {
                host.signal("absent", "a", "Approval", input, 1);
                throw new AssertionError("Accepted signal for an unknown execution");
            } catch (WorkflowStore.UnknownExecution expected) {
                check(expected.getMessage().contains("absent"), expected);
            }
            // Stop before publication, then immediately after publication without observing an acknowledgement.
            for (var phase : List.of("before", "after")) {
                var crash = new IllegalStateException(phase);
                WorkflowStore.commitProbe = point -> {
                    if (point.equals(phase + "-manifest-commit")) throw crash;
                };
                try {
                    host.signal(id, "a", "Approval", input, 1);
                    throw new AssertionError("Premature acknowledgement");
                } catch (IllegalStateException expected) {
                    if (expected != crash) throw expected;
                } finally {
                    WorkflowStore.commitProbe = ignored -> {};
                }
                if (phase.equals("before")) {
                    check(host.read(id).response().equals(before) && CheckManifest.readManifest(store, id).equals(manifest), id);
                }
            }
        }
        var accepted = cli(id, "status");
        check(accepted.getState().hasStart() && accepted.getState().getSignalsCount() == 1
                && accepted.getState().getReceivesCount() == 0 && accepted.getAcceptedSignalId().isEmpty(), accepted);
        var buffered = CheckManifest.readManifest(store, id).getAsJsonArray("inputs").get(0).getAsJsonObject();
        check(buffered.get("state").getAsString().equals("buffered")
                && buffered.get("deliveryId").getAsString().equals("a"), buffered);
        var retry = cli(id, "signal", "a", "Approval", approval);
        check(retry.getAcceptedSignalId().equals("a") && retry.getState().equals(accepted.getState()), retry);
        var waiting = cli(id, "resume");
        var receive = waiting.getState().getReceives(0).getOperationId();
        check(waiting.getTimers(0).getDeadlineMillis() == 86_400_000 && waiting.getState().getSignals(0).getConsumedBy().isEmpty()
                && cli(id, "next").equals(waiting), waiting);
        check(!output(id, "describe").contains("Sam"), "Signal payload in description");
        var done = cli(id, "match", "a", receive);
        check(done.getState().getResult().getStringValue().equals("approved")
                && done.getState().getSignals(0).getConsumedBy().equals(receive)
                && done.getState().getTimers(0).getWithdrawn(), done);
        var closed = CheckManifest.readManifest(store, id);
        var inputs = closed.getAsJsonArray("inputs");
        check(inputs.size() == 2 && inputs.get(1).getAsJsonObject().get("kind").getAsString().equals("match"), inputs);
        for (var item : inputs) {
            var event = item.getAsJsonObject();
            check(event.get("state").getAsString().equals("consumed") && event.get("deliveryId").getAsString().equals("a"), event);
        }
        check(cli(id, "signal", "a", "Approval", approval).getAcceptedSignalId().equals("a")
                && cli(id, "match", "a", receive).equals(done), id);
        for (var key : List.of("a", "new")) {
            try {
                ReferenceRunner.run(5, store.toString(), id, "signal", key, "Approval", approval.replace("true", "false"));
                throw new AssertionError("Accepted a new or conflicting signal after closure");
            } catch (IllegalArgumentException expected) {
                check(CheckManifest.readManifest(store, id).equals(closed), id);
            }
        }

        for (var decision : List.of("declined", "escalated", "canceled")) {
            var run = "approval-" + decision;
            var step = cli(run, "start", file, library, root.toString(), "approval.decide", "[]");
            var key = step.getState().getReceives(0).getOperationId();
            if (decision.equals("declined")) {
                var receipt = cli(run, "signal", "b", "Approval", approval.replace("true", "false"));
                check(StepWire.response(StepWire.frame(receipt)).equals(receipt)
                        && receipt.getAcceptedSignalId().equals("b"), receipt);
                var stored = cli(run, "status");
                check(stored.getState().equals(receipt.getState()) && stored.getAcceptedSignalId().isEmpty()
                        && stored.getTimersList().equals(step.getTimersList()), stored);
                check(cli(run, "match", "b", key).getState().getResult().getStringValue().equals(decision), run);
            } else if (decision.equals("escalated")) {
                cli(run, "fire", step.getTimers(0).getOperationId(), "86400000", "86400000");
                var end = cli(run, "next").getState();
                check(end.getResult().getStringValue().equals(decision) && end.getReceives(0).getWithdrawn(), end);
            } else {
                check(cli(run, "cancel").getState().getReceives(0).getWithdrawn(), run);
            }
        }
    }

    private void signalBudget() throws Throwable {
        var id = "signal-budget";
        var types = """
                type Data { n: Int }
                signal Reply { data: Data }
                """;
        var code = """
                import Reply from messages
                fn queryValue(): Int | Failure {
                    let result = await receive<Reply>() catch return
                    result.data.n
                }
                """;
        var bundle = new ModuleBundle("query", Map.of("query", code, "messages", types));
        var file = Files.write(store.resolve("signal-budget.rbc"), StepProgram.compileModule(bundle, "query.queryValue"));
        try (var host = new WorkflowRunner(store)) {
            host.setDefaultRuntime(Path.of(library));
            host.setDefaultProfile(com.relang.nodes.IntegerLimits.defaults().toBuilder().setMagnitudeBits(64).build());
            host.start(id, file, 1);
        }
        var before = CheckManifest.readManifest(store, id);
        try (var host = new WorkflowRunner(store)) {
            var wide = new com.relang.nodes.WideInt(java.math.BigInteger.ONE.shiftLeft(100));
            try {
                host.signal(id, "n", "messages.Reply", signal("messages.Reply", "data", new ReLangRecord("messages.Data", Map.of("n", wide))), 2);
                throw new AssertionError("Oversized signal accepted");
            } catch (com.relang.nodes.IntegerLimits.Breach expected) {
                var d = expected.diagnostic();
                check(d.getDisposition().equals("reject") && d.getLocation().equals("signal.data.n") && d.getBound() == 64, d);
            }
            for (var invalid : List.of(
                    signal("messages.Reply", "data", new ReLangRecord("messages.Data", Map.of("n", 42.0))),
                    signal("Reply", "data", new ReLangRecord("messages.Data", Map.of("n", 42L))))) {
                try {
                    host.signal(id, "n", "messages.Reply", invalid, 3);
                    throw new AssertionError("Wrong typed signal accepted");
                } catch (IllegalArgumentException expected) {
                    check(CheckManifest.readManifest(store, id).equals(before), id);
                }
            }
        }
        try (var host = new WorkflowRunner(store)) {
            var payload = signal("messages.Reply", "data", new ReLangRecord("messages.Data", Map.of("n", 42L)));
            var receipt = host.signal(id, "n", "messages.Reply", payload, 4).response();
            check(receipt.getAcceptedSignalId().equals("n") && receipt.getState().getSignalsCount() == 1, receipt);
            var pair = StepProgram.nextSignal(receipt.getState());
            var result = host.match(id, "n", pair.getOperationId(), 5).response();
            check(result.getState().getResult().getLongValue() == 42, result);
        }
    }

    private void signalWithdrawal() throws Throwable {
        var id = "signal-withdraw";
        var pending = start(id, """
                signal Notice { n: Int }
                let first = receive<Notice>()
                let second = receive<Notice>()
                await first
                second.cancel()
                await receive<Notice>()
                """);
        var first = pending.getState().getReceives(0).getOperationId();
        var second = pending.getState().getReceives(1).getOperationId();
        try (var host = new WorkflowRunner(store)) {
            host.signal(id, "a", "Notice", signal("Notice", "n", 1L), 11);
            host.signal(id, "b", "Notice", signal("Notice", "n", 2L), 12);
            for (var invalid : List.of(List.of("a", second), List.of("b", first))) {
                try {
                    host.match(id, invalid.getFirst(), invalid.getLast(), 13);
                    throw new AssertionError("Out-of-order match");
                } catch (IllegalArgumentException expected) {
                    check(!host.hasQueuedReply(id), id);
                }
            }
            var crash = new IllegalStateException("before match commit");
            var commits = new java.util.concurrent.atomic.AtomicInteger();
            WorkflowStore.commitProbe = point -> {
                if (point.equals("before-manifest-commit") && commits.incrementAndGet() == 2) throw crash;
            };
            try {
                host.match(id, "a", first, 14);
                throw new AssertionError("Missing match crash");
            } catch (IllegalStateException expected) {
                if (expected != crash) throw expected;
            } finally {
                WorkflowStore.commitProbe = ignored -> {};
            }
        }
        var prior = cli(id, "status").getState();
        check(prior.getSignals(0).getConsumedBy().isEmpty() && prior.getReceivesCount() == 2, prior);
        var replay = cli(id, "match", "a", first).getState();
        check(replay.getSignals(0).getConsumedBy().equals(first) && replay.getReceives(1).getCanceledAt() == 14
                && replay.getSignals(1).getConsumedBy().isEmpty(), replay);
        var third = replay.getReceives(2).getOperationId();
        var done = cli(id, "match", "b", third).getState();
        check(done.getSignals(1).getConsumedBy().equals(third) && done.getResult().equals(signal("Notice", "n", 2L)), done);
    }

    private void signalPanic() throws Throwable {
        var id = "signal-panic";
        var pending = start(id, """
                signal Divisor { n: Int }
                let divisor = await receive<Divisor>() catch return
                100 / divisor.n
                """);
        var key = pending.getState().getReceives(0).getOperationId();
        var value = signal("Divisor", "n", 0L);
        try (var host = new WorkflowRunner(store)) {
            host.signal(id, "zero", "Divisor", value, 11);
            var done = host.match(id, "zero", key, 12).response();
            check(done.getState().hasPanic() && done.getState().getSignals(0).getConsumedBy().equals(key), done);
        }
        try (var host = new WorkflowRunner(store)) {
            var again = host.signal(id, "zero", "Divisor", value, 13).response();
            check(again.getAcceptedSignalId().equals("zero") && again.getState().hasPanic(), again);
            check(host.match(id, "zero", key, 14).response().getState().equals(again.getState()), id);
        }
    }

    private void signalReconciliation() throws Throwable {
        var id = "signal-reconcile";
        var pending = start(id, """
                signal Approval { approved: Bool }
                signal Reminder { n: Int }
                dispatch("charge", 7)
                let approval = receive<Approval>()
                let other = receive<Reminder>()
                await (approval or timer(1ms))
                other.cancel()
                await receive<Reminder>()
                """);
        var charge = pending.getCommands(0);
        var timer = pending.getTimers(0).getOperationId();
        var old = pending.getState().getReceives(1).getOperationId();
        try (var host = new WorkflowRunner(store)) {
            loseReply(host, id, charge.getOperationId());
            host.enqueueTimer(id, timer, 20, 21);
            check(host.processNext(id).response().getState().getReconciliationReady(), id);
            check(host.signal(id, "m", "Reminder", signal("Reminder", "n", 8L), 22)
                    .response().getAcceptedSignalId().equals("m"), id);
            try {
                host.match(id, "m", old, 23);
                throw new AssertionError("Matched before running the timer winner");
            } catch (IllegalArgumentException expected) {
                check(!host.hasQueuedReply(id), id);
            }
        }
        try (var host = new WorkflowRunner(store)) {
            var ready = reconcile(host, id, echo(charge), 24).getState();
            check(ready.getJoins(0).getWinner().equals(timer) && ready.getReceives(1).getWithdrawn()
                    && ready.getSignals(0).getConsumedBy().isEmpty(), ready);
            var fresh = ready.getReceives(2).getOperationId();
            var done = host.match(id, "m", fresh, 25).response().getState();
            check(done.getSignals(0).getConsumedBy().equals(fresh) && done.getReceives(0).getWithdrawn(), done);
        }
    }

    private void httpGet() throws Throwable {
        var root = Path.of("../../examples/bindings");
        var source = root.resolve("fetch.relang");
        var url = "https://example.test/ok";
        var id = "http-ok";
        var pending = cli(id, "start", source.toString(), library, root.toString(), "fetch.load", JSON.toJson(List.of(url)));
        var get = pending.getCommands(0);
        check(get.getAction().equals("http.get") && get.getArgument().getStringValue().equals(url)
                && get.getBindingVersion().equals("http-v1"), get);
        var action = CheckManifest.readManifest(store, id).getAsJsonArray("actions").get(0).getAsJsonObject();
        check(action.get("actionType").getAsString().equals("http")
                && action.get("bindingId").getAsString().equals("http-v1/http.get"), action);
        var contract = action.getAsJsonObject("resultContract").get("sha256").getAsString();
        check(Files.readString(store.resolve("executions/blobs").resolve(contract)).equals("http-v1/HttpResponse"), action);
        var result = cli(id, "next");
        var response = (ReLangRecord) StateValueCodec.fromProto(result.getState().getResult(), null);
        check(response.getTypeName().equals("http.HttpResponse") && response.getField("status").equals(200L)
                && response.getField("statusText").equals("OK") && response.getField("headers") instanceof ReLangJson
                && response.getField("body") instanceof ReLangBytes body
                && new String(body.getData(), java.nio.charset.StandardCharsets.UTF_8).equals("hello"), result);
        check(result.equals(cli(id, "next")), "Changed GET after restart");
        try (var host = new WorkflowRunner(store)) {
            check(!host.publish(id, get.getOperationId(), command -> { throw new AssertionError(command); }), id);
        }

        var module = Files.write(store.resolve("fetch.rbc"), StepProgram.compileModule(
                ModuleBundle.load(root, source, Map.of()), "fetch.load"));
        var arguments = List.of(StateValueCodec.toProto(url));
        var lost = "http-lost";
        String key;
        try (var host = new WorkflowRunner(store)) {
            host.setDefaultRuntime(Path.of(library));
            var bad = host.start("http-bad", module, 0, List.of(StateValueCodec.toProto("not a URL"))).response();
            check(bad.getCommandsCount() == 0 && httpError(bad).getTypeName().equals("InvalidRequest")
                    && host.deliveries("http-bad").getFirst().publication() == Publication.LOCAL, bad);
            for (var path : List.of("missing", "invalid")) {
                var name = "http-" + path;
                host.start(name, module, 0, List.of(StateValueCodec.toProto("https://example.test/" + path)));
                var error = httpError(ReferenceRunner.next(host, name, null, 1));
                check(path.equals("missing") ? error.getTypeName().equals("HttpStatus") && error.getField("status").equals(404L)
                        : error.getTypeName().equals("InvalidResponse"), error);
            }

            host.setDeadlines(List.of(ActionTimeout.newBuilder().setActionName("http").setTimeoutMillis(0).build()));
            var blocked = host.start(lost, module, 0, arguments).response();
            check(blocked.getState().hasStart() && host.describe(lost).policy().family().equals("http"), blocked);
            host.revalidatePolicy(lost, List.of(ActionTimeout.newBuilder().setActionName("http")
                    .setTimeoutMillis(Long.MAX_VALUE).setMaxAttempts(2).setDelayMillis(9).build()));
            key = host.resume(lost, 1).response().getCommands(0).getOperationId();
            loseReply(host, lost, key);

            host.setDeadlines(List.of(ActionTimeout.newBuilder().setActionName("http.get").setTimeoutMillis(5).build()));
            host.start("http-expired", module, 0, arguments);
            var expired = ReferenceRunner.next(host, "http-expired", null, 5, command -> {
                throw new AssertionError("Called handler at deadline");
            });
            check(expired.getState().getResult().getFailure().getTypeName().equals("ActionTimedOut"), expired);
        }
        check(cli(lost, "next").getState().hasCheckpoint(), "Repeated an uncertain GET");
        try (var host = new WorkflowRunner(store)) {
            var info = host.describe(lost);
            var policy = info.outstanding().getFirst().policy();
            check(info.reasons().contains("OutcomeUnknown") && policy.family().equals("http")
                    && policy.maxAttempts() == 2 && policy.delayMillis() == 9 && policy.deadline() == Long.MAX_VALUE, info);
            check(!host.publish(lost, key, command -> { throw new AssertionError(command); }), key);
            var reply = Completion.newBuilder().setOperationId(key)
                    .setValue(StateValueCodec.toProto(HttpBinding.fixture(lost, key, 10, url))).build();
            host.confirm(lost, attempt(host, lost, key), reply, "receipt", 10);
            host.confirm(lost, attempt(host, lost, key), reply, "receipt", 11);
        }
        var restored = cli(lost, "next");
        check(response.equals(StateValueCodec.fromProto(restored.getState().getResult(), null)), restored);
        check(restored.equals(cli(lost, "next")), "Changed reconciled GET after restart");
    }

    private void linkedActions() throws Throwable {
        var id = "linked-payments";
        var payments = Files.readString(Path.of("../../examples/bindings/payments.relang"));
        var checkout = """
                import * as payments from payments
                import Order, ChargeResult from payments
                fn run(): ChargeResult | Failure {
                    let a = payments.charge(Order("private-a", 1))
                    let b = payments.charge(Order("private-b", 2))
                    await a
                    await b
                }
                fn invalid(): ChargeResult | Failure {
                    await payments.chargeWithin(Order("private-c", 3), 0ms)
                }
                """;
        var bundle = new ModuleBundle("shop", Map.of("shop", checkout, "payments", payments));
        var module = Files.write(store.resolve("payments.rbc"), StepProgram.compileModule(bundle, "shop.run"));
        var invalid = Files.write(store.resolve("invalid.rbc"), StepProgram.compileModule(bundle, "shop.invalid"));
        var effects = new ArrayList<String>();
        var declined = StateValueCodec.toProto(new ReLangRecord("payments.Declined", Map.of("reason", "refused")));
        var receipt = StateValueCodec.toProto(new ReLangRecord("payments.Receipt", Map.of("id", "r1")));
        try (var host = new WorkflowRunner(store)) {
            host.setDefaultRuntime(Path.of(library));
            var local = host.start("bad-deadline", invalid, 0).response();
            check(local.getCommandsCount() == 0 && local.getState().getResult().hasFailure(), local);
            host.setDeadlines(List.of(ActionTimeout.newBuilder().setActionName("payments")
                    .setTimeoutMillis(0).build()));
            var blocked = host.start(id, module, 0).response();
            check(blocked.getState().hasStart() && blocked.getCommandsCount() == 0, blocked);
            check(host.describe(id).policy().family().equals("payments"), id);
        }
        try (var host = new WorkflowRunner(store)) {
            check(host.deliveries("bad-deadline").getFirst().publication() == Publication.LOCAL, "local");
            host.revalidatePolicy(id, List.of(ActionTimeout.newBuilder().setActionName("payments")
                    .setTimeoutMillis(Long.MAX_VALUE).setMaxAttempts(2).setDelayMillis(9).build()));
            var waiting = host.resume(id, 1).response();
            check(waiting.getCommandsCount() == 2, waiting);
            for (int i = 0; i < 2; i++) {
                var command = waiting.getCommands(i);
                var key = command.getOperationId();
                check(host.publish(id, key, sent -> effects.add(sent.getOperationId())), key);
                var reply = Completion.newBuilder().setOperationId(key).setValue(i == 0 ? receipt : declined).build();
                host.enqueue(id, reply, 10 + i);
                host.enqueue(id, reply, 10 + i);
                host.acknowledge(id, List.of(command));
            }
        }
        // Consume one already durable receipt per fresh process. Neither process can call the provider.
        var afterA = cli(id, "next");
        check(afterA.getState().hasCheckpoint() && afterA.getState().getResolutionCount() == 1, afterA);
        var description = output(id, "describe");
        var info = JSON.fromJson(description, WorkflowRunner.Description.class);
        var policy = info.outstanding().getFirst().policy();
        check(!description.contains("private-") && policy.binding().equals(PaymentBinding.VERSION)
                && policy.maxAttempts() == 2 && policy.delayMillis() == 9
                && policy.deadline() == Long.MAX_VALUE, description);
        var afterB = cli(id, "next");
        check(afterB.getState().getResult().equals(declined) && afterB.getCommandsCount() == 0, afterB);
        check(effects.equals(afterB.getState().getOperationsList().stream()
                .map(op -> op.getCommand().getOperationId()).toList()), effects);
        check(afterB.equals(cli(id, "next")), "unexpected redelivery");
    }

    public static void main(String[] args) throws Throwable {
        var host = new CheckReference(Files.createTempDirectory(Path.of("build"), "reference-"),
                Path.of(args[0], System.mapLibraryName("relang")).toString());
        var queued = Path.of("../../conformance/events/queued");
        var events = EventScenario.discover(queued.getParent());
        var ids = events.stream().map(EventScenario::id).toList();
        check(ids.containsAll(List.of("queued", "positional-await", "immediate-map")), ids);
        for (var scenario : events) host.queued(scenario);
        System.out.println("Reference runner passed event scenarios " + ids);
        host.rejectsWrongEchoReply(queued);
        host.locatedDiagnostics();
        host.boundaries();
        host.namedEntry();
        host.linkedActions();
        host.httpGet();
        host.earlyApproval();
        host.signalBudget();
        host.signalWithdrawal();
        host.signalPanic();
        host.signalReconciliation();
        host.reconciliation();
        host.fencedVerdicts();
        host.retryAfterFence();
        host.unsuccessfulRetryClosure();
        host.displacedExhaustion();
        host.lifecycle();
        host.lateBeforeAck();
        host.explicitCancellation();
        host.joinRecovery();
        host.raceRecovery();
        host.positionalCancellation();
        new CheckIdentity(host.store().resolve("identity"), host.library()).verify(args[1]);
        host.fixture("types/optional-navigation", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/optional-navigation", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("types/record-decoding", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/record-decoding", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("types/equality", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/equality", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("collections/list-access", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/list-access", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/map-access", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("collections/map-access", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("collections/json-object", LocalValue.ValueCase.JSON_TEXT);
        host.fixture("durability/product-pattern", LocalValue.ValueCase.LONG_VALUE);
        host.fixture("control/typed-match", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/typed-match", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("types/sealed-variants", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/sealed-variants", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("types/constructor-calls", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/constructor-defaults", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("primitives/numeric-casts", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/numeric-casts", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("types/ordered-pairs", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/ordered-pairs", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("primitives/safe-arithmetic", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/safe-arithmetic", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/nested", LocalValue.ValueCase.LONG_VALUE);
        host.fixture("durability/int-to-float", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/function-float", LocalValue.ValueCase.PRODUCT_VALUE);
        host.fixture("durability/list-loop", LocalValue.ValueCase.LONG_VALUE);
        host.fixture("functions/sparse-default-recovery", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("primitives/int-to-float", LocalValue.ValueCase.DOUBLE_VALUE);
        host.fixture("primitives/minimum", LocalValue.ValueCase.LONG_VALUE);
        host.fixture("primitives/minutes-separated", LocalValue.ValueCase.DURATION_MILLIS);
        host.fixture("primitives/interpolation", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("primitives/interpolation-short", LocalValue.ValueCase.STRING_VALUE);
        host.fixture("durability/interpolation", LocalValue.ValueCase.STRING_VALUE);
        System.out.println("Reference runner matched JVM steps in both event orders and passed restart checks.");
    }
}
