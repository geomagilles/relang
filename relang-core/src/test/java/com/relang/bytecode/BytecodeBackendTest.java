package com.relang.bytecode;

import com.relang.nodes.FrameState;
import com.relang.nodes.SuspendedResult;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BytecodeBackendTest {
    @Test
    void omitsOnlyProvenSynchronousContinuationSites() {
        var source = com.oracle.truffle.api.source.Source.newBuilder("relang", """
                fn inc(x: Int): Int = x + 1;
                fn chain(x: Int): Int = inc(inc(x));
                fn readClock() { return now(); }
                fn waitHere(x: Int = await pending()): Int = x;
                fn recursive(n: Int): Int {
                    if (n == 0) { return 0; }
                    return recursive(n - 1);
                }
                readClock();
                recursive(2);
                chain(waitHere());
                """, "sites.re").build();
        var plan = BytecodeLowering.lower(ReLangTypeChecker.parseAndCheck(source));
        var full = BytecodeCompiler.compile(null, plan, false);
        var optimized = BytecodeCompiler.compile(null, plan);
        var omitted = full.points().values().stream()
                .filter(point -> !optimized.points().containsKey(point.site().id()))
                .map(BytecodeCompiler.ResumePoint::callee).sorted().toList();
        assertEquals(List.of("chain", "inc", "inc"), omitted);
        optimized.points().forEach((id, site) -> assertEquals(full.points().get(id), site));
    }

    private static final String TWO_AWAITS = """
            fn twice(x: Int): Int { return x * 2; }
            fn work(n: Int): Int {
                return twice(n + await pending()) + await pending();
            }
            fn outer(n: Int): Int { return work(n) + 1; }
            outer(10);
            """;

    @Test
    void storesTheGeneratedResumeSite() {
        var source = Source.create("relang", "checkpoint; 42;");
        try (var context = context()) {
            SuspendedResult suspended = context.eval(source).asHostObject();
            assertEquals(List.of(BytecodeProgram.FRAME_VERSION, 1), suspended.state().peekFrame().getExecutionPath());
            context.getPolyglotBindings().putMember("resumeState", suspended);
            assertEquals(42L, context.eval(source).asLong());
        }
    }

    @Test
    void reportsSyntaxAndTypeDiagnosticsIncludingLocations() {
        assertError("let a = 1;\nlet b = ;", "RL10", "2:9");
        assertError("let a = 1;\nawait a;", "RL2008", "2:1");
        assertError("fn f(n: Int): Int { return n; }\nf(true);", "RL2001", "2:1");
        assertError("fn f(n) { return n; }\nf(42);", "RL2005", "1:6");
        assertError("checkpoint;\neffect(1);", "RL2004", "2:1");
        assertError("let a = 1;\n\"x=${missing}\";", "RL2002", "2:6");
    }

    @Test
    void validatesUnusedFunctionsBeforeAnEarlierAwaitCanRun() {
        assertError("await pending();\nfn unused(x: Int = true): Int { return x; }", "RL2001", "2:");
        assertError("await pending();\nfn unused(): Int { return missing; }", "RL2002", "2:");
        assertError("await pending();\nfn now(): Int { return 1; }", "RL2020", "2:");
        assertError("fn f(x: Int, x: Int) = x;", "RL2020", "1:");
        assertError("fn f(x: Int = 1, y: Int) = y;", "RL2020", "1:");
    }

    @Test
    void executesRecursiveFunctionsAndResolvedAwaits() {
        var source = """
                fn sum(n: Int): Int {
                    if n == 0 { return 0; }
                    return n + sum(n - 1);
                }
                fn twice(x: Int) { return x * 2; }
                let total: Int = 0;
                for i in 1..=3 { total = total + sum(i); }
                twice(await resolved(total)) + await resolved(22);
                """;
        try (var context = context()) {
            assertEquals(42L, context.eval("relang", source).asLong());
        }
    }

    @Test
    void restoresNestedCallsAndTwoAwaitsAcrossFreshPolyglotContexts() throws Exception {
        var first = suspend(TWO_AWAITS, null);
        assertEquals(3, first.state().getFrameCount());
        assertEquals(1, first.state().getAwaitableTable().getAll().size());
        var stillPending = suspend(TWO_AWAITS, first);
        assertEquals(first.toProto(), stillPending.toProto());

        resolve(stillPending, 5L);
        var second = suspend(TWO_AWAITS, stillPending);
        var state = second.state();
        assertEquals(3, state.getFrameCount());
        assertNotEquals(first.state().getAwaitedHandleId(), state.getAwaitedHandleId());
        assertEquals(2, state.getAwaitableTable().getAll().size());
        assertEquals(5L, state.getAwaitableTable().get(first.state().getAwaitedHandleId()).getResult());
        resolve(second, 11L);
        try (var context = context()) {
            context.getPolyglotBindings().putMember("resumeState", second);
            assertEquals(42L, context.eval("relang", TWO_AWAITS).asLong());
            assertTrue(state.isEmpty());
        }
    }

    @Test
    void stopsAnInclusiveRangeAtTheLargestInteger() {
        var source = """
                let count = 0;
                for i in 9223372036854775807..=9223372036854775807 {
                    if i < 0 { return 0; }
                    count = count + 1;
                }
                count;
                """;
        try (var context = context()) {
            assertEquals(1L, context.eval("relang", source).asLong());
        }
    }

    @Test
    void validatesTypedCallerSlotsBeforeResumingTheInnermostFrame() throws Exception {
        var suspended = suspend(TWO_AWAITS, null);
        resolve(suspended, 5L);
        var caller = suspended.state().framesInnermostFirst().get(1);
        assertEquals(10L, caller.getLocals().put("n", true));
        var original = suspended.toProto();
        try (var context = context()) {
            context.getPolyglotBindings().putMember("resumeState", suspended);
            var ex = assertThrows(PolyglotException.class, () -> context.eval("relang", TWO_AWAITS));
            assertTrue(ex.getMessage().contains("Invalid saved slot"), ex.getMessage());
            assertEquals(original, suspended.toProto());
        }
    }

    @Test
    void rejectsThePreviousBytecodeLayoutBeforeConsumingAFrame() throws Exception {
        var suspended = suspend(TWO_AWAITS, null);
        var state = suspended.state();
        var frame = state.popFrame();
        state.pushFrame(new FrameState(frame.getLocals(), List.of(-1, frame.getExecutionPath().getLast())));
        var original = suspended.toProto();
        try (var context = context()) {
            context.getPolyglotBindings().putMember("resumeState", suspended);
            var ex = assertThrows(PolyglotException.class, () -> context.eval("relang", TWO_AWAITS));
            assertTrue(ex.getMessage().contains("Incompatible checkpoint layout"), ex.getMessage());
            assertEquals(original, suspended.toProto());
        }
    }

    @Test
    void validatesSourceAndPendingStateEvenForACachedCallTarget() {
        try (var context = context()) {
            var source = Source.create("relang", TWO_AWAITS);
            var target = context.parse(source);
            SuspendedResult first = target.execute().asHostObject();
            var original = first.toProto();
            context.getPolyglotBindings().putMember("resumeState", first);
            SuspendedResult again = target.execute().asHostObject();
            assertEquals(original, again.toProto());
            first.state().setSourceHash("0".repeat(64));
            var ex = assertThrows(PolyglotException.class, target::execute);
            assertTrue(ex.getMessage().contains("Source code has changed"), ex.getMessage());
            assertEquals(3, first.state().getFrameCount());
        }
    }

    @Test
    void loweringUsesCheckedTypesAndSavesEarlierOperandsInSourceOrder() {
        var source = com.oracle.truffle.api.source.Source.newBuilder("relang", TWO_AWAITS, "program.re").build();
        var checked = ReLangTypeChecker.parseAndCheck(source);
        var work = BytecodeLowering.lower(checked).functions().get(1);
        var awaits = work.body().stream().filter(BytecodePlan.Await.class::isInstance)
                .map(BytecodePlan.Await.class::cast).toList();
        assertEquals(2, awaits.size());
        var second = awaits.getLast().site();
        assertEquals(3, second.span().startLine());
        assertEquals(TWO_AWAITS.lines().toList().get(2).lastIndexOf("await"), second.span().startColumn());
        assertEquals(2, second.saved().size());
        assertEquals("n", second.saved().getFirst().name());
        var twice = work.body().stream().filter(BytecodePlan.Invoke.class::isInstance)
                .map(BytecodePlan.Invoke.class::cast).filter(call -> call.function().name().equals("twice"))
                .findFirst().orElseThrow();
        assertSame(checked.functions().get("twice"), twice.function());
        assertEquals(ReLangType.IntType.INSTANCE, twice.target().type());
        assertEquals(twice.target(), second.saved().getLast());
    }

    private static Context context() {
        return Context.newBuilder("relang")
                .option("engine.WarnInterpreterOnly", "false").allowAllAccess(true).build();
    }

    private static void assertError(String source, String code, String location) {
        var message = error(source);
        assertTrue(message.contains(code), message);
        assertTrue(message.contains("program.re:" + location), message);
    }

    private static String error(String code) {
        try (var context = context()) {
            var source = Source.newBuilder("relang", code, "program.re").buildLiteral();
            return assertThrows(PolyglotException.class, () -> context.eval(source), code).getMessage();
        }
    }

    private static SuspendedResult suspend(String code, SuspendedResult previous) throws Exception {
        try (var context = context()) {
            if (previous != null) context.getPolyglotBindings().putMember("resumeState", previous);
            SuspendedResult suspended = context.eval("relang", code).asHostObject();
            return SuspendedResult.fromProtoBytes(suspended.toProtoBytes());
        }
    }

    private static void resolve(SuspendedResult suspended, long value) {
        var state = suspended.state();
        var handle = state.getAwaitableTable().get(state.getAwaitedHandleId());
        assertTrue(handle.isPending());
        handle.resolve(value);
    }
}
