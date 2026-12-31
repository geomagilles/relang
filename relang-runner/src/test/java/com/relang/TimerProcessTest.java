package com.relang;

import com.relang.conformance.TimerScenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

class TimerProcessTest {
    @Test
    void preservesTimerObservationsAcrossProcesses(@TempDir Path work) throws Exception {
        var launcher = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), ReLangLauncher.class.getName(),
                TimerScenario.source(work).toString());
        TimerScenario.check(launcher, work);
        TimerScenario.checkStep(launcher, work);
    }
}
