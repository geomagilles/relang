package com.relang.bytecode;

import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.FrameState;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.ReLangTimestamp;
import com.relang.nodes.SuspendedResult;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class BytecodeBackendTest {
    @Test
    void selectsTheSamePrimitiveAfterRecoveryAndOnAnImmediateRead() throws Exception {
        var code = """
                fn same(a: *Timestamp, b: *Timestamp) = a == b
                let alarm = timer(1ms)
                let saved = same(alarm, wait alarm catch return)
                let alias = wait alarm catch return
                let collected: Timestamp = await wait alarm catch return
                saved and alias == alarm and alias.value()! == collected
                """;
        var snapshot = suspend(code, null);
        for (var restored : List.of(snapshot, SuspendedResult.fromJson(snapshot.toJson()))) {
            var state = restored.state();
            var table = state.getAwaitableTable();
            assertEquals(1, table.getAll().size());
            var timer = table.get(state.getAwaitedHandleId());
            timer.resolve(new ReLangTimestamp(timer.getCreatedAt() + 1));
            try (var context = context()) {
                context.getPolyglotBindings().putMember("resumeState", restored);
                assertTrue(context.eval("relang", code).asBoolean());
            }
        }
    }

    @Test
    void absentHandleNeedsNoOperationOrSuspension() {
        try (var context = context()) {
            assertTrue(context.eval("relang", """
                    type Alarm = Awaitable<Timestamp, *Timestamp>
                    fn choose(h: Alarm?): !*Timestamp? = wait h
                    fn read(h: Alarm?): !Timestamp? = await wait h
                    let a: *Timestamp? = choose(none) catch return
                    let b: Timestamp? = read(none) catch return
                    a == none and b == none
                    """).asBoolean());
        }
    }

    @Test
    void collectionDoesNotObserveHandlesInsideBusinessData() {
        var pending = new AwaitableHandle();
        var packet = new ReLangRecord("Packet", Map.of("pending", pending));
        var source = new AwaitableHandle();
        source.resolve(packet);
        assertSame(packet, DurableRoot.Await.run(source, null));
        assertEquals(1, source.observations());
        assertEquals(0, pending.observations());
        assertTrue(pending.isPending());
    }

    @Test
    void restoresAllSourceAlternativesBeforeComparingHandleIdentity() throws Exception {
        var code = """
                type Source = *Timestamp | (*Timestamp & *Timestamp) | [*Timestamp]
                fn same(s: Source, original: *Timestamp, expected: Bool): Bool =
                    (s == original) == expected and (original == s) == expected
                        and (s != original) != expected and (original != s) != expected
                fn hidden(h: *Timestamp): *Timestamp = h
                let a = timer(1ms)
                let b = timer(1ms)
                let alias = hidden(a)
                let first = a and b
                let second = a and b
                let savedId = first.id
                let savedCreation = first.createdAt
                let selected: Source = a
                let different: Source = b
                let pair: Source = (a & b)
                let list: Source = [a, b]
                let present: *Timestamp? = a
                let absent: *Timestamp? = none
                let extracted = [a, b][0]
                let cast = a as Awaitable<Timestamp, *Timestamp>
                await a
                same(selected, a, true) and same(different, a, false)
                    and same(pair, a, false) and same(list, a, false)
                    and a == present and not (present != a) and absent != a and not (a == absent)
                    and alias == a and alias.id == a.id and alias.createdAt == a.createdAt
                    and extracted == a and extracted.id == a.id and extracted.createdAt == a.createdAt
                    and cast == a and cast.hasSucceeded() and not first.isResolved()
                    and first != a and first != second and first.id != second.id
                    and first.id == savedId and first.createdAt == savedCreation
                """;
        var snapshot = suspend(code, null);
        for (var restored : List.of(snapshot, SuspendedResult.fromJson(snapshot.toJson()))) {
            var state = restored.state();
            var table = state.getAwaitableTable();
            assertEquals(4, table.getAll().size());
            var timer = table.get(state.getAwaitedHandleId());
            timer.resolve(new ReLangTimestamp(timer.getCreatedAt() + 1));
            try (var context = context()) {
                context.getPolyglotBindings().putMember("resumeState", restored);
                assertTrue(context.eval("relang", code).asBoolean());
            }
        }
    }

    @Test
    void suspendedHandlerKeepsTheOriginalFailureAndPartialReturn() throws Exception {
        var code = """
                fn join(first: String, second: String): String = first + second
                fn recover(): String {
                    var reply: !String = await request("primary", 1, 1, 5s)
                    reply catch { failure ->
                        reply = "replacement"
                        return join("failed:", await request("gate", 1, 1, 5s) catch failure.meta.id)
                    }
                }
                recover()
                """;
        var first = suspend(code, null);
        var table = first.state().getAwaitableTable();
        var primary = table.get(first.state().getAwaitedHandleId());
        var original = com.relang.nodes.ReLangFailure.host(table.executionId(), primary.getId(),
                table.now(), "primary", "offline");
        primary.fail(original);
        var second = suspend(code, first);
        var restored = second.state().getAwaitableTable();
        assertEquals(2, restored.getAll().size());
        var gate = restored.get(second.state().getAwaitedHandleId());
        assertEquals("gate", gate.operation().name());
        gate.fail(com.relang.nodes.ReLangFailure.host(restored.executionId(), gate.getId(),
                restored.now(), "gate", "offline"));
        try (var context = context()) {
            context.getPolyglotBindings().putMember("resumeState", second);
            assertEquals("failed:" + original.id(), context.eval("relang", code).asString());
        }
    }

    @Test
    void absentSuccessSkipsBothBoundHandlersAndEarlyReturn() {
        try (var context = context()) {
            assertEquals(42, context.eval("relang", """
                    fn maybe(): !Int? = none
                    fn read(): !Int {
                        let reply = maybe() catch { first -> await timer(1s); first }
                            catch { second -> await timer(1s); second }
                            catch return
                        reply ?? 42
                    }
                    read()
                    """).asInt());
        }
    }

    @Test
    void catchResumesTheSelectedBackupWithTheLeftOperandIntact() throws Exception {
        var code = """
                fn load(name: String): !Int = await request(name, 1, 1, 5s)
                40 + (load("primary") catch load("backup") catch 0)
                """;
        var first = suspend(code, null);
        var table = first.state().getAwaitableTable();
        var primary = table.get(first.state().getAwaitedHandleId());
        primary.fail(com.relang.nodes.ReLangFailure.host(table.executionId(), primary.getId(),
                table.now(), "primary", "offline"));
        var backup = suspend(code, first);
        var restored = backup.state().getAwaitableTable();
        assertEquals(2, restored.getAll().size());
        assertEquals("backup", restored.get(backup.state().getAwaitedHandleId()).operation().name());
        resolve(backup, 2L);
        try (var context = context()) {
            context.getPolyglotBindings().putMember("resumeState", backup);
            assertEquals(42, context.eval("relang", code).asInt());
        }
    }

    @Test
    void catchObservesAFailedAcquisitionWithoutASecondWait() throws Exception {
        var code = """
                let h: !*Int = await request("acquire", 1, 1, 5s)
                40 + (await h catch 2)
                """;
        var first = suspend(code, null);
        var table = first.state().getAwaitableTable();
        var primary = table.get(first.state().getAwaitedHandleId());
        primary.fail(com.relang.nodes.ReLangFailure.host(table.executionId(), primary.getId(),
                table.now(), "acquire", "offline"));
        try (var context = context()) {
            context.getPolyglotBindings().putMember("resumeState", first);
            assertEquals(42, context.eval("relang", code).asInt());
        }
    }

    @Test
    void catchSkipsTheBackupForAbsenceAndOrdinaryValues() {
        try (var context = context()) {
            assertEquals(42, context.eval("relang", """
                    fn maybe(): !Int? = none
                    fn backup(): Int { await timer(1s); 0 }
                    (maybe() catch backup()) ?? 42
                    """).asInt());
            assertEquals(42, context.eval("relang", """
                    fn read(): !Int = 42
                    let default = 9
                    read() catch default
                    """).asInt());
        }
    }

    @Test
    void restoresDynamicValuesCopiedInsideNestedLoops() {
        var source = Source.create("relang", """
                var result: Int | String = 0;
                for i in 0..1 {
                    while true {
                        let value: Int | String = await request("echo", "dynamic", 1, 5s);
                        result = value;
                        break;
                    }
                    await request("gate", 1, 1, 5s);
                }
                result;
                """);
        try (var context = context()) {
            SuspendedResult input = context.eval(source).asHostObject();
            resolve(input, "dynamic");
            context.getPolyglotBindings().putMember("resumeState", input);
            SuspendedResult suspended = context.eval(source).asHostObject();
            resolve(suspended, 1L);
            context.getPolyglotBindings().putMember("resumeState", suspended);
            assertEquals("dynamic", context.eval(source).asString());
        }
    }

    @Test
    void exposesTimerCallsInsideNestedLoopsToPlanValidation() {
        var source = com.oracle.truffle.api.source.Source.newBuilder("relang", """
                for i in 0..3 {
                    while true {
                        let x = await timer(1s);
                        break;
                    }
                }
                1;
                """, "nested-timer.re").build();
        var plan = BytecodeLowering.lower(ReLangTypeChecker.parseAndCheck(source));
        var timers = plan.functions().stream()
                .flatMap(function -> BytecodePlan.operations(function.body()))
                .filter(op -> op instanceof BytecodePlan.Invoke call && call.function().name().equals("timer"))
                .count();
        assertEquals(1, timers);
    }

    @Test
    void resumesWithExplicitReadsAfterDeclarationsAndAssignments() {
        var source = Source.create("relang", """
                let value = if true { let n = 1; n } else { let n = 2; n };
                var x = 0;
                let other = if true { x = 3; x } else { x = 4; x };
                await request("gate", 1, 1, 5s);
                value + other;
                """);
        try (var context = context()) {
            SuspendedResult suspended = context.eval(source).asHostObject();
            resolve(suspended, 1L);
            context.getPolyglotBindings().putMember("resumeState", suspended);
            assertEquals(4L, context.eval(source).asLong());
        }
    }

    @Test
    void dispatchesUnknownLogicalOperandsAtRuntime() {
        var code = """
                var h = await request("input", 1, 1, 5s);
                h = request("first", 1, 1, 5s);
                let other = request("second", 2, 1, 5s);
                await (h %s other)
                """;
        for (var op : List.of("and", "or")) {
            try (var context = context()) {
                var source = Source.create("relang", code.formatted(op));
                SuspendedResult input = context.eval(source).asHostObject();
                resolve(input, 1L);
                context.getPolyglotBindings().putMember("resumeState", input);
                SuspendedResult wait = context.eval(source).asHostObject();
                var table = wait.state().getAwaitableTable();
                var children = table.get(wait.state().getAwaitedHandleId()).operation().children();
                table.get(children.getFirst()).resolve(1L);
                if (op.equals("and")) table.get(children.getLast()).resolve(2L);
                context.getPolyglotBindings().putMember("resumeState", wait);
                assertEquals(op.equals("and") ? "(1 & 2)" : "1", context.eval(source).toString());
            }
        }
        for (var value : List.of(false, true)) {
            try (var context = context()) {
                var source = Source.create("relang", "(await request(\"flag\", 1, 1, 5s) catch false) "
                        + (value ? "or" : "and") + " (await request(\"unused\", 2, 1, 5s) catch false);");
                SuspendedResult input = context.eval(source).asHostObject();
                resolve(input, value);
                context.getPolyglotBindings().putMember("resumeState", input);
                assertEquals(value, context.eval(source).asBoolean());
            }
        }
    }

    @Test
    void omitsOnlyProvenSynchronousContinuationSites() {
        var source = com.oracle.truffle.api.source.Source.newBuilder("relang", """
                fn inc(x: Int): Int = x + 1;
                fn chain(x: Int): Int = inc(inc(x));
                fn readClock() { return now(); }
                fn waitHere(x: Int = await request("load", 1, 1, 5s)): Int = x;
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
        assertEquals(List.of("chain", "inc", "inc", "readClock"), omitted);
        optimized.points().forEach((id, site) -> assertEquals(full.points().get(id), site));
    }

    private static final String TWO_AWAITS = """
            fn twice(x: Int): Int { return x * 2; }
            fn work(n: Int): Int {
                return twice(n + (await request("load", 1, 1, 5s))) + (await request("load", 1, 1, 5s));
            }
            fn outer(n: Int): Int { return work(n) + 1; }
            outer(10);
            """;

    @Test
    void storesTheGeneratedResumeSite() {
        var source = Source.create("relang", "await request(\"gate\", 1, 1, 5s); 42;");
        try (var context = context()) {
            SuspendedResult suspended = context.eval(source).asHostObject();
            assertEquals(List.of(BytecodeProgram.FRAME_VERSION, 2), suspended.state().peekFrame().getExecutionPath());
            resolve(suspended, 1L);
            context.getPolyglotBindings().putMember("resumeState", suspended);
            assertEquals(42L, context.eval(source).asLong());
        }
    }

    @Test
    void reportsSyntaxAndTypeDiagnosticsIncludingLocations() {
        assertError("let a = 1;\nlet b = ;", "RL10", "2:9");
        assertError("let a = 1;\nawait a;", "RL2008", "2:1");
        assertError("fn f(n: Int): Int { return n; }\nf(true);", "RL2001", "2:3");
        assertError("fn f(n) { return n; }\nf(42);", "RL2005", "1:6");
        assertError("await request(\"gate\", 1, 1, 5s);\neffect(1);", "RL2004", "2:1");
        assertError("let a = 1;\n\"x=${missing}\";", "RL2002", "2:6");
    }

    @Test
    void reportsTheFailingOperatorInUtf16AfterRecovery() {
        var code = "await request(\"gate\", 1, 1, 5s);\r\nlet label = \"😀\"; (10 /\r\n0);";
        var source = Source.newBuilder("relang", code, "division.re").buildLiteral();
        try (var context = context()) {
            SuspendedResult suspended = context.eval(source).asHostObject();
            resolve(suspended, 1L);
            context.getPolyglotBindings().putMember("resumeState", suspended);
            var error = assertThrows(PolyglotException.class, () -> context.eval(source));
            assertTrue(error.isGuestException());
            assertEquals("/", error.getSourceLocation().getCharacters().toString());
            assertTrue(error.getMessage().contains("error[RL3001]"), error::getMessage);
            assertTrue(error.getMessage().contains("division.re:2:23"), error::getMessage);
        }
    }

    @Test
    void validatesUnusedFunctionsBeforeAnEarlierAwaitCanRun() {
        assertError("await request(\"load\", 1, 1, 5s);\nfn unused(x: Int = true): Int { return x; }", "RL2001", "2:");
        assertError("await request(\"load\", 1, 1, 5s);\nfn unused(): Int { return missing; }", "RL2002", "2:");
        assertError("await request(\"load\", 1, 1, 5s);\nfn now(): Int { return 1; }", "RL2020", "2:");
        assertError("fn f(x: Int, x: Int) = x;", "RL2020", "1:");
    }

    @Test
    void distinguishesAnOmittedDefaultFromAnExplicitNone() {
        var source = """
                fn f(a: Int? = 7, b: Int, c: Int? = a): String = "$b/$c";
                "${f(b: 2, a: none)};${f(b: 4)}";
                """;
        try (var context = context()) {
            assertEquals("2/none;4/7", context.eval("relang", source).asString());
        }
    }

    @Test
    void reportsRunawayRecursionAtTheCallSite() {
        var source = Source.create("relang", "fn f(n: Int): Int {\n  return f(n + 1);\n} f(0);");
        try (var context = Context.newBuilder("relang").option("relang.MaxContinuationDepth", "32").build()) {
            var error = assertThrows(PolyglotException.class, () -> context.eval(source));
            assertTrue(error.isGuestException());
            assertTrue(error.getMessage().contains("Maximum continuation depth of 32 exceeded"), error.getMessage());
            assertEquals(2, error.getSourceLocation().getStartLine());
            assertEquals("f(n + 1)", error.getSourceLocation().getCharacters().toString());
        }
    }

    @Test
    void rejectsAnOverLimitCheckpointBeforeConsumingIt() throws Exception {
        var suspended = suspend(TWO_AWAITS, null);
        var original = suspended.toProto();
        try (var context = Context.newBuilder("relang").allowAllAccess(true)
                .option("relang.MaxContinuationDepth", "1").build()) {
            context.getPolyglotBindings().putMember("resumeState", suspended);
            var error = assertThrows(PolyglotException.class, () -> context.eval("relang", TWO_AWAITS));
            assertTrue(error.getMessage().contains("Maximum continuation depth of 1 exceeded"), error.getMessage());
            assertEquals(original, suspended.toProto());
        }
    }

    @Test
    void countsDurableCallersAfterResuming() throws Exception {
        var source = "fn f(): Int { await request(\"gate\", 1, 1, 5s); return f(); } f();";
        var first = suspend(source, null);
        resolve(first, 1L);
        try (var context = Context.newBuilder("relang").allowAllAccess(true)
                .option("relang.MaxContinuationDepth", "1").build()) {
            context.getPolyglotBindings().putMember("resumeState", first);
            var error = assertThrows(PolyglotException.class, () -> context.eval("relang", source));
            assertTrue(error.getMessage().contains("Maximum continuation depth of 1 exceeded"), error.getMessage());
        }
    }

    @Test
    void executesRecursiveFunctionsAndResolvedAwaits() {
        var source = """
                fn sum(n: Int): Int {
                    if n == 0 { return 0; }
                    return n + sum(n - 1);
                }
                fn twice(x: Int) { return x * 2; }
                var total: Int = 0;
                for i in 1..=3 { total = total + sum(i); }
                let a = request("echo", total, 1, 5s);
                let b = request("echo", 22, 1, 5s);
                await a;
                await b;
                twice(await a) + (await b);
                """;
        try (var context = context()) {
            SuspendedResult first = context.eval("relang", source).asHostObject();
            resolve(first, 10L);
            context.getPolyglotBindings().putMember("resumeState", first);
            SuspendedResult second = context.eval("relang", source).asHostObject();
            resolve(second, 22L);
            context.getPolyglotBindings().putMember("resumeState", second);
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
                var count = 0;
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
    void rejectsModifiedCallerSlotsBeforeResumingTheInnermostFrame() throws Exception {
        var suspended = suspend(TWO_AWAITS, null);
        resolve(suspended, 5L);
        var caller = suspended.state().framesInnermostFirst().get(1);
        assertEquals(10L, caller.getLocals().put("n", true));
        var original = suspended.toProto();
        try (var context = context()) {
            context.getPolyglotBindings().putMember("resumeState", suspended);
            var ex = assertThrows(PolyglotException.class, () -> context.eval("relang", TWO_AWAITS));
            assertTrue(ex.getMessage().contains("Invalid saved slot n"), ex.getMessage());
            assertEquals(original, suspended.toProto());

            // A well-typed replacement still fails the continuation integrity check.
            caller.getLocals().put("n", 11L);
            var modified = suspended.toProto();
            context.getPolyglotBindings().putMember("resumeState", suspended);
            var checksum = assertThrows(PolyglotException.class, () -> context.eval("relang", TWO_AWAITS));
            assertTrue(checksum.getMessage().contains("Corrupt continuation"), checksum.getMessage());
            assertEquals(modified, suspended.toProto());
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
        assertEquals(3, second.location().getStartLine());
        assertEquals(TWO_AWAITS.lines().toList().get(2).lastIndexOf("await"), second.location().getStartColumn() - 1);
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

    private static void resolve(SuspendedResult suspended, Object value) {
        var state = suspended.state();
        var handle = state.getAwaitableTable().get(state.getAwaitedHandleId());
        assertTrue(handle.isPending());
        handle.resolve(value);
    }
}
