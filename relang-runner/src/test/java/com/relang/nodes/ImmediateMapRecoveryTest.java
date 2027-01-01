package com.relang.nodes;

import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ImmediateMapRecoveryTest {
    @TempDir Path temp;

    @ParameterizedTest
    @CsvSource({"json,true", "json,false", "protobuf,true", "protobuf,false"})
    void reconcilesTheFourthSendBeforeResumingItsAddition(String format, boolean retry) throws Exception {
        // Allow one fenced retry in addition to the single attempt in the shared echo trace.
        var code = Files.readString(Path.of("../conformance/events/immediate-map/worker.re"))
                .replace("n, 1, 10s", "n, 2, 10s");
        Files.writeString(temp.resolve("worker.re"), code);
        var source = Source.create("relang", code);
        var path = temp.resolve("state");
        var store = new CheckpointStore(path, format);
        var host = new DurableWorker(store, source, "v1", () -> 1000, ignored -> {});
        var waiting = host.run(null);
        for (long position = 1; position <= 3; position++) {
            var id = waiting.state().getAwaitedHandleId();
            assertEquals(position, waiting.state().getAwaitableTable().get(id).operation().argument());
            waiting = host.dispatch(id, DurableWorker.Request::argument);
        }
        var fourth = waiting.state().getAwaitedHandleId();
        var key = store.commandKey(waiting.revision(), fourth);
        GoldenRecoveryTest.run(GoldenRecoveryTest.CancelCrash.class, temp, format, "AFTER_DISPATCH", 86);
        assertEquals(fourth, Files.readString(temp.resolve("sent")));

        var reopened = new CheckpointStore(path, format);
        var restarted = new DurableWorker(reopened, source, "v1", () -> 1002, ignored -> {});
        var saved = restarted.load();
        assertEquals(fourth, saved.state().getAwaitedHandleId());
        var frames = saved.state().toProto().getFramesList();
        assertEquals(2, frames.size());
        assertEquals(4, frames.getLast().getLocalsOrThrow("n").getLongValue());
        var locals = frames.getFirst().getLocalsMap();
        assertEquals(StateValueCodec.toProto(16L), locals.get("total"));
        assertTrue(locals.containsValue(StateValueCodec.toProto(new ReLangList(List.of(11L, 13L, 16L)))));
        var op = saved.state().getAwaitableTable().get(fourth).operation();
        assertTrue(op.uncertain());
        assertEquals(2, op.maxAttempts());
        assertEquals(11000, op.deadline());
        assertEquals(key, reopened.commandKey(saved.revision(), fourth));
        assertEquals(saved.revision(), restarted.run(saved).revision());
        assertThrows(IllegalStateException.class, () -> restarted.dispatch(fourth, request -> fail("unsafe resend")));

        var attempt = op.attempts().getFirst().id();
        if (retry) {
            restarted.invalidate(fourth, new DurableWorker.Invalidation(attempt, "provider fence", true, true));
            restarted.dispatch(fourth, request -> {
                assertEquals(fourth, request.operationId());
                assertNotEquals(attempt, request.attemptId());
                assertEquals(key, request.commandKey());
                assertEquals(op.deadline(), request.deadline());
                return request.argument();
            });
        } else {
            var confirmed = restarted.confirm(fourth, attempt, 4L, "provider receipt");
            assertEquals(confirmed.revision(), restarted.confirm(fourth, attempt, 4L, "provider receipt").revision());
        }
        var done = restarted.load().state();
        assertEquals(20L, done.terminalResult());
        var handles = done.getAwaitableTable().getAll();
        assertEquals(4, handles.size());
        assertTrue(handles.values().stream().allMatch(handle -> handle.observations() == 1));
        assertEquals(retry ? List.of(Operation.Outcome.INVALIDATED, Operation.Outcome.CONFIRMED)
                        : List.of(Operation.Outcome.CONFIRMED),
                handles.get(fourth).operation().attempts().stream().map(Operation.Attempt::outcome).toList());
    }
}
