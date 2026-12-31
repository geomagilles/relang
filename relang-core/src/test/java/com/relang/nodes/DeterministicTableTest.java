package com.relang.nodes;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DeterministicTableTest {
    private static String identity(ReLangFailure failure) {
        return (String) ((ReLangRecord) failure.member("meta")).getField("id");
    }

    @Test
    void failureIdentityAndDecisiveCauseSurviveRecovery() throws Exception {
        var table = new AwaitableTable();
        table.beginManaged("job", 0);
        var request = table.request("charge", 7L, 2, new ReLangDuration(10));
        assertEquals(AwaitableTable.stepOperationId("job", 0), request.getId());
        var receive = table.receive("Paid");
        var join = table.combine(true, receive, request);
        var state = new ResumableState();
        state.pushFrame(new FrameState(Map.of("request", request, "join", join), List.of(1)));
        state.setAwaitedHandleId(join.getId());
        state.capture("source", "bindings", null, table, null);
        var input = state.toProtoBytes();
        var fromJson = ResumableState.fromJson(state.toJson());
        var fromProto = ResumableState.fromProtoBytes(input);

        for (var restored : List.of(fromJson, fromProto)) {
            var next = restored.getAwaitableTable();
            next.manage(() -> { throw new AssertionError("Unexpected host clock read"); });
            next.beginManaged("job", 10);
            assertEquals(0, next.createdAt());
            assertEquals(10, next.now());
            assertTrue(next.fireDue());
            assertFalse(next.fireDue());
            assertTrue(next.get(receive.getId()).isPending());
            next.cancel(next.get(receive.getId()));
            assertEquals("ActionTimedOut", ((ReLangFailure) next.get(request.getId()).getResult()).getMessage());
            var aggregate = (ReLangFailure) next.get(join.getId()).getResult();
            assertEquals("AndFailed", aggregate.getMessage());
            assertEquals(next.get(request.getId()).getResult(), aggregate.member("cause"));
            assertNotEquals(identity(aggregate), identity((ReLangFailure) aggregate.member("cause")));
            assertEquals("ActionCanceled", ((ReLangFailure) next.get(receive.getId()).getResult()).getMessage());
            for (var handle : next.getAll().values()) assertEquals(10, handle.resolvedAt());
            restored.advanceRevision(false);
            assertEquals(request.getId(), next.get(join.getId()).operation().winner());
            assertEquals("", ExecutionDescription.from(restored, "code").decisions().getFirst().winner());
            assertTrue(next.get(request.getId()).resolutionOrder() < next.get(receive.getId()).resolutionOrder());
            assertRejectedCause(restored, join.getId(), (ReLangFailure) next.get(receive.getId()).getResult());
            for (var copy : List.of(restored.checkpointView(), ResumableState.fromJson(restored.toJson()),
                    ResumableState.fromProtoBytes(restored.toProtoBytes()))) {
                assertEquals(aggregate, copy.getAwaitableTable().get(join.getId()).getResult());
            }
        }
        assertArrayEquals(input, state.toProtoBytes());
        assertEquals(fromJson.toProto(), fromProto.toProto());
        assertEquals(fromJson.toJson(), fromProto.toJson());
    }

    @Test
    void twoTimeoutsAtTheSameTimeRetainDistinctReplayableIdentities() {
        var table = new AwaitableTable();
        var replay = new AwaitableTable();
        for (var run : List.of(table, replay)) {
            run.beginManaged("job", 77, 2);
            var first = run.request("echo", 1L, 1, new ReLangDuration(10));
            var second = run.request("echo", 1L, 1, new ReLangDuration(10));
            run.beginManaged("job", 87, 3);
            assertTrue(run.fireDue());
            assertTrue(run.fireDue());
            assertNotEquals(identity((ReLangFailure) first.getResult()), identity((ReLangFailure) second.getResult()));
        }
        table.getAll().forEach((id, h) -> assertEquals(h.getResult(), replay.get(id).getResult()));
        assertThrows(IllegalArgumentException.class, () -> replay.beginManaged("other", 77, 4));
    }

    @Test
    void duplicateFailureOrderIsRejectedInBothCodecs() {
        var table = new AwaitableTable();
        table.beginManaged("job", 0);
        var first = table.request("a", 1L, 1, new ReLangDuration(10));
        var second = table.request("b", 2L, 1, new ReLangDuration(10));
        table.beginManaged("job", 10);
        assertTrue(table.fireDue());
        assertTrue(table.fireDue());
        var state = new ResumableState();
        state.capture("source", "bindings", null, table, first.getResult());
        second.restoreResult(second.getResult(), second.resolvedAt(), first.resolutionOrder());
        var json = state.toJson();
        var proto = state.toProto();
        assertTrue(assertThrows(SnapshotException.class, () -> ResumableState.fromJson(json))
                .getMessage().contains("Duplicate failure order"));
        assertTrue(assertThrows(SnapshotException.class, () -> ResumableState.fromProto(proto))
                .getMessage().contains("Duplicate failure order"));
    }

    @Test
    void rejectsSuccessfulJoinWithReorderedValuesOrMissingDecision() {
        var table = new AwaitableTable();
        table.beginManaged("job", 1);
        var first = table.receive("First");
        var second = table.receive("Second");
        var join = table.combine(true, first, second);
        second.resolve(2L);
        first.resolve(1L);
        var state = new ResumableState();
        state.pushFrame(new FrameState(Map.of(), List.of(1)));
        state.setAwaitedHandleId(join.getId());
        state.capture("source", "bindings", null, table, null);
        var saved = state.toProto();
        var original = saved.getAwaitablesOrThrow(join.getId());
        for (var invalid : List.of(
                original.toBuilder().setResult(StateValueCodec.toProto(ReLangProduct.combine(2L, 1L))).build(),
                original.toBuilder().setStatus("PENDING").clearResult().clearResolutionOrder().clearResolvedAt().build())) {
            var damaged = saved.toBuilder().putAwaitables(join.getId(), invalid).clearChecksum();
            damaged.setChecksum(SnapshotCodec.checksum(damaged.build()));
            assertThrows(SnapshotException.class, () -> ResumableState.fromProto(damaged.build()));
        }
        join.restoreResult(ReLangProduct.combine(2L, 1L), join.resolvedAt(), join.resolutionOrder());
        assertThrows(SnapshotException.class, () -> ResumableState.fromJson(state.toJson()));
    }

    @Test
    void joinsChooseEarliestRecordedFailureAndRejectSubstitution() {
        var table = new AwaitableTable();
        table.beginManaged("job", 1);
        var left = table.request("a", 1L, 1, new ReLangDuration(10));
        var right = table.request("b", 1L, 1, new ReLangDuration(10));
        var failed = ReLangFailure.host("job", right.getId(), 1, "b", "declined");
        var race = table.combine(false, left, right);
        var premature = ReLangFailure.create("OrFailed", "job", race.getId(), 1,
                Map.of("causes", new ReLangList(List.of(failed, failed))));
        assertThrows(IllegalArgumentException.class, () -> race.fail(premature));
        assertTrue(race.isPending());
        assertThrows(IllegalArgumentException.class, () -> left.fail(failed));
        assertThrows(IllegalArgumentException.class, () -> right.fail(
                ReLangFailure.host("other", right.getId(), 1, "b", "declined")));
        assertThrows(IllegalArgumentException.class, () -> right.fail(
                ReLangFailure.host("job", right.getId(), 1, "a", "declined")));
        right.fail(failed);
        left.fail(ReLangFailure.host("job", left.getId(), 1, "a", "unavailable"));
        var join = table.combine(true, left, right);
        assertEquals(failed, ((ReLangFailure) join.getResult()).member("cause"));
        var state = new ResumableState();
        state.pushFrame(new FrameState(Map.of(), List.of(1)));
        state.setAwaitedHandleId(join.getId());
        state.capture("source", "bindings", null, table, null);
        assertRejectedCause(state, join.getId(), (ReLangFailure) left.getResult());
    }

    @Test
    void canceledNestedOperandCannotReplaceTheTriggerEvenWithARewrittenWinner() {
        for (boolean all : List.of(true, false)) {
            var table = new AwaitableTable();
            table.beginManaged("job", 0);
            var nested = table.combine(all, table.receive("Go"), table.receive("Go"));
            var request = table.request("charge", 1L, 1, new ReLangDuration(5));
            var join = table.combine(true, nested, request);
            var state = new ResumableState();
            state.pushFrame(new FrameState(Map.of(), List.of(1)));
            state.setAwaitedHandleId(join.getId());
            state.capture("source", "bindings", null, table, null);
            table.beginManaged("job", 5);
            assertTrue(table.fireDue());
            assertEquals(request.getId(), join.operation().winner());
            assertTrue(nested.isPending());
            table.cancel(nested);
            assertRejectedCause(state, join.getId(), (ReLangFailure) nested.getResult());
        }
    }

    @Test
    void canceledReceiveCannotReplaceAnEarlierFailedNestedJoin() {
        var table = new AwaitableTable();
        table.beginManaged("job", 0);
        var request = table.request("charge", 1L, 1, new ReLangDuration(5));
        var nested = table.combine(true, request, request);
        var receive = table.receive("Go");
        var join = table.combine(true, nested, receive);
        var state = new ResumableState();
        state.pushFrame(new FrameState(Map.of(), List.of(1)));
        state.setAwaitedHandleId(join.getId());
        state.capture("source", "bindings", null, table, null);
        table.beginManaged("job", 5);
        assertTrue(table.fireDue());
        assertEquals(nested.getId(), join.operation().winner());
        assertTrue(receive.isPending());
        table.cancel(receive);
        assertRejectedCause(state, join.getId(), (ReLangFailure) receive.getResult());
    }

    @Test
    void sharedTransitionPreservesRaceTies() {
        var table = new AwaitableTable();
        table.beginManaged("job", 0);
        var timer = table.timer(new ReLangDuration(1));
        var receive = table.receive("Go");
        var first = table.combine(false, timer, receive);
        var second = table.combine(true, timer, timer);
        var winner = table.combine(false, second, first);
        table.beginManaged("job", 1);
        assertTrue(table.fireDue());
        assertTrue(receive.isPending());
        assertEquals(first.resolutionOrder(), second.resolutionOrder());
        assertEquals(second.getId(), winner.operation().winner());
        var state = new ResumableState();
        state.pushFrame(new FrameState(Map.of(), List.of(1)));
        state.setAwaitedHandleId(receive.getId());
        state.capture("source", "bindings", null, table, null);
        for (var copy : List.of(ResumableState.fromProto(state.toProto()), ResumableState.fromJson(state.toJson()))) {
            var restored = copy.getAwaitableTable();
            for (var id : List.of(first.getId(), second.getId(), winner.getId())) {
                assertEquals(timer.resolutionOrder(), restored.get(id).resolutionOrder());
            }
            assertEquals(second.getId(), restored.get(winner.getId()).operation().winner());
        }
    }

    @Test
    void constructedCompositeCannotBorrowAnUnrelatedResolutionPosition() {
        for (boolean all : List.of(false, true)) {
            var table = new AwaitableTable();
            table.beginManaged("job", 1);
            var first = table.timer(new ReLangDuration(0));
            var second = table.timer(new ReLangDuration(0));
            var unrelated = table.timer(new ReLangDuration(0));
            for (var timer : List.of(first, second, unrelated)) assertTrue(table.fireDue(timer, 1));
            var group = table.combine(all, first, second);
            var state = new ResumableState();
            state.capture("source", "bindings", null, table, group.getResult());
            assertEquals(state.toProto(), ResumableState.fromProto(state.toProto()).toProto());
            for (long invalid : List.of(unrelated.resolutionOrder(), group.resolutionOrder() + 1)) {
                group.restoreResult(group.getResult(), group.resolvedAt(), invalid);
                assertThrows(SnapshotException.class, () -> ResumableState.fromProto(state.toProto()));
                assertThrows(SnapshotException.class, () -> ResumableState.fromJson(state.toJson()));
            }
        }
    }

    @Test
    void rejectsChangingOrErasingAnEqualValuedRaceDecision() {
        var table = new AwaitableTable();
        table.beginManaged("job", 1);
        var left = table.timer(new ReLangDuration(0));
        var right = table.timer(new ReLangDuration(0));
        var race = table.combine(false, left, right);
        assertTrue(table.fireDue(right, 1));
        assertTrue(table.fireDue(left, 1));
        assertEquals(left.getResult(), right.getResult());
        assertEquals(right.getId(), race.operation().winner());
        var state = new ResumableState();
        state.capture("source", "bindings", null, table, 42L);
        var saved = state.toProto();
        var original = saved.getAwaitablesOrThrow(race.getId());
        var switched = original.toBuilder();
        switched.getOperationBuilder().setWinner(left.getId());
        var erased = original.toBuilder().clearResult().setStatus("PENDING").clearResolvedAt().clearResolutionOrder();
        erased.getOperationBuilder().clearWinner();
        for (var invalid : List.of(switched.build(), erased.build(),
                original.toBuilder().setResult(StateValueCodec.toProto(new ReLangTimestamp(2))).build())) {
            var damaged = saved.toBuilder().putAwaitables(race.getId(), invalid).clearChecksum();
            damaged.setChecksum(SnapshotCodec.checksum(damaged.build()));
            assertThrows(SnapshotException.class, () -> ResumableState.fromProto(damaged.build()));
        }
        race.operation().winner(left.getId());
        assertThrows(SnapshotException.class, () -> ResumableState.fromJson(state.toJson()));
    }

    private static void assertRejectedCause(ResumableState state, String join, ReLangFailure substitute) {
        var original = state.toProto();
        var wrong = ReLangFailure.create("AndFailed", "job", join, original.getAwaitablesOrThrow(join).getResolvedAt(), Map.of("cause", substitute));
        var entry = original.getAwaitablesOrThrow(join).toBuilder().setResult(StateValueCodec.toProto(wrong));
        for (boolean changeDecision : List.of(false, true)) {
            if (changeDecision) entry.getOperationBuilder().setWinner(substitute.sourceId());
            var edited = original.toBuilder().putAwaitables(join, entry.build()).clearChecksum();
            var invalid = edited.setChecksum(SnapshotCodec.checksum(edited.build())).build();
            var error = assertThrows(SnapshotException.class, () -> ResumableState.fromProto(invalid));
            assertTrue(error.getMessage().contains("Invalid aggregate failure"));
            var copy = ResumableState.fromProto(original);
            var handle = copy.getAwaitableTable().get(join);
            handle.restoreResult(wrong, handle.resolvedAt(), handle.resolutionOrder());
            if (changeDecision) handle.operation().winner(substitute.sourceId());
            var json = copy.toJson();
            var jsonError = assertThrows(SnapshotException.class, () -> ResumableState.fromJson(json));
            assertTrue(jsonError.getMessage().contains("Invalid aggregate failure"));
        }
        assertEquals(original, ResumableState.fromProto(original).toProto());
    }

    @Test
    void stepJoinsKeepOrdinalGapsAndSharedDecisionOrder() {
        var table = new AwaitableTable();
        table.beginStep("job", 1, 4);
        var first = table.dispatch("a", null);
        assertEquals(AwaitableTable.stepOperationId("job", 5), table.newId());
        var second = table.dispatch("b", null);
        var join = table.combine(true, first, second);
        assertEquals(5, first.sequence());
        assertEquals(7, second.sequence());
        assertEquals(8, join.sequence());
        assertEquals(AwaitableTable.stepOperationId("job", 7), join.getId());
        second.resolve(2L);
        first.resolve(1L);
        assertEquals(1, second.resolutionOrder());
        assertEquals(2, first.resolutionOrder());
        assertEquals(2, join.resolutionOrder());
        assertEquals(ReLangProduct.combine(1L, 2L), join.getResult());
    }

    @Test
    void dispatchUsesTheHostAttemptIdentityAndRejectsReuse() {
        var table = new AwaitableTable();
        table.beginManaged("job", 100);
        var operation = table.request("charge", 7L, 2, new ReLangDuration(10)).operation();
        var first = operation.begin(100, "attempt-1");
        assertEquals("attempt-1", first.id());
        operation.reconcile(first.id(), Operation.Outcome.INVALIDATED, "fenced");
        assertThrows(IllegalArgumentException.class, () -> operation.begin(101, "attempt-1"));
        assertEquals("attempt-2", operation.begin(101, "attempt-2").id());
    }
}
