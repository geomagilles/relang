package com.relang.bytecode;

import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class StatementBoundaryExecutionTest {
    private static String evaluate(String source) {
        try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
            return context.eval("relang", source).toString();
        }
    }

    @Test
    void onlyFinalExpressionsSupplyValues() {
        for (var body : List.of("let x = 7", "var x = 1; x = 7", "if true { 7 }", "if false { 7 }")) {
            assertEquals("unit", evaluate(body), body);
            assertEquals("unit", evaluate("fn f() { " + body + " } f()"), body);
        }
        assertEquals("unit", evaluate("fn f() { 1 }"));
        assertEquals("7", evaluate("fn f() { let x = 7; x } f()"));
        assertEquals("7", evaluate("if true { 7 } else { 8 }"));
    }

    @Test
    void returnLineAndSubtractionRespectStatementBoundaries() {
        assertEquals("unit", evaluate("fn f() { return\n7 } f()"));
        assertEquals("unit", evaluate("fn f() { return; } f()"));
        assertEquals("-2", evaluate("7\n-2"));
        assertEquals("5", evaluate("7 -\n2"));
    }

    @Test
    void listLoopRetainsItsInputAcrossReassignmentAndRestoresShadowedBindings() {
        assertEquals("1239", evaluate("""
                let x = 9;
                var xs = [1, 2, 3];
                var total = 0;
                for x in xs {
                    xs = [8];
                    let next = total * 10 + x;
                    total = next;
                }
                let empty: [Int] = [];
                for x in empty { total = 0; }
                total * 10 + x
                """));
    }

    @Test
    void duplicatedElementsAndPendingOperandsSurviveProcessRestarts(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("program.re"), """
                fn values(): [Int] { effect(7); [1, 1, 3, 4] }
                var sum = 0;
                for x in values() {
                    if x == 4 { break; }
                    for i in 0..=2 {
                        if i == 0 { continue; }
                        if i == 2 { break; }
                        sum = sum + effect(x) + (await request("quote", 1, 1, 1h));
                    }
                }
                sum
                """);
        for (var input : List.of("start", "10", "20", "30")) {
            var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-ea", "-cp", System.getProperty("relang.test.classpath"), BytecodeRunner.class.getName(),
                    dir.toString(), input).redirectErrorStream(true).redirectOutput(dir.resolve("process.log").toFile()).start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                fail("Timed out restoring list iteration");
            }
            assertEquals(0, process.exitValue(), Files.readString(dir.resolve("process.log")));
        }
        assertEquals("65", Files.readString(dir.resolve("result")));
        assertEquals(List.of("7", "1", "1", "3"), Files.readAllLines(dir.resolve("effects.log")));
    }
}
