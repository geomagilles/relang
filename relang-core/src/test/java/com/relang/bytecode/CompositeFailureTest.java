package com.relang.bytecode;

import com.oracle.truffle.api.source.Source;
import com.relang.nodes.*;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompositeFailureTest {
    private static BytecodeProgram program(String source, AwaitableTable table) {
        var checked = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", source, "module.re").build());
        return new BytecodeProgram(source, BytecodeCompiler.compile(null, BytecodeLowering.lower(checked)), table);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void opaqueAlternativePropagatesTheActualTimeout(boolean inspect) throws Exception {
        var source = """
                fn g(x: Int | ActionFailed, c: Bool) {
                    let r = await request("a", 1, 1, 5ms);
                    let y = if c { x } else { r };
                    y catch return;
                    1
                }
                """ + (inspect
                ? "match g(1, false) { n: Int -> \"ok\", e: ActionFailed -> \"failed\", _ -> \"other\" }"
                : "g(1, false)");
        var table = new AwaitableTable();
        table.beginManaged("run", 0);
        var run = program(source, table);
        var state = run.capture(run.start(), new ResumableState());
        for (var copy : List.of(state, ResumableState.fromJson(state.toJson()),
                ResumableState.fromProtoBytes(state.toProtoBytes()))) {
            var restored = copy.getAwaitableTable();
            restored.beginManaged("run", 5);
            assertTrue(restored.fireDue());
            var timeout = assertInstanceOf(ReLangFailure.class, restored.get(copy.getAwaitedHandleId()).getResult());
            assertEquals("ActionTimedOut", timeout.getMessage());
            var result = program(source, restored).resume(copy);
            if (inspect) assertEquals("other", result);
            else assertSame(timeout, result);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"r and x", "x and r"})
    void fencedTimeoutDecidesARepeatedJoinInEitherOrder(String operands) throws Exception {
        var source = """
                signal Go { n: Int }
                let x = request("x", 1, 1, 5ms);
                await (timer(1ms) or x);
                let r = receive<Go>();
                await (x and r);
                r.cancel();
                await (%s)
                """.formatted(operands);
        var table = new AwaitableTable();
        table.beginManaged("run", 0);
        var run = program(source, table);
        var state = run.capture(run.start(), new ResumableState());
        table.beginManaged("run", 1);
        assertTrue(table.fireDue());
        var next = program(source, table);
        var waiting = next.capture(next.resume(state), state);
        table.beginManaged("run", 5);
        assertTrue(table.fireDue());
        var inputs = table.get(waiting.getAwaitedHandleId()).operation().children();
        var request = table.get(inputs.getFirst());
        var receive = table.get(inputs.getLast());
        assertFalse(request.cancellationRequested());
        assertTrue(receive.isPending());
        assertFalse(receive.cancellationRequested());
        for (var copy : List.of(waiting, ResumableState.fromJson(waiting.toJson()),
                ResumableState.fromProtoBytes(waiting.toProtoBytes()))) {
            var restored = copy.getAwaitableTable();
            restored.beginManaged("run", 5);
            var result = assertInstanceOf(ReLangFailure.class, program(source, restored).resume(copy));
            assertEquals("AndFailed", result.getMessage());
            var withdrawn = restored.get(receive.getId());
            assertEquals("requested", withdrawn.cancellationReason());
            assertTrue(request.resolutionOrder() < withdrawn.resolutionOrder());
            assertEquals(request.getResult(), result.member("cause"));
            assertEquals(request.getId(), restored.get(result.sourceId()).operation().winner());
            var terminal = new ResumableState();
            terminal.capture("source", "bindings", null, restored, result);
            assertEquals(result, ResumableState.fromProtoBytes(terminal.toProtoBytes()).terminalResult());
        }
    }

    @Test
    void nestedSiblingSettledByCancellationCannotReplaceTheOriginalDecision() throws Exception {
        var source = """
                signal Go { n: Int }
                let nested = receive<Go>() and receive<Go>();
                let x = request("x", 1, 1, 5ms);
                await (nested and x);
                nested.cancel();
                await (nested and x)
                """;
        var table = new AwaitableTable();
        table.beginManaged("run", 0);
        var run = program(source, table);
        var state = run.capture(run.start(), new ResumableState());
        table.beginManaged("run", 5);
        assertTrue(table.fireDue());
        var saved = ResumableState.fromProtoBytes(state.toProtoBytes());
        var restored = saved.getAwaitableTable();
        var group = restored.get(saved.getAwaitedHandleId());
        var nested = restored.get(group.operation().children().getFirst());
        assertTrue(nested.isPending());
        assertFalse(nested.cancellationRequested());
        var result = assertInstanceOf(ReLangFailure.class, program(source, restored).resume(saved));
        assertTrue(nested.isFailed());
        assertTrue(group.resolutionOrder() < nested.resolutionOrder());
        assertNotEquals(group.getId(), result.sourceId());
        var cause = assertInstanceOf(ReLangFailure.class, result.member("cause"));
        assertEquals("ActionTimedOut", cause.getMessage());
        assertEquals(group.operation().children().getLast(), cause.sourceId());
    }

    @Test
    void sharedCauseDepthUsesTheWireGraphInsteadOfExpandingEveryPath() {
        var failure = ReLangFailure.host("run", "fetch", 1, "fetch", "offline");
        for (int i = 0; i < 30; i++) {
            failure = ReLangFailure.create("OrFailed", "run", "race" + i, 2, Map.of(
                    "causes", new ReLangList(List.of(failure, failure))));
        }
        SnapshotHandles.checkDepth(failure, 5);
        var restored = assertInstanceOf(ReLangFailure.class, StateValueCodec.fromProto(StateValueCodec.toProto(failure), null));
        assertEquals(failure, restored);
        var causes = ((ReLangList) restored.member("causes")).elements();
        assertSame(causes.getFirst(), causes.getLast());
    }

    @Test
    void suspendedLastOperandRetainsEarlierHandlesWithoutCreatingAPrefixRace() throws Exception {
        var source = """
                fn delayed() {
                    await timer(1ms);
                    request("c", 3, 1, 2ms)
                }
                let a = request("a", 1, 1, 3ms);
                let b = request("b", 2, 1, 3ms);
                let r = a or b or delayed();
                await (r or a)
                """;
        var table = new AwaitableTable();
        table.beginManaged("run", 0);
        var run = program(source, table);
        var first = run.capture(run.start(), new ResumableState());
        assertEquals(3, table.getAll().size());
        var saved = ResumableState.fromProtoBytes(first.toProtoBytes());
        var next = saved.getAwaitableTable();
        next.beginManaged("run", 1);
        assertTrue(next.fireDue());
        var resumed = program(source, next);
        var waiting = resumed.capture(resumed.resume(saved), saved);
        assertEquals(6, next.getAll().size());
        var outer = next.get(waiting.getAwaitedHandleId());
        var inner = next.get(outer.operation().children().getFirst());
        assertEquals(2, outer.operation().children().size());
        assertEquals(List.of("a", "b", "c"), inner.operation().children().stream()
                .map(next::get).map(h -> h.operation().name()).toList());
        next.beginManaged("run", 3);
        for (int i = 0; i < 3; i++) assertTrue(next.fireDue());
        var restored = ResumableState.fromJson(waiting.toJson());
        var result = program(source, restored.getAwaitableTable()).resume(restored);
        var failure = assertInstanceOf(ReLangFailure.class, result);
        var causes = ((ReLangList) failure.member("causes")).elements();
        assertEquals(inner.getResult(), causes.getFirst());
        assertEquals(next.get(outer.operation().children().getLast()).getResult(), causes.getLast());
    }

    @Test
    void annotatedRaceKeepsItsOwnIdentityAfterExplicitCancellation() {
        var source = """
                signal Go { n: Int }
                let a = receive<Go>();
                let b = receive<Go>();
                let winner = timer(1ms);
                await winner;
                await (a or b or winner);
                a.cancel();
                b.cancel();
                let r: *Go = a or b;
                await (r or a)
                """;
        var table = new AwaitableTable();
        table.beginManaged("run", 0);
        var run = program(source, table);
        var state = run.capture(run.start(), new ResumableState());
        table.beginManaged("run", 1);
        assertTrue(table.fireDue());
        var result = program(source, table).resume(state);
        var outer = assertInstanceOf(ReLangFailure.class, result);
        var causes = ((ReLangList) outer.member("causes")).elements();
        assertEquals(2, causes.size());
        var inner = assertInstanceOf(ReLangFailure.class, causes.getFirst());
        assertEquals("OrFailed", inner.getMessage());
        assertEquals(causes.getLast(), ((ReLangList) inner.member("causes")).elements().getFirst());
        assertNotEquals(inner.sourceId(), outer.sourceId());
    }

    @ParameterizedTest
    @CsvSource({
            "'a or b or c', 1, 3",
            "'(a or b) or c', 2, 2",
            "'a or (b or c)', 2, 2",
            "'a or a', 1, 2",
            "'a or b; let outer = race or c', 2, 2",
            "'a or a; let outer = race or race', 2, 2"
    })
    void failureHasOneCausePerDirectOperand(String expression, int groups, int count) throws Exception {
        var source = """
                let a = request("a", 1, 1, 3ms);
                let b = request("b", 2, 1, 2ms);
                let c = request("c", 3, 1, 1ms);
                let race = %s;
                await %s;
                """.formatted(expression, expression.contains("outer") ? "outer" : "race");
        var table = new AwaitableTable();
        table.beginManaged("run", 0);
        var run = program(source, table);
        var state = run.capture(run.start(), new ResumableState());
        assertEquals(3 + groups, table.getAll().size());
        for (int time = 1; time <= 3; time++) {
            state = ResumableState.fromProtoBytes(state.toProtoBytes());
            table = state.getAwaitableTable();
            table.beginManaged("run", time);
            assertTrue(table.fireDue());
            assertFalse(table.fireDue());
        }
        for (var recovered : List.of(state, ResumableState.fromJson(state.toJson()),
                ResumableState.fromProtoBytes(state.toProtoBytes()))) {
            var restored = recovered.getAwaitableTable();
            var race = restored.get(recovered.getAwaitedHandleId());
            var failure = assertInstanceOf(ReLangFailure.class, program(source, restored).resume(recovered));
            assertEquals("OrFailed", failure.getMessage());
            var causes = assertInstanceOf(ReLangList.class, failure.member("causes")).elements();
            assertEquals(count, causes.size());
            assertEquals(race.operation().children().stream().map(restored::get).map(AwaitableHandle::getResult).toList(), causes);
            if (expression.contains("a or a")) assertEquals(causes.getFirst(), causes.getLast());
            if (groups == 2) {
                var nested = assertInstanceOf(ReLangFailure.class,
                        expression.contains("(b") ? causes.getLast() : causes.getFirst());
                assertEquals("OrFailed", nested.getMessage());
                assertEquals(2, ((ReLangList) nested.member("causes")).elements().size());
            }
        }
    }
}
