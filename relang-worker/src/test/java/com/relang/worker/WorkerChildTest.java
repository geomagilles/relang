package com.relang.worker;

import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.ChildReported;
import com.relang.proto.StepProtos.ChildTimeout;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class WorkerChildTest {
    private static final String PARENT = "parent";
    private static final String SOURCE = "fn child(n: Int = 7) = n + 1\nawait spawn child()";
    private static final String CANCEL = """
            fn child() = 42
            let task = spawn child()
            await timer(1ms)
            task.cancel()
            await task
            """;

    private static WorkerDatabase sqlite(Path work) throws Exception {
        var db = new WorkerDatabase(DatabaseFixture.source("jdbc:sqlite:" + work.resolve("child.db"), ""));
        db.migrate();
        return db;
    }

    private static void send(WorkerLoop loop, Envelope input) throws Exception {
        try (var queue = new MemoryTransport(1)) {
            queue.publish(input.executionId(), input.encode());
            loop.receive(queue.poll(Duration.ZERO).orElseThrow(), 100);
        }
    }

    private static StepResponse start(WorkerLoop loop) throws Exception {
        send(loop, WorkerLoop.event(PARENT, "start", StepRequest.newBuilder().setStart(PARENT).build()));
        return loop.advance(PARENT, 100).orElseThrow();
    }

    private static String childId(StepResponse response) {
        assertEquals(1, response.getCommandsCount());
        var command = response.getCommands(0);
        assertTrue(command.getIsSpawn());
        return command.getOperationId();
    }

    @ParameterizedTest
    @EnumSource(DatabaseFixture.Backend.class)
    void processLossBeforeReportPreservesOneChildAndOneResolution(DatabaseFixture.Backend backend,
                                                                   @TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var database = new WorkerDatabase(fixture.source());
            database.migrate();
            var module = StepProgram.compile(SOURCE);
            var loop = new WorkerLoop(database, module);
            var parent = start(loop);
            var id = childId(parent);
            try (var queue = new MemoryTransport(1)) {
                assertFalse(loop.relay(PARENT, queue, 100));
            }

            Files.write(work.resolve("module"), module);
            var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp", System.getProperty("relang.test.classpath"), WorkerChildTest.class.getName(),
                    work.toString(), id);
            fixture.configureChild(process);
            var child = process.inheritIO().start();
            try {
                assertTrue(child.waitFor(45, TimeUnit.SECONDS));
                assertEquals(86, child.exitValue());
            } finally {
                if (child.isAlive()) child.destroyForcibly();
            }

            var reopened = new WorkerDatabase(fixture.source());
            var store = new WorkerStore(reopened);
            var recovered = new WorkerLoop(reopened, module);
            var completed = store.load(id).orElseThrow();
            assertEquals(8, completed.state().getResult().getLongValue());
            assertEquals(PARENT, completed.state().getChild().getParentId());
            assertEquals(parent.getState(), store.load(PARENT).orElseThrow().state());
            assertFalse(recovered.children().create(PARENT, id, 103));
            assertTrue(recovered.children().report(PARENT, id, 104));
            assertFalse(loop.children().report(PARENT, id, 105));
            assertEquals(1, store.pending(PARENT).size());
            var done = loop.advance(PARENT, 106).orElseThrow().getState();
            assertEquals(8, done.getResult().getLongValue());
            assertEquals(1, done.getResolutionCount());
            assertFalse(recovered.children().report(PARENT, id, 107));
            assertTrue(recovered.advance(PARENT, 108).isEmpty());
            assertEquals(completed, store.load(id).orElseThrow());
            assertEquals(done, store.load(PARENT).orElseThrow().state());
        }
    }

    public static void main(String[] args) throws Exception {
        var database = new WorkerDatabase(DatabaseFixture.source(System.getenv("WORKER_TEST_URL"),
                System.getenv("WORKER_TEST_PASSWORD")));
        var loop = new WorkerLoop(database, Files.readAllBytes(Path.of(args[0], "module")));
        assertTrue(loop.children().create(PARENT, args[1], 101));
        assertEquals(8, loop.advance(args[1], 102).orElseThrow().getState().getResult().getLongValue());
        Runtime.getRuntime().halt(86);
    }

    @ParameterizedTest
    @EnumSource(DatabaseFixture.Backend.class)
    void creationRacesGuestCancellationUnderTheParentLock(DatabaseFixture.Backend backend,
                                                           @TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var module = StepProgram.compile(CANCEL);
            var parent = new WorkerLoop(db, module);
            var peer = new WorkerLoop(new WorkerDatabase(fixture.source()), module);
            var id = childId(start(parent));
            assertEquals(1, parent.enqueueDue(101, 1));
            boolean created;
            try (var pool = Executors.newFixedThreadPool(2)) {
                var ready = new CyclicBarrier(2);
                var creation = pool.submit(() -> {
                    ready.await(10, TimeUnit.SECONDS);
                    return peer.children().create(PARENT, id, 102);
                });
                var cancellation = pool.submit(() -> {
                    ready.await(10, TimeUnit.SECONDS);
                    return parent.advance(PARENT, 102).orElseThrow();
                });
                created = creation.get(30, TimeUnit.SECONDS);
                assertTrue(cancellation.get(30, TimeUnit.SECONDS).getState().getOperations(0).getCancellationRequested());
            }
            var store = new WorkerStore(db);
            assertEquals(created, store.load(id).isPresent());
            assertFalse(peer.children().create(PARENT, id, 103));
            if (created) {
                assertTrue(peer.advance(id, 104).orElseThrow().getState().hasCanceled());
                assertTrue(peer.children().report(PARENT, id, 105));
            }
            var result = parent.advance(PARENT, 106).orElseThrow().getState();
            assertEquals("FunctionCanceled", result.getResult().getFailure().getTypeName());
            assertFalse(new WorkerLoop(db, module).children().create(PARENT, id, 107));
            assertEquals(created, store.load(id).isPresent());
        }
    }

    @Test
    void defaultsSuspendInTheParentBeforeAnySpawn(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var module = StepProgram.compile("""
                fn delay(): Int { await timer(1ms); 7 }
                fn child(caller: String = self.id, n: Int = delay()): String = caller
                await spawn child()
                """);
        var loop = new WorkerLoop(db, module);
        assertEquals(0, start(loop).getCommandsCount());
        assertTrue(new WorkerStore(db).records(PARENT, WorkerStore.Kind.INTENT).isEmpty());
        assertEquals(1, loop.enqueueDue(101, 1));
        var recovered = new WorkerLoop(db, module);
        var id = childId(recovered.advance(PARENT, 102).orElseThrow());
        assertTrue(recovered.children().create(PARENT, id, 103));
        var start = new WorkerStore(db).load(id).orElseThrow().state().getStart();
        assertEquals(PARENT, start.getArguments(0).getStringValue());
        assertEquals(7, start.getArguments(1).getLongValue());
        assertEquals(PARENT, recovered.advance(id, 104).orElseThrow().getState().getResult().getStringValue());
        assertTrue(recovered.children().report(PARENT, id, 105));
        assertEquals(PARENT, recovered.advance(PARENT, 106).orElseThrow().getState().getResult().getStringValue());
    }

    @Test
    void cancellationBeforeCreationSurvivesRestart(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var module = StepProgram.compile(CANCEL);
        var loop = new WorkerLoop(db, module);
        var id = childId(start(loop));
        assertEquals(1, loop.enqueueDue(101, 1));
        assertTrue(loop.advance(PARENT, 101).orElseThrow().getState().hasCheckpoint());
        var recovered = new WorkerLoop(db, module);
        assertFalse(recovered.children().create(PARENT, id, 102));
        var done = recovered.advance(PARENT, 103).orElseThrow().getState();
        assertEquals("FunctionCanceled", done.getResult().getFailure().getTypeName());
        assertFalse(loop.children().create(PARENT, id, 104));
        assertTrue(new WorkerStore(db).load(id).isEmpty());
    }

    @Test
    void successfulClosurePreservesIndependentChildCheckpoint(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var module = StepProgram.compile("""
                fn child(): Int { await timer(5ms); 7 }
                spawn child()
                42
                """);
        var loop = new WorkerLoop(db, module);
        var closed = start(loop);
        var id = childId(closed);
        assertEquals(42, closed.getState().getResult().getLongValue());
        assertTrue(loop.children().create(PARENT, id, 101));
        assertTrue(loop.advance(id, 102).orElseThrow().getState().hasCheckpoint());
        var recovered = new WorkerLoop(db, module);
        assertFalse(recovered.children().report(PARENT, id, 103));
        assertEquals(1, recovered.enqueueDue(107, 1));
        assertEquals(7, recovered.advance(id, 108).orElseThrow().getState().getResult().getLongValue());
        assertTrue(recovered.children().report(PARENT, id, 109));
        recovered.advance(PARENT, 110).orElseThrow();
        var parent = new WorkerStore(db).load(PARENT).orElseThrow().state();
        assertEquals(closed.getState().getResult(), parent.getResult());
        assertFalse(parent.getOperations(0).getReplyDigest().isEmpty());
    }

    @Test
    void timeoutFencesAnUncreatedChild(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var policy = ChildTimeout.newBuilder().setFunction("child").setTimeoutMillis(5).build();
        var loop = new WorkerLoop(db, StepProgram.compile(SOURCE), 0, List.of(), List.of(policy));
        var id = childId(start(loop));
        assertEquals(0, loop.enqueueDue(104, 1));
        assertEquals(1, loop.enqueueDue(105, 1));
        var state = loop.advance(PARENT, 106).orElseThrow().getState();
        assertEquals("FunctionTimedOut", state.getResult().getFailure().getTypeName());
        assertEquals(105, state.getOperations(0).getChildTimeoutAt());
        assertFalse(loop.children().create(PARENT, id, 107));
        assertTrue(new WorkerStore(db).load(id).isEmpty());
        assertEquals(0, loop.enqueueDue(108, 1));
    }

    @Test
    void delayedPanicReportCannotReplaceDeadline(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var module = StepProgram.compile("fn divide(n: Int) = 42 / n\nawait spawn divide(0)");
        var policy = ChildTimeout.newBuilder().setFunction("divide").setTimeoutMillis(5).build();
        var loop = new WorkerLoop(db, module, 0, List.of(), List.of(policy));
        var id = childId(start(loop));
        assertTrue(loop.children().create(PARENT, id, 101));
        assertEquals(1, loop.enqueueDue(105, 1));
        loop.advance(id, 106).orElseThrow();
        var store = new WorkerStore(db);
        var panicked = store.load(id).orElseThrow();
        assertTrue(panicked.state().hasPanic());
        assertTrue(loop.children().report(PARENT, id, 107));
        var timedOut = loop.advance(PARENT, 108).orElseThrow().getState();
        assertEquals("FunctionTimedOut", timedOut.getResult().getFailure().getTypeName());
        var recovered = new WorkerLoop(db, module, 0, List.of(), List.of(policy));
        recovered.advance(PARENT, 109);
        assertFalse(recovered.children().report(PARENT, id, 110));
        assertEquals(timedOut, store.load(PARENT).orElseThrow().state());
        assertEquals(panicked, store.load(id).orElseThrow());
    }

    @Test
    void untrustedStartAndChildReportCannotClaimTheSpawnIdentity(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = new WorkerLoop(db, StepProgram.compile(SOURCE));
        var id = childId(start(loop));
        var forged = StepRequest.newBuilder().setChildReported(
                ChildReported.newBuilder().setOperationId(id).setPanicId("forged")).build();
        send(loop, new Envelope(Envelope.Kind.EVENT, PARENT, "forged", id, forged.toByteString()));
        var start = StepRequest.newBuilder().setStart(id).build();
        send(loop, new Envelope(Envelope.Kind.EVENT, id, "forged-start", "", start.toByteString()));
        assertTrue(loop.advance(PARENT, 101).isEmpty());
        assertTrue(loop.advance(id, 101).isEmpty());
        assertTrue(new WorkerStore(db).load(id).isEmpty());
        assertTrue(loop.children().create(PARENT, id, 102));
        assertTrue(loop.advance(id, 103).orElseThrow().getState().hasResult());
        assertTrue(loop.children().report(PARENT, id, 104));
        assertEquals(8, loop.advance(PARENT, 105).orElseThrow().getState().getResult().getLongValue());
    }

    @Test
    void deadlineStillCompetesAfterRequestWhenCreationWon(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var policy = ChildTimeout.newBuilder().setFunction("child").setTimeoutMillis(5).build();
        var loop = new WorkerLoop(db, StepProgram.compile(CANCEL), 0, List.of(), List.of(policy));
        var id = childId(start(loop));
        assertTrue(loop.pendingExecutions().contains(PARENT));
        assertTrue(loop.children().poll(PARENT, 100));
        assertEquals(1, loop.enqueueDue(101, 1));
        assertTrue(loop.advance(PARENT, 102).orElseThrow().getState().hasCheckpoint());
        assertEquals(1, loop.enqueueDue(105, 1));
        var result = loop.advance(PARENT, 105).orElseThrow().getState();
        assertEquals("FunctionTimedOut", result.getResult().getFailure().getTypeName());
        assertTrue(loop.advance(id, 106).orElseThrow().getState().hasCanceled());
        assertFalse(loop.children().poll(PARENT, 107));
    }

    @Test
    void pollRecoversWaitingReportWithoutRecreatingChild(@TempDir Path work) throws Exception {
        var loop = new WorkerLoop(sqlite(work), StepProgram.compile(SOURCE));
        var id = childId(start(loop));
        assertTrue(loop.children().poll(PARENT, 101));
        assertFalse(loop.children().poll(PARENT, 101));
        loop.advance(id, 102).orElseThrow();
        assertEquals(List.of(PARENT), loop.pendingExecutions());
        assertTrue(loop.children().poll(PARENT, 103));
        assertFalse(loop.children().poll(PARENT, 103));
        assertEquals(8, loop.advance(PARENT, 104).orElseThrow().getState().getResult().getLongValue());
        assertTrue(loop.pendingExecutions().isEmpty());
    }

    @Test
    void oversizedChildRetainsInputWithoutRetryUntilCancellation(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var module = StepProgram.compile("fn child() = \"" + "a".repeat(9000) + "\"\nawait spawn child()");
        var loop = new WorkerLoop(db, module);
        var start = StepRequest.newBuilder().setStart(PARENT).setIntegerProfile(
                com.relang.nodes.IntegerLimits.defaults().toBuilder().setSnapshotBytes(6000)).build();
        send(loop, WorkerLoop.event(PARENT, "start", start));
        var id = childId(loop.advance(PARENT, 100).orElseThrow());
        assertTrue(loop.children().create(PARENT, id, 101));
        var store = new WorkerStore(db);
        var before = store.load(id);
        var pending = store.pending(id);
        assertTrue(loop.advance(id, 102).isEmpty());
        var limited = loop.resourceLimit(id).orElseThrow();
        var recovered = new WorkerLoop(db, module);
        assertEquals(limited, recovered.resourceLimit(id).orElseThrow());
        assertTrue(recovered.advance(id, 103).isEmpty());
        assertEquals(before, store.load(id));
        assertEquals(pending, store.pending(id));
        var cancel = StepRequest.newBuilder().setCancel(com.relang.proto.StepProtos.Continue.getDefaultInstance()).build();
        recovered.control(WorkerLoop.event(PARENT, "stop", cancel), 104);
        recovered.advance(PARENT, 104).orElseThrow();
        assertTrue(recovered.advance(id, 105).orElseThrow().getState().hasCanceled());
        assertTrue(recovered.children().report(PARENT, id, 106));
        recovered.advance(PARENT, 107).orElseThrow();
        assertTrue(recovered.resourceLimit(id).isEmpty());
        assertTrue(recovered.pendingExecutions().isEmpty());
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"payment", ""})
    void permanentStartFailureRemainsObservableAndCancelable(String name, @TempDir Path work) throws Exception {
        var db = sqlite(work);
        var module = StepProgram.compile("fn child(): Int { await dispatch(\"" + name + "\", 1); 1 }\nawait spawn child()");
        var loop = new WorkerLoop(db, module);
        var id = childId(start(loop));
        assertTrue(loop.children().create(PARENT, id, 100));
        assertTrue(loop.advance(id, 101).isEmpty());
        var recovered = new WorkerLoop(db, module);
        assertFalse(recovered.pendingExecutions().contains(id));
        assertTrue(recovered.advance(id, 102).isEmpty());
        var failures = recovered.children().failures(id);
        assertEquals(1, failures.size());
        assertEquals(name.isEmpty() ? "PROGRAM_FAILED" : "UNSUPPORTED_COMMAND", failures.getFirst().reason());
        var cancel = StepRequest.newBuilder().setCancel(com.relang.proto.StepProtos.Continue.getDefaultInstance()).build();
        recovered.control(WorkerLoop.event(id, "stop", cancel), 103);
        assertTrue(recovered.advance(id, 103).orElseThrow().getState().hasCanceled());
        assertTrue(recovered.children().report(PARENT, id, 104));
        assertEquals("FunctionCanceled", recovered.advance(PARENT, 105).orElseThrow()
                .getState().getResult().getFailure().getTypeName());
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {32, 33})
    void depthFailuresLeaveDeadlineAvailable(int depth, @TempDir Path work) throws Exception {
        var db = sqlite(work);
        var module = StepProgram.compile("type Node { child: Node? }\nfn child(): Node = "
                + "Node(".repeat(depth) + "none" + ")".repeat(depth) + "\nawait spawn child()");
        var policy = ChildTimeout.newBuilder().setFunction("child").setTimeoutMillis(5).build();
        var loop = new WorkerLoop(db, module, 0, List.of(), List.of(policy));
        var id = childId(start(loop));
        assertTrue(loop.children().create(PARENT, id, 100));
        loop.advance(id, 101);
        var target = depth == 32 ? PARENT : id;
        if (depth == 32) {
            assertTrue(loop.children().report(PARENT, id, 102));
            assertTrue(loop.advance(PARENT, 103).isEmpty());
        }
        var faults = loop.children().failures(target);
        assertEquals(1, faults.size());
        assertEquals("TOO_LARGE", faults.getFirst().reason());
        assertEquals(id, faults.getFirst().childId());
        assertEquals(1, loop.enqueueDue(105, 1));
        assertEquals("FunctionTimedOut", loop.advance(PARENT, 105).orElseThrow()
                .getState().getResult().getFailure().getTypeName());
    }
}
