package com.relang;

import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
        assertEquals(System.getProperty("polyglot.relang.Backend", "ast"), state.getHeader().getBackend());
        assertEquals(2, state.getFramesCount());
        var result = launch(0, file, "--state-in", checkpoint.toString(), "--state-out", checkpoint.toString());
        assertTrue(result.contains("Result: 42"), result);
        assertEquals("COMPLETED", ResumableStateProto.parseFrom(Files.readAllBytes(checkpoint)).getHeader().getLifecycle());
    }

    private String launch(int expected, Path file, String... options) throws Exception {
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        var backend = System.getProperty("polyglot.relang.Backend");
        if (backend != null) command.add("-Dpolyglot.relang.Backend=" + backend);
        command.addAll(List.of("-Dpolyglot.inspect.Suspend=false", "-cp", System.getProperty("relang.test.classpath"),
                ReLangLauncher.class.getName(), file.toString(), "--state-format", "protobuf"));
        command.addAll(List.of(options));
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
