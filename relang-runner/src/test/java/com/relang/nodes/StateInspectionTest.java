package com.relang.nodes;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.relang.ReLangLauncher;
import com.relang.module.ModuleBundle;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class StateInspectionTest {
    @TempDir Path temp;

    private JsonObject inspect(Path path, String format, String expected, String... hidden) throws Exception {
        var stdout = temp.resolve("stdout");
        var stderr = temp.resolve("stderr");
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), ReLangLauncher.class.getName(),
                "--inspect-state", path.toString(), "--state-format", format)
                .redirectOutput(stdout.toFile()).redirectError(stderr.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Inspection timed out");
        }
        var result = Files.readString(stdout);
        var errors = Files.readString(stderr);
        for (var sentinel : hidden) {
            assertFalse(result.contains(sentinel), result);
            assertFalse(errors.contains(sentinel), errors);
        }
        assertEquals(0, process.exitValue(), errors);
        var summary = JsonParser.parseString(result).getAsJsonObject();
        assertEquals(expected, summary.get("state").getAsString());
        assertEquals(expected.equals("Failed"), summary.has("failure"));
        return summary;
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void rejectsPathsThatNormalizeToADifferentStore(String format) throws Exception {
        var a = Files.createDirectory(temp.resolve("a"));
        var b = Files.createDirectory(temp.resolve("b"));
        var link = Files.createSymbolicLink(a.resolve("link"), Files.createDirectory(b.resolve("sub")));
        for (var dir : List.of(a, b)) {
            new DurableWorker(new CheckpointStore(dir.resolve("state"), format), Source.create("relang", "42")).run(null);
        }
        var ambiguous = link.resolve("../state");
        assertTrue(Files.isSameFile(ambiguous, b.resolve("state")));
        var missing = link.resolve("../sub/state");
        assertTrue(Files.isDirectory(missing.getParent()));
        assertTrue(Files.notExists(missing.normalize().getParent()));
        for (var candidate : List.of(ambiguous, missing)) {
            assertEquals("Ambiguous checkpoint directory",
                    assertThrows(IOException.class, () -> StateInspection.read(candidate, format)).getMessage());
        }
        assertThrows(IOException.class, () -> StateInspection.read(a.resolve("state/."), format));
        assertThrows(IOException.class, () -> StateInspection.read(a.resolve("state/sub/.."), format));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void leavesRunningRootUnevaluatedAndRecognizesCancellationAndPanic(String format) throws Exception {
        var path = temp.resolve("root");
        var store = new CheckpointStore(path, format);
        var bundle = new ModuleBundle("app", Map.of("app", """
                fn main(secret: String): String {
                    request("send", secret, 1, 10s);
                    return secret;
                }
                """));
        var id = DurableWorker.start(store, bundle, "app.main", "[\"hiddenArgument\"]");
        var host = DurableWorker.open(store, bundle);
        var before = host.load().revision();
        var summary = inspect(path, format, "Running", "hiddenArgument");
        assertEquals(id, summary.get("executionId").getAsString());
        assertEquals(before.version(), summary.get("revision").getAsLong());
        assertEquals(com.relang.RuntimeIdentity.VERSION, summary.get("build").getAsString());
        var other = temp.resolve("second-root");
        DurableWorker.start(new CheckpointStore(other, format), bundle, "app.main", "[\"anotherArgument\"]");
        assertEquals(summary.get("build"), inspect(other, format, "Running", "anotherArgument").get("build"));
        assertTrue(summary.getAsJsonArray("outstanding").isEmpty());
        assertEquals(before, host.load().revision());
        assertTrue(store.commands().isEmpty());
        host.cancel(id);
        inspect(path, format, "Canceled", "hiddenArgument");

        var panic = temp.resolve("panic");
        new DurableWorker(new CheckpointStore(panic, format), Source.create("relang", "1 % 0;")).run(null);
        inspect(panic, format, "Panicked");
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void readsUncertainAttemptWithSimultaneousBlockersFromReadOnlyCopy(String format) throws Exception {
        var original = Files.createDirectory(temp.resolve("original"));
        var store = new CheckpointStore(original.resolve("state"), format);
        var trace = new ArrayList<JsonObject>();
        var host = new DurableWorker(store, Source.create("relang",
                "await request(\"hiddenName\", \"hiddenPayload\", 2, 1h);"))
                .withTrace(line -> trace.add(JsonParser.parseString(line).getAsJsonObject()));
        var start = host.run(null);
        var operation = trace.getFirst().getAsJsonArray("commands").get(0).getAsJsonObject().get("operationId");
        var sends = new ArrayList<DurableWorker.Request>();
        assertThrows(IOException.class, () -> host.dispatch(operation.getAsString(), request -> {
            sends.add(request);
            throw new IOException("lost");
        }));
        var attempt = trace.getLast().get("attemptId");
        assertEquals(sends.getFirst().attemptId(), attempt.getAsString());
        var blocked = host.suspend(start.revision().executionId(), DurableWorker.HostBlocker.InvalidPolicy);
        var copy = temp.resolve("copy");
        try (var paths = Files.walk(original)) {
            for (var path : paths.toList()) Files.copy(path, copy.resolve(original.relativize(path)));
        }
        var before = contents(copy);
        try {
            for (var path : before.keySet()) Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(
                    Files.isDirectory(path) ? "r-x------" : "r--------"));
            for (int i = 0; i < 2; i++) {
                var summary = inspect(copy.resolve("state"), format, "Suspended", "hiddenName", "hiddenPayload");
                assertEquals(blocked.revision().version(), summary.get("revision").getAsLong());
                var blockers = summary.getAsJsonArray("blockers").asList().stream().map(e -> e.getAsString()).toList();
                assertEquals(Set.of("Wait", "OutcomeUnknown", "InvalidPolicy"), Set.copyOf(blockers));
                assertEquals(operation, summary.getAsJsonArray("waitIds").get(0));
                var pending = summary.getAsJsonArray("outstanding").get(0).getAsJsonObject();
                assertEquals(operation, pending.get("operationId"));
                assertEquals("OutcomeUnknown", pending.get("status").getAsString());
                var delivery = pending.getAsJsonArray("attempts").get(0).getAsJsonObject();
                assertEquals(attempt, delivery.get("attemptId"));
                assertEquals("UNKNOWN", delivery.get("outcome").getAsString());
                assertEquals(before, contents(copy));
            }
        } finally {
            for (var path : before.keySet()) Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(
                    Files.isDirectory(path) ? "rwx------" : "rw-------"));
        }
        assertEquals(1, sends.size());
    }

    private static Map<Path, String> contents(Path root) throws IOException {
        var result = new HashMap<Path, String>();
        try (var paths = Files.walk(root)) {
            for (var path : paths.toList()) result.put(path, Files.isDirectory(path) ? "directory"
                    : java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(path)));
        }
        return result;
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void onlyRootFailureExposesCategoryAndIdentity(String format) throws Exception {
        for (var nested : List.of(false, true)) {
            var path = temp.resolve("result-" + nested);
            var store = new CheckpointStore(path, format);
            var source = Source.create("relang", """
                    let a = request("privateAction", "privatePayload", 1, 1h);
                    let b = request("otherAction", "otherPayload", 1, 1h);
                    let answer: String | Failure = await (a or b);
                    """ + (nested ? "[answer]" : "answer"));
            var host = new DurableWorker(store, source, ResumableState.DEFAULT_BINDINGS, () -> 1000, ignored -> {});
            var execution = host.run(null).revision().executionId();
            var causes = new ArrayList<String>();
            for (var command : store.commands()) {
                host.dispatch(command.command().operationId(), request -> {
                    var failure = ReLangFailure.host(execution, request.operationId(), 1000, request.name(),
                            causes.isEmpty() ? "hiddenMessage" : "otherCause");
                    causes.add(failure.id());
                    return failure;
                });
            }
            var value = host.load().state().terminalResult();
            var root = assertInstanceOf(ReLangFailure.class, nested ? ((ReLangList) value).elements().getFirst() : value);
            var summary = inspect(path, format, nested ? "Completed" : "Failed", "privateAction", "privatePayload",
                    "otherAction", "otherPayload", "hiddenMessage", "otherCause", causes.get(0), causes.get(1));
            if (nested) {
                assertFalse(summary.toString().contains(root.id()));
            } else {
                var failure = summary.getAsJsonObject("failure");
                assertEquals(Set.of("category", "id"), failure.keySet());
                assertEquals("OrFailed", failure.get("category").getAsString());
                assertEquals(root.id(), failure.get("id").getAsString());
            }
        }
    }
}
