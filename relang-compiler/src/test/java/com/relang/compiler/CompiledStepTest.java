package com.relang.compiler;

import com.relang.conformance.EventScenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class CompiledStepTest {
    @Test
    void replaysEventsAcrossStandaloneRestarts(@TempDir Path work) throws Exception {
        for (var scenario : EventScenario.discover(Path.of("../conformance/events"))) {
            var binary = work.resolve(scenario.id());
            var source = Files.copy(scenario.directory().resolve("program.re"), work.resolve("program.re"));
            var log = work.resolve("build.log");
            var compiler = new ProcessBuilder(System.getProperty("relang.compiler.launcher"), "--step",
                    source.toString(), "-o", binary.toString()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            if (!compiler.waitFor(300, TimeUnit.SECONDS)) {
                compiler.destroyForcibly();
                fail("Compilation timed out for " + scenario.id());
            }
            assertEquals(0, compiler.exitValue(), Files.readString(log));
            Files.delete(source);
            scenario.checkProcess(List.of(binary.toString()), work);
        }
    }
}
