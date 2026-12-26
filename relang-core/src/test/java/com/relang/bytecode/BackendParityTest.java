package com.relang.bytecode;

import com.relang.nodes.SuspendedResult;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BackendParityTest {
    @Test
    void optimizedGuardsPreserveLoopControlAndOperandOrder() {
        sameValue("42", """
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
        sameValue("42", """
                let n = 20;
                n = n + if true { n = 99; 22; } else { 0; };
                n;
                """);
        sameValue("true", "let x = 1; (x & 2) == (1 & 2);");
        sameFailure("let x: Int = none;\nwhile x < 42 { x = x + 1; }", "RL3001");
        sameFailure("let x: Int = none;\nx = x + 1;", "RL3001");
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
        for (var backend : List.of("ast", "bytecode")) {
            SuspendedResult paused = null;
            for (int i = 0; i < 6; i++) paused = next(backend, source, paused);
            assertEquals("5", resume(backend, source, paused));
        }
    }

    @Test
    void preservesEarlierReadsAndLexicalBindings() {
        sameValue("43", """
                let x = 1;
                let before = x + if true { x = 20; 2; } else { 0; };
                if true { let x = 99; x = 100; }
                for x in 1..=2 { let y = x; }
                x + before + x;
                """);
        sameValue("12", """
                fn shadow(x: Int): Int {
                    if true { let x = 3; x = x + 1; }
                    return x;
                }
                shadow(12);
                """);
    }

    @Test
    void evaluatesNamedArgumentsInSourceOrderAndOnlyMissingDefaults() {
        sameValue("213", """
                fn combine(a: Int, b: Int = 1 / 0, c: Int = a + b): Int = a * 100 + b * 10 + c;
                let i = 0;
                combine(b: if true { i = i + 1; i; } else { 0; },
                        a: if true { i = i + 1; i; } else { 0; });
                """);
        sameValue("true", "false and (1 / 0 == 1) or true or (1 / 0 == 1);");
        sameValue("true", "true or (await pending());");
    }

    @Test
    void checksStructuralValuesAndSelectedMatchArms() {
        sameValue("true", """
                type Item { label: String, n: Int }
                let item = Item { label: "item", n: 4 };
                let pair = item & (item.label & 2s);
                let result = match item.n {
                    4 -> pair == (item & "item" & 2s),
                    _ -> 1 / 0 == 1
                };
                match { result -> true, _ -> false };
                """);
        sameValue("true", """
                let x = 20;
                "${x + 22}" == "42";
                """);
        sameValue("true", "9007199254740993 > 9007199254740992 and 5 / 2 == 2 and 5.0 / 2 == 2.5;");
    }

    @Test
    void producesIdenticalRuntimeDiagnostics() {
        sameFailure("let x = 1;\nmatch x { 2 -> 0 };", "RL3003");
        sameFailure("match { false -> 0 };", "RL3003");
        sameFailure("if (await resolved(1)) { 1; }", "RL3005");
        sameFailure("await await resolved(1);", "RL3001");
        sameFailure("1 / 0;", "/ by zero");
    }

    @Test
    void reportsDynamicOperandErrorsAtTheSameSourceLocation() {
        sameFailure("let x = await resolved(1);\nx + \"foo\";", "RL3001");
        sameFailure("not await resolved(1);", "RL3001");
        sameFailure("-(await resolved(\"hello\"));", "RL3001");
        sameFailure("(await resolved(true)) == 1;", "RL3001");
        sameFailure("let x: Int = none; x != 3;", "RL3001");
        sameFailure("await resolved(1.0) % 2;", "RL3001");
        sameFailure("let x = 1;\nwhile (await resolved(x)) { break; }", "RL3005");
        sameFailure("let x = 1;\nmatch { await resolved(x) -> 4, _ -> 2 };", "RL3005");
    }

    @Test
    void evaluatesBothBoundsBeforeReportingAnInvalidRange() throws Exception {
        var source = "for i in await resolved(\"bad\")..await pending() { i; }";
        for (var backend : List.of("ast", "bytecode")) {
            var pending = suspend(backend, source);
            resolve(pending, 3L);
            var error = assertThrows(PolyglotException.class, () -> resume(backend, source, pending));
            assertTrue(error.getMessage().contains("Range start must be Int"), error.getMessage());
        }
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
        for (var backend : List.of("ast", "bytecode")) {
            var pending = suspend(backend, code);
            assertEquals(2, pending.state().getFrameCount());
            assertEquals(2, pending.state().getAwaitableTable().getAll().size());
            resolve(pending, 30L);
            assertEquals("42", resume(backend, code, pending));
        }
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
        for (var backend : List.of("ast", "bytecode")) {
            var snapshot = suspend(backend, code);
            for (long answer : new long[]{10, 28}) {
                assertNull(snapshot.state().getAwaitedHandleId());
                snapshot = next(backend, code, snapshot);
                resolve(snapshot, answer);
                if (answer == 10) snapshot = next(backend, code, snapshot);
            }
            assertEquals("42", resume(backend, code, snapshot));
        }
    }

    @Test
    void preservesEarlierEffectsAcrossInlineAwaitsAndNestedCalls() throws Exception {
        var code = """
                fn plus(n: Int, extra: Int = await pending()): Int = n + extra;
                let x = plus(await resolved(3)) + await pending();
                x;
                """;
        for (var backend : List.of("ast", "bytecode")) {
            var first = suspend(backend, code);
            assertEquals(2, first.state().getAwaitableTable().getAll().size());
            resolve(first, 9L);
            var second = next(backend, code, first);
            assertEquals(3, second.state().getAwaitableTable().getAll().size());
            resolve(second, 30L);
            assertEquals("42", resume(backend, code, second));
        }
    }

    @Test
    void resumesInlineWaitWithoutRecreatingTheHandle() throws Exception {
        for (var backend : List.of("ast", "bytecode")) {
            for (var code : List.of("let x = await pending(); x;", "let h = pending(); let x = await h; x;")) {
                var suspended = suspend(backend, code);
                resolve(suspended, 42L);
                assertEquals("42", resume(backend, code, suspended));
            }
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
        for (var backend : List.of("ast", "bytecode")) {
            var first = suspend(backend, source);
            resolve(first, "ok");
            var second = next(backend, source, SuspendedResult.fromProtoBytes(first.toProtoBytes()));
            resolve(second, "!");
            assertEquals("ok!", resume(backend, source, SuspendedResult.fromProtoBytes(second.toProtoBytes())));
        }
    }

    @Test
    void restoresFlattenedProductsOfDynamicallyTypedOperands() throws Exception {
        var source = "let p = (await resolved(1 & 2)) & 3; checkpoint; p == (1 & 2 & 3);";
        for (var backend : List.of("ast", "bytecode")) {
            assertEquals("true", resume(backend, source, suspend(backend, source)));
        }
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
        var snapshot = suspend("bytecode", code);
        assertEquals(3002, snapshot.state().getFrameCount());
        resolve(snapshot, 1L);
        assertEquals("4501501", resume("bytecode", code, snapshot));
    }

    private static Context context(String backend) {
        return Context.newBuilder("relang").option("relang.Backend", backend)
                .option("engine.WarnInterpreterOnly", "false").allowAllAccess(true).build();
    }

    private static void sameValue(String expected, String code) {
        for (var backend : List.of("ast", "bytecode")) {
            try (var context = context(backend)) {
                assertEquals(expected, context.eval("relang", code).toString(), backend + " " + code);
            }
        }
    }

    private static void sameFailure(String code, String expected) {
        var source = Source.newBuilder("relang", code, "parity.re").buildLiteral();
        try (var ast = context("ast"); var bytecode = context("bytecode")) {
            var first = assertThrows(PolyglotException.class, () -> ast.eval(source));
            var second = assertThrows(PolyglotException.class, () -> bytecode.eval(source));
            assertTrue(first.getMessage().contains(expected), first.getMessage());
            assertEquals(first.getMessage(), second.getMessage(), code);
            assertEquals(first.isInternalError(), second.isInternalError(), code);
            assertEquals(first.getSourceLocation(), second.getSourceLocation(), code);
        }
    }

    private static SuspendedResult suspend(String backend, String code) throws Exception {
        return next(backend, code, null);
    }

    private static SuspendedResult next(String backend, String code, SuspendedResult previous) throws Exception {
        try (var context = context(backend)) {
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

    private static String resume(String backend, String code, SuspendedResult previous) {
        try (var context = context(backend)) {
            context.getPolyglotBindings().putMember("resumeState", previous);
            return context.eval("relang", code).toString();
        }
    }
}
