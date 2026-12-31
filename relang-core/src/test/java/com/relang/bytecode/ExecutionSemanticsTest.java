package com.relang.bytecode;

import com.relang.nodes.SuspendedResult;
import com.relang.parser.ReLangTypeCheckException;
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
        var source = "let n = -9223372036854775808; await timer(0ms); n;";
        var wait = suspend(source);
        fireTimer(wait);
        assertEquals("-9223372036854775808", resume(source, wait));
    }

    @Test
    void interpolatesSafeResultsAndStillExecutesTheRightOperandOnce() {
        assertValue("18446744073709551616 / none / -3", """
                let high = Int.parse("18446744073709551615");
                "${high +? 1} / ${42 %? 0} / ${-? 3}";
                """);
        assertValue("none / 1", """
                var calls = 0;
                let missing = Int.parse("x") +? if true { calls = calls + 1; 42; } else { 0; };
                "${missing} / ${calls}";
                """);
    }

    @Test
    void dynamicUnionUsesBothDeclaredOperandsToSelectGuards() {
        var prefix = "let flag = true; let x = if flag { await request(\"echo\", %s, 1, 5s) } else { 1 }; ";
        assertFailure(prefix.formatted("2ms") + "let bad: Int? = x *? 1; bad", "RL3001");
        assertFailure(prefix.formatted("2.0") + "x +? none;", "RL3001");
        assertFailure(prefix.formatted("2.0") + "none +? x;", "RL3001");
    }

    @Test
    void safeNegationChecksDynamicOptionalAndUnionAfterResume() {
        var prefix = "let h = request(\"echo\", 2.0, 1, 5s); await h; ";
        assertFailure(prefix + "let bad: Int? = -?h.value(); bad", "RL3001");
        assertFailure("let flag = true; let x = if flag { await request(\"echo\", 2.0, 1, 5s) } else { 1 }; "
                + "let bad: Int? = -?x; bad", "RL3001");
        try (var context = context()) {
            evaluateWithEcho(context, Source.create("relang", prefix + "-?h.value() +? 1.0;"));
        }
    }

    @Test
    void safeOperatorsDoNotHideDynamicTypeErrors() {
        assertFailure("-? (await request(\"echo\", \"bad\", 1, 5s));", "Unary '-?' requires Int, Float, Duration or none");
        assertFailure("Int.parse(await request(\"echo\", 1, 1, 5s));", "RL3001");
        assertFailure("Int.parse(\"x\") +? (await request(\"echo\", \"bad\", 1, 5s));", "RL3001");
        assertFailure("(await request(\"echo\", 2.0, 1, 5s)) +? Int.parse(\"x\");", "RL3001");
    }

    @Test
    void optimizedGuardsPreserveLoopControlAndOperandOrder() {
        assertValue("42", """
                var i = 0;
                var total = 0;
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
                var n = 20;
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
                var n = 0;
                await timer(0ms);
                while n < 2 {
                    if false { await timer(0ms); }
                    n = n + 1;
                    await timer(0ms);
                    continue;
                }
                for i in 1..=2 {
                    await timer(0ms);
                    n = n + i;
                }
                await timer(0ms);
                n;
                """;
        SuspendedResult paused = null;
        for (int i = 0; i < 6; i++) {
            paused = next(source, paused);
            fireTimer(paused);
        }
        assertEquals("5", resume(source, paused));
    }

    @Test
    void preservesEarlierReadsAndLexicalBindings() {
        assertValue("43", """
                var x = 1;
                let before = x + if true { x = 20; 2; } else { 0; };
                if true { var x = 99; x = 100; }
                for x in 1..=2 { let y = x; }
                x + before + x;
                """);
        assertValue("12", """
                fn shadow(x: Int): Int {
                    if true { var x = 3; x = x + 1; }
                    return x;
                }
                shadow(12);
                """);
    }

    @Test
    void evaluatesNamedArgumentsInSourceOrderAndOnlyMissingDefaults() {
        assertValue("213", """
                fn combine(a: Int, b: Int = 1 / 0, c: Int = a + b): Int = a * 100 + b * 10 + c;
                var i = 0;
                combine(b: if true { i = i + 1; i; } else { 0; },
                        a: if true { i = i + 1; i; } else { 0; });
                """);
        assertValue("true", "false and (1 / 0 == 1) or true or (1 / 0 == 1);");
        assertValue("true", "true or (await request(\"load\", 1, 1, 5s));");
    }

    @Test
    void checksStructuralValuesAndSelectedMatchArms() {
        assertValue("true", """
                type Item { label: String, n: Int }
                let item = Item(label: "item", n: 4);
                let pair = (item & (item.label & 2s));
                let result = match item.n {
                    4 -> pair == (item & ("item" & 2s)) and pair != (item & ("item" & 3s)),
                    _ -> 1 / 0 == 1
                };
                match { result -> true, _ -> false };
                """);
        assertValue("true", """
                let x = 20;
                "${x + 22}" == "42";
                """);
        assertValue("true", "9007199254740993 > 9007199254740992 and 5 / 2 == 2 and 5.0 / 2.0 == 2.5 and (5 as Float) / 2.0 == 2.5;");
    }

    @Test
    void reportsIncompleteMatchBeforeExecution() {
        for (var code : List.of("let x = 1;\nmatch x { 2 -> 0 };", "match { false -> 0 };")) {
            var failure = assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(code));
            assertTrue(failure.getMessage().contains("RL2028"), failure.getMessage());
        }
    }

    @Test
    void emptyListsAndPendingHandlesKeepTheirCheckedTypes() throws Exception {
        var source = """
                let h = timer(0ms);
                let xs: [Int] = [];
                let pair: (*Timestamp & [Int]) | String = (h & xs);
                let before = h is *Timestamp and h is not *String and xs is [Int] and xs is not [String]
                    and pair is (*Timestamp & [Int]) and pair is not (*String & [Int]);
                let marker = match (h & xs) {
                    (_ & is [String]) -> 0,
                    (is *String & _) -> 1,
                    _ -> 2
                };
                await h;
                before and marker == 2 and h is *Timestamp and h is not *String
                """;
        var wait = suspend(source);
        fireTimer(wait);
        assertEquals("true", resume(source, wait));
    }

    @Test
    void reportsRuntimeDiagnostics() {
        assertFailure("if (await request(\"echo\", 1, 1, 5s)) { 1; }", "RL3005");
        assertFailure("await await request(\"echo\", 1, 1, 5s);", "RL3001");
        assertFailure("1 / 0;", "RL3001");
        assertFailure("1 % 0;", "RL3001");
    }

    @Test
    void rejectsUntypedRepliesAndDifferentProductGroupingBeforeExecution() {
        for (var code : List.of("(await request(\"echo\", true, 1, 5s)) == 1;", "(1 & (2 & 3)) != (1 & 2 & 3);")) {
            var failure = assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(code));
            assertTrue(failure.getMessage().contains("RL2006"), failure.getMessage());
        }
    }

    @Test
    void reportsDynamicOperandErrorsAtTheFailingStatement() {
        assertFailure("let x = await request(\"echo\", 1, 1, 5s);\nx + \"foo\";", "RL3001");
        assertFailure("not (await request(\"echo\", 1, 1, 5s));", "RL3001");
        assertFailure("-(await request(\"echo\", \"hello\", 1, 5s));", "RL3001");
        assertFailure("(await request(\"echo\", 1.0, 1, 5s)) % 2;", "RL3001");
        assertFailure("type R { a: Int } let x = await request(\"echo\", R(a: 1), 1, 5s);\nx.missing;", "RL3001");
        assertFailure("var h = await request(\"echo\", 1, 1, 5s);\nh = timer(1s); h.xyz;", "RL3001");
        assertFailure("let x: [Int] = await request(\"echo\", 1, 1, 5s);", "RL3001");
        assertFailure("let x = 1;\nwhile (await request(\"echo\", x, 1, 5s)) { break; }", "RL3005");
        assertFailure("let x = 1;\nmatch { await request(\"echo\", x, 1, 5s) -> 4, _ -> 2 };", "RL3005");
    }

    @Test
    void reportsOnlyTheInvalidDynamicLogicalOperand() {
        for (var op : List.of("and", "or")) {
            var first = "let x = await request(\"echo\", 1, 1, 5s); x " + op + " x;";
            assertLogicalError(first, first.indexOf("; x") + 2, "x", "Bool");
            var second = (op.equals("and") ? "true " : "false ") + op + " (await request(\"echo\", 1, 1, 5s));";
            assertLogicalError(second, second.indexOf('('), "(await request(\"echo\", 1, 1, 5s))", "Bool");
            var handle = "var x = await request(\"echo\", 1, 1, 5s); x = timer(1s); x " + op + " 1;";
            assertLogicalError(handle, handle.lastIndexOf('1'), "1", "Awaitable");
        }
    }

    private static void assertLogicalError(String code, int offset, String operand, String expected) {
        try (var context = context()) {
            var error = assertThrows(PolyglotException.class, () -> evaluateWithEcho(context, Source.create("relang", code)));
            assertTrue(error.getMessage().contains("RL3001"), error::getMessage);
            assertTrue(error.getMessage().contains("must be " + expected + ", got Int"), error::getMessage);
            assertEquals(offset, error.getSourceLocation().getCharIndex());
            assertEquals(operand, error.getSourceLocation().getCharacters().toString());
        }
    }

    @Test
    void evaluatesBothBoundsBeforeReportingAnInvalidRange() throws Exception {
        var source = "for i in (await request(\"echo\", \"bad\", 1, 5s))..(await request(\"load\", 1, 1, 5s)) { i; }";
        var first = suspend(source);
        resolve(first, "bad");
        var pending = next(source, first);
        resolve(pending, 3L);
        var error = assertThrows(PolyglotException.class, () -> resume(source, pending));
        assertTrue(error.getMessage().contains("Range start must be Int"), error.getMessage());
        assertEquals("(await request(\"echo\", \"bad\", 1, 5s))", error.getSourceLocation().getCharacters().toString());
    }

    @Test
    void resumesInAHelperWithoutRecreatingTheEarlierHandle() throws Exception {
        var code = """
                fn get(n: Int): Int {
                    let pending = request("load", 1, 1, 5s);
                    let value = await pending;
                    return value + n;
                }
                let first = request("echo", 5, 1, 5s);
                let second = get(7);
                (await first) + second;
                """;
        var pending = suspend(code);
        assertEquals(2, pending.state().getFrameCount());
        assertEquals(2, pending.state().getAwaitableTable().getAll().size());
        var first = pending.state().getAwaitableTable().getAll().values().stream()
                .filter(h -> h.operation().name().equals("echo")).findFirst().orElseThrow();
        first.resolve(5L);
        resolve(pending, 30L);
        assertEquals("42", resume(code, pending));
    }

    @Test
    void restoresTraversalAndControlFlowAfterCheckpointAndAwait() throws Exception {
        var code = """
                var total = 0;
                for i in 1..=5 {
                    if i == 2 { continue; }
                    if i == 4 { break; }
                    var n = 0;
                    while n < 3 {
                        n = n + 1;
                        if n == 1 { continue; }
                        if n == 3 { break; }
                        await timer(0ms);
                        total = total + i + (await request("load", 1, 1, 5s));
                    }
                }
                total;
                """;
        var snapshot = suspend(code);
        for (long answer : new long[]{10, 28}) {
            fireTimer(snapshot);
            snapshot = next(code, snapshot);
            resolve(snapshot, answer);
            if (answer == 10) snapshot = next(code, snapshot);
        }
        assertEquals("42", resume(code, snapshot));
    }

    @Test
    void preservesEarlierEffectsAcrossInlineAwaitsAndNestedCalls() throws Exception {
        var code = """
                fn plus(n: Int, extra: Int = await request("load", 1, 1, 5s)): Int = n + extra;
                let x = plus(await request("echo", 3, 1, 5s)) + (await request("load", 1, 1, 5s));
                x;
                """;
        var input = suspend(code);
        resolve(input, 3L);
        var first = next(code, input);
        assertEquals(2, first.state().getAwaitableTable().getAll().size());
        resolve(first, 9L);
        var second = next(code, first);
        assertEquals(3, second.state().getAwaitableTable().getAll().size());
        resolve(second, 30L);
        assertEquals("42", resume(code, second));
    }

    @Test
    void resumesInlineWaitWithoutRecreatingTheHandle() throws Exception {
        for (var code : List.of("let x = await request(\"load\", 1, 1, 5s); x;", "let h = request(\"load\", 1, 1, 5s); let x = await h; x;")) {
            var suspended = suspend(code);
            resolve(suspended, 42L);
            assertEquals("42", resume(code, suspended));
        }
    }

    @Test
    void restoresStringAnswersRecordsAndProductsBetweenWaits() throws Exception {
        var source = """
                type Label { text: String }
                let label = Label(text: await request("load", 1, 1, 5s));
                let pair = (label & 2s);
                let suffix = await request("load", 1, 1, 5s);
                if pair == (label & 2s) { label.text + suffix; } else { "wrong"; };
                """;
        var first = suspend(source);
        resolve(first, "ok");
        var second = next(source, SuspendedResult.fromProtoBytes(first.toProtoBytes()));
        resolve(second, "!");
        assertEquals("ok!", resume(source, SuspendedResult.fromProtoBytes(second.toProtoBytes())));
    }

    @Test
    void restoresLeftGroupedProductsOfCheckedReplies() throws Exception {
        var source = "let pair: Int & Int = await request(\"echo\", (1 & 2), 1, 5s); let p = (pair & 3); await timer(0ms); p == (1 & 2 & 3);";
        var input = suspend(source);
        var state = input.state();
        resolve(input, state.getAwaitableTable().get(state.getAwaitedHandleId()).operation().argument());
        var wait = next(source, input);
        fireTimer(wait);
        assertEquals("true", resume(source, wait));
    }

    @Test
    void usesHeapFramesForDeepRecursionAndDurableReturns() throws Exception {
        var code = """
                fn sum(n: Int): Int {
                    if n == 0 { return await request("load", 1, 1, 5s); }
                    return n + sum(n - 1);
                }
                sum(3000);
                """;
        var snapshot = suspend(code);
        assertEquals(3002, snapshot.state().getFrameCount());
        resolve(snapshot, 1L);
        assertEquals("4501501", resume(code, snapshot));
    }

    private static void fireTimer(SuspendedResult wait) {
        assertTrue(wait.state().getAwaitableTable().fireDue());
    }

    private static void evaluateWithEcho(Context context, Source source) {
        var result = context.eval(source);
        if (!result.isHostObject()) return;
        SuspendedResult input = result.asHostObject();
        var state = input.state();
        var operation = state.getAwaitableTable().get(state.getAwaitedHandleId()).operation();
        assertEquals("echo", operation.name());
        resolve(input, operation.argument());
        context.getPolyglotBindings().putMember("resumeState", input);
        context.eval(source);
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
            var failure = assertThrows(PolyglotException.class, () -> evaluateWithEcho(context, source));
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
