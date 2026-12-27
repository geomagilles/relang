package com.relang.bytecode;

import com.relang.nodes.SuspendedResult;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionSemanticsTest {
    @Test
    void preservesLiteralBoundariesAndLargeInterpolatedFloats() throws Exception {
        assertValue("9223372036854775807", "9_223_372_036_854_775_807;");
        assertValue("-9223372036854775808", "-9_223_372_036_854_775_808;");
        assertValue("9223372036854775807ms", "9223372036854775807ms;");
        assertValue("-1.0E30 / 1.0E30 / 42.0", "\"${-1e30} / ${1e30} / ${42.0}\";");
        var source = "let n = -9223372036854775808; checkpoint; n;";
        assertEquals("-9223372036854775808", resume(source, suspend(source)));
    }

    @Test
    void optimizedGuardsPreserveLoopControlAndOperandOrder() {
        assertValue("42", """
                let i = 0;
                let total = 0;
                while i < 10 {
                    i = i + 1;
                    if i == 2 { continue; }
                    if i == 5 { break; }
                    total = total + i;
                }
                for j in 1..=4 { total = total + j; }
                while total < 42 and i > 0 { total = total + 2; }
                total;
                """);
        assertValue("42", """
                let n = 20;
                n = n + if true { n = 99; 22; } else { 0; };
                n;
                """);
        assertValue("true", "let x = 1; (x & 2) == (1 & 2);");
    }

    @Test
    void rejectsAbsenceAtTheInitializerBeforeExecutingOperations() {
        for (var operation : List.of("while x < 42 { x = x + 1; }", "x = x + 1;", "x != 3;")) {
            try (var context = context()) {
                var source = "let x: Int = none;\n" + operation;
                var error = assertThrows(PolyglotException.class, () -> context.eval("relang", source));
                assertTrue(error.getMessage().contains("RL2001"), error.getMessage());
                assertTrue(error.getMessage().contains(":1:14\n"), error.getMessage());
                assertTrue(error.getMessage().contains("  |              ^^^^\n"), error.getMessage());
            }
        }
    }

    @Test
    void dispatchesBeforeInsideAndAfterSiblingLoops() throws Exception {
        var source = """
                let n = 0;
                checkpoint;
                while n < 2 {
                    if false { checkpoint; }
                    n = n + 1;
                    checkpoint;
                    continue;
                }
                for i in 1..=2 {
                    checkpoint;
                    n = n + i;
                }
                checkpoint;
                n;
                """;
        SuspendedResult paused = null;
        for (int i = 0; i < 6; i++) paused = next(source, paused);
        assertEquals("5", resume(source, paused));
    }

    @Test
    void preservesEarlierReadsAndLexicalBindings() {
        assertValue("43", """
                let x = 1;
                let before = x + if true { x = 20; 2; } else { 0; };
                if true { let x = 99; x = 100; }
                for x in 1..=2 { let y = x; }
                x + before + x;
                """);
        assertValue("12", """
                fn shadow(x: Int): Int {
                    if true { let x = 3; x = x + 1; }
                    return x;
                }
                shadow(12);
                """);
    }

    @Test
    void evaluatesNamedArgumentsInSourceOrderAndOnlyMissingDefaults() {
        assertValue("213", """
                fn combine(a: Int, b: Int = 1 / 0, c: Int = a + b): Int = a * 100 + b * 10 + c;
                let i = 0;
                combine(b: if true { i = i + 1; i; } else { 0; },
                        a: if true { i = i + 1; i; } else { 0; });
                """);
        assertValue("true", "false and (1 / 0 == 1) or true or (1 / 0 == 1);");
        assertValue("true", "true or (await pending());");
    }

    @Test
    void checksStructuralValuesAndSelectedMatchArms() {
        assertValue("true", """
                type Item { label: String, n: Int }
                let item = Item { label: "item", n: 4 };
                let pair = item & (item.label & 2s);
                let result = match item.n {
                    4 -> pair == (item & "item" & 2s),
                    _ -> 1 / 0 == 1
                };
                match { result -> true, _ -> false };
                """);
        assertValue("true", """
                let x = 20;
                "${x + 22}" == "42";
                """);
        assertValue("true", "9007199254740993 > 9007199254740992 and 5 / 2 == 2 and 5.0 / 2 == 2.5;");
    }

    @Test
    void reportsRuntimeDiagnostics() {
        assertFailure("let x = 1;\nmatch x { 2 -> 0 };", "RL3003");
        assertFailure("match { false -> 0 };", "RL3003");
        assertFailure("if (await resolved(1)) { 1; }", "RL3005");
        assertFailure("await await resolved(1);", "RL3001");
        assertFailure("1 / 0;", "RL3001");
        assertFailure("1 % 0;", "RL3001");
    }

    @Test
    void reportsDynamicOperandErrorsAtTheFailingStatement() {
        assertFailure("let x = await resolved(1);\nx + \"foo\";", "RL3001");
        assertFailure("not await resolved(1);", "RL3001");
        assertFailure("-(await resolved(\"hello\"));", "RL3001");
        assertFailure("(await resolved(true)) == 1;", "RL3001");
        assertFailure("await resolved(1.0) % 2;", "RL3001");
        assertFailure("type R { a: Int } let x = await resolved(R { a: 1 });\nx.missing;", "RL3001");
        assertFailure("let h = await resolved(resolved(1));\nh.xyz;", "RL3001");
        assertFailure("let x: [Int] = await resolved(1);\nx.find { true };", "RL3001");
        assertFailure("let x = 1;\nwhile (await resolved(x)) { break; }", "RL3005");
        assertFailure("let x = 1;\nmatch { await resolved(x) -> 4, _ -> 2 };", "RL3005");
    }

    @Test
    void reportsOnlyTheInvalidDynamicLogicalOperand() {
        for (var op : List.of("and", "or")) {
            var first = "let x = await resolved(1); x " + op + " x;";
            assertLogicalError(first, first.indexOf("; x") + 2, "x", "Bool");
            var second = (op.equals("and") ? "true " : "false ") + op + " (await resolved(1));";
            assertLogicalError(second, second.indexOf('('), "(await resolved(1))", "Bool");
            var handle = "let x = await resolved(resolved(1)); x " + op + " 1;";
            assertLogicalError(handle, handle.lastIndexOf('1'), "1", "Awaitable");
        }
    }

    private static void assertLogicalError(String code, int offset, String operand, String expected) {
        try (var context = context()) {
            var error = assertThrows(PolyglotException.class, () -> context.eval("relang", code));
            assertTrue(error.getMessage().contains("RL3001"), error::getMessage);
            assertTrue(error.getMessage().contains("must be " + expected + ", got Int"), error::getMessage);
            assertEquals(offset, error.getSourceLocation().getCharIndex());
            assertEquals(operand, error.getSourceLocation().getCharacters().toString());
        }
    }

    @Test
    void evaluatesBothBoundsBeforeReportingAnInvalidRange() throws Exception {
        var source = "for i in await resolved(\"bad\")..await pending() { i; }";
        var pending = suspend(source);
        resolve(pending, 3L);
        var error = assertThrows(PolyglotException.class, () -> resume(source, pending));
        assertTrue(error.getMessage().contains("Range start must be Int"), error.getMessage());
        assertEquals("await resolved(\"bad\")", error.getSourceLocation().getCharacters().toString());
    }

    @Test
    void resumesInAHelperWithoutRecreatingTheEarlierHandle() throws Exception {
        var code = """
                fn get(n: Int): Int {
                    let wait = pending();
                    let value = await wait;
                    return value + n;
                }
                let first = resolved(5);
                let second = get(7);
                (await first) + second;
                """;
        var pending = suspend(code);
        assertEquals(2, pending.state().getFrameCount());
        assertEquals(2, pending.state().getAwaitableTable().getAll().size());
        resolve(pending, 30L);
        assertEquals("42", resume(code, pending));
    }

    @Test
    void restoresTraversalAndControlFlowAfterCheckpointAndAwait() throws Exception {
        var code = """
                let total = 0;
                for i in 1..=5 {
                    if i == 2 { continue; }
                    if i == 4 { break; }
                    let n = 0;
                    while n < 3 {
                        n = n + 1;
                        if n == 1 { continue; }
                        if n == 3 { break; }
                        checkpoint;
                        total = total + i + await pending();
                    }
                }
                total;
                """;
        var snapshot = suspend(code);
        for (long answer : new long[]{10, 28}) {
            assertNull(snapshot.state().getAwaitedHandleId());
            snapshot = next(code, snapshot);
            resolve(snapshot, answer);
            if (answer == 10) snapshot = next(code, snapshot);
        }
        assertEquals("42", resume(code, snapshot));
    }

    @Test
    void preservesEarlierEffectsAcrossInlineAwaitsAndNestedCalls() throws Exception {
        var code = """
                fn plus(n: Int, extra: Int = await pending()): Int = n + extra;
                let x = plus(await resolved(3)) + await pending();
                x;
                """;
        var first = suspend(code);
        assertEquals(2, first.state().getAwaitableTable().getAll().size());
        resolve(first, 9L);
        var second = next(code, first);
        assertEquals(3, second.state().getAwaitableTable().getAll().size());
        resolve(second, 30L);
        assertEquals("42", resume(code, second));
    }

    @Test
    void resumesInlineWaitWithoutRecreatingTheHandle() throws Exception {
        for (var code : List.of("let x = await pending(); x;", "let h = pending(); let x = await h; x;")) {
            var suspended = suspend(code);
            resolve(suspended, 42L);
            assertEquals("42", resume(code, suspended));
        }
    }

    @Test
    void restoresStringAnswersRecordsAndProductsBetweenWaits() throws Exception {
        var source = """
                type Label { text: String }
                let label = Label { text: await pending() };
                let pair = label & 2s;
                let suffix = await pending();
                if pair == (label & 2s) { label.text + suffix; } else { "wrong"; };
                """;
        var first = suspend(source);
        resolve(first, "ok");
        var second = next(source, SuspendedResult.fromProtoBytes(first.toProtoBytes()));
        resolve(second, "!");
        assertEquals("ok!", resume(source, SuspendedResult.fromProtoBytes(second.toProtoBytes())));
    }

    @Test
    void restoresFlattenedProductsOfDynamicallyTypedOperands() throws Exception {
        var source = "let p = (await resolved(1 & 2)) & 3; checkpoint; p == (1 & 2 & 3);";
        assertEquals("true", resume(source, suspend(source)));
    }

    @Test
    void usesHeapFramesForDeepRecursionAndDurableReturns() throws Exception {
        var code = """
                fn sum(n: Int): Int {
                    if n == 0 { return await pending(); }
                    return n + sum(n - 1);
                }
                sum(3000);
                """;
        var snapshot = suspend(code);
        assertEquals(3002, snapshot.state().getFrameCount());
        resolve(snapshot, 1L);
        assertEquals("4501501", resume(code, snapshot));
    }

    private static Context context() {
        return Context.newBuilder("relang")
                .option("engine.WarnInterpreterOnly", "false").allowAllAccess(true).build();
    }

    private static void assertValue(String expected, String code) {
        try (var context = context()) {
            assertEquals(expected, context.eval("relang", code).toString(), code);
        }
    }

    private static void assertFailure(String code, String expected) {
        var source = Source.newBuilder("relang", code, "semantics.re").buildLiteral();
        try (var context = context()) {
            var failure = assertThrows(PolyglotException.class, () -> context.eval(source));
            assertTrue(failure.getMessage().contains(expected), failure.getMessage());
            if (expected.startsWith("RL")) {
                assertFalse(failure.isInternalError(), code);
                assertNotNull(failure.getSourceLocation(), code);
                assertEquals(code.lines().count(), failure.getSourceLocation().getStartLine(), code);
            }
        }
    }

    private static SuspendedResult suspend(String code) throws Exception {
        return next(code, null);
    }

    private static SuspendedResult next(String code, SuspendedResult previous) throws Exception {
        try (var context = context()) {
            if (previous != null) context.getPolyglotBindings().putMember("resumeState", previous);
            SuspendedResult result = context.eval("relang", code).asHostObject();
            return SuspendedResult.fromProtoBytes(result.toProtoBytes());
        }
    }

    private static void resolve(SuspendedResult suspended, Object value) {
        var state = suspended.state();
        var handle = state.getAwaitableTable().get(state.getAwaitedHandleId());
        assertTrue(handle.isPending());
        handle.resolve(value);
    }

    private static String resume(String code, SuspendedResult previous) {
        try (var context = context()) {
            context.getPolyglotBindings().putMember("resumeState", previous);
            return context.eval("relang", code).toString();
        }
    }
}
