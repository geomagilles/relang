package com.relang;

import com.relang.conformance.PaymentScenario;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

class PaymentProcessTest {
    @Test
    void linkedPaymentRestarts(@TempDir Path work) throws Exception {
        PaymentScenario.check(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), ReLangLauncher.class.getName(),
                PaymentScenario.SOURCE, "--entry", PaymentScenario.ENTRY), work);
    }
}
