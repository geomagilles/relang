package com.relang;

import com.relang.proto.ResumableStateProtos.ResumableStateProto;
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
                ReLangLauncher.class.getName(), file.toString(), "--state-format", "protobuf"));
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
