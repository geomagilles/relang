package com.relang.worker;

import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.TimerFired;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class WorkerTimerTest {
    private static void send(WorkerLoop loop, Envelope input, long receivedAt) throws Exception {
        try (var events = new MemoryTransport(1)) {
            events.publish(input.executionId(), input.encode());
            loop.receive(events.poll(Duration.ZERO).orElseThrow(), receivedAt);
        }
    }

    private static StepResponse start(WorkerLoop loop, String id, long at) throws Exception {
        send(loop, WorkerLoop.event(id, "start", StepRequest.newBuilder().setStart(id).build()), at);
        return loop.advance(id, at).orElseThrow();
    }

    private static StepRequest pending(WorkerStore store, String id) throws Exception {
        var entries = store.pending(id);
        assertEquals(1, entries.size());
        return StepRequest.parseFrom(Envelope.decode(entries.getFirst().input().payload()).payload());
    }

    private static WorkerDatabase sqlite(Path work) throws Exception {
        var db = new WorkerDatabase(DatabaseFixture.source("jdbc:sqlite:" + work.resolve("clock.db"), ""));
        db.migrate();
        return db;
    }

    private static Envelope firing(String id, String operation, long observedAt) {
        var request = StepRequest.newBuilder().setTimerFired(TimerFired.newBuilder()
                .setOperationId(operation).setFiredAt(observedAt)).build();
        return WorkerLoop.event("clock", id, request);
    }

    @Test
    void prematureAndRepeatedDeliveriesCannotAdvanceTwice(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var store = new WorkerStore(db);
        var loop = new WorkerLoop(db, StepProgram.compile("await timer(10ms)"));
        var first = start(loop, "clock", 100);
        var operation = first.getTimers(0).getOperationId();
        send(loop, firing("early", operation, 109), 109);
        assertTrue(loop.advance("clock", 120).isEmpty());
        assertEquals(first.getState(), store.load("clock").orElseThrow().state());
        var event = firing("on-time", operation, 110);
        send(loop, event, 121);
        send(loop, event, 122);
        assertEquals(1, store.pending("clock").size());
        var done = loop.advance("clock", 130).orElseThrow();
        assertEquals(110, done.getState().getResult().getTimestampMillis());
        assertEquals(1, done.getState().getResolutionCount());
        send(loop, event, 140);
        assertTrue(loop.advance("clock", 140).isEmpty());
        assertEquals(2, store.load("clock").orElseThrow().revision());
        assertEquals(0, loop.enqueueDue(140, 10));
    }

    @Test
    void cancellationBeatsAQueuedFiring(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = new WorkerLoop(db, StepProgram.compile("await timer(1ms); 42"));
        var first = start(loop, "clock", 100);
        assertEquals(1, loop.enqueueDue(101, 1));
        var cancel = StepRequest.newBuilder().setCancel(Continue.getDefaultInstance()).build();
        loop.control(WorkerLoop.event("clock", "cancel", cancel), 102);
        var closed = loop.advance("clock", 103).orElseThrow();
        assertTrue(closed.getState().hasCanceled());
        assertEquals(first.getTimers(0).getOperationId(), closed.getWithdrawnTimerIds(0));
        assertTrue(loop.advance("clock", 104).isEmpty());
        assertEquals(0, loop.enqueueDue(105, 1));
        assertEquals(closed.getState(), new WorkerStore(db).load("clock").orElseThrow().state());
    }

    @Test
    void guestWithdrawalRetiresAnOverdueRegistration(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var module = StepProgram.compile("""
                let alarm = timer(1m)
                await timer(1ms)
                alarm.cancel()
                await timer(1ms)
                await alarm
                """);
        var loop = new WorkerLoop(db, module);
        var first = start(loop, "clock", 100);
        assertEquals(1, loop.enqueueDue(61_000, 10));
        var next = loop.advance("clock", 61_000).orElseThrow();
        assertEquals(first.getTimers(0).getOperationId(), next.getWithdrawnTimerIds(0));
        assertEquals(0, loop.enqueueDue(61_000, 10));
        assertEquals(1, loop.enqueueDue(61_001, 10));
        var done = loop.advance("clock", 61_002).orElseThrow();
        assertEquals("ActionCanceled", done.getState().getResult().getFailure().getTypeName());
    }

    @ParameterizedTest
    @EnumSource(DatabaseFixture.Backend.class)
    void competingPollersRespectEqualDeadlineCreationOrder(DatabaseFixture.Backend backend, @TempDir Path work)
            throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work); var pool = Executors.newFixedThreadPool(2)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var module = StepProgram.compile("""
                    let a = timer(1ms)
                    let b = timer(1ms)
                    await b
                    await a
                    """);
            var loop = new WorkerLoop(db, module);
            var other = new WorkerLoop(new WorkerDatabase(fixture.source()), module);
            var store = new WorkerStore(db);
            var first = start(loop, "clock", 100);
            var barrier = new CyclicBarrier(2);
            var left = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return loop.enqueueDue(101, 1);
            });
            var right = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return other.enqueueDue(101, 1);
            });
            assertEquals(1, left.get(15, TimeUnit.SECONDS) + right.get(15, TimeUnit.SECONDS));
            assertEquals(first.getTimers(0).getOperationId(), pending(store, "clock").getTimerFired().getOperationId());
            var next = loop.advance("clock", 102).orElseThrow();
            assertTrue(next.getState().hasCheckpoint());
            assertEquals(1, other.enqueueDue(103, 1));
            assertEquals(first.getTimers(1).getOperationId(), pending(store, "clock").getTimerFired().getOperationId());
            var done = loop.advance("clock", 104).orElseThrow().getState();
            assertEquals(1, done.getTimers(0).getResolutionOrder());
            assertEquals(2, done.getTimers(1).getResolutionOrder());
            assertEquals(101, done.getResult().getTimestampMillis());
        }
    }

    @Test
    void rollbackDoesNotLoseTheDueRegistration(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = new WorkerLoop(db, StepProgram.compile("await timer(1ms)"));
        start(loop, "clock", 100);
        db.transaction(connection -> {
            try (var sql = connection.createStatement()) {
                sql.execute("""
                        CREATE TRIGGER lose_clock BEFORE INSERT ON worker_clock_pending
                        BEGIN SELECT RAISE(ABORT, 'crash'); END
                        """);
            }
            return null;
        });
        assertThrows(SQLException.class, () -> loop.enqueueDue(101, 1));
        assertTrue(new WorkerStore(db).pending("clock").isEmpty());
        db.transaction(connection -> {
            try (var sql = connection.createStatement()) {
                sql.execute("DROP TRIGGER lose_clock");
            }
            return null;
        });
        assertEquals(1, loop.enqueueDue(105, 1));
        assertEquals(105, loop.advance("clock", 106).orElseThrow().getState().getResult().getTimestampMillis());
    }

    @Test
    void deadlineTickSettlesTheWholeActionBatchWithoutFiringTimers(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var module = StepProgram.compile("""
                let a = dispatch("echo", 1)
                let b = dispatch("echo", 2)
                await timer(20ms)
                """);
        var loop = new WorkerLoop(db, module, 10L);
        assertThrows(SQLException.class, () -> new WorkerLoop(db, module, 11L));
        var store = new WorkerStore(db);
        var first = start(loop, "clock", 100);
        assertEquals(110, first.getCommands(0).getDeadlineMillis());
        assertEquals(110, first.getCommands(1).getDeadlineMillis());
        assertEquals(0, loop.enqueueDue(109, 1));
        assertEquals(1, loop.enqueueDue(110, 1));
        var tick = pending(store, "clock");
        assertTrue(tick.hasTick());
        assertEquals(110, tick.getTick().getFiredAt());
        var next = loop.advance("clock", 115).orElseThrow();
        assertEquals(2, next.getSettledActionsCount());
        for (int i = 0; i < 2; i++) {
            assertEquals(first.getCommands(i).getOperationId(), next.getSettledActions(i).getOperationId());
            assertEquals("ActionTimedOut", next.getSettledActions(i).getValue().getFailure().getTypeName());
        }
        assertFalse(next.getState().getTimers(0).hasFiredAt());
        try (var commands = new MemoryTransport(1)) {
            assertFalse(loop.relay("clock", commands, 115));
        }
        assertEquals(1, loop.enqueueDue(120, 1));
        assertTrue(pending(store, "clock").hasTimerFired());
        assertEquals(120, loop.advance("clock", 125).orElseThrow().getState().getResult().getTimestampMillis());
    }

    @Test
    void policyOverflowParksUntilExplicitRepairOrCancel(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var module = StepProgram.compile("await dispatch(\"echo\", 42)");
        var loop = new WorkerLoop(db, module, 10);
        long start = Long.MAX_VALUE - 5;
        var blocked = start(loop, "clock", start);
        assertTrue(blocked.hasInvalidPolicy());
        var recovered = new WorkerLoop(db, module, 10);
        assertEquals(blocked.getInvalidPolicy(), recovered.invalidPolicy("clock").orElseThrow());
        assertTrue(recovered.advance("clock", start + 1).isEmpty());
        assertTrue(new WorkerStore(db).records("clock", WorkerStore.Kind.INTENT).isEmpty());
        recovered.resumePolicy("clock", 5);
        var next = recovered.advance("clock", start + 2).orElseThrow();
        assertEquals(Long.MAX_VALUE, next.getCommands(0).getDeadlineMillis());
        try (var queue = new MemoryTransport(1)) {
            assertTrue(recovered.relay("clock", queue, start + 3));
        }
        assertTrue(start(loop, "cancel", start).hasInvalidPolicy());
        var cancel = StepRequest.newBuilder().setCancel(Continue.getDefaultInstance()).build();
        var malformed = cancel.toBuilder().setCancel(Continue.parseFrom(new byte[]{8, 1})).build();
        assertThrows(IllegalArgumentException.class, () -> WorkerLoop.event("cancel", "bad", malformed));
        assertTrue(loop.invalidPolicy("cancel").isPresent());
        loop.control(WorkerLoop.event("cancel", "stop", cancel), start + 1);
        assertTrue(loop.advance("cancel", start + 2).orElseThrow().getState().hasCanceled());
        assertTrue(loop.invalidPolicy("cancel").isEmpty());
    }

    @Test
    void policyOverflowPreservesFiringAndEmission(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = new WorkerLoop(db, StepProgram.compile("await timer(1ms); await dispatch(\"echo\", 42)"), 10);
        start(loop, "clock", 100);
        long fired = Long.MAX_VALUE - 4;
        assertEquals(1, loop.enqueueDue(fired, 1));
        var before = pending(new WorkerStore(db), "clock");
        assertTrue(loop.advance("clock", fired).orElseThrow().hasInvalidPolicy());
        assertTrue(loop.advance("clock", fired + 1).isEmpty());
        assertEquals(0, loop.enqueueDue(fired + 1, 1));
        assertEquals(before, pending(new WorkerStore(db), "clock"));
        loop.resumePolicy("clock", 4);
        var next = loop.advance("clock", fired + 2).orElseThrow();
        assertEquals(fired, next.getState().getTimers(0).getFiredAt());
        assertEquals(Long.MAX_VALUE, next.getCommands(0).getDeadlineMillis());
    }

    @Test
    void expiredDispatchCannotBeClaimedBeforeItsTick(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = new WorkerLoop(db, StepProgram.compile("await dispatch(\"echo\", 42)"), 10);
        start(loop, "clock", 100);
        try (var queue = new MemoryTransport(1)) {
            assertFalse(loop.relay("clock", queue, 110));
            assertEquals(1, loop.enqueueDue(110, 1));
            assertTrue(queue.poll(Duration.ZERO).isEmpty());
        }
    }

    @Test
    void scanIsBoundedAndFavorsTheEarliestDeadline(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = new WorkerLoop(db, StepProgram.compile("await timer(1ms)"));
        start(loop, "a", 200);
        start(loop, "z", 100);
        assertThrows(IllegalArgumentException.class, () -> loop.enqueueDue(300, 0));
        assertEquals(1, loop.enqueueDue(300, 1));
        assertEquals(java.util.List.of("z"), loop.pendingExecutions());
        assertEquals(1, loop.enqueueDue(300, 1));
        assertEquals(0, loop.enqueueDue(300, 1));
    }

    @Test
    void exactTimestampBoundaryAndOverflow(@TempDir Path work) throws Exception {
        var loop = new WorkerLoop(sqlite(work), StepProgram.compile("await timer(9223372036854775807ms)"));
        var failed = start(loop, "overflow", 1);
        assertEquals("TIME_OVERFLOW", failed.getState().getPanic().getCode());
        assertEquals(0, failed.getTimersCount());
        var waiting = start(loop, "maximum", 0);
        assertEquals(Long.MAX_VALUE, waiting.getTimers(0).getDeadlineMillis());
        assertEquals(0, loop.enqueueDue(Long.MAX_VALUE - 1, 1));
        assertEquals(1, loop.enqueueDue(Long.MAX_VALUE, 1));
        var done = loop.advance("maximum", Long.MAX_VALUE).orElseThrow();
        assertEquals(Long.MAX_VALUE, done.getState().getResult().getTimestampMillis());
        assertEquals(0, loop.enqueueDue(Long.MAX_VALUE, 1));
    }

    @ParameterizedTest
    @EnumSource(DatabaseFixture.Backend.class)
    void recoveryAfterEnqueueRequiresAnExplicitStep(DatabaseFixture.Backend backend, @TempDir Path work)
            throws Exception {
        var module = StepProgram.compile("""
                let saved = now()
                let first = timer(1m)
                let fired = await first catch return
                let resumed = now()
                let past = timer(at: saved)
                let again = await first catch return
                let pending = not past.isResolved()
                let last = await past catch return
                pending and fired == saved + 61s and again == fired and resumed == saved + 62s
                    and last == saved + 63s and now() == last
                """);
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var database = new WorkerDatabase(fixture.source());
            database.migrate();
            var loop = new WorkerLoop(database, module);
            var first = start(loop, "clock", 1000);
            assertEquals(61_000, first.getTimers(0).getDeadlineMillis());
            assertEquals(0, loop.enqueueDue(60_999, 1));
            assertTrue(loop.advance("clock", 62_000).isEmpty());

            var file = Files.write(work.resolve("module"), module);
            var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp", System.getProperty("relang.test.classpath"), WorkerTimerTest.class.getName(), file.toString());
            fixture.configureChild(process);
            var child = process.inheritIO().start();
            try {
                assertTrue(child.waitFor(45, TimeUnit.SECONDS));
                assertEquals(86, child.exitValue());
            } finally {
                if (child.isAlive()) child.destroyForcibly();
            }

            var reopened = new WorkerDatabase(fixture.source());
            var recovered = new WorkerLoop(reopened, module);
            var store = new WorkerStore(reopened);
            assertEquals(first.getState(), store.load("clock").orElseThrow().state());
            assertEquals(0, recovered.enqueueDue(63_000, 1));
            var event = pending(store, "clock");
            assertEquals(first.getTimers(0).getOperationId(), event.getTimerFired().getOperationId());
            assertEquals(62_000, event.getTimerFired().getFiredAt());

            var past = recovered.advance("clock", 63_000).orElseThrow();
            var direct = StepProgram.load(module);
            assertEquals(direct.step(event.toBuilder().setState(first.getState()).setNowMillis(63_000).build()), past);
            assertEquals(1000, past.getTimers(0).getDeadlineMillis());
            assertEquals(1, recovered.enqueueDue(64_000, 1));
            var last = pending(store, "clock");
            var done = recovered.advance("clock", 64_000).orElseThrow();
            assertEquals(direct.step(last.toBuilder().setState(past.getState()).setNowMillis(64_000).build()), done);
            assertTrue(done.getState().getResult().getBoolValue());
            assertEquals(0, recovered.enqueueDue(Long.MAX_VALUE, 1));
        }
    }

    public static void main(String[] args) throws Exception {
        var database = new WorkerDatabase(DatabaseFixture.source(System.getenv("WORKER_TEST_URL"),
                System.getenv("WORKER_TEST_PASSWORD")));
        var loop = new WorkerLoop(database, Files.readAllBytes(Path.of(args[0])));
        if (loop.enqueueDue(62_000, 1) != 1) throw new AssertionError("Missing due timer");
        Runtime.getRuntime().halt(86);
    }
}
