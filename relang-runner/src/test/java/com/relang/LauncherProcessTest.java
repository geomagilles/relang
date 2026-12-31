package com.relang;

import com.relang.bytecode.StepWire;
import com.relang.conformance.EventScenario;
import com.relang.execution.ExecutionProtocol;
import com.relang.launcher.LaunchOptions;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.CheckpointStore;
import com.relang.nodes.DurableWorker;
import com.relang.nodes.SuspendedResult;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.StepProtos.StepRequest;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
        var summary = com.google.gson.JsonParser.parseString(output.lines().filter(line -> line.startsWith("{"))
                .findFirst().orElseThrow()).getAsJsonObject();
        assertEquals("Suspended", summary.get("state").getAsString());
        assertEquals(saved.revision().version(), summary.get("revision").getAsLong());
        assertEquals(saved.state().getAwaitedHandleId(), summary.getAsJsonArray("waitIds").get(0).getAsString());
    }

    @Test
    void inspectStateRejectsExecutionOptionsBeforeOpeningFiles() throws Exception {
        var state = temp.resolve("missing");
        for (var option : List.of("--inspect", "--trace", "--state-out", "--step", "program.re", "--inspect-state")) {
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
            if (resume) command.addAll(List.of("--state-in", checkpoint.toString()));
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
                    .map(line -> com.google.gson.JsonParser.parseString(line).getAsJsonObject()).toList();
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
    void installedLauncherRunsFromARelocatedDistribution() throws Exception {
        var installation = Path.of(System.getProperty("relang.install"));
        var moved = temp.resolve("relocated runner");
        try (var files = Files.walk(installation)) {
            for (var file : files.toList()) {
                Files.copy(file, moved.resolve(installation.relativize(file)), java.nio.file.StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
        var file = Files.writeString(temp.resolve("sum.re"), "1 + 2;");
        var log = temp.resolve("installed.log");
        var process = new ProcessBuilder(moved.resolve("bin/relang-core").toString(), file.toString())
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
        for (var option : List.of("--state-in", "--state-out", "--state-format", "--args", "--step")) {
            var args = new String[]{"--step", "request.pb", option, "protobuf"};
            assertThrows(IllegalArgumentException.class, () -> LaunchOptions.parse(args, true), option);
        }
    }

    @Test
    void inputOnlyResumeCannotBypassPendingEvent() throws Exception {
        var file = Files.writeString(temp.resolve("pending.re"), "await timer(0ms); 42");
        var checkpoint = temp.resolve("pending.pb");
        var store = new CheckpointStore(checkpoint, "protobuf");
        var worker = new DurableWorker(store, Source.newBuilder("relang", file.toFile()).build());
        var saved = worker.run(null);
        var revision = saved.revision();
        var build = saved.state().header().getCodeVersion();
        var timestamp = saved.state().header().getCapturedAt() + 100;
        var event = new ExecutionProtocol.Envelope(revision.executionId(), "retry", timestamp,
                new ExecutionProtocol.TimerFired(saved.state().getAwaitedHandleId(), timestamp));
        var ticket = new CheckpointStore.Ticket("external/retry", timestamp, event, build, false);
        store.admit(revision, ticket);
        var log = launch(1, file, "--state-in", checkpoint.toString());
        assertTrue(log.contains("--state-out"), log);
        assertFalse(log.contains("Result:"), log);
        assertEquals(ticket, store.pending(revision, build));

        var copy = temp.resolve("copy.pb");
        assertTrue(launch(0, file, "--state-in", checkpoint.toString(), "--state-out", copy.toString()).contains("Result: 42"));
        assertEquals(ticket, store.pending(revision, build));
        var replayed = new CheckpointStore(copy, "protobuf").read();
        assertEquals(timestamp, replayed.state().header().getCapturedAt());
    }

    @Test
    void inputOnlyResumeHonorsHostBlockers() throws Exception {
        var file = Files.writeString(temp.resolve("blocked.re"), "await timer(0ms); 42");
        var checkpoint = temp.resolve("blocked.pb");
        var store = new CheckpointStore(checkpoint, "protobuf");
        var worker = new DurableWorker(store, Source.newBuilder("relang", file.toFile()).build());
        var id = worker.run(null).revision().executionId();
        var blocked = worker.suspend(id, DurableWorker.HostBlocker.InvalidPolicy);
        var log = launch(75, file, "--state-in", checkpoint.toString());
        assertFalse(log.contains("Result:"), log);
        assertEquals(blocked.revision(), store.read().revision());
        var ready = worker.revalidatePolicy(id);
        assertTrue(launch(0, file, "--state-in", checkpoint.toString()).contains("Result: 42"));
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
    void inputOnlyResumeHandlesNamedStartWithoutFrames() throws Exception {
        var file = Files.writeString(temp.resolve("orders.relang"), "fn main(x: String): String = self.id + x");
        var checkpoint = temp.resolve("new.pb");
        var store = new CheckpointStore(checkpoint, "protobuf");
        var bundle = ModuleBundle.load(temp, file, Map.of());
        var args = "[ \"-checked\" ]";
        var id = DurableWorker.start(store, bundle, "orders.main", args, DurableWorker.HostBlocker.InvalidPolicy);
        var options = new String[]{"--state-in", checkpoint.toString(), "--args", args};
        assertFalse(launch(75, file, options).contains("Result:"));
        var worker = DurableWorker.open(store, bundle);
        var ready = worker.revalidatePolicy(id);
        assertTrue(launch(0, file, options).contains("Result: " + id + "-checked"));
        try (var context = Context.newBuilder("relang").allowAllAccess(true).build()) {
            context.getPolyglotBindings().putMember("resumeState", new SuspendedResult(ready.state()));
            assertEquals(id + "-checked", context.eval(ModuleLaunch.resumeSource(bundle, "orders.main", args)).asString());
        }
        assertEquals(ready.revision(), store.read().revision());
    }

    @Test
    void launchesWithInspectorAndResumesWithoutIt() throws Exception {
        var file = temp.resolve("debug.re");
        Files.writeString(file, "fn run(n: Int): Int { let x = n + 1; await timer(0ms); return x + 1; } run(40);");
        var checkpoint = temp.resolve("run.pb");
        var log = launch(75, file, "--inspect", "--inspect.port", "0", "--state-out", checkpoint.toString());
        assertTrue(log.contains("Debugger listening on ws://127.0.0.1:"), log);
        var state = ResumableStateProto.parseFrom(Files.readAllBytes(checkpoint));
        assertEquals("bytecode", state.getHeader().getBackend());
        assertEquals(2, state.getFramesCount());
        var result = launch(0, file, "--state-in", checkpoint.toString(), "--state-out", checkpoint.toString());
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
        if (!arguments.contains("--step") && !file.toString().equals("--inspect-state")) {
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
