package com.relang;

import com.relang.conformance.SpawnScenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

class SpawnProcessTest {
    @Test
    void spawnRestarts(@TempDir Path work) throws Exception {
        SpawnScenario.check(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), ReLangLauncher.class.getName(),
                SpawnScenario.source(work), "--entry", SpawnScenario.ENTRY), work);
    }
}
