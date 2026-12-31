package com.relang;

import com.relang.conformance.HttpScenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

class HttpProcessTest {
    @Test
    void linkedHttpRestarts(@TempDir Path work) throws Exception {
        HttpScenario.check(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), ReLangLauncher.class.getName(),
                HttpScenario.SOURCE, "--entry", HttpScenario.ENTRY), work);
    }
}
