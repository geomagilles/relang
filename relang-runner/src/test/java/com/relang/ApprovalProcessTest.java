package com.relang;

import com.relang.conformance.ApprovalScenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

class ApprovalProcessTest {
    @Test
    void approvalRestarts(@TempDir Path work) throws Exception {
        ApprovalScenario.check(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), ReLangLauncher.class.getName(),
                ApprovalScenario.SOURCE, "--entry", ApprovalScenario.ENTRY), work);
    }
}
