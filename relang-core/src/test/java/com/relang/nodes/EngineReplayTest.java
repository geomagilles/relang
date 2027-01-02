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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EngineReplayTest {
    private static final Envelope START = new Envelope("job", "start", 100,
            new Start("job", List.of(), List.of(), false));

    private static <S> Applied<S> applied(Result<S> result) {
        if (result instanceof Applied<S> applied) return applied;
        throw new AssertionError(result);
    }

    @Test
    void firingUsesOneObservationEvenWhenHostClockAdvancesDuringResolution() {
        var table = new AwaitableTable();
        var clock = new java.util.concurrent.atomic.AtomicLong(100);
        table.manage(clock::getAndIncrement);
        var timer = table.timer(new ReLangDuration(0));
        assertTrue(table.fireDue());
        assertEquals(new ReLangTimestamp(timer.resolvedAt()), timer.getResult());
        assertEquals(timer.resolvedAt() + 1, table.now());
    }

    @Test
    void bothBackendsUseOneClockUntilTheNextEvent() throws IOException {
        var code = "let saved = now(); await timer(1ms); (self.createdAt & saved & now() & now());";
        var script = Source.create("relang", code);
        var compiled = StepProgram.load(StepProgram.compile(code));
        var managed = applied(ManagedTransition.apply(script, "v1", null, START)).state();
        var started = applied(StepProtocol.step(compiled, null, START));
        var step = started.state();
        var resume = new Envelope("job", "next", 777, new TimerFired(managed.getAwaitedHandleId(), 777));
        var answer = new Envelope("job", "next", 777, new TimerFired(
                started.commands().getFirst().operationId(), 777));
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
    void distinctTimerFiringsCannotBecomeASharedTransitionBeforeRaceConstruction() {
        var script = Source.create("relang", """
                let a = timer(1ms)
                let b = timer(1ms)
                await a
                await b
                await timer(1ms)
                let winner = wait (a or b) catch return
                winner == b
                """);
        var root = applied(ManagedTransition.apply(script, "v1", null, START));
        var a = root.commands().getFirst().operationId();
        var b = root.commands().getLast().operationId();
        var first = new Envelope("job", "first", 101, new TimerFired(b, 101));
        var second = new Envelope("job", "second", 101, new TimerFired(a, 101));
        var partial = applied(ManagedTransition.apply(script, "v1", root.state(), first)).state();
        var saved = applied(ManagedTransition.apply(script, "v1", partial, second)).state();
        var restored = ResumableState.fromJson(ResumableState.fromProto(saved).toJson());
        var gate = new Envelope("job", "gate", 102, new TimerFired(saved.getAwaitedHandleId(), 102));
        var done = applied(ManagedTransition.apply(script, "v1", restored.toProto(), gate));
        assertEquals(StateValueCodec.toProto(true), done.state().getTerminalResult());

        var table = restored.getAwaitableTable();
        var later = table.get(a);
        var earlier = table.get(b);
        assertEquals(earlier.resolvedAt(), later.resolvedAt());
        assertTrue(earlier.resolutionOrder() < later.resolutionOrder());
        later.restoreResult(later.getResult(), later.resolvedAt(), earlier.resolutionOrder());
        var proto = restored.toProto();
        var json = restored.toJson();
        assertThrows(SnapshotException.class, () -> ResumableState.fromProto(proto));
        assertThrows(SnapshotException.class, () -> ResumableState.fromJson(json));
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
    void withdrawsDistinctTimersThroughSettledAndSharedGraphsWithoutChangingTheWinner() {
        var script = Source.create("relang", """
                let first = timer(1ms)
                let second = timer(1h)
                let third = timer(2h)
                let race = first or second
                let join = second and third
                await race;
                [race, race].cancel()
                join.cancel()
                await timer(1ms)
                await second
                """);
        var root = applied(ManagedTransition.apply(script, "v1", null, START));
        var fired = new Envelope("job", "tick", 101, new TimerFired(root.commands().getFirst().operationId(), 101));
        var next = applied(ManagedTransition.apply(script, "v1", root.state(), fired));
        var checked = ResumableState.fromJson(ResumableState.fromProto(next.state()).toJson());
        var handles = List.copyOf(checked.getAwaitableTable().getAll().values());
        assertEquals(6, handles.size());
        var first = handles.getFirst();
        assertTrue(first.isResolved());
        assertFalse(first.cancellationRequested());
        assertEquals(first.getId(), handles.get(3).operation().winner());
        assertEquals(handles.get(1).getId(), handles.get(4).operation().winner());
        for (var timer : handles.subList(1, 3)) {
            assertEquals("requested", timer.cancellationReason());
            assertEquals(timer.canceledFailure(101), timer.getResult());
        }
        var gate = handles.getLast().getId();
        assertEquals(List.of(new Release(handles.get(1).getId()), new Release(handles.get(2).getId()),
                new RegisterTimer(gate, 102)), next.commands());
        var resume = new Envelope("job", "resume", 102, new TimerFired(gate, 102));
        var done = applied(ManagedTransition.apply(script, "v1", checked.toProto(), resume));
        assertEquals(StateValueCodec.toProto(handles.get(1).getResult()), done.state().getTerminalResult());
    }

    @Test
    void keepsTheFirstCancellationThroughOwnerClosureAndReconciliation() {
        var script = Source.create("relang", "await request(\"pay\", 7, 2, 1h)");
        var waiting = applied(ManagedTransition.apply(script, "v1", null, START)).state();
        var state = ResumableState.fromProto(waiting);
        var table = state.getAwaitableTable();
        table.beginManaged("job", 101);
        var id = waiting.getAwaitedHandleId();
        var h = table.get(id);
        h.operation().begin(101, "attempt");
        var unsolicited = state.toProto();
        table.cancel(h);
        table.cancel(h);
        assertTrue(h.isPending());
        assertTrue(h.operation().uncertain());
        state.advanceRevision(false);
        var restored = ResumableState.fromJson(state.toJson()).toProto();
        var cancel = new Envelope("job", "cancel", 102, new Cancel());
        var closed = applied(ManagedTransition.apply(script, "v1", restored, cancel));
        assertEquals(List.of(), closed.commands());
        assertEquals("requested", closed.state().getAwaitablesOrThrow(id).getCancellationReason());
        var proof = new Envelope("job", "proof", 103, new Invalidated(id, "attempt", "fenced", true, true));
        var absent = applied(ManagedTransition.apply(script, "v1", closed.state(), proof)).state();
        assertEquals(StateValueCodec.toProto(h.canceledFailure(103)), absent.getAwaitablesOrThrow(id).getResult());
        var conflict = ReLangFailure.create("ActionCanceled", "job", id, 103, Map.of(
                "actionType", "host", "actionName", "pay", "canceledAt", new ReLangTimestamp(103),
                "reason", new ReLangRecord("CancellationReason", Map.of("code", "owner"))));
        var wrong = new Envelope("job", "wrong", 103, new Confirmed(id, "attempt", StateValueCodec.toProto(conflict), "bad"));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(script, "v1", closed.state(), wrong));
        var confirmed = new Envelope("job", "canceled", 103,
                new Confirmed(id, "attempt", StateValueCodec.toProto(h.canceledFailure(103)), "ok"));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(script, "v1", unsolicited, confirmed));
        var canceled = applied(ManagedTransition.apply(script, "v1", closed.state(), confirmed)).state();
        var result = canceled.getAwaitablesOrThrow(id);
        assertEquals(StateValueCodec.toProto(h.canceledFailure(103)), result.getResult());
        for (var invalid : List.of(result.toBuilder().setCancellationReason("owner").build(),
                result.toBuilder().clearCancellationRequested().clearCancellationReason().build())) {
            var damaged = canceled.toBuilder().putAwaitables(id, invalid).clearChecksum();
            damaged.setChecksum(SnapshotCodec.checksum(damaged.build()));
            assertThrows(SnapshotException.class, () -> ResumableState.fromProto(damaged.build()));
        }
        var mirror = ResumableState.fromProto(canceled).checkpointView();
        assertFalse(mirror.getAwaitableTable().get(id).cancellationRequested());
        assertEquals(result.getResult(), mirror.toProto().getAwaitablesOrThrow(id).getResult());
        var reply = new Envelope("job", "receipt", 103, new Confirmed(id, "attempt", StateValueCodec.toProto(7L), "ok"));
        var paid = applied(ManagedTransition.apply(script, "v1", closed.state(), reply)).state();
        assertEquals("CANCELED", paid.getHeader().getLifecycle());
        assertEquals(7L, paid.getAwaitablesOrThrow(id).getResult().getLongValue());
        assertEquals("requested", paid.getAwaitablesOrThrow(id).getCancellationReason());
        assertEquals(0, paid.getAwaitablesOrThrow(id).getObservations());
    }

    @Test
    void withdrawalCanWakeGuestAndCancelTheNowUnsentRequest() {
        var script = Source.create("relang", """
                let b = request("echo", 9, 2, 1h)
                await timer(1ms)
                b.cancel()
                b.hasFailed()
                """);
        var root = applied(ManagedTransition.apply(script, "v1", null, START));
        var state = ResumableState.fromProto(root.state());
        var table = state.getAwaitableTable();
        table.beginManaged("job", 100);
        var id = root.commands().getFirst().operationId();
        var h = table.get(id);
        h.operation().begin(100, "attempt");
        state.advanceRevision(false);
        var tick = new Envelope("job", "tick", 101, new TimerFired(state.getAwaitedHandleId(), 101));
        var blocked = applied(ManagedTransition.apply(script, "v1", state.toProto(), tick)).state();
        assertFalse(blocked.getAwaitablesOrThrow(id).hasResult());
        var withdraw = new Envelope("job", "withdraw", 102, new Withdrawn(id, "attempt"));
        var done = applied(ManagedTransition.apply(script, "v1", blocked, withdraw));
        assertEquals(StateValueCodec.toProto(true), done.state().getTerminalResult());
        assertEquals(List.of(new RequestCancellation(id)), done.commands());
        var canceled = done.state().getAwaitablesOrThrow(id);
        assertEquals(0, canceled.getOperation().getAttemptsCount());
        assertEquals("requested", canceled.getCancellationReason());
        h.requestCancellation("requested");
        assertEquals(StateValueCodec.toProto(h.canceledFailure(102)), canceled.getResult());
        for (var wrong : List.of(canceled.toBuilder().setResult(StateValueCodec.toProto(9L)).build(),
                canceled.toBuilder().setCancellationReason("owner").build(),
                canceled.toBuilder().setResult(StateValueCodec.toProto(h.canceledFailure(103))).build())) {
            var damaged = done.state().toBuilder().putAwaitables(id, wrong).build();
            assertInstanceOf(Rejected.class, ManagedProtocol.project(blocked, withdraw, damaged));
        }
    }

    @Test
    void cancellationUsesOneObservationAcrossBothSnapshotCodecs() {
        var script = Source.create("relang", "let h = timer(1h); await timer(1s); await h;");
        var state = ResumableState.fromProto(applied(ManagedTransition.apply(script, "v1", null, START)).state());
        var table = state.getAwaitableTable();
        var timer = table.getAll().values().stream().filter(h -> !h.getId().equals(state.getAwaitedHandleId()))
                .findFirst().orElseThrow();
        var clock = new java.util.concurrent.atomic.AtomicLong(101);
        table.manage(clock::getAndIncrement);
        table.cancel(timer);
        for (var restored : List.of(ResumableState.fromProto(state.toProto()), ResumableState.fromJson(state.toJson()))) {
            var canceled = restored.getAwaitableTable().get(timer.getId());
            assertEquals(101, canceled.resolvedAt());
            assertEquals(canceled.canceledFailure(101), canceled.getResult());
        }
        assertEquals(102, table.now());
    }

    @Test
    void timerCheckpointRequiresMatchingVersionInBothDirections() {
        var source = Source.create("relang", "await timer(1ms); 42;");
        for (var writer : List.of("v1", "v2")) {
            var saved = applied(ManagedTransition.apply(source, writer, null, START)).state();
            var event = new Envelope("job", "fire", 101, new TimerFired(saved.getAwaitedHandleId(), 101));
            var other = writer.equals("v1") ? "v2" : "v1";
            assertInstanceOf(Rejected.class, ManagedTransition.apply(source, other, saved, event));
            assertEquals(42, applied(ManagedTransition.apply(source, writer, saved, event)).state()
                    .getTerminalResult().getLongValue());
        }
    }

    @Test
    void rejectsMalformedCancellationEvidenceInBothCodecs() throws IOException {
        var script = Source.create("relang", "let h = timer(1h); h.cancel(); await timer(1s);");
        var state = applied(ManagedTransition.apply(script, "v1", null, START)).state();
        var canceled = state.getAwaitablesMap().values().stream().filter(h -> h.getCancellationRequested())
                .findFirst().orElseThrow();
        for (var invalid : List.of(canceled.toBuilder().clearCancellationReason().build(),
                canceled.toBuilder().clearCancellationRequested().build(),
                canceled.toBuilder().clearCancellationRequested().clearCancellationReason().build(),
                canceled.toBuilder().setCancellationReason("bogus").build(),
                canceled.toBuilder().setCancellationReason("sibling").build(),
                canceled.toBuilder().setCancellationReason("owner").build())) {
            var changed = state.toBuilder().putAwaitables(canceled.getId(), invalid).clearChecksum();
            changed.setChecksum(SnapshotCodec.checksum(changed.build()));
            assertThrows(SnapshotException.class, () -> ResumableState.fromProto(changed.build()));
            var json = com.google.gson.JsonParser.parseString(ResumableState.fromProto(state).toJson()).getAsJsonObject();
            var handle = json.getAsJsonObject("awaitables").getAsJsonObject(canceled.getId());
            handle.addProperty("cancellationRequested", invalid.getCancellationRequested());
            handle.addProperty("cancellationReason", invalid.getCancellationReason());
            json.addProperty("checksum", java.util.HexFormat.of().formatHex(changed.getChecksum().toByteArray()));
            assertThrows(SnapshotException.class, () -> ResumableState.fromJson(json.toString()));
        }
        var mirror = ResumableState.fromProto(state).checkpointView();
        var json = mirror.toJson().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(mirror.toProto(), ResumableState.readCheckpointView(json, false).toProto());
        assertEquals(mirror.toProto(), ResumableState.readCheckpointView(mirror.toProtoBytes(), true).toProto());
    }

    @Test
    void refusesMalformedProductArityAndUnsupportedWorkerFormats() {
        var script = Source.create("relang", "let p = (1 & 2); await timer(1ms); p;");
        var waiting = applied(ManagedTransition.apply(script, "v1", null, START)).state();
        assertEquals(9, waiting.getHeader().getSnapshotVersion());
        var json = ResumableState.fromProto(waiting).toJson();
        for (int version : List.of(8, 10)) {
            var changed = waiting.toBuilder().setHeader(waiting.getHeader().toBuilder().setSnapshotVersion(version));
            changed.clearChecksum();
            changed.setChecksum(SnapshotCodec.checksum(changed.build()));
            assertThrows(SnapshotException.class, () -> ResumableState.fromProto(changed.build()).validate());
            var invalid = json.replace("\"snapshotVersion\":9", "\"snapshotVersion\":" + version);
            assertThrows(SnapshotException.class, () -> ResumableState.fromJson(invalid));
        }
        var product = com.google.gson.JsonParser.parseString("{\"__type\":\"product\",\"value\":[1,2,3]}");
        assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromJson(product, null));
    }

    @Test
    void threeTimersProjectAndResolveInCreationOrderAcrossBothCodecs() throws IOException {
        var script = Source.create("relang", """
                let all = timer(1ms) and timer(2ms) and timer(3ms);
                let (ha & hb & hc) = wait all catch return;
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

    @ParameterizedTest
    @ValueSource(strings = {"chain", "nested", "named", "hidden", "repeated"})
    void selectsOriginalDirectHandlesAndCollectsValuesAfterRecovery(String shape) throws IOException {
        var expression = switch (shape) {
            case "chain" -> "let group = a and b and c";
            case "nested" -> "let group = a and (b and c)";
            case "named" -> "let pair = b and c; let group = a and pair";
            case "hidden" -> "let pair: *(Timestamp & Timestamp) = b and c; let group = a and pair";
            case "repeated" -> "let group = a and b and c and b";
            default -> throw new AssertionError(shape);
        };
        var script = Source.create("relang", """
                let a = timer(1ms)
                let b = timer(2ms)
                let c = timer(3ms)
                %s
                let selected = wait group catch return
                let values = await group catch return
                await timer(1ms)
                (selected & values)
                """.formatted(expression));
        var root = applied(ManagedTransition.apply(script, "v1", null, START));
        var ids = root.commands().stream().map(Command::operationId).toList();
        assertEquals(3, ids.size());
        var state = root.state();
        var group = state.getAwaitedHandleId();
        var direct = state.getAwaitablesOrThrow(group).getOperation().getChildrenList();
        var times = List.of(new ReLangTimestamp(101), new ReLangTimestamp(102), new ReLangTimestamp(103));
        ReLangProduct expected;
        if (shape.equals("chain")) {
            assertEquals(ids, direct);
            expected = ReLangProduct.fold(times);
        } else if (shape.equals("repeated")) {
            assertEquals(List.of(ids.getFirst(), ids.get(1), ids.getLast(), ids.get(1)), direct);
            expected = ReLangProduct.combine(ReLangProduct.fold(times), times.get(1));
        } else {
            assertEquals(2, direct.size());
            assertEquals(ids.getFirst(), direct.getFirst());
            assertEquals(ids.subList(1, 3), state.getAwaitablesOrThrow(direct.getLast()).getOperation().getChildrenList());
            expected = ReLangProduct.combine(times.getFirst(), ReLangProduct.fold(times.subList(1, 3)));
        }
        for (int i : List.of(2, 1, 0)) {
            var event = new Envelope("job", "tick" + i, 110, new TimerFired(ids.get(i), 101 + i));
            var restored = ResumableState.fromJson(ResumableState.fromProto(state).toJson());
            state = applied(ManagedTransition.apply(script, "v1", restored.toProto(), event)).state();
            assertEquals(direct, state.getAwaitablesOrThrow(group).getOperation().getChildrenList());
        }
        var gate = new Envelope("job", "gate", 111, new TimerFired(state.getAwaitedHandleId(), 111));
        var done = applied(ManagedTransition.apply(script, "v1", ResumableStateProto.parseFrom(state.toByteArray()), gate));
        var finalState = ResumableState.fromProto(done.state());
        var table = finalState.getAwaitableTable();
        var answer = assertInstanceOf(ReLangProduct.class, finalState.terminalResult());
        assertEquals(ReLangProduct.fold(direct.stream().map(table::get).toList()), answer.get(0));
        assertEquals(expected, answer.get(1));
        assertEquals(2, table.get(group).observations());
        for (var id : direct) assertEquals(0, table.get(id).observations());
    }

    @Test
    void createsRightOperandAfterEarlyFailureButShortCircuitsBooleanAnd() {
        var source = Source.create("relang", """
                let a = timer(2h)
                a.cancel()
                let skipped = false and request("skipped", 1, 1, 10s).hasSucceeded()
                let group = a and request("live", 7, 1, 10s)
                group.hasFailed() and not skipped
                """);
        var done = applied(ManagedTransition.apply(source, "v1", null, START));
        assertEquals(StateValueCodec.toProto(true), done.state().getTerminalResult());
        assertEquals(1, done.commands().size());
        var live = assertInstanceOf(Dispatch.class, done.commands().getFirst());
        assertEquals("live", live.action());
        assertFalse(done.state().getAwaitablesOrThrow(live.operationId()).getCancellationRequested());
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
