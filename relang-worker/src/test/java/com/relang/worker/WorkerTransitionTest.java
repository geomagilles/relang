package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProgram;
import com.relang.nodes.IntegerLimits;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.SetBlockers;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class WorkerTransitionTest {
    private static final String CANCEL = """
            let gate = dispatch("echo", 1);
            let order = dispatch("echo", 42);
            await gate;
            order.cancel();
            await order
            """;

    @Test
    void queuedCommandsEnterTheOutboxOnlyAfterAdmission() throws Exception {
        var source = """
                let tasks = [1, 2].map { dispatch("echo", it) }
                tasks.concurrency(1)
                await tasks
                """;
        var first = start(source);
        assertEquals(1, first.getCommandsCount());
        assertTrue(first.getState().getOperations(1).getQueued());
        assertEquals(1, store.records("job", WorkerStore.Kind.INTENT).size());
        loop = new WorkerLoop(db, StepProgram.compile(source));
        admit("first", reply(first));
        var second = loop.advance("job", 151).orElseThrow();
        assertEquals(1, second.getCommandsCount());
        assertEquals(first.getState().getOperations(1).getCommand(), second.getCommands(0));
        assertEquals(2, store.records("job", WorkerStore.Kind.INTENT).size());
        admit("second", reply(second));
        assertEquals(2, loop.advance("job", 152).orElseThrow().getState().getResult().getListValue().getElementsCount());
    }

    @Test
    void guestCanAwaitWithdrawalOfUnclaimedWork() throws Exception {
        var first = start(CANCEL);
        try (var queue = new MemoryTransport(1)) {
            assertTrue(loop.relay("job", queue, 151));
            admit("gate", reply(first));
            var result = loop.advance("job", 152).orElseThrow().getState();
            assertTrue(result.getResult().hasFailure());
            assertTrue(result.getOperations(1).getFailed());
            assertFalse(loop.relay("job", queue, 153));
        }
    }

    @Test
    void queuedOutcomePreventsWithdrawalEvenBeforeClaim() throws Exception {
        var first = start(CANCEL);
        admit("gate", reply(first));
        admit("order", reply(first.toBuilder().removeCommands(0).build()));
        assertTrue(loop.advance("job", 153).orElseThrow().getState().hasCheckpoint());
        assertEquals(42, loop.advance("job", 154).orElseThrow().getState().getResult().getLongValue());
    }

    @Test
    void canceledClaimWithLostConfirmationReplaysOriginalEcho() throws Exception {
        loop = new WorkerLoop(db, StepProgram.compile(CANCEL), 10);
        admit("start", START);
        var first = loop.advance("job", 150).orElseThrow();
        try (var queue = new MemoryTransport(1)) {
            assertTrue(loop.relay("job", queue, 151));
            queue.close();
            assertThrows(java.io.IOException.class, () -> loop.relay("job", queue, 152));
        }
        admit("gate", reply(first));
        assertTrue(loop.advance("job", 153).orElseThrow().getState().hasCheckpoint());
        try (var queue = new MemoryTransport(1)) {
            assertEquals(0, loop.enqueueDue(160, 1));
            assertTrue(loop.relay("job", queue, 161));
            var frame = queue.poll(Duration.ZERO).orElseThrow().frame();
            var echo = WorkerLoop.echo(Envelope.decode(frame));
            admit(echo.messageId(), StepRequest.parseFrom(echo.payload()));
            assertEquals(42, loop.advance("job", 162).orElseThrow().getState().getResult().getLongValue());
        }
    }

    @Test
    void policyOverflowCannotParkAnUnrecoverableStart() throws Exception {
        loop = new WorkerLoop(db, StepProgram.compile("await dispatch(\"echo\", 1)"), 10);
        admit("tiny", START.toBuilder().setIntegerProfile(
                IntegerLimits.defaults().toBuilder().setSnapshotBytes(1)).build());
        assertTrue(loop.advance("job", Long.MAX_VALUE - 5).isEmpty());
        assertTrue(loop.invalidPolicy("job").isEmpty());
        assertEquals(1, quarantineCount());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void policyFailureAllowsQueuedCancelAcrossResumes(boolean queued) throws Exception {
        loop = new WorkerLoop(db, StepProgram.compile("await dispatch(\"echo\", 1)"), 10);
        admit("deferred", START.toBuilder().setDeferStart(true).build());
        assertTrue(loop.advance("job", 100).orElseThrow().getState().hasStart());
        var next = com.relang.proto.StepProtos.Continue.getDefaultInstance();
        var resume = StepRequest.newBuilder().setResume(next).build();
        var cancel = WorkerLoop.event("job", "stop", StepRequest.newBuilder().setCancel(next).build());
        loop.control(WorkerLoop.event("job", "first", resume), 101);
        loop.control(WorkerLoop.event("job", "second", resume), 102);
        if (queued) loop.control(cancel, 103);
        assertTrue(loop.advance("job", Long.MAX_VALUE - 5).orElseThrow().hasInvalidPolicy());
        if (!queued) loop.control(cancel, Long.MAX_VALUE - 4);
        assertTrue(loop.advance("job", Long.MAX_VALUE - 3).orElseThrow().getState().hasCanceled());
        assertTrue(loop.invalidPolicy("job").isEmpty());
        assertEquals(2, quarantineCount());
    }

    @Test
    void startThatCannotFitItsBlockedRecordIsQuarantined() throws Exception {
        loop = new WorkerLoop(db, StepProgram.compile("42"));
        admit("tiny", START.toBuilder().setIntegerProfile(
                IntegerLimits.defaults().toBuilder().setSnapshotBytes(1)).build());
        assertTrue(loop.advance("job", 200).isEmpty());
        assertTrue(store.load("job").isEmpty());
        assertTrue(loop.pendingExecutions().isEmpty());
        assertEquals(1, quarantineCount());
        admit("corrected", START);
        assertEquals(42, loop.advance("job", 300).orElseThrow().getState().getResult().getLongValue());
    }

    @Test
    void oversizedImmediateStartSuspendsUntilCanceled() throws Exception {
        loop = new WorkerLoop(db, StepProgram.compile("\"" + "a".repeat(9000) + "\""));
        admit("start", START.toBuilder().setIntegerProfile(
                IntegerLimits.defaults().toBuilder().setSnapshotBytes(6000)).build());
        var result = loop.advance("job", 200).orElseThrow();
        assertTrue(result.hasResourceLimit());
        var saved = store.load("job").orElseThrow().state();
        assertTrue(saved.hasStart());
        assertTrue(saved.getBlockersList().contains("ResourceLimit"));
        assertEquals(200, saved.getCreatedAt());
        assertTrue(loop.pendingExecutions().isEmpty());
        assertTrue(store.records("job", WorkerStore.Kind.INTENT).isEmpty());
        assertTrue(loop.advance("job", 203).isEmpty());
        var next = com.relang.proto.StepProtos.Continue.getDefaultInstance();
        loop.control(WorkerLoop.event("job", "cancel", StepRequest.newBuilder().setCancel(next).build()), 204);
        assertTrue(loop.advance("job", 205).orElseThrow().getState().hasCanceled());
    }

    @Test
    void oversizedResumeCannotBlockCancel() throws Exception {
        loop = new WorkerLoop(db, StepProgram.compile("\"" + "a".repeat(9000) + "\""));
        admit("start", START.toBuilder().setDeferStart(true).setIntegerProfile(
                IntegerLimits.defaults().toBuilder().setSnapshotBytes(6000)).build());
        assertTrue(loop.advance("job", 200).orElseThrow().getState().hasStart());
        var next = com.relang.proto.StepProtos.Continue.getDefaultInstance();
        loop.control(WorkerLoop.event("job", "resume", StepRequest.newBuilder().setResume(next).build()), 201);
        assertTrue(loop.advance("job", 202).isEmpty());
        loop.control(WorkerLoop.event("job", "cancel", StepRequest.newBuilder().setCancel(next).build()), 203);
        assertTrue(loop.advance("job", 204).orElseThrow().getState().hasCanceled());
        assertEquals(1, quarantineCount());
    }

    @Test
    void unsupportedDeferredStartDoesNotBlockCancel() throws Exception {
        loop = new WorkerLoop(db, StepProgram.compile("await dispatch(\"payment\", 1)"));
        admit("start", START.toBuilder().setDeferStart(true).build());
        assertTrue(loop.advance("job", 200).orElseThrow().getState().hasStart());
        var next = com.relang.proto.StepProtos.Continue.getDefaultInstance();
        loop.control(WorkerLoop.event("job", "resume", StepRequest.newBuilder().setResume(next).build()), 201);
        assertTrue(loop.advance("job", 202).isEmpty());
        loop.control(WorkerLoop.event("job", "cancel", StepRequest.newBuilder().setCancel(next).build()), 203);
        assertTrue(loop.advance("job", 204).orElseThrow().getState().hasCanceled());
        assertEquals(1, quarantineCount());
    }

    private WorkerDatabase db;
    private WorkerStore store;
    private WorkerLoop loop;
    private static final StepRequest START = StepRequest.newBuilder().setStart("job").build();

    @BeforeEach
    void open(@TempDir Path work) throws Exception {
        db = new WorkerDatabase(DatabaseFixture.source("jdbc:sqlite:" + work.resolve("worker.db"), ""));
        db.migrate();
        store = new WorkerStore(db);
    }

    private void admit(String id, StepRequest request) throws Exception {
        try (var queue = new MemoryTransport(1)) {
            queue.publish("job", WorkerLoop.event("job", id, request).encode());
            loop.receive(queue.poll(Duration.ZERO).orElseThrow(), 100);
        }
    }

    private StepResponse start(String source) throws Exception {
        loop = new WorkerLoop(db, StepProgram.compile(source));
        admit("start", START);
        return loop.advance("job", 150).orElseThrow();
    }

    private static StepRequest reply(StepResponse response) {
        var command = response.getCommands(0);
        return StepRequest.newBuilder().setCompletion(Completion.newBuilder()
                .setOperationId(command.getOperationId()).setValue(command.getArgument())).build();
    }

    @Test
    void cancelBeforeFirstClaimSuppressesPublication() throws Exception {
        start("await dispatch(\"echo\", 42)");
        var cancel = StepRequest.newBuilder().setCancel(com.relang.proto.StepProtos.Continue.getDefaultInstance()).build();
        loop.control(WorkerLoop.event("job", "cancel", cancel), 151);
        assertTrue(loop.advance("job", 152).orElseThrow().getState().hasCanceled());
        try (var queue = new MemoryTransport(1)) {
            assertFalse(loop.relay("job", queue, 160));
            assertTrue(queue.poll(Duration.ZERO).isEmpty());
        }
    }

    @Test
    void completedOwnerKeepsBackgroundWorkEligible() throws Exception {
        start("dispatch(\"echo\", 42); 7");
        try (var queue = new MemoryTransport(1)) {
            assertTrue(loop.relay("job", queue, 160));
            assertTrue(queue.poll(Duration.ZERO).isPresent());
        }
    }

    @Test
    void onlyTrustedControlsBypassTheBlockedHead() throws Exception {
        var first = start("await dispatch(\"echo\", 42)");
        var blocked = StepRequest.newBuilder().setSetBlockers(SetBlockers.newBuilder().addBlockers("InvalidPolicy")).build();
        var clear = StepRequest.newBuilder().setSetBlockers(SetBlockers.getDefaultInstance()).build();
        admit("reply", reply(first));
        assertTrue(loop.prepare("job", 170));
        var selected = store.pending("job").getFirst().input();
        loop.control(WorkerLoop.event("job", "block", blocked), 101);
        assertEquals(1, loop.advance("job", 200).orElseThrow().getState().getBlockersCount());
        admit("forged", clear);
        assertTrue(loop.advanceSelected("job", selected).isEmpty());
        assertEquals(selected, store.pending("job").getFirst().input());
        assertTrue(loop.advance("job", 300).isEmpty());
        assertEquals("reply", store.pending("job").getFirst().input().id());
        loop.control(WorkerLoop.event("job", "clear", clear), 400);
        assertEquals(0, loop.advance("job", 400).orElseThrow().getState().getBlockersCount());
        assertEquals(42, loop.advance("job", 500).orElseThrow().getState().getResult().getLongValue());
        assertTrue(loop.pendingExecutions().isEmpty());
    }

    @Test
    void conflictingDuplicateCannotReplaceALateReplyOrReopenOwner() throws Exception {
        var closed = start("dispatch(\"echo\", 42); 7");
        admit("reply", reply(closed));
        admit("reply", START);
        assertEquals(1, store.pending("job").size());
        loop.advance("job", 300).orElseThrow();
        var state = store.load("job").orElseThrow().state();
        assertEquals(7, state.getResult().getLongValue());
        assertEquals(1, state.getResolutionCount());
        admit("reply", reply(closed));
        assertTrue(loop.advance("job", 400).isEmpty());
        assertEquals(1, quarantineCount());
    }

    private int quarantineCount() throws SQLException {
        return db.transaction(connection -> {
            try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT count(*) FROM worker_quarantine")) {
                rows.next();
                return rows.getInt(1);
            }
        });
    }

    @Test
    void oversizedResultPreservesQueuedInput() throws Exception {
        loop = new WorkerLoop(db, StepProgram.compile("await dispatch(\"echo\", \"hello\")"));
        admit("start", START.toBuilder().setIntegerProfile(IntegerLimits.defaults().toBuilder()
                .setSnapshotBytes(6000)).build());
        var waiting = loop.advance("job", 150).orElseThrow();
        var large = LocalValue.newBuilder().setStringValue("a".repeat(9000));
        admit("reply", StepRequest.newBuilder().setCompletion(Completion.newBuilder()
                .setOperationId(waiting.getCommands(0).getOperationId()).setValue(large)).build());
        var before = store.pending("job");
        assertTrue(loop.advance("job", 200).isEmpty());
        assertEquals(before, store.pending("job"));
        assertEquals(waiting.getState(), store.load("job").orElseThrow().state());
    }

    @Test
    void unsupportedQueuedMemberRejectsTheBatchBeforeTheFirstSend() throws Exception {
        loop = new WorkerLoop(db, StepProgram.compile("""
                let first = dispatch("echo", 1)
                let second = dispatch("unsupported", 2)
                [first, second].concurrency(1)
                await first
                """));
        admit("start", START);
        assertTrue(loop.advance("job", 100).isEmpty());
        assertEquals(1, quarantineCount());
        assertTrue(store.load("job").isEmpty());
        assertTrue(store.records("job", WorkerStore.Kind.INTENT).isEmpty());
    }

    @Test
    void unsupportedWorkIsRejectedBeforeCommittingAStart() throws Exception {
        loop = new WorkerLoop(db, StepProgram.compile("await dispatch(\"payment\", 1)"));
        admit("start", START);
        assertTrue(loop.advance("job", 100).isEmpty());
        assertEquals(1, quarantineCount());
        assertTrue(store.load("job").isEmpty());
        assertTrue(store.pending("job").isEmpty());
        assertTrue(store.records("job", WorkerStore.Kind.INTENT).isEmpty());
    }

    @Test
    void onlyOneConcurrentTransitionCommits() throws Exception {
        var module = StepProgram.compile("42");
        loop = new WorkerLoop(db, module);
        var other = new WorkerLoop(db, module);
        admit("start", START);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> loop.advance("job", 100));
            var b = pool.submit(() -> other.advance("job", 101));
            assertNotEquals(a.get().isPresent(), b.get().isPresent());
        }
        assertEquals(1, store.load("job").orElseThrow().revision());
        var evidence = store.records("job", WorkerStore.Kind.EVIDENCE).getFirst();
        assertEquals(42, StepResponse.parseFrom(evidence.payload()).getState().getResult().getLongValue());
    }

    @Test
    void refusesWrongDeploymentAndAdjacentJournalVersions() throws Exception {
        var module = StepProgram.compile("42");
        loop = new WorkerLoop(db, module);
        assertThrows(SQLException.class, () -> new WorkerLoop(db, StepProgram.compile("43")));
        for (int version : new int[]{4, 6}) {
            db.transaction(connection -> {
                try (var sql = connection.createStatement()) {
                    sql.execute("UPDATE worker_loop_schema SET version = " + version);
                }
                return null;
            });
            assertThrows(SQLException.class, () -> new WorkerLoop(db, module));
            assertThrows(SQLException.class, () -> loop.advance("job", 200));
        }
    }
}
