package com.relang;

import com.google.gson.JsonParser;
import com.relang.conformance.CliEvents;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.CheckpointStore;
import com.relang.nodes.DurableWorker;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.ReLangBytes;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.ResumableState;
import com.relang.nodes.StateInspection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ModuleLauncherTest {
    @TempDir Path root;

    @Test
    void cliAcceptsAndMatchesInSeparateProcesses() throws Exception {
        var file = Path.of("../examples/signals/approval.relang").toAbsolutePath().normalize();
        var state = root.resolve("state");
        var store = new CheckpointStore(state, "json");
        launch(75, file, "--entry", "approval.decide", "--input", CliEvents.START, "--state-out", state.toString());
        var waiting = store.read();
        var receive = waiting.state().getAwaitableTable().getAll().values().stream()
                .filter(h -> h.operation().name().equals("Approval")).findFirst().orElseThrow().getId();
        var accepted = CliEvents.envelope(CliEvents.EXECUTION, "accept", 1100, "SignalAccepted");
        accepted.addProperty("signalId", "ticket");
        accepted.addProperty("signalType", "Approval");
        accepted.add("value", JsonParser.parseString("""
                {"$type":"Approval","approved":true,"reviewer":"Sam"}
                """));
        var trace = launch(75, file, "--entry", "approval.decide", "--state-in", state.toString(),
                "--state-out", state.toString(), "--event", accepted.toString(), "--trace");
        assertTrue(trace.contains("SignalAccepted"), trace);
        var saved = store.read();
        assertEquals("", saved.state().toProto().getSignals(0).getConsumedBy());
        assertEquals(waiting.state().getAwaitedHandleId(), saved.state().getAwaitedHandleId());
        launch(75, file, "--entry", "approval.decide", "--state-in", state.toString(),
                "--state-out", state.toString(), "--event", CliEvents.RESUME);
        assertEquals(saved.revision(), store.read().revision());

        var match = CliEvents.envelope(CliEvents.EXECUTION, "match", 2100, "SignalMatched");
        match.addProperty("operationId", receive);
        match.addProperty("signalId", "ticket");
        var event = Files.writeString(root.resolve("match.json"), match.toString());
        var result = launch(0, file, "--entry", "approval.decide", "--state-in", state.toString(),
                "--state-out", state.toString(), "--event", event.toString(), "--trace");
        assertTrue(result.contains("SignalMatched"), result);
        assertEquals("approved", store.read().state().terminalResult());
        assertEquals(receive, store.read().state().toProto().getSignals(0).getConsumedBy());
    }

    @Test
    void unrelatedHttpModuleRetainsLocalRecordTags() throws Exception {
        var file = Files.writeString(root.resolve("http.relang"), """
                // boundAction("http.get", url) in a comment does not install an adapter.
                type Item { price: Int }
                fn total(item: Item): Int = item.price
                """);
        assertResult(3, launch(0, file, "--entry", "http.total", "--args", "[{\"$type\":\"Item\",\"price\":3}]"));
    }

    @Test
    void cliRejectsIncorrectHttpArgumentAtCallSiteBeforeStarting() throws Exception {
        var examples = Path.of("../examples/bindings");
        Files.copy(examples.resolve("http.relang"), root.resolve("http.relang"));
        var fetch = Files.readString(examples.resolve("fetch.relang")).replace("get(url)", "get(42)");
        var file = Files.writeString(root.resolve("fetch.relang"), fetch);
        var diagnostic = launch(1, file, "--entry", "fetch.load", "--args", "[\"https://example.test/ok\"]",
                "--state-out", root.resolve("state").toString());
        assertTrue(diagnostic.contains("RL2001"), diagnostic);
        assertTrue(diagnostic.contains("String"), diagnostic);
        assertFalse(Files.exists(root.resolve("state.inbox")));
        assertFalse(Files.exists(root.resolve("state")));
    }

    @ParameterizedTest @CsvSource({"json,true", "json,false", "protobuf,true", "protobuf,false"})
    void cliBindsConfirmedHttpRepliesAcrossProcesses(String format, boolean success) throws Exception {
        var examples = Path.of("../examples/bindings").toAbsolutePath().normalize();
        var file = examples.resolve("fetch.relang");
        var path = root.resolve("state");
        var args = "[\"https://example.test/ok\"]";
        launch(75, file, "--entry", "fetch.load", "--args", args, "--state-format", format,
                "--state-out", path.toString(), "--input", CliEvents.START);
        var source = ModuleLaunch.prepare(ModuleBundle.load(examples, file, Map.of()), "fetch.load", args);
        var worker = new DurableWorker(new CheckpointStore(path, format), source,
                ResumableState.DEFAULT_BINDINGS, () -> 1100, ignored -> {});
        var id = worker.load().state().getAwaitedHandleId();
        assertThrows(IOException.class, () -> worker.dispatch(id, request -> { throw new IOException("lost"); }));
        var attempt = worker.load().state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var event = CliEvents.envelope(CliEvents.EXECUTION, "reply", 1200, "Confirmed");
        event.addProperty("operationId", id);
        event.addProperty("attemptId", attempt);
        if (success) {
            event.add("value", JsonParser.parseString("""
                    {"$type":"http.HttpResponse","status":200,"statusText":"OK",
                     "headers":{"$type":"$json","value":"{}"},"body":{"$type":"$bytes","value":"aGVsbG8="}}
                    """));
        } else {
            event.addProperty("reason", "truncated response");
        }
        event.addProperty("receipt", "provider evidence");
        var options = new String[]{"--entry", "fetch.load", "--args", args, "--state-format", format,
                "--state-in", path.toString(), "--state-out", path.toString(), "--event", event.toString()};
        launch(0, file, options);
        var done = worker.load();
        if (success) {
            var response = assertInstanceOf(ReLangRecord.class, done.state().terminalResult());
            assertEquals("http.HttpResponse", response.getTypeName());
            var body = assertInstanceOf(ReLangBytes.class, response.getField("body"));
            assertEquals("hello", new String(body.getData(), java.nio.charset.StandardCharsets.UTF_8));
        } else {
            var failure = assertInstanceOf(ReLangFailure.class, done.state().terminalResult());
            assertEquals("http", failure.member("actionType"));
            var error = assertInstanceOf(ReLangRecord.class, failure.member("actionError"));
            assertEquals("InvalidResponse", error.getTypeName());
            assertEquals("truncated response", error.getField("message"));
        }
        launch(0, file, options);
        assertEquals(done.revision(), worker.load().revision());
    }

    @Test
    void reloadsPaymentSignatureAndRejectsAnUnchangedCallerBeforeDispatch() throws Exception {
        var binding = Files.copy(Path.of("../examples/bindings/payments.relang"), root.resolve("payments.relang"));
        var file = Files.writeString(root.resolve("send.relang"), """
                import * as payments from payments
                import AccountId, ChargeResult from payments
                fn main(): ChargeResult | Failure {
                    let a = AccountId("first")
                    let b = AccountId("last")
                    await payments.transfer(a, 2, b)
                }
                """);
        var path = root.resolve("state");
        var log = launch(75, file, "--state-out", path.toString());
        assertTrue(log.contains("RL2023"), log);
        assertTrue(log.contains("recipient: b"), log);
        var table = new CheckpointStore(path, "json").read().state().getAwaitableTable();
        assertEquals(1, table.getAll().size());
        var op = table.getAll().values().iterator().next().operation();
        assertEquals("payments.transfer", op.name());
        var transfer = (ReLangRecord) op.argument();
        assertEquals("first", ((ReLangRecord) transfer.getField("sender")).getField("id"));
        assertEquals(2L, transfer.getField("amount"));
        assertEquals("last", ((ReLangRecord) transfer.getField("recipient")).getField("id"));
        Files.writeString(binding, Files.readString(binding).replace("recipient: AccountId", "recipient: PaymentId"));
        var other = root.resolve("rejected");
        var error = launch(1, file, "--state-out", other.toString());
        assertTrue(error.contains("PaymentId"), error);
        assertFalse(error.contains("recipient: b"), error);
        assertFalse(Files.exists(other));
        assertFalse(Files.exists(root.resolve("rejected.inbox")));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void tracesAndConfirmsLinkedProviderFailureExactlyOnce(String format) throws Exception {
        var examples = Path.of("../examples/bindings").toAbsolutePath().normalize();
        var file = examples.resolve("checkout.relang");
        var path = root.resolve("state");
        var args = """
                [{"$type":"payments.Order","id":"private-order","total":5}]""";
        var start = launch(75, file, "--entry", "checkout.process", "--args", args, "--state-format", format,
                "--state-out", path.toString(), "--input", CliEvents.START, "--trace");
        var trace = JsonParser.parseString(start.lines().filter(line -> line.startsWith("{")).findFirst().orElseThrow())
                .getAsJsonObject().getAsJsonArray("commands").get(0).getAsJsonObject();
        assertFalse(start.contains("private-order"), start);
        assertEquals("payments.charge", trace.get("action").getAsString());
        var operation = trace.get("operationId").getAsString();
        var store = new CheckpointStore(path, format);
        var launch = ModuleLaunch.prepare(ModuleBundle.load(examples, file, Map.of()), "checkout.process", args);
        var worker = new DurableWorker(store, launch, ResumableState.DEFAULT_BINDINGS, () -> 1100, ignored -> {});
        assertThrows(IOException.class, () -> worker.dispatch(operation, request -> { throw new IOException("lost"); }));
        var summary = StateInspection.read(path, format);
        assertFalse(summary.contains("private-order"));
        var work = JsonParser.parseString(summary).getAsJsonObject().getAsJsonArray("outstanding").get(0).getAsJsonObject();
        assertEquals(operation, work.get("operationId").getAsString());
        assertEquals(trace.get("deadline"), work.get("deadline"));
        assertEquals("OutcomeUnknown", work.get("status").getAsString());
        var reply = CliEvents.envelope(CliEvents.EXECUTION, "provider", 1200, "Confirmed");
        reply.addProperty("operationId", operation);
        reply.add("attemptId", work.getAsJsonArray("attempts").get(0).getAsJsonObject().get("attemptId"));
        reply.addProperty("reason", "provider-offline");
        reply.addProperty("receipt", "private-receipt");
        var options = new String[]{"--entry", "checkout.process", "--args", args, "--state-format", format,
                "--state-in", path.toString(), "--state-out", path.toString(), "--event", reply.toString(), "--trace"};
        launch(0, file, options);
        var done = worker.load();
        var failure = (ReLangFailure) done.state().terminalResult();
        assertEquals("payments", failure.member("actionType"));
        assertEquals("ProviderUnavailable", ((ReLangRecord) failure.member("actionError")).getTypeName());
        assertTrue(launch(0, file, options).contains("duplicate"));
        assertEquals(done.revision(), worker.load().revision());
        assertFalse(StateInspection.read(path, format).contains("private-receipt"));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void rejectsRawNumbersBeforeCreatingANamedRoot(String format) throws Exception {
        var path = root.resolve("state");
        var profile = IntegerLimits.defaults().toBuilder().setNumericInputBytes(1).setMagnitudeBits(3).build();
        var store = new CheckpointStore(path, format, ignored -> {}, profile);
        var bundle = new ModuleBundle("app", Map.of("app", "fn main(n: Int): Int = n"));
        for (var input : List.of("[12]", "[8]")) {
            var failure = assertThrows(IntegerLimits.Breach.class,
                    () -> DurableWorker.start(store, bundle, "app.main", input));
            var expected = input.equals("[12]") ? IntegerLimits.diagnostic("input", 1, "arguments[0]", "reject")
                    : IntegerLimits.diagnostic("bits", 3, "arguments[0]", "reject");
            assertEquals(expected, failure.diagnostic());
            assertFalse(Files.exists(path));
            assertFalse(Files.exists(root.resolve("state.inbox")));
        }
        var execution = DurableWorker.start(store, bundle, "app.main", "[7]");
        assertEquals(execution, store.read().revision().executionId());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void validatesImportedProductShapeBeforeCreatingANamedRoot(String format) throws Exception {
        var path = root.resolve("state");
        var store = new CheckpointStore(path, format, ignored -> {}, IntegerLimits.defaults());
        var bundle = new ModuleBundle("app", Map.of(
                "pairs", "type Pair = Int & Int?",
                "app", """
                        import Pair as Line from pairs
                        fn main(row: Line & Int): Int {
                            let ((x & y) & z) = row;
                            return x + z
                        }
                        """));
        var pair = "{\"$type\":\"$product\",\"value\":%s}";
        for (var input : List.of("[1,null,3]", "[1," + pair.formatted("[2,3]") + "]",
                "[" + pair.formatted("[null,2]") + ",3]")) {
            var args = "[" + pair.formatted(input) + "]";
            assertThrows(IllegalArgumentException.class, () -> DurableWorker.start(store, bundle, "app.main", args));
            assertFalse(Files.exists(path));
            assertFalse(Files.exists(root.resolve("state.inbox")));
        }
        var valid = "[" + pair.formatted("[" + pair.formatted("[1,null]") + ",3]") + "]";
        var execution = DurableWorker.start(store, bundle, "app.main", valid);
        assertEquals(execution, store.read().revision().executionId());
    }

    @Test
    void resolvesDefaultAndQualifiedEntries() throws Exception {
        var file = Files.writeString(Files.createDirectory(root.resolve("shop")).resolve("orders.relang"), """
                const N = 3
                fn main(): Int = 1
                fn total(): Int = N
                """);
        assertResult(1, launch(0, file));
        assertResult(3, launch(0, file, "--root", root.toString(), "--entry", "shop.orders.total"));
        launch(1, file, "--entry", "shop.orders.total");
        launch(1, file, "--root", root.toString(), "--entry", "shop.orders.missing");
        launch(1, file, "--entry");
        launch(1, file, "--args", "--state-in", "missing");
        launch(1, file, "--root", Files.createDirectory(root.resolve("outside")).toString());
        launch(1, Files.move(file, root.resolve("bad-name.relang")));
    }

    @Test
    void resumeRequiresTheSameTransitiveImportsAndPreservesTheirSources() throws Exception {
        var orders = Files.writeString(root.resolve("orders.relang"), """
                import * as Catalog from catalog
                fn main(): Int = Catalog.cost() + 1
                """);
        Files.writeString(root.resolve("catalog.relang"), "export price as cost from shop.items");
        var items = Files.writeString(Files.createDirectory(root.resolve("shop")).resolve("items.relang"),
                "fn price(): Int { await timer(0ms); 41 }");
        var original = Files.readString(items);
        var alias = Files.createLink(root.resolve("alias"), items);
        for (var output : List.of(items, alias)) {
            launch(1, orders, "--state-out", output.toString());
            assertEquals(original, Files.readString(items));
        }
        var state = root.resolve("state.json");
        var copy = root.resolve("copy.json");
        launch(75, orders, "--state-out", state.toString());
        var bytes = Files.readAllBytes(state);
        Files.writeString(items, original.replace("41", "40"));
        var rejected = launch(1, orders, "--state-in", state.toString(), "--state-out", copy.toString());
        assertTrue(rejected.contains("[RL3006] IncompatibleCode"), rejected);
        assertFalse(Files.exists(copy));
        var inPlace = launch(1, orders, "--state-in", state.toString(), "--state-out", state.toString());
        assertTrue(inPlace.contains("[RL3006]"), inPlace);
        assertArrayEquals(bytes, Files.readAllBytes(state));
        Files.writeString(items, original);
        Files.writeString(root.resolve("unrelated.relang"), "invalid but not imported");
        assertResult(42, launch(0, orders, "--state-in", state.toString(), "--state-out", state.toString()));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresTheQualifiedVariantBehindAnImportedConstructorAlias(String format) throws Exception {
        Files.writeString(root.resolve("left.relang"), """
                type S = A | B
                type A {}
                type B { n: Int }
                """);
        var main = Files.writeString(root.resolve("main.relang"), """
                import S, B as Item from left
                fn main(): S {
                    let saved: S = Item(42);
                    await timer(0ms);
                    return saved
                }
                """);
        var state = root.resolve("state").toString();
        launch(75, main, "--state-format", format, "--state-out", state);
        var output = launch(0, main, "--state-format", format, "--state-in", state, "--state-out", state);
        assertTrue(output.lines().anyMatch("Result: left.B { n: 42 }"::equals), output);
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void checksOriginalBuildBeforeLinkingChangedSignatures(String format) throws Exception {
        var main = Files.writeString(root.resolve("main.relang"), "import read from lib\nfn main(): Int = read(42)");
        var lib = Files.writeString(root.resolve("lib.relang"), "fn read(x: Int): Int { await timer(0ms); x }");
        var original = Files.readString(lib);
        var state = root.resolve("state");
        var copy = root.resolve("copy");
        launch(75, main, "--state-format", format, "--state-out", state.toString());
        var bytes = Files.readAllBytes(state);
        Files.writeString(lib, "fn read(x: Float): Int = 0");
        var error = launch(1, main, "--state-format", format, "--state-in", state.toString(), "--state-out", copy.toString());
        assertTrue(error.contains("[RL3006] IncompatibleCode"), error);
        assertFalse(Files.exists(copy));
        assertArrayEquals(bytes, Files.readAllBytes(state));
        Files.writeString(lib, original);
        assertResult(42, launch(0, main, "--state-format", format, "--state-in", state.toString(), "--state-out", state.toString()));
    }

    @Test
    void rejectsWrongTagsAndUnsafeSignaturesBeforePublishing() throws Exception {
        var file = Files.writeString(root.resolve("orders.relang"), """
                fn total(n: Int, price: Float): Int { await timer(0ms); n }
                fn handles(xs: [*Int]): Int { await timer(0ms); 3 }
                fn mixed(x: Int | *Int): Int { await timer(0ms); 3 }
                """);
        var state = root.resolve("state.json");
        for (var values : List.of("[42.0,42.0]", "[42,42]", "[null,42.0]", "[]", "not-json")) {
            launch(1, file, "--entry", "orders.total", "--args", values, "--state-out", state.toString());
            assertFalse(Files.exists(state));
        }
        launch(1, file, "--entry", "orders.handles", "--args", "[[]]", "--state-out", state.toString());
        launch(1, file, "--entry", "orders.mixed", "--args", "[42]", "--state-out", state.toString());
        assertFalse(Files.exists(state));
        launch(75, file, "--entry", "orders.total", "--args", "[42,42.0]", "--state-out", state.toString());
    }

    @Test
    void verifiesEntryAndInputsBeforeResumingOrCopyingState() throws Exception {
        var file = Files.writeString(root.resolve("orders.relang"), """
                fn total(n: Int): Int { await timer(0ms); n + 1 }
                fn other(n: Int): Int { await timer(0ms); n + 2 }
                """);
        var state = root.resolve("state.json");
        var copy = root.resolve("copy.json");
        launch(75, file, "--entry", "orders.total", "--args", "[41]", "--state-out", state.toString());
        var bytes = Files.readAllBytes(state);
        launch(1, file, "--entry", "orders.total", "--args", "[40]", "--state-in", state.toString(),
                "--state-out", copy.toString());
        assertFalse(Files.exists(copy));
        launch(1, file, "--entry", "orders.other", "--args", "[41]", "--state-in", state.toString(),
                "--state-out", state.toString());
        assertArrayEquals(bytes, Files.readAllBytes(state));
        assertResult(42, launch(0, file, "--entry", "orders.total", "--args", "[41]", "--state-in", state.toString(),
                "--state-out", state.toString()));
    }

    @Test
    void stateOutputPreservesSourcesAndLinksOnStartAndResume() throws Exception {
        var file = Files.writeString(root.resolve("orders.relang"), "fn main(): Int { await timer(0ms); 3 }");
        var original = Files.readAllBytes(file);
        var dangling = Files.createSymbolicLink(root.resolve("dangling"), root.resolve("missing"));
        var state = root.resolve("orders.json");
        var alias = Files.createSymbolicLink(root.resolve("alias"), state);
        launch(1, file, "--state-out", file.toString());
        launch(1, file, "--state-out", dangling.toString());
        launch(75, file, "--state-out", state.toString());
        var snapshot = Files.readAllBytes(state);
        for (var output : List.of(file, dangling, alias)) {
            launch(1, file, "--state-in", state.toString(), "--state-out", output.toString());
        }
        launch(1, file, "--state-in", alias.toString(), "--state-out", alias.toString());
        assertTrue(Files.isSymbolicLink(alias));
        assertTrue(Files.isSymbolicLink(dangling));
        assertArrayEquals(snapshot, Files.readAllBytes(state));
        assertArrayEquals(original, Files.readAllBytes(file));
    }

    @Test
    void moduleOptionsCannotSilentlyRunScripts() throws Exception {
        var file = Files.writeString(root.resolve("script.re"), "1 + 2");
        assertResult(3, launch(0, file));
        launch(1, file, "--entry", "script.main");
        launch(1, file, "--args", "[]");
        launch(1, file, "--root", root.toString());
    }

    private static void assertResult(int expected, String output) {
        assertTrue(output.lines().anyMatch(("Result: " + expected)::equals), output);
    }

    private String launch(int expected, Path file, String... options) throws Exception {
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), ReLangLauncher.class.getName()));
        var args = List.of(options);
        if (args.contains("--state-out") && !args.contains("--input") && !args.contains("--event")) {
            if (args.contains("--state-in")) {
                var format = args.contains("--state-format") ? args.get(args.indexOf("--state-format") + 1) : "json";
                var path = Path.of(args.get(args.indexOf("--state-in") + 1));
                var state = new CheckpointStore(path.toRealPath(), format).read().state();
                command.addAll(List.of("--event", CliEvents.fire(state.getAwaitedHandleId(), 2000, "timer")));
            } else {
                command.addAll(List.of("--input", CliEvents.START));
            }
        }
        command.addAll(args);
        command.add(file.toString());
        var log = root.resolve("launcher.log");
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("CLI timed out");
        }
        var output = Files.readString(log);
        assertEquals(expected, process.exitValue(), output);
        assertFalse(output.contains("Exception in thread"), output);
        return output;
    }
}
