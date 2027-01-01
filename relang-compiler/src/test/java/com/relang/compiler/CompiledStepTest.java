package com.relang.compiler;

import com.relang.conformance.ApprovalScenario;
import com.relang.conformance.RandomScenario;
import com.relang.conformance.SpawnScenario;
import com.relang.conformance.EventScenario;
import com.relang.conformance.HttpScenario;
import com.relang.conformance.PaymentScenario;
import com.relang.conformance.TimerScenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class CompiledStepTest {
    @Test
    void timerRestarts(@TempDir Path work) throws Exception {
        var binary = work.resolve("timers");
        var log = work.resolve("build.log");
        var compiler = new ProcessBuilder(System.getProperty("relang.compiler.launcher"), "--step",
                TimerScenario.source(work).toString(), "-o", binary.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if (!compiler.waitFor(300, TimeUnit.SECONDS)) {
            compiler.destroyForcibly();
            fail("Compilation timed out for timers");
        }
        assertEquals(0, compiler.exitValue(), Files.readString(log));
        TimerScenario.checkStep(List.of(binary.toString()), work);
    }

    @Test
    void randomRestarts(@TempDir Path work) throws Exception {
        RandomScenario.check(compileEntry(work, RandomScenario.ENTRY, RandomScenario.source(work)), work);
    }

    @Test
    void spawnRestarts(@TempDir Path work) throws Exception {
        SpawnScenario.check(compileEntry(work, SpawnScenario.ENTRY, SpawnScenario.source(work)), work);
    }

    @Test
    void approvalRestarts(@TempDir Path work) throws Exception {
        ApprovalScenario.check(compileEntry(work, ApprovalScenario.ENTRY, ApprovalScenario.SOURCE), work);
    }

    @Test
    void linkedHttpRestarts(@TempDir Path work) throws Exception {
        HttpScenario.check(compileEntry(work, HttpScenario.ENTRY, HttpScenario.SOURCE), work);
    }

    @Test
    void linkedPaymentRestarts(@TempDir Path work) throws Exception {
        PaymentScenario.check(compileEntry(work, PaymentScenario.ENTRY, PaymentScenario.SOURCE), work);
    }

    private static List<String> compileEntry(Path work, String entry, String source) throws Exception {
        var binary = work.resolve("program");
        var log = work.resolve("build.log");
        var compiler = new ProcessBuilder(System.getProperty("relang.compiler.launcher"), "--step",
                "--entry", entry, source, "-o", binary.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if (!compiler.waitFor(300, TimeUnit.SECONDS)) {
            compiler.destroyForcibly();
            fail("Compilation timed out for " + entry);
        }
        assertEquals(0, compiler.exitValue(), Files.readString(log));
        return List.of(binary.toString());
    }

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
