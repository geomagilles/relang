package com.relang;

import com.relang.conformance.EventScenario;
import com.relang.launcher.LaunchOptions;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.StepProtos.StepRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class LauncherProcessTest {
    @TempDir Path temp;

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
        var request = Files.write(temp.resolve("request.pb"), StepRequest.newBuilder().setStart("test").build().toByteArray());
        var error = launch(1, file, "--step", request.toString());
        assertTrue(error.contains("error[RL3001]"), error);
        assertTrue(error.contains(" --> " + file + ":2:13"), error);
    }

    @Test
    void rejectsUndiscoveredAndMalformedEventFixtures() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> EventScenario.discover(temp));
        var event = Files.createDirectory(temp.resolve("broken"));
        Files.writeString(event.resolve("program.re"), "1");
        assertThrows(java.io.IOException.class, () -> EventScenario.discover(temp));
        var fixture = Files.readString(Path.of("../conformance/events/queued/scenario.json"));
        for (var invalid : List.of(fixture.replace("deliver", "ignored"), fixture.replace("[7, 5]", "[7, 7]"),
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
    void launchesWithInspectorAndResumesWithoutIt() throws Exception {
        var file = temp.resolve("debug.re");
        Files.writeString(file, "fn run(n: Int): Int { let x = n + 1; checkpoint; return x + 1; } run(40);");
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
        if (!arguments.contains("--step")) command.addAll(List.of("--state-format", "protobuf"));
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
