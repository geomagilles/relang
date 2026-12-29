package com.relang.nodes;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DeterministicTableTest {
    private static String identity(ReLangFailure failure) {
        return (String) ((ReLangRecord) failure.member("meta")).getField("id");
    }

    private static ReLangFailure unwrap(AwaitableTable table) {
        return table.failure("ValueFailed", Map.of("operation", "unwrap"));
    }

    @Test
    void failureOrdinalsReplayWithinARevisionAndNeverDisplaceHandles() throws Exception {
        var table = new AwaitableTable();
        table.beginManaged("job", 0);
        var first = unwrap(table);
        var second = unwrap(table);
        assertNotEquals(identity(first), identity(second));
        var request = table.request("charge", 7L, 2, new ReLangDuration(10));
        assertEquals(AwaitableTable.stepOperationId("job", 0), request.getId());
        var receive = table.receive("Paid");
        var join = table.combine(true, request, receive);
        var state = new ResumableState();
        state.pushFrame(new FrameState(Map.of("first", first, "second", second), List.of(1)));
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
            assertNotEquals(identity(first), identity(unwrap(next)));
            assertTrue(next.fireDue());
            assertFalse(next.fireDue());
            assertEquals("ActionTimedOut", ((ReLangFailure) next.get(request.getId()).getResult()).getMessage());
            assertEquals("AndFailed", ((ReLangFailure) next.get(join.getId()).getResult()).getMessage());
            assertEquals("ActionCanceled", ((ReLangFailure) next.get(receive.getId()).getResult()).getMessage());
            for (var handle : next.getAll().values()) assertEquals(10, handle.resolvedAt());
            restored.advanceRevision(false);
        }
        assertArrayEquals(input, state.toProtoBytes());
        assertEquals(fromJson.toProto(), fromProto.toProto());
        assertEquals(fromJson.toJson(), fromProto.toJson());
    }

    @Test
    void sameTimestampOnDifferentEventsDoesNotRecycleGuestFailures() {
        var table = new AwaitableTable();
        table.beginManaged("job", 77, 2);
        var failure = unwrap(table);
        var replay = new AwaitableTable();
        replay.beginManaged("job", 77, 2);
        assertEquals(failure, unwrap(replay));
        replay.beginManaged("job", 77, 3);
        assertNotEquals(identity(failure), identity(unwrap(replay)));
        assertThrows(IllegalArgumentException.class, () -> replay.beginManaged("other", 77, 4));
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
