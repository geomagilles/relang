package com.relang.nodes;

import com.google.gson.JsonParser;
import com.relang.proto.ResumableStateProtos.AwaitableHandleProto;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class DurableClockTest {
    @TempDir Path temp;

    private static DurableWorker worker(CheckpointStore store, Source source, long time) {
        return new DurableWorker(store, source, "v1", () -> time, ignored -> {});
    }

    private static void reject(String code, ResumableStateProto state, AwaitableHandleProto timer) {
        var changed = state.toBuilder().putAwaitables(timer.getId(), timer).clearChecksum();
        changed.setChecksum(SnapshotCodec.checksum(changed.build()));
        assertThrows(SnapshotException.class, () -> ResumableState.fromProto(changed.build()).verify(code, "v1"));
    }

    @Test
    void rejectsForgedDeadlinesAndFiringTimesEvenWithValidChecksums() throws Exception {
        for (var delay : List.of("1s", "at: now() + 1s")) {
            var code = "await timer(" + delay + ")";
            var store = new CheckpointStore(temp.resolve("clock-" + delay.length()), "protobuf");
            var source = Source.create("relang", code);
            var waiting = worker(store, source, 1000).run(null).state().toProto();
            ResumableState.fromProto(waiting).verify(code, "v1");
            var id = waiting.getAwaitedHandleId();
            var timer = waiting.getAwaitablesOrThrow(id);
            reject(code, waiting, timer.toBuilder().setOperation(timer.getOperation().toBuilder().setDeadline(1999)).build());
            var done = worker(store, source, 3000).fireTimer(id).state().toProto();
            ResumableState.fromProto(done).verify(code, "v1");
            var fired = done.getAwaitablesOrThrow(id);
            reject(code, done, fired.toBuilder().setResolvedAt(2999).build());
            reject(code, done, fired.toBuilder().setResolvedAt(1999)
                    .setResult(fired.getResult().toBuilder().setTimestampMillis(1999)).build());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresBothEndpointDeadlinesWithoutAddingTheDelayAgain(String format) throws Exception {
        record Case(long start, String delay, long deadline) {}
        for (var test : List.of(new Case(1, "9223372036854775806ms", Long.MAX_VALUE),
                new Case(Long.MIN_VALUE + 1, "-1ms", Long.MIN_VALUE))) {
            var store = new CheckpointStore(temp.resolve("endpoint-" + test.start()), format);
            var source = Source.create("relang", "await timer(" + test.delay() + ")");
            var waiting = worker(store, source, test.start()).run(null);
            var id = waiting.state().getAwaitedHandleId();
            assertNotNull(id);
            var observed = Math.max(test.start(), test.deadline());
            var restarted = worker(store, source, observed);
            var state = restarted.load().state();
            assertEquals(test.deadline(), DurableWorker.nextWakeAt(state, Set.of()).orElseThrow());
            assertTrue(state.getAwaitableTable().get(id).isPending());
            assertEquals(new ReLangTimestamp(observed), restarted.fireTimer(id).state().terminalResult());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void oneMillisecondOutsideEitherEndpointLeavesOnlyADurablePanic(String format) throws Exception {
        for (long start : List.of(1L, Long.MIN_VALUE)) {
            var store = new CheckpointStore(temp.resolve("overflow-" + start), format);
            var source = Source.create("relang", start == 1 ? "await timer(9223372036854775807ms)" : "await timer(-1ms)");
            var trace = new ArrayList<String>();
            var terminal = worker(store, source, start).withTrace(trace::add).run(null);
            assertEquals(1, trace.size());
            assertTrue(JsonParser.parseString(trace.getFirst()).getAsJsonObject().getAsJsonArray("commands").isEmpty());
            var restarted = worker(store, source, Long.MAX_VALUE);
            var state = restarted.load().state();
            assertEquals("PANICKED", state.header().getLifecycle());
            assertEquals("TIME_OVERFLOW", state.header().getPanic().getCode());
            assertTrue(state.getAwaitableTable().getAll().isEmpty());
            assertTrue(DurableWorker.nextWakeAt(state, Set.of()).isEmpty());
            assertEquals(terminal.revision(), restarted.fireTimers().revision());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void delayedCommitPublishesTheOriginalDeadlineOnce(String format) throws Exception {
        var clock = new AtomicLong(1000);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var source = Source.create("relang", "await timer(1m)");
        var trace = new ArrayList<String>();
        var worker = new DurableWorker(store, source, "v1", clock::get, boundary -> {
            if (boundary == DurableWorker.Boundary.BEFORE_CREATION) {
                assertTrue(trace.isEmpty());
                clock.set(70_000);
            }
        }).withTrace(trace::add);
        var waiting = worker.run(null);
        assertEquals(70_000, clock.get());
        assertEquals(1, trace.size());
        var commands = JsonParser.parseString(trace.getFirst()).getAsJsonObject().getAsJsonArray("commands");
        assertEquals(1, commands.size());
        var timer = commands.get(0).getAsJsonObject();
        assertEquals("RegisterTimer", timer.get("kind").getAsString());
        assertEquals(61_000, timer.get("deadline").getAsLong());
        var id = waiting.state().getAwaitedHandleId();
        assertEquals(id, timer.get("operationId").getAsString());
        var restarted = worker(store, source, clock.get());
        assertEquals(61_000, DurableWorker.nextWakeAt(restarted.load().state(), Set.of()).orElseThrow());
        var done = restarted.fireTimer(id);
        assertEquals(new ReLangTimestamp(70_000), done.state().terminalResult());
        var duplicate = worker(store, source, 80_000).fireTimer(id);
        assertEquals(done.revision(), duplicate.revision());
        assertEquals(new ReLangTimestamp(70_000), duplicate.state().terminalResult());
    }
}
