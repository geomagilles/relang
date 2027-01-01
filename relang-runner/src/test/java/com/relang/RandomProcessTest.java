package com.relang;

import com.relang.conformance.RandomScenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

class RandomProcessTest {
    @Test
    void randomRestarts(@TempDir Path work) throws Exception {
        RandomScenario.check(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), ReLangLauncher.class.getName(),
                RandomScenario.source(work), "--entry", RandomScenario.ENTRY), work);
    }
}
