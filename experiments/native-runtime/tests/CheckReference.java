import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.Strictness;
import com.google.protobuf.TextFormat;
import com.relang.bytecode.StepProgram;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.nodes.ReLangDuration;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** Run the public CLI in a new JVM after each commit and compare its state to the JVM step API. */
public record CheckReference(Path store, String library) {
    private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();

    record Expected(String result, int suspensions, List<JsonElement> warnings) {}
    record Scenario(List<Long> initial, List<List<Event>> orders) {}
    record Event(long deliver, List<Long> pending, Long result) {}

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

    private static Scenario scenario(Path file) throws Exception {
        var scenario = read(file, Scenario.class);
        var orders = scenario.orders();
        check(scenario.initial().size() == 2 && orders.size() == 2, file);
        for (var events : orders) {
            check(events.size() == 3, file);
            for (int i = 0; i < events.size(); i++) {
                var event = events.get(i);
                boolean terminal = i == events.size() - 1;
                check(event.pending().isEmpty() == terminal && (event.result() != null) == terminal, event);
            }
        }
        var firstReplies = Set.of(orders.getFirst().getFirst().deliver(), orders.getLast().getFirst().deliver());
        check(firstReplies.equals(Set.copyOf(scenario.initial())), file);
        return scenario;
    }

    private StepResponse cli(String id, String... args) throws Exception {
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
        var builder = StepResponse.newBuilder();
        TextFormat.getParser().merge(Files.readString(output), builder);
        return builder.build();
    }

    private static void pending(StepResponse response, List<Long> expected) {
        var values = response.getCommandsList().stream().map(command -> {
            check(command.getAction().equals("echo") && command.getArgument().hasLongValue(), command);
            return command.getArgument().getLongValue();
        }).toList();
        check(values.equals(expected), response);
    }

    private void queued(Path directory) throws Exception {
        var scenario = scenario(directory.resolve("scenario.json"));
        int order = 0;
        for (var events : scenario.orders()) {
            var id = "queued-" + order++;
            var current = cli(id, "start", directory.resolve("program.re").toString(), library);
            var program = StepProgram.load(new WorkflowStore(store).verifiedModule(current.getState().getModuleId()));
            var jvm = program.step(StepRequest.newBuilder().setStart(id).build());
            check(current.equals(jvm), current);
            pending(current, scenario.initial());
            for (var event : events) {
                var command = current.getCommandsList().stream()
                        .filter(c -> c.getArgument().getLongValue() == event.deliver()).findFirst().orElseThrow();
                var reply = Completion.newBuilder().setOperationId(command.getOperationId()).setValue(command.getArgument());
                jvm = program.step(StepRequest.newBuilder().setState(jvm.getState()).setCompletion(reply).build());
                current = cli(id, "next", command.getOperationId());
                check(jvm.getState().equals(current.getState()), current);
                pending(current, event.pending());
                check(current.getState().hasResult() == (event.result() != null), current);
                if (event.result() != null) {
                    var expected = LocalValue.newBuilder().setLongValue(event.result()).build();
                    check(current.getState().getResult().equals(expected), current);
                }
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
            } catch (Runner.Rejection expected) {
                check(expected.code == -4 && expected.getMessage().contains("Int | Failure, got Float"), expected);
                check(before.equals(host.read(id).response()), "Rejected reply changed the committed state or outbox");
            }
        }
        pending(cli(id, "next", action.getOperationId()), List.of(5L, 700L));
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
            check(current.getState().hasCheckpoint() && current.getCommandsCount() == 0, current);
            current = cli(id, "resume");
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
            case PRODUCT_VALUE -> result.getProductValue().getComponentsList().stream().map(component -> {
                check(component.hasDoubleValue(), component);
                return Double.toString(component.getDoubleValue());
            }).collect(Collectors.joining(" & ", "(", ")"));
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
        try {
            start("zero", Files.readString(Path.of("../../conformance/diagnostics/divide-zero/program.re")));
            throw new AssertionError("Native step returned a result for integer division by zero");
        } catch (Runner.Rejection expected) {
            check(expected.code == -4 && expected.getMessage().contains("error[RL3001]"), expected);
            check(expected.getMessage().contains("module.re:2:13\n"), expected);
            check(expected.getMessage().contains("  | " + " ".repeat(12) + "^^^^^\n"), expected);
            new WorkflowStore(store).requireNew("zero");
        }
        var pending = start("zero-reply", "let n = await dispatch(\"echo\", 0);\r\n(1 / n);");
        pending(pending, List.of(0L));
        try {
            next("zero-reply");
            throw new AssertionError("Native step accepted a zero divisor after restart");
        } catch (Runner.Rejection expected) {
            check(expected.code == -4 && expected.getMessage().contains("error[RL3001]"), expected);
            check(expected.getMessage().contains("module.re:2:2\n"), expected);
            check(cli("zero-reply", "status").equals(pending), "Failed step changed the committed outbox");
        }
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
        try {
            start("minute-timer", "await timer(1m);");
            throw new AssertionError("Step protocol accepted a managed timer");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("requires a durable worker"), expected);
            new WorkflowStore(store).requireNew("minute-timer");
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
        check(next("failure").getState().getResult().getFailureMessage().equals("offline"), "failure");
        start("late", "let a = dispatch(\"echo\", 1); let b = dispatch(\"echo\", 2); await a;");
        var done = next("late");
        check(done.getState().getResult().getLongValue() == 1 && done.getCommandsCount() == 1, done);
        check(next("late").equals(done), "late delivery");
        start("sequence", "let x = await dispatch(\"echo\", 2); await dispatch(\"echo\", x + 3);");
        pending(next("sequence"), List.of(5L));
        check(next("sequence").getState().getResult().getLongValue() == 5, "sequence");
        var paused = start("paused", "checkpoint; 9;");
        check(next("paused").equals(paused), paused);
        check(cli("paused", "resume").getState().getResult().getLongValue() == 9, "resume");
    }

    private void namedEntry() throws Throwable {
        var file = store.resolve("orders.relang");
        var prices = Files.writeString(store.resolve("prices.relang"), """
                private fn load(x: Int): Int { checkpoint; x + 2 }
                fn add(x: Int): Int = load(x)
                """);
        var taxes = Files.writeString(store.resolve("taxes.relang"), """
                private fn load(): Int { checkpoint; 3 }
                fn amount(): Int = load()
                """);
        Files.writeString(file, """
                import add from prices
                import amount from taxes
                fn total(x: Int): Int = add(x) + amount()
                fn log(x: Float): Float { return await dispatch("echo", x); }
                """);
        var path = file.toString();
        var root = store.toString();
        var pending = cli("orders", "start", path, library, root, "orders.total", "[37]");
        check(pending.getState().hasCheckpoint() && pending.getCommandsCount() == 0, pending);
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
        Files.delete(file);
        Files.delete(prices);
        Files.delete(taxes);
        var second = cli("orders", "resume");
        check(second.getState().hasCheckpoint() && second.getCommandsCount() == 0, second);
        check(cli("orders", "resume").getState().getResult().getLongValue() == 42, pending);
        check(cli("decimal", "next").getState().getResult().getDoubleValue() == 42.0, echo);
    }

    public static void main(String[] args) throws Throwable {
        var host = new CheckReference(Files.createTempDirectory(Path.of("build"), "reference-"),
                Path.of(args[0], System.mapLibraryName("relang")).toString());
        var queued = Path.of("../../conformance/events/queued");
        host.queued(queued);
        host.rejectsWrongEchoReply(queued);
        host.locatedDiagnostics();
        host.boundaries();
        host.namedEntry();
        new CheckIdentity(host.store().resolve("identity"), host.library()).verify(args[1]);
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
