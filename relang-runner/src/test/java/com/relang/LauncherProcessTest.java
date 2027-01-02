package com.relang;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.relang.bytecode.StepWire;
import com.relang.conformance.CliEvents;
import com.relang.conformance.EventScenario;
import com.relang.execution.ExecutionProtocol;
import com.relang.launcher.LaunchOptions;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.CheckpointStore;
import com.relang.nodes.DurableWorker;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.StateValueCodec;
import com.relang.nodes.SuspendedResult;
import com.relang.nodes.ResumableState;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.StepProtos.StepRequest;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class LauncherProcessTest {
    @TempDir Path temp;

    @Test
    void explicitEventRequiredOnLoad() throws Exception {
        var file = Files.writeString(temp.resolve("due.re"), "await timer(0ms); 42");
        var checkpoint = temp.resolve("due.pb");
        var store = new CheckpointStore(checkpoint, "protobuf");
        new DurableWorker(store, Source.newBuilder("relang", file.toFile()).build()).run(null);
        var before = Files.readAllBytes(checkpoint);
        var journal = Files.readAllBytes(temp.resolve("due.pb.inbox"));
        var lock = temp.resolve("due.pb.lock");
        Files.delete(lock);
        var path = checkpoint.toString();
        for (var args : List.of(List.of("--state-in", path), List.of("--state-in", path, "--state-out", path, "--trace"))) {
            var output = launch(1, file, args.toArray(String[]::new));
            assertTrue(output.contains("--event"), output);
            assertFalse(output.contains("Result:") || output.contains("TimerFired"), output);
            assertFalse(Files.exists(lock));
            assertArrayEquals(before, Files.readAllBytes(checkpoint));
            assertArrayEquals(journal, Files.readAllBytes(temp.resolve("due.pb.inbox")));
        }
    }

    @Test
    void explicitEventOptionsMustBeUnambiguous() {
        var usage = assertThrows(IllegalArgumentException.class,
                () -> LaunchOptions.parse(new String[]{"--state-in", "x"}, true));
        assertTrue(usage.getMessage().contains("relang --inspect-state"));
        for (var args : List.of(
                List.of("--state-out", "run"),
                List.of("--state-out", "first", "--state-out", "second", "--input", "a"),
                List.of("--state-in", "a", "--state-in", "b", "--state-out", "b", "--event", "e"),
                List.of("--state-format", "json", "--state-format", "protobuf"),
                List.of("--args", "[1]", "--args", "[2]"),
                List.of("--input", "a", "--input", "b", "--state-out", "run"),
                List.of("--event", "a", "--event", "b", "--state-in", "run", "--state-out", "run"),
                List.of("--input", "a", "--event", "b", "--state-in", "run", "--state-out", "run"),
                List.of("--input", "a", "--state-in", "run", "--state-out", "run"),
                List.of("--event", "a", "--state-out", "run"))) {
            assertThrows(IllegalArgumentException.class, () -> LaunchOptions.parse(args.toArray(String[]::new), true));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void explicitEventResolvesOnlyTheNamedTimer(String format) throws Exception {
        var file = Files.writeString(temp.resolve("timers.re"), """
                fn value(): Int { await (timer(1s) and timer(1s)); 2 }
                40 + value();
                """);
        var checkpoint = temp.resolve("state");
        var path = checkpoint.toString();
        var store = new CheckpointStore(checkpoint, format);
        var start = Files.writeString(temp.resolve("start.json"), CliEvents.START);
        var log = launch(75, file, "--input", start.toString(), "--trace", "--state-format", format, "--state-out", path);
        var commands = JsonParser.parseString(log.lines().filter(line -> line.startsWith("{"))
                .findFirst().orElseThrow()).getAsJsonObject().getAsJsonArray("commands");
        assertEquals(2, commands.size());
        var first = commands.get(0).getAsJsonObject().get("operationId").getAsString();
        var second = commands.get(1).getAsJsonObject().get("operationId").getAsString();
        assertEquals(2000, commands.get(1).getAsJsonObject().get("deadline").getAsLong());
        var initial = store.read().revision();
        var event = CliEvents.fire(second, 2000, "second");
        for (var invalid : List.of(CliEvents.fire(second, 1999, "early"), CliEvents.fire("unknown", 2000, "bad"),
                event.replace(CliEvents.EXECUTION, "other"), "{malformed", "absent.json")) {
            launch(1, file, "--state-format", format, "--state-in", path, "--event", invalid, "--state-out", path);
            assertEquals(initial, store.read().revision());
        }
        launch(75, file, "--state-format", format, "--state-in", path, "--event", CliEvents.RESUME, "--state-out", path);
        assertEquals(initial, store.read().revision());
        var delivery = Files.writeString(temp.resolve("timer.json"), event);
        launch(75, file, "--state-format", format, "--state-in", path, "--event", delivery.toString(), "--state-out", path);
        var partial = store.read();
        assertEquals(2, partial.revision().version());
        assertTrue(partial.state().getAwaitableTable().get(first).isPending());
        assertFalse(partial.state().getAwaitableTable().get(second).isPending());
        var retry = launch(75, file, "--state-format", format, "--state-in", path, "--event", event, "--state-out", path, "--trace");
        assertTrue(retry.contains("duplicate"), retry);
        launch(1, file, "--state-format", format, "--state-in", path, "--event",
                CliEvents.fire(first, 2000, "second"), "--state-out", path);
        assertEquals(partial.revision(), store.read().revision());
        var result = launch(0, file, "--state-format", format, "--state-in", path, "--event",
                CliEvents.fire(first, 2500, "first"), "--state-out", path);
        assertTrue(result.contains("Result: 42"), result);
        assertEquals(3, store.read().revision().version());
    }

    @Test
    void explicitEventDeferredStartWaitsForResume() throws Exception {
        var file = Files.writeString(temp.resolve("orders.relang"), "fn main(x: Int): Int = x + 1");
        var path = temp.resolve("orders.pb");
        var start = CliEvents.envelope(CliEvents.EXECUTION, "created", 1000, "Start");
        start.addProperty("deferred", true);
        launch(75, file, "--input", start.toString(), "--args", "[41]", "--state-out", path.toString());
        var store = new CheckpointStore(path, "protobuf");
        var retry = launch(75, file, "--input", start.toString(), "--args", "[41]", "--state-out", path.toString(), "--trace");
        assertTrue(retry.contains("duplicate"), retry);
        assertEquals(1, store.read().revision().version());
        var result = launch(0, file, "--state-in", path.toString(), "--args", "[41]", "--state-out", path.toString(),
                "--event", CliEvents.RESUME);
        assertTrue(result.contains("Result: 42"), result);
        assertEquals(2, store.read().revision().version());
    }

    @Test
    void explicitEventStartRetryRecoversMissedTimerTrace() throws Exception {
        var file = Files.writeString(temp.resolve("due.re"), "await timer(1s); 42");
        var path = temp.resolve("saved.pb");
        var id = "844b524a-7751-4ad9-9053-55700955e64a";
        var start = CliEvents.envelope(CliEvents.EXECUTION, id, 1000, "Start");
        var input = Files.writeString(temp.resolve("start.json"), start.toString());
        launch(75, file, "--input", input.toString(), "--state-out", path.toString());
        var saved = Files.readAllBytes(path);
        var journal = Files.readAllBytes(temp.resolve("saved.pb.inbox"));
        var retry = launch(75, file, "--input", start.toString(), "--state-out", path.toString(), "--trace");
        assertTrue(retry.contains("duplicate"), retry);
        assertFalse(retry.contains(id));
        launch(1, file, "--input", CliEvents.START, "--state-out", path.toString());
        var log = launch(0, Path.of("--inspect-state"), path.toString(), "--state-format", "protobuf");
        var summary = JsonParser.parseString(log.lines().filter(line -> line.startsWith("{")).findFirst().orElseThrow());
        var timer = summary.getAsJsonObject().getAsJsonArray("outstanding").get(0).getAsJsonObject();
        assertEquals(2000, timer.get("deadline").getAsLong());
        assertArrayEquals(saved, Files.readAllBytes(path));
        assertArrayEquals(journal, Files.readAllBytes(temp.resolve("saved.pb.inbox")));
    }

    private String deliver(int exit, Path file, Path state, String format, JsonObject event) throws Exception {
        return launch(exit, file, "--state-in", state.toString(), "--state-format", format, "--state-out",
                state.toString(), "--event", event.toString(), "--trace");
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void explicitEventSeparatesSignalAcceptanceFromMatching(String format) throws Exception {
        var file = Files.writeString(temp.resolve("signal.re"), "signal Go { n: Int }\nawait receive<Go>(); 42;");
        var path = temp.resolve("signal");
        var store = new CheckpointStore(path, format);
        launch(75, file, "--state-format", format, "--state-out", path.toString(), "--input", CliEvents.START);
        var operation = store.read().state().getAwaitedHandleId();
        var signal = CliEvents.envelope(CliEvents.EXECUTION, "accept", 1100, "SignalAccepted");
        signal.addProperty("signalId", "a");
        signal.addProperty("signalType", "SecretName");
        var value = new JsonObject();
        value.addProperty("$type", "Go");
        value.addProperty("n", 1);
        signal.add("value", value);
        assertFalse(deliver(1, file, path, format, signal).contains("SecretName"));
        signal.addProperty("signalType", "Go");
        deliver(75, file, path, format, signal);
        var queued = store.read().revision();
        launch(1, file, "--state-format", format, "--state-in", path.toString(), "--state-out", path.toString());
        deliver(75, file, path, format, CliEvents.envelope(CliEvents.EXECUTION, "resume", 1200, "Resume"));
        assertEquals(queued, store.read().revision());
        var match = CliEvents.envelope(CliEvents.EXECUTION, "match", 1300, "SignalMatched");
        match.addProperty("signalId", "a");
        match.addProperty("operationId", operation);
        assertTrue(deliver(0, file, path, format, match).contains("Result: 42"));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void explicitEventConfirmsOnlyTheRecordedAttempt(String format) throws Exception {
        var file = Files.writeString(temp.resolve("request.re"), "await request(\"pay\", 1, 1, 1h); 42;");
        var path = temp.resolve("request");
        var store = new CheckpointStore(path, format);
        launch(75, file, "--state-format", format, "--state-out", path.toString(), "--input", CliEvents.START);
        var operation = store.read().state().getAwaitedHandleId();
        var reply = CliEvents.envelope(CliEvents.EXECUTION, "reply", 1200, "Confirmed");
        reply.addProperty("operationId", operation);
        reply.addProperty("value", 7);
        reply.addProperty("receipt", "private-receipt");
        reply.addProperty("attemptId", "missing");
        deliver(1, file, path, format, reply);
        var sends = new ArrayList<DurableWorker.Request>();
        var worker = new DurableWorker(store, Source.newBuilder("relang", file.toFile()).build(),
                ResumableState.DEFAULT_BINDINGS, () -> 1100, ignored -> {});
        assertThrows(java.io.IOException.class, () -> worker.dispatch(operation, request -> {
            sends.add(request);
            throw new java.io.IOException("lost reply");
        }));
        var uncertain = store.read().revision();
        launch(1, file, "--state-format", format, "--state-in", path.toString(), "--state-out", path.toString());
        assertEquals(uncertain, store.read().revision());
        reply.addProperty("attemptId", sends.getFirst().attemptId());
        var output = deliver(0, file, path, format, reply);
        assertTrue(output.contains("Result: 42"), output);
        assertFalse(output.contains("private-receipt"));
        var done = store.read().revision();
        assertTrue(deliver(0, file, path, format, reply).contains("duplicate"));
        assertEquals(done, store.read().revision());
        assertEquals(1, sends.size());
    }

    @ParameterizedTest
    @CsvSource({"json,true", "protobuf,true", "json,false", "protobuf,false"})
    void explicitEventRetainsOversizedReplyOrConfirmsProviderFailure(String format, boolean failure) throws Exception {
        var file = Files.writeString(temp.resolve("pay.re"), "await request(\"pay\", 1, 1, 1h);");
        var source = Source.newBuilder("relang", file.toFile()).build();
        var path = temp.resolve("state");
        var store = new CheckpointStore(path, format);
        var worker = new DurableWorker(store, source, ResumableState.DEFAULT_BINDINGS, () -> 1000, ignored -> {});
        var root = worker.run(null);
        var operation = root.state().getAwaitedHandleId();
        var attempts = new ArrayList<DurableWorker.Request>();
        assertThrows(java.io.IOException.class, () -> worker.dispatch(operation, request -> {
            attempts.add(request);
            throw new java.io.IOException("uncertain");
        }));
        var id = root.revision().executionId();
        var reply = CliEvents.envelope(id, "confirmation", 1500, "Confirmed");
        reply.addProperty("operationId", operation);
        reply.addProperty("attemptId", attempts.getFirst().attemptId());
        reply.addProperty("receipt", "private-receipt");
        var previous = store.read().revision();
        if (failure) {
            reply.addProperty("reason", "provider-offline");
            var log = deliver(0, file, path, format, reply);
            assertTrue(log.contains("ActionFailed"), log);
            var expected = ReLangFailure.host(id, operation, 1500, "pay", "provider-offline");
            assertEquals(StateValueCodec.toProto(expected), StateValueCodec.toProto(store.read().state().terminalResult()));
            assertTrue(deliver(0, file, path, format, reply).contains("duplicate"));
        } else {
            var json = reply.toString().replace("}", ",\"value\":1" + "0".repeat(316000) + "}");
            var envelope = Files.writeString(temp.resolve("large.json"), json);
            var log = launch(1, file, "--state-in", path.toString(), "--state-out", path.toString(),
                    "--state-format", format, "--event", envelope.toString());
            assertTrue(log.contains("ResourceLimit"), log);
            assertEquals(previous, store.read().revision());
            assertTrue(worker.describe(id).blockers().contains("ResourceLimit"));
            assertEquals("confirmation", store.pending(previous, root.state().header().getCodeVersion()).input().eventId());
        }
    }

    @Test
    void explicitEventCancellationDoesNotReturnJavaNull() throws Exception {
        var file = Files.writeString(temp.resolve("waiting.re"), "await timer(1s); 42;");
        var path = temp.resolve("state");
        launch(75, file, "--state-out", path.toString(), "--input", CliEvents.START);
        var block = CliEvents.envelope(CliEvents.EXECUTION, "block", 1001, "SetBlockers");
        block.add("blockers", JsonParser.parseString("[\"InvalidPolicy\"]"));
        assertTrue(deliver(75, file, path, "protobuf", block).contains("InvalidPolicy"));
        var output = deliver(0, file, path, "protobuf", CliEvents.envelope(CliEvents.EXECUTION, "cancel", 1002, "Cancel"));
        assertTrue(output.lines().anyMatch("Canceled"::equals), output);
        assertFalse(output.contains("Result:"));
    }

    @Test
    void inspectStateDistinguishesMissingFilesFromCorruption() throws Exception {
        var path = temp.resolve("private-name");
        for (boolean checkpoint : List.of(false, true)) {
            if (checkpoint) Files.writeString(path, "secret");
            var output = launch(1, Path.of("--inspect-state"), path.toString());
            assertTrue(output.contains(checkpoint ? "Missing checkpoint journal" : "Checkpoint not found"), output);
            assertFalse(output.contains("private-name"), output);
            assertFalse(Files.exists(temp.resolve("private-name.lock")));
        }
    }

    @Test
    void inspectStateReadsTimerWithoutSource() throws Exception {
        var checkpoint = temp.resolve("saved.json");
        var store = new CheckpointStore(checkpoint, "json");
        var worker = new DurableWorker(store, Source.create("relang", "await timer(0ms); 42"));
        var saved = worker.run(null);
        var output = launch(0, Path.of("--inspect-state"), checkpoint.toString());
        var summary = JsonParser.parseString(output.lines().filter(line -> line.startsWith("{"))
                .findFirst().orElseThrow()).getAsJsonObject();
        assertEquals("Suspended", summary.get("state").getAsString());
        assertEquals(saved.revision().version(), summary.get("revision").getAsLong());
        assertEquals(saved.state().getAwaitedHandleId(), summary.getAsJsonArray("waitIds").get(0).getAsString());
    }

    @Test
    void inspectStateRejectsExecutionOptionsBeforeOpeningFiles() throws Exception {
        var state = temp.resolve("missing");
        for (var option : List.of("--input", "--event", "--inspect", "--trace", "--state-out", "--step", "program.re", "--inspect-state")) {
            var output = launch(1, Path.of("--inspect-state"), state.toString(), option, "other");
            assertTrue(output.contains("Usage: relang --inspect-state"), output);
        }
        assertFalse(Files.exists(state.resolveSibling("missing.lock")));
        assertThrows(IllegalArgumentException.class, () -> LaunchOptions.parse(
                new String[]{"--inspect-state", state.toString()}, true));
    }

    @Test
    void traceRequiresManagedOutput() {
        for (var args : List.of(List.of("--trace"), List.of("--trace", "--state-in", "run.pb"),
                List.of("--trace", "--step", "request.pb"))) {
            var failure = assertThrows(IllegalArgumentException.class,
                    () -> LaunchOptions.parse(args.toArray(String[]::new), true));
            assertTrue(failure.getMessage().contains("--state-out"), failure.getMessage());
        }
    }

    @Test
    void traceSeparatesObservationsFromResultsAcrossRestarts() throws Exception {
        var file = Files.writeString(temp.resolve("trace.re"), "await timer(0ms); 42");
        var checkpoint = temp.resolve("run.pb");
        var stdout = temp.resolve("result");
        var stderr = temp.resolve("trace");
        for (boolean resume : List.of(false, true)) {
            var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp", System.getProperty("relang.test.classpath"), ReLangLauncher.class.getName(),
                    file.toString(), "--trace", "--state-format", "protobuf", "--state-out", checkpoint.toString()));
            if (resume) {
                command.addAll(List.of("--state-in", checkpoint.toString(), "--event",
                        new CliEvents().nextFiring(Files.readString(stderr))));
            } else {
                command.addAll(List.of("--input", CliEvents.START));
            }
            var process = new ProcessBuilder(command).redirectOutput(stdout.toFile()).redirectError(stderr.toFile()).start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                fail("Trace launcher timed out");
            }
            var trace = Files.readString(stderr);
            assertEquals(resume ? 0 : 75, process.exitValue(), trace);
            assertEquals(resume ? "Result: 42" : "State saved to: " + checkpoint, Files.readString(stdout).strip());
            var saved = new CheckpointStore(checkpoint, "protobuf").read();
            var records = trace.lines().filter(line -> line.startsWith("{"))
                    .map(line -> JsonParser.parseString(line).getAsJsonObject()).toList();
            assertFalse(records.isEmpty(), trace);
            var last = records.getLast();
            assertEquals(saved.revision().executionId(), last.get("executionId").getAsString());
            assertEquals(resume ? "Completed" : "Suspended", last.get("state").getAsString());
        }
    }

    @Test
    void helpDescribesAutomaticSuspension() throws Exception {
        var help = launch(0, Path.of("--help"));
        assertTrue(help.lines().anyMatch(line -> line.contains("--state-out <file>")
                && line.contains("Save state when execution suspends")), help);
        assertTrue(help.contains("--inspect-state <file>"), help);
        assertTrue(help.contains("inspection succeeded"), help);
        assertFalse(help.contains("Suspended at checkpoint"), help);
    }

    @Test
    void stepOptionErrorsUseThePublicName() {
        for (var args : List.of(new String[]{"a.re", "--request"},
                new String[]{"a.re", "--request", "r", "--args", "[]"},
                new String[]{"a.re", "--request", "r", "--request", "s"})) {
            var failure = assertThrows(IllegalArgumentException.class, () -> LaunchOptions.parseStep(args));
            assertTrue(failure.getMessage().contains("--request"));
            assertFalse(failure.getMessage().contains("--step"));
        }
    }

    @Test
    void installedStepLauncherRequiresOneEventAndWritesOnlyTheFrame() throws Exception {
        var launcher = Path.of(System.getProperty("relang.install"), "bin", "relang-step");
        var file = Files.writeString(temp.resolve("echo.re"), "await dispatch(\"echo\", 41)");
        var request = Files.write(temp.resolve("start.rls3"),
                StepWire.request(StepRequest.newBuilder().setStart("job").build()));
        var stdout = temp.resolve("response.rls3");
        var stderr = temp.resolve("errors.txt");
        var process = new ProcessBuilder(launcher.toString(), file.toString(), "--request", request.toString())
                .redirectOutput(stdout.toFile()).redirectError(stderr.toFile()).start();
        assertEquals(0, process.waitFor(), Files.readString(stderr));
        var response = StepWire.response(Files.readAllBytes(stdout));
        assertEquals(1, response.getCommandsCount());
        assertEquals("echo", response.getCommands(0).getAction());
        var missing = new ProcessBuilder(launcher.toString(), file.toString())
                .redirectOutput(stdout.toFile()).redirectError(stderr.toFile()).start();
        assertEquals(1, missing.waitFor());
        assertEquals(0, Files.size(stdout));
        assertTrue(Files.readString(stderr).contains("--request"));
    }

    @Test
    void installedLauncherRunsFromARelocatedDistribution() throws Exception {
        var installation = Path.of(System.getProperty("relang.install"));
        assertFalse(Files.exists(installation.resolve("bin/relang-core")));
        assertFalse(Files.exists(installation.resolve("bin/relang-core.bat")));
        var moved = temp.resolve("relocated runner");
        try (var files = Files.walk(installation)) {
            for (var file : files.toList()) {
                Files.copy(file, moved.resolve(installation.relativize(file)), java.nio.file.StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
        var file = Files.writeString(temp.resolve("sum.re"), "1 + 2;");
        var log = temp.resolve("installed.log");
        var process = new ProcessBuilder(moved.resolve("bin/relang").toString(), file.toString())
                .directory(temp.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Installed launcher timed out");
        }
        var output = Files.readString(log);
        assertEquals(0, process.exitValue(), output);
        assertTrue(output.lines().anyMatch("Result: 3"::equals), output);
    }

    @Test
    void replaysEventsAcrossLauncherRestarts() throws Exception {
        for (var scenario : EventScenario.discover(Path.of("../conformance/events"))) {
            scenario.checkProcess(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp", System.getProperty("relang.test.classpath"), ReLangLauncher.class.getName(),
                    scenario.directory().resolve("program.re").toString()), temp);
        }
    }

    @Test
    void reportsStepRuntimeErrorsAtTheOriginalScriptLocation() throws Exception {
        var file = Files.copy(Path.of("../conformance/diagnostics/divide-zero/program.re"), temp.resolve("custom.re"));
        var request = Files.write(temp.resolve("request.pb"), StepWire.request(StepRequest.newBuilder().setStart("test").build()));
        var stdout = temp.resolve("response.pb");
        var stderr = temp.resolve("stderr.txt");
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), ReLangLauncher.class.getName(),
                file.toString(), "--step", request.toString())
                .redirectOutput(stdout.toFile()).redirectError(stderr.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Step launcher timed out");
        }
        assertEquals(0, process.exitValue(), Files.readString(stderr));
        var response = StepWire.response(Files.readAllBytes(stdout));
        assertEquals(0, response.getCommandsCount());
        assertTrue(response.getState().hasPanic());
        var panic = response.getState().getPanic();
        assertEquals("module.re", panic.getModule());
        assertEquals("INTEGER_ZERO_DIVISOR", panic.getCode());
        assertEquals("p1.dGVzdA", panic.getPanicId());
        int offset = Files.readString(file).indexOf('/');
        assertEquals(offset, panic.getStartUtf16());
        assertEquals(offset + 1, panic.getEndUtf16());
    }

    @Test
    void rejectsUndiscoveredAndMalformedEventFixtures() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> EventScenario.discover(temp));
        var event = Files.createDirectory(temp.resolve("broken"));
        Files.writeString(event.resolve("program.re"), "1");
        assertThrows(java.io.IOException.class, () -> EventScenario.discover(temp));
        var fixture = Files.readString(Path.of("../conformance/events/queued/scenario.json"));
        for (var invalid : List.of(fixture.replace("deliver", "ignored"), fixture.replace("[7, 5]", "[7, 7]"),
                fixture.replace("\"deliver\": 7,", "\"deliver\": 7, \"fail\": \"true\","),
                fixture.replace("[5, 700]", "[700, 5]"), fixture.replace("705", "null"))) {
            assertNotEquals(fixture, invalid);
            Files.writeString(event.resolve("scenario.json"), invalid);
            assertThrows(IllegalArgumentException.class, () -> EventScenario.discover(temp), invalid);
        }
    }

    @Test
    void rejectsMixedStepAndWorkerInputs() {
        assertThrows(IllegalArgumentException.class, () -> LaunchOptions.parse(
                new String[]{"--inspect.port", "0", "--step", "request.pb", "program.re"}, false));
        for (var option : List.of("--input", "--event", "--state-in", "--state-out", "--state-format", "--args", "--step")) {
            var args = new String[]{"--step", "request.pb", option, "protobuf"};
            assertThrows(IllegalArgumentException.class, () -> LaunchOptions.parse(args, true), option);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void inputOnlyResumeCannotBypassPendingEvent(String format) throws Exception {
        var file = Files.writeString(temp.resolve("pending.re"), "await timer(0ms); 42");
        var checkpoint = temp.resolve("pending.pb");
        var store = new CheckpointStore(checkpoint, format);
        var worker = new DurableWorker(store, Source.newBuilder("relang", file.toFile()).build());
        var saved = worker.run(null);
        var revision = saved.revision();
        var build = saved.state().header().getCodeVersion();
        var timestamp = saved.state().header().getCapturedAt() + 100;
        var event = new ExecutionProtocol.Envelope(revision.executionId(), "retry", timestamp,
                new ExecutionProtocol.TimerFired(saved.state().getAwaitedHandleId(), timestamp));
        var ticket = new CheckpointStore.Ticket("external/retry", timestamp, event, build, false);
        store.admit(revision, ticket);
        var log = launch(1, file, "--state-format", format, "--state-in", checkpoint.toString());
        assertTrue(log.contains("--state-out"), log);
        assertFalse(log.contains("Result:"), log);
        assertEquals(ticket, store.pending(revision, build));

        var copy = temp.resolve("copy.pb");
        var retry = CliEvents.envelope(revision.executionId(), "retry", timestamp, "TimerFired");
        retry.addProperty("operationId", saved.state().getAwaitedHandleId());
        retry.addProperty("firedAt", timestamp);
        assertTrue(launch(0, file, "--state-format", format, "--state-in", checkpoint.toString(), "--state-out", copy.toString(),
                "--event", retry.toString()).contains("Result: 42"));
        assertEquals(ticket, store.pending(revision, build));
        var replayed = new CheckpointStore(copy, format).read();
        assertEquals(timestamp, replayed.state().header().getCapturedAt());
    }

    @Test
    void explicitResumeHonorsHostBlockers() throws Exception {
        var file = Files.writeString(temp.resolve("blocked.re"), "await timer(0ms); 42");
        var checkpoint = temp.resolve("blocked.pb");
        var store = new CheckpointStore(checkpoint, "protobuf");
        var worker = new DurableWorker(store, Source.newBuilder("relang", file.toFile()).build());
        var id = worker.run(null).revision().executionId();
        var blocked = worker.suspend(id, DurableWorker.HostBlocker.InvalidPolicy);
        var resume = CliEvents.envelope(id, "check", System.currentTimeMillis(), "Resume");
        var log = launch(75, file, "--state-in", checkpoint.toString(), "--state-out", checkpoint.toString(),
                "--event", resume.toString());
        assertFalse(log.contains("Result:"), log);
        assertEquals(blocked.revision(), store.read().revision());
        var ready = worker.revalidatePolicy(id);
        assertTrue(launch(1, file, "--state-in", checkpoint.toString()).contains("--event"));
        assertEquals(ready.revision(), store.read().revision());
    }

    @Test
    void polyglotResumeHonorsHostBlockers() throws Exception {
        var store = new CheckpointStore(temp.resolve("blocked.json"), "json");
        var source = Source.create("relang", "await timer(0ms); 42");
        var worker = new DurableWorker(store, source);
        var id = worker.run(null).revision().executionId();
        worker.suspend(id, DurableWorker.HostBlocker.ResourceLimit);
        try (var context = Context.newBuilder("relang").allowAllAccess(true).build()) {
            var state = store.read().state();
            var before = state.toProto();
            context.getPolyglotBindings().putMember("resumeState", new SuspendedResult(state));
            var value = context.eval(source);
            assertTrue(value.isHostObject());
            assertEquals(before, ((SuspendedResult) value.asHostObject()).state().toProto());
        }
    }

    @Test
    void explicitResumeHandlesNamedStartWithoutFrames() throws Exception {
        var file = Files.writeString(temp.resolve("orders.relang"), "fn main(x: String): String = self.id + x");
        var checkpoint = temp.resolve("new.pb");
        var store = new CheckpointStore(checkpoint, "protobuf");
        var bundle = ModuleBundle.load(temp, file, Map.of());
        var args = "[ \"-checked\" ]";
        var id = DurableWorker.start(store, bundle, "orders.main", args, DurableWorker.HostBlocker.InvalidPolicy);
        var options = new String[]{"--state-in", checkpoint.toString(), "--args", args, "--state-out",
                checkpoint.toString(), "--event", CliEvents.envelope(id, "blocked", 2000, "Resume").toString()};
        assertFalse(launch(75, file, options).contains("Result:"));
        var worker = DurableWorker.open(store, bundle);
        var ready = worker.revalidatePolicy(id);
        options[7] = CliEvents.envelope(id, "ready", 3000, "Resume").toString();
        assertTrue(launch(0, file, options).contains("Result: " + id + "-checked"));
        try (var context = Context.newBuilder("relang").allowAllAccess(true).build()) {
            context.getPolyglotBindings().putMember("resumeState", new SuspendedResult(ready.state()));
            assertEquals(id + "-checked", context.eval(ModuleLaunch.resumeSource(bundle, "orders.main", args)).asString());
        }
        assertTrue(store.read().state().closed());
    }

    @Test
    void launchesWithInspectorAndResumesWithoutIt() throws Exception {
        var file = temp.resolve("debug.re");
        Files.writeString(file, "fn run(n: Int): Int { let x = n + 1; await timer(0ms); return x + 1; } run(40);");
        var checkpoint = temp.resolve("run.pb");
        var log = launch(75, file, "--inspect", "--inspect.port", "0", "--input", CliEvents.START, "--trace", "--state-out", checkpoint.toString());
        assertTrue(log.contains("Debugger listening on ws://127.0.0.1:"), log);
        var state = ResumableStateProto.parseFrom(Files.readAllBytes(checkpoint));
        assertEquals("bytecode", state.getHeader().getBackend());
        assertEquals(2, state.getFramesCount());
        var result = launch(0, file, "--state-in", checkpoint.toString(), "--state-out", checkpoint.toString(),
                "--event", new CliEvents().nextFiring(log));
        assertFalse(result.contains("Debugger listening"), result);
        assertTrue(result.contains("Result: 42"), result);
        assertEquals("COMPLETED", ResumableStateProto.parseFrom(Files.readAllBytes(checkpoint)).getHeader().getLifecycle());
    }

    @Test
    void doesNotAnnounceInspectorWhenPortIsInUse() throws Exception {
        var file = Files.writeString(temp.resolve("debug.re"), "1 + 2;");
        try (var occupied = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            var port = Integer.toString(occupied.getLocalPort());
            var log = launch(1, file, "--inspect", "--inspect.port", port);
            assertTrue(log.contains("Cannot start Chrome DevTools inspector on port " + port), log);
            assertFalse(log.contains("Debugger listening"), log);
        }
    }

    @Test
    void rejectsInvalidInspectorPortWithoutStackTrace() throws Exception {
        var file = Files.writeString(temp.resolve("debug.re"), "1 + 2;");
        var invalid = launch(1, file, "--inspect", "--inspect.port", "abc");
        assertTrue(invalid.lines().anyMatch("Invalid port for --inspect.port: abc"::equals), invalid);
        assertFalse(invalid.contains("Exception in thread"), invalid);
        var missing = launch(1, file, "--inspect", "--inspect.port");
        assertTrue(missing.lines().anyMatch("Missing port for --inspect.port"::equals), missing);
        assertFalse(missing.contains("Exception in thread"), missing);
    }

    private String launch(int expected, Path file, String... options) throws Exception {
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        var arguments = List.of(options);
        if (arguments.contains("--inspect")) {
            command.add("-Dpolyglot.inspect.Suspend=false");
        }
        command.addAll(List.of("-cp", System.getProperty("relang.test.classpath"),
                ReLangLauncher.class.getName(), file.toString()));
        if (!arguments.contains("--step") && !arguments.contains("--state-format") && !file.toString().equals("--inspect-state")) {
            command.addAll(List.of("--state-format", "protobuf"));
        }
        command.addAll(arguments);
        var log = temp.resolve("launcher.log");
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("CLI timed out");
        }
        var output = Files.readString(log);
        assertEquals(expected, process.exitValue(), output);
        return output;
    }
}
