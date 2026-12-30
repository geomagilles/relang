package com.relang.nodes;

import com.google.protobuf.UnknownFieldSet;
import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepProtocol;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.StepProtos.StepState;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EngineReplayTest {
    private static final Envelope START = new Envelope("job", "start", 100,
            new Start("job", List.of(), List.of(), false));

    private static <S> Applied<S> applied(Result<S> result) {
        if (result instanceof Applied<S> applied) return applied;
        throw new AssertionError(result);
    }

    @Test
    void bothBackendsUseOneClockUntilTheNextEvent() throws IOException {
        var code = "let saved = now(); await timer(1ms); (self.createdAt & saved & now() & now());";
        var script = Source.create("relang", code);
        var compiled = StepProgram.load(StepProgram.compile(code.replace("timer(1ms)", "dispatch(\"tick\", 1)")));
        var managed = applied(ManagedTransition.apply(script, "v1", null, START)).state();
        var started = applied(StepProtocol.step(compiled, null, START));
        var step = started.state();
        var resume = new Envelope("job", "next", 777, new TimerFired(managed.getAwaitedHandleId(), 777));
        var answer = new Envelope("job", "next", 777, new Completion(
                started.commands().getFirst().operationId(), StateValueCodec.toProto(1L)));
        var first = applied(ManagedTransition.apply(script, "v1", managed, resume));
        var second = applied(StepProtocol.step(compiled, step, answer));
        assertEquals(first, ManagedTransition.apply(script, "v1", ResumableStateProto.parseFrom(managed.toByteArray()), resume));
        assertEquals(second, StepProtocol.step(compiled, StepState.parseFrom(step.toByteArray()), answer));
        assertEquals(first.state().getTerminalResult(), second.state().getResult());
        var values = second.state().getResult().getProductValue();
        var triple = values.getComponents(0).getProductValue();
        var pair = triple.getComponents(0).getProductValue();
        assertEquals(100L, pair.getComponents(0).getTimestampMillis());
        assertEquals(100L, pair.getComponents(1).getTimestampMillis());
        assertEquals(777L, triple.getComponents(1).getTimestampMillis());
        assertEquals(777L, values.getComponents(1).getTimestampMillis());
        assertEquals(1, managed.getHeader().getStateVersion());
        assertTrue(step.hasCheckpoint());
    }

    @Test
    void delayedTimerUsesItsObservationForTheValueAndEmissionForTheContinuation() {
        var script = Source.create("relang", "let fired = await timer(1s); (fired & now());");
        var waiting = applied(ManagedTransition.apply(script, "v1", null, START));
        var id = waiting.state().getAwaitedHandleId();
        assertEquals(List.of(new RegisterTimer(id, 1100)), waiting.commands());
        var early = new Envelope("job", "early", 2000, new TimerFired(id, 1099));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(script, "v1", waiting.state(), early));
        var firing = new Envelope("job", "due", 2000, new TimerFired(id, 1500));
        var result = applied(ManagedTransition.apply(script, "v1", waiting.state(), firing));
        assertEquals(result, ManagedTransition.apply(script, "v1", waiting.state(), firing));
        var times = result.state().getTerminalResult().getProductValue();
        assertEquals(1500, times.getComponents(0).getTimestampMillis());
        assertEquals(2000, times.getComponents(1).getTimestampMillis());
        assertEquals(result, ManagedTransition.apply(script, "v1", result.state(), firing));
    }

    @Test
    void malformedRepliesAndLossySnapshotsCannotRunGuestCode() {
        var script = Source.create("relang", "await timer(1ms); 42;");
        var waiting = applied(ManagedTransition.apply(script, "v1", null, START)).state();
        var id = waiting.getAwaitedHandleId();
        var malformed = LocalValue.newBuilder();
        malformed.getListValueBuilder().addElements(LocalValue.getDefaultInstance());
        var reply = new Envelope("job", "reply", 200, new Completion(id, malformed.build()));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(script, "v1", waiting, reply));

        var extra = UnknownFieldSet.newBuilder().mergeVarintField(999, 42).build();
        var unsupported = waiting.toBuilder().setUnknownFields(extra).build();
        var valid = new Envelope("job", "reply", 200, new TimerFired(id, 200));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(script, "v1", unsupported, valid));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(script, "other", waiting, valid));
        var changed = Source.create("relang", "await timer(1ms); 43;");
        var rejection = assertInstanceOf(Rejected.class, ManagedTransition.apply(changed, "v1", waiting, valid));
        assertTrue(rejection.diagnostic().contains("RL3006"));
        assertEquals(42, applied(ManagedTransition.apply(script, "v1", waiting, valid)).state().getTerminalResult().getLongValue());
    }

    @Test
    void rejectsReservedManualLifecycleEvenWithAValidChecksum() {
        var source = Source.create("relang", "await timer(1s); 42;");
        var waiting = applied(ManagedTransition.apply(source, "v1", null, START)).state();
        var manual = waiting.toBuilder().clearAwaitedHandleId().clearChecksum();
        manual.getHeaderBuilder().setLifecycle("CHECKPOINT");
        var continuation = ResumableStateProto.newBuilder().addAllFrames(waiting.getFramesList()).build();
        manual.getHeaderBuilder().setContinuationHash(SnapshotCodec.checksum(continuation));
        manual.setChecksum(SnapshotCodec.checksum(manual.build()));
        var rejected = assertThrows(SnapshotException.class, () -> ResumableState.fromProto(manual.build()));
        assertTrue(rejected.getMessage().contains("Invalid lifecycle"), rejected::getMessage);
        assertInstanceOf(Rejected.class, ManagedTransition.apply(source, "v1", manual.build(),
                new Envelope("job", "resume", 2000, new Resume())));
    }

    @Test
    void signalIngressDoesNotBypassTheFirstEligibleMatch() {
        var script = Source.create("relang", "signal Go { n: Int } let x = await receive<Go>() catch return; x.n;");
        var waiting = applied(ManagedTransition.apply(script, "v1", null, START)).state();
        var id = waiting.getAwaitedHandleId();
        var one = new SignalAccepted("first", "Go", StateValueCodec.toProto(new ReLangRecord("Go", java.util.Map.of("n", 1L))));
        var two = new SignalAccepted("second", "Go", StateValueCodec.toProto(new ReLangRecord("Go", java.util.Map.of("n", 2L))));
        var first = applied(ManagedTransition.apply(script, "v1", waiting, new Envelope("job", "a", 200, one)));
        var both = applied(ManagedTransition.apply(script, "v1", first.state(), new Envelope("job", "b", 201, two)));
        var wrong = new Envelope("job", "c", 202, new SignalMatched(id, "second"));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(script, "v1", both.state(), wrong));
        var match = new Envelope("job", "d", 203, new SignalMatched(id, "first"));
        var result = applied(ManagedTransition.apply(script, "v1", both.state(), match));
        assertEquals(1, result.state().getTerminalResult().getLongValue());
        assertEquals(result, ManagedTransition.apply(script, "v1", result.state(), match));
    }

    @Test
    void ownerClosureReleasesTheLosingTimer() {
        var script = Source.create("relang", "let a = timer(1s); let b = timer(2s); await (a or b); 42;");
        var waiting = applied(ManagedTransition.apply(script, "v1", null, START));
        var a = waiting.commands().getFirst().operationId();
        var b = waiting.commands().getLast().operationId();
        var winner = new Envelope("job", "win", 1100, new TimerFired(a, 1100));
        var next = applied(ManagedTransition.apply(script, "v1", waiting.state(), winner));
        assertEquals(List.of(new Release(b)), next.commands());
        var late = new Envelope("job", "late", 2100, new TimerFired(b, 2100));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(script, "v1", next.state(), late));
    }

    @Test
    void aliasOfLosingTimerObservesItsOwnFiring() {
        var script = Source.create("relang", "let a = timer(1s); let b = timer(2s); await (a or b); await b;");
        var waiting = applied(ManagedTransition.apply(script, "v1", null, START));
        var a = waiting.commands().getFirst().operationId();
        var winner = new Envelope("job", "win", 1100, new TimerFired(a, 1100));
        var next = applied(ManagedTransition.apply(script, "v1", waiting.state(), winner));
        assertEquals(List.of(), next.commands());
        var b = waiting.commands().getLast().operationId();
        assertEquals(b, next.state().getAwaitedHandleId());
        var late = new Envelope("job", "late", 2100, new TimerFired(b, 2100));
        var done = applied(ManagedTransition.apply(script, "v1", next.state(), late));
        assertEquals(2100, done.state().getTerminalResult().getTimestampMillis());
        assertEquals(next, ManagedTransition.apply(script, "v1", waiting.state(), winner));
    }

    @Test
    void refusesMalformedProductArityAndUnsupportedWorkerFormats() {
        var script = Source.create("relang", "let p = (1 & 2); await timer(1ms); p;");
        var waiting = applied(ManagedTransition.apply(script, "v1", null, START)).state();
        assertEquals(5, waiting.getHeader().getSnapshotVersion());
        var json = ResumableState.fromProto(waiting).toJson();
        for (int version : List.of(4, 6)) {
            var changed = waiting.toBuilder().setHeader(waiting.getHeader().toBuilder().setSnapshotVersion(version));
            changed.clearChecksum();
            changed.setChecksum(SnapshotCodec.checksum(changed.build()));
            assertThrows(SnapshotException.class, () -> ResumableState.fromProto(changed.build()).validate());
            var invalid = json.replace("\"snapshotVersion\":5", "\"snapshotVersion\":" + version);
            assertThrows(SnapshotException.class, () -> ResumableState.fromJson(invalid));
        }
        var product = com.google.gson.JsonParser.parseString("{\"__type\":\"product\",\"value\":[1,2,3]}");
        assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromJson(product, null));
    }

    @Test
    void threeTimersProjectAndResolveInCreationOrderAcrossBothCodecs() throws IOException {
        var script = Source.create("relang", """
                let all = timer(1ms) and timer(2ms) and timer(3ms);
                let (ha & hb & hc) = all.awaitables();
                let (a & b & c) = await all catch return;
                (a & b & c & ha.value() & hb.value() & hc.value())
                """);
        var waiting = applied(ManagedTransition.apply(script, "v1", null, START));
        var ids = waiting.commands().stream().map(Command::operationId).toList();
        assertEquals(3, ids.size());
        var state = waiting.state();
        var group = state.getAwaitablesOrThrow(state.getAwaitedHandleId()).getOperation();
        assertEquals(ids, group.getChildrenList());
        for (int i : List.of(2, 0, 1)) {
            var roundTrip = ResumableState.fromJson(ResumableState.fromProto(state).toJson());
            var saved = ResumableStateProto.parseFrom(roundTrip.toProto().toByteArray());
            var event = new Envelope("job", "tick" + i, 110, new TimerFired(ids.get(i), 101 + i));
            var result = applied(ManagedTransition.apply(script, "v1", saved, event));
            assertTrue(result.commands().isEmpty());
            state = result.state();
        }
        var times = List.of(new ReLangTimestamp(101), new ReLangTimestamp(102), new ReLangTimestamp(103));
        var expected = ReLangProduct.fold(java.util.stream.Stream.concat(times.stream(), times.stream()).toList());
        assertEquals(expected, StateValueCodec.fromProto(state.getTerminalResult(), null));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "(timer(2ms) and timer(3ms))", "pair()", "if true { timer(2ms) and timer(3ms) } else { timer(4ms) and timer(5ms) }"
    })
    void aGroupedJoinRemainsOneRightOperand(String operand) {
        var script = Source.create("relang", """
                fn pair() = timer(2ms) and timer(3ms);
                let joined = timer(1ms) and %s;
                let (a & (b & c)) = await joined catch return;
                (a & (b & c))
                """.formatted(operand));
        var waiting = applied(ManagedTransition.apply(script, "v1", null, START));
        var state = waiting.state();
        for (int i = 0; i < 3; i++) {
            var id = waiting.commands().get(i).operationId();
            var event = new Envelope("job", "tick" + i, 110, new TimerFired(id, 101 + i));
            state = applied(ManagedTransition.apply(script, "v1", state, event)).state();
        }
        var pair = state.getTerminalResult().getProductValue();
        assertEquals(101, pair.getComponents(0).getTimestampMillis());
        assertEquals(102, pair.getComponents(1).getProductValue().getComponents(0).getTimestampMillis());
        assertEquals(103, pair.getComponents(1).getProductValue().getComponents(1).getTimestampMillis());
    }

    @Test
    void losingJoinCannotWithdrawItsTimerThroughReceiveCancellation() {
        var script = Source.create("relang", """
                signal Go { n: Int }
                let t = timer(2s);
                let g = receive<Go>() and t;
                let ready = timer(1ms);
                await ready;
                await (g or ready);
                await t;
                """);
        var waiting = applied(ManagedTransition.apply(script, "v1", null, START));
        var timer = assertInstanceOf(RegisterTimer.class, waiting.commands().getFirst());
        var first = new TimerFired(waiting.state().getAwaitedHandleId(), 101);
        waiting = applied(ManagedTransition.apply(script, "v1", waiting.state(), new Envelope("job", "first", 101, first)));
        assertEquals(timer.operationId(), waiting.state().getAwaitedHandleId());
        var event = new Envelope("job", "due", 2100, new TimerFired(timer.operationId(), 2100));
        var done = applied(ManagedTransition.apply(script, "v1", waiting.state(), event));
        assertEquals(2100, done.state().getTerminalResult().getTimestampMillis());
    }
}
