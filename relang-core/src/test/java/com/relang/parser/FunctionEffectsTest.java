package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangParser.ExprCallContext;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FunctionEffectsTest {
    @Test
    void randomDrawsAreLocalAndImpureEvenThroughAnOmittedDefault() {
        var source = check("""
                fn draw() = random()
                fn select(value: Float = draw()) = value < 0.5
                fn indirect() = select()
                fn captured() = select(0.25)
                """);
        var effects = FunctionEffects.analyze(source);
        assertEquals("Float", source.functions().get("draw").returnType().displayName());
        for (var name : List.of("draw", "select", "indirect")) {
            assertTrue(effects.deadlineSafe(name));
            assertFalse(effects.function(name).pure());
            assertFalse(effects.function(name).maySuspend());
        }
        assertTrue(effects.function("captured").pure());
        effects.requirePure(call(source, "select(0.25)"));
        var error = assertThrows(ReLangTypeCheckException.class, () -> effects.requirePure(call(source, "select()")))
                .getErrors().getFirst();
        assertEquals("select", error.sourceSnippet());
        assertTrue(error.message().contains("consumes a random draw"));
        assertEquals(List.of("Effect through draw", "Effect through random"),
                error.notes().stream().map(note -> note.message()).toList());
    }

    @Test
    void randomTakesNoSeedAndReturnsOnlyFloat() {
        for (var text : List.of("random(42)", "random(seed: 42)", "spawn random()", "fn random() = 0")) {
            assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        }
        var error = assertThrows(ReLangTypeCheckException.class, () -> check("let n: Int = random()"))
                .getErrors().getFirst();
        assertEquals("Int", error.expected());
        assertEquals("random()", error.sourceSnippet());
    }

    @Test
    void childDeadlinesRequireProvenLocalWorkAcrossHelpersDefaultsAndRecursion() {
        var source = check("""
                signal Ready { n: Int }
                fn local(): Int { await timer(1ms); await receive<Ready>(); 1 }
                fn requestData(): Int { request("echo", 1, 1, 1ms); 1 }
                fn unsafeDefault(n: Int = requestData()) = n
                fn omitted() = unsafeDefault()
                fn supplied() = unsafeDefault(1)
                fn nested(): Int { spawn local(); 1 }
                fn indirect() = nested()
                fn first(): Int = second()
                fn second(): Int = if true { first() } else { requestData() }
                fn formatted() = "${requestData()}"
                """);
        var effects = FunctionEffects.analyze(source);
        assertTrue(effects.deadlineSafe("local"));
        assertTrue(effects.deadlineSafe("supplied"));
        for (var name : List.of("requestData", "unsafeDefault", "omitted", "nested", "indirect",
                "first", "second", "formatted", "missing", "Ready")) {
            assertFalse(effects.deadlineSafe(name), name);
        }
    }

    private static CheckedSource check(String text, FunctionSignature... builtins) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "effects.re").build(), List.of(builtins));
    }

    private static ExprCallContext call(CheckedSource source, String text) {
        return source.callSignatures().keySet().stream().filter(c -> c.getText().equals(text)).findFirst().orElseThrow();
    }

    @Test
    void solvesRecursiveComponentsWithoutAnInliningLimit() {
        var chain = new StringBuilder();
        for (int i = 0; i < 33; i++) chain.append("fn f%d(): Int = f%d()\n".formatted(i, i + 1));
        var end = """
                fn f33(): Int = f0()
                fn other(): Int = 0
                """;
        var pure = FunctionEffects.analyze(check(chain + end));
        assertTrue(pure.function("f0").pure());
        assertFalse(pure.function("f33").maySuspend());
        var changed = check(chain + end.replace("f0()", "if true { f0() } else { await timer(0ms); 1 }"));
        var effects = FunctionEffects.analyze(changed);
        assertTrue(effects.function("other").pure());
        for (int i = 0; i <= 33; i++) {
            assertTrue(effects.function("f" + i).maySuspend());
            assertFalse(effects.function("f" + i).pure());
        }
        var error = assertThrows(ReLangTypeCheckException.class, () -> effects.requirePure(call(changed, "f1()")));
        assertEquals(33, error.getErrors().getFirst().notes().size());
        assertEquals("Effect through await", error.getErrors().getFirst().notes().getLast().message());
    }

    @Test
    void includesOnlyOmittedDefaultsAndSeparatesArgumentsFromInvocation() {
        var source = check("""
                type Box { item: Int = delay() }
                type Alias = Box
                fn delay(): Int { await timer(1ms); 42 }
                fn pick(x: Int = delay(), y: Int = 0) = x + y
                fn indirect() = pick(y: 2)
                fn direct() = pick(x: 2)
                fn boxed() = Alias()
                fn ready() = Box(42)
                fn caller() = pick(delay())
                """);
        var effects = FunctionEffects.analyze(source);
        for (var name : List.of("delay", "pick", "indirect", "boxed", "caller")) {
            assertTrue(effects.function(name).maySuspend(), name);
        }
        assertTrue(effects.function("ready").pure());
        assertTrue(effects.function("direct").pure());
        var nested = call(source, "pick(delay())");
        assertTrue(effects.call(nested).pure());
        assertThrows(ReLangTypeCheckException.class, () -> effects.requirePure(nested));
        effects.requirePure(call(source, "pick(x:2)"));
    }

    @Test
    void accountsForHandlersTraversalsSnapshotReadsAndInterpolation() {
        var source = check("""
                fn read(h: *Timestamp) = h.isResolved()
                fn guarded(h: *Timestamp, flag: Bool) = flag and read(h)
                fn fallback(h: *Timestamp, x: !Bool) = x catch { f -> read(h) }
                fn checkAll(h: *Timestamp) = [1].all { read(h) }
                fn observed(h: *Timestamp) { await h; await h }
                fn start() = timer(1s)
                fn text() = "😀 ${start().isResolved()}"
                fn fail(x: !Timestamp) = x catch now()
                fn local(): Int { var x = 1; x += 2; x }
                fn workflow() = self.id
                """);
        var effects = FunctionEffects.analyze(source);
        assertTrue(effects.function("read").readsSnapshot());
        assertFalse(effects.function("read").conditionalSnapshotRead());
        for (var name : List.of("guarded", "fallback", "checkAll")) {
            var summary = effects.function(name);
            assertTrue(summary.pure(), name);
            assertTrue(summary.conditionalSnapshotRead(), name);
        }
        assertTrue(effects.function("observed").maySuspend());
        assertTrue(effects.function("local").pure());
        assertTrue(effects.function("workflow").readsSnapshot());
        for (var name : List.of("text", "fail", "start")) {
            assertFalse(effects.function(name).pure(), name);
            assertFalse(effects.function(name).maySuspend(), name);
        }
        var error = assertThrows(ReLangTypeCheckException.class, () -> effects.requirePure(call(source, "start()")));
        assertEquals("start", error.getErrors().getFirst().sourceSnippet());
        assertEquals(1, error.getErrors().getFirst().notes().size());
    }

    @Test
    void rejectsUnprovenEffectsAndLocatesImportedHelpers() {
        var unknown = new FunctionSignature("custom", List.of(), 0, ReLangType.BoolType.INSTANCE, null);
        var source = check("fn helper() = custom(); helper()", unknown);
        var effects = FunctionEffects.analyze(source);
        var summary = effects.function("helper");
        assertFalse(effects.deadlineSafe("helper"));
        assertFalse(summary.proven());
        assertFalse(summary.pure());
        var error = assertThrows(ReLangTypeCheckException.class, () -> effects.requirePure(call(source, "helper()")));
        assertTrue(error.getMessage().contains("effects of this call are unknown"));
        var linked = ModuleLinker.link("main", Map.of(
                "main", "import eligible from policy\nfn main() = eligible()",
                "policy", "import lookup from data\nfn eligible() = lookup()",
                "data", "fn lookup() = timer(1ms).isResolved()"), List.of());
        var graph = FunctionEffects.analyze(linked.checked());
        var entry = linked.checked().callSignatures().keySet().stream()
                .filter(c -> c.start.getLine() == 2).findFirst().orElseThrow();
        var diagnostic = assertThrows(ReLangTypeCheckException.class, () -> graph.requirePure(entry))
                .getErrors().getFirst();
        assertEquals("eligible", diagnostic.sourceSnippet());
        assertEquals(List.of("policy", "data"), diagnostic.notes().stream()
                .map(n -> linked.locations().at(n.range()).module()).toList());
        assertEquals(List.of("Effect through lookup", "Effect through timer"),
                diagnostic.notes().stream().map(n -> n.message()).toList());
    }

    @Test
    void treatsExtraHostSignaturesAsUnprovenEvenWhenNamesOverlap() {
        for (var name : List.of("bodySize", "json")) {
            var host = new FunctionSignature(name, List.of(), 0, ReLangType.BoolType.INSTANCE, null);
            var source = check("fn helper() = " + name + "(); helper()", host);
            var effects = FunctionEffects.analyze(source);
            assertFalse(effects.function("helper").proven());
            assertThrows(ReLangTypeCheckException.class, () -> effects.requirePure(call(source, "helper()")));
        }
        var normal = check("fn decode() = json(\"42\")");
        assertTrue(FunctionEffects.analyze(normal).function("decode").pure());
    }

    @Test
    void ordersWitnessesBySourceAndRejectsStaleTrees() {
        var foreign = check("\"${now()}\"");
        var expression = ((ReLangParser.StatementExprContext) foreign.tree().command(0).statement()).expr();
        for (int i = 0; i < 10; i++) {
            var source = check("fn both() { timer(1s); timer(2s) } both()");
            var effects = FunctionEffects.analyze(source);
            assertThrows(IllegalArgumentException.class, () -> effects.requirePure(expression));
            var error = assertThrows(ReLangTypeCheckException.class, () -> effects.requirePure(call(source, "both()")));
            assertEquals(12, error.getErrors().getFirst().notes().getFirst().range().startColumn());
        }
    }

    @Test
    void earlyReturnsCanSkipSnapshotReads() {
        var effects = FunctionEffects.analyze(check("""
                fn read(h: *Timestamp) = h.isResolved()
                fn forward(x: !(*Timestamp)): !Bool = read(x catch return)
                fn receiver(x: !(*Timestamp)): !Bool = (x catch return).isResolved()
                fn guard(h: *Timestamp, stop: Bool): Bool { if stop { return false }; h.isResolved() }
                fn check(h: *Timestamp, x: !Int): !Bool { x catch return; h.isResolved() }
                """));
        assertTrue(effects.function("forward").conditionalSnapshotRead());
        assertTrue(effects.function("receiver").conditionalSnapshotRead());
        assertTrue(effects.function("guard").conditionalSnapshotRead());
        assertTrue(effects.function("check").conditionalSnapshotRead());
    }

    @Test
    void dynamicLogicalOperatorsCannotProvePurity() {
        for (var operator : List.of("and", "or")) {
            var source = check("""
                    fn w(a: *Timestamp, b: *Timestamp) { var xs = []; xs = [a]; xs[0] %s b }
                    fn use(a: *Timestamp, b: *Timestamp) = w(a, b)
                    fn bool(a: Bool, b: Bool) = a %s b
                    """.formatted(operator, operator));
            var effects = FunctionEffects.analyze(source);
            assertFalse(effects.function("w").pure());
            assertFalse(effects.function("w").maySuspend());
            assertFalse(effects.function("use").proven());
            assertTrue(effects.function("bool").pure());
            var error = assertThrows(ReLangTypeCheckException.class, () -> effects.requirePure(call(source, "w(a,b)")));
            assertEquals("Effect through " + operator, error.getErrors().getFirst().notes().getFirst().message());
        }
    }

    @Test
    void omittedDefaultCanSkipLaterDefaultsAndBody() {
        var source = check("""
                fn src(): !Int = 1
                fn d(h: *Timestamp, n: Int = src() catch return): !Bool = h.isResolved()
                fn later(h: *Timestamp, n: Int = src() catch return, ok: Bool = h.isResolved()): !Bool = ok
                fn omit(h: *Timestamp) = d(h)
                fn supply(h: *Timestamp) = d(h, 1)
                fn last(h: *Timestamp) = later(h)
                fn first(h: *Timestamp) = later(h, 1)
                """);
        var effects = FunctionEffects.analyze(source);
        for (var name : List.of("d", "omit", "later", "last")) {
            assertTrue(effects.function(name).conditionalSnapshotRead(), name);
        }
        for (var name : List.of("supply", "first")) {
            assertTrue(effects.function(name).readsSnapshot(), name);
            assertFalse(effects.function(name).conditionalSnapshotRead(), name);
        }
        assertTrue(effects.call(call(source, "d(h)")).conditionalSnapshotRead());
    }
}
