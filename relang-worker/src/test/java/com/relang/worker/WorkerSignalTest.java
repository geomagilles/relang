package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProgram;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.SignalAccepted;
import com.relang.proto.StepProtos.SignalMatched;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class WorkerSignalTest {
    private static final String CHANNEL = "signal Approval { approved: Bool, reviewer: String }\n";
    private static final String SOURCE = CHANNEL + "await receive<Approval>()";
    private static final StepRequest START = StepRequest.newBuilder().setStart("job").build();

    private static WorkerDatabase sqlite(Path work) throws SQLException {
        var db = new WorkerDatabase(DatabaseFixture.source("jdbc:sqlite:" + work.resolve("signals.db"), ""));
        db.migrate();
        return db;
    }

    private static StepRequest signal(String id, String reviewer) {
        var record = new ReLangRecord("Approval", new java.util.TreeMap<>(Map.of("approved", true, "reviewer", reviewer)));
        return StepRequest.newBuilder().setSignalAccepted(SignalAccepted.newBuilder()
                .setExecutionId("job").setType("Approval").setSignalId(id)
                .setValue(StateValueCodec.toProto(record))).build();
    }

    private static void send(WorkerLoop loop, String message, StepRequest request) throws IOException {
        var envelope = WorkerLoop.event("job", message, request);
        try (var queue = new MemoryTransport(1)) {
            queue.publish("job", envelope.encode());
            loop.receive(queue.poll(Duration.ZERO).orElseThrow(), 100);
            queue.expire();
            assertTrue(queue.poll(Duration.ZERO).isEmpty());
        }
    }

    private static StepResponse accept(WorkerLoop loop, String message, StepRequest request) throws Exception {
        send(loop, message, request);
        return loop.advance("job", 101).orElseThrow();
    }

    public static void main(String[] args) throws Exception {
        var db = new WorkerDatabase(DatabaseFixture.source(System.getenv("WORKER_TEST_URL"),
                System.getenv("WORKER_TEST_PASSWORD")));
        var loop = new WorkerLoop(db, Files.readAllBytes(Path.of(args[0], "module")));
        var ack = accept(loop, "offer", signal("approval", "Sam"));
        assertTrue(ack.getState().hasStart());
        assertEquals("approval", ack.getAcceptedSignalId());
        Runtime.getRuntime().halt(87);
    }

    @ParameterizedTest
    @EnumSource(DatabaseFixture.Backend.class)
    void earlyAcceptanceSurvivesProcessLossAndRedeliveryAfterClosure(DatabaseFixture.Backend backend,
                                                                      @TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var module = StepProgram.compile(SOURCE);
            var first = new WorkerLoop(db, module);
            assertTrue(accept(first, "start", START.toBuilder().setDeferStart(true).build()).getState().hasStart());
            Files.write(work.resolve("module"), module);
            var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp", System.getProperty("relang.test.classpath"), WorkerSignalTest.class.getName(), work.toString());
            fixture.configureChild(process);
            var child = process.inheritIO().start();
            try {
                assertTrue(child.waitFor(45, TimeUnit.SECONDS));
                assertEquals(87, child.exitValue());
            } finally {
                if (child.isAlive()) child.destroyForcibly();
            }

            var loop = new WorkerLoop(new WorkerDatabase(fixture.source()), module);
            var store = new WorkerStore(db);
            var saved = loop.signalReceipt("job", "approval").orElseThrow();
            assertEquals(1, saved.getState().getSignalsCount());
            assertEquals(0, saved.getState().getReceivesCount());
            assertFalse(loop.enqueueMatch("job", 102));
            var approval = signal("approval", "Sam");
            send(loop, "offer", approval);
            assertTrue(loop.advance("job", 103).isEmpty());
            assertEquals(saved, accept(loop, "offer-again", approval));
            var resume = StepRequest.newBuilder().setResume(Continue.getDefaultInstance()).build();
            loop.control(WorkerLoop.event("job", "resume", resume), 104);
            var waiting = loop.advance("job", 105).orElseThrow().getState();
            assertEquals(1, waiting.getSignalsCount());
            assertTrue(waiting.getSignals(0).getConsumedBy().isEmpty());
            assertEquals(List.of("job"), loop.pendingExecutions());
            assertTrue(loop.enqueueMatch("job", 106));
            assertFalse(first.enqueueMatch("job", 106));
            assertEquals(waiting, store.load("job").orElseThrow().state());
            var recovered = new WorkerLoop(db, module);
            var done = recovered.advance("job", 107).orElseThrow().getState();
            assertEquals(approval.getSignalAccepted().getValue(), done.getResult());
            assertEquals(waiting.getReceives(0).getOperationId(), done.getSignals(0).getConsumedBy());
            assertEquals(1, done.getResolutionCount());
            assertFalse(recovered.enqueueMatch("job", 108));
            assertEquals(saved, accept(recovered, "late-replay", approval));
            send(recovered, "conflict", signal("approval", "Pat"));
            assertTrue(recovered.advance("job", 109).isEmpty());
            send(recovered, "new", signal("late", "Sam"));
            assertTrue(recovered.advance("job", 110).isEmpty());
            assertTrue(recovered.signalReceipt("job", "late").isEmpty());
            assertEquals(saved, recovered.signalReceipt("job", "approval").orElseThrow());
            assertEquals(done, store.load("job").orElseThrow().state());
            assertTrue(recovered.pendingExecutions().isEmpty());
        }
    }

    @ParameterizedTest
    @EnumSource(DatabaseFixture.Backend.class)
    void competingMatchersRecheckFifoAfterWithdrawal(DatabaseFixture.Backend backend,
                                                      @TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var module = StepProgram.compile(CHANNEL + """
                    let first = receive<Approval>()
                    let second = receive<Approval>()
                    await first
                    second.cancel()
                    await receive<Approval>()
                    """);
            var loop = new WorkerLoop(db, module);
            var peer = new WorkerLoop(new WorkerDatabase(fixture.source()), module);
            accept(loop, "start", START);
            var first = signal("z", "Sam");
            var second = signal("a", "Pat");
            send(loop, "first", first);
            send(peer, "second", second);
            assertEquals("z", peer.advance("job", 101).orElseThrow().getAcceptedSignalId());
            assertEquals("a", loop.advance("job", 102).orElseThrow().getAcceptedSignalId());
            var barrier = new CyclicBarrier(2);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var one = pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return loop.enqueueMatch("job", 103);
                });
                var two = pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return peer.enqueueMatch("job", 103);
                });
                assertNotEquals(one.get(30, TimeUnit.SECONDS), two.get(30, TimeUnit.SECONDS));
            }
            assertEquals(1, new WorkerStore(db).pending("job").size());
            var afterFirst = peer.advance("job", 104).orElseThrow().getState();
            assertEquals(afterFirst.getReceives(0).getOperationId(), afterFirst.getSignals(0).getConsumedBy());
            assertTrue(afterFirst.getReceives(1).hasCanceledAt());
            assertTrue(afterFirst.getSignals(1).getConsumedBy().isEmpty());
            assertTrue(loop.enqueueMatch("job", 105));
            var done = loop.advance("job", 106).orElseThrow().getState();
            assertEquals(afterFirst.getReceives(2).getOperationId(), done.getSignals(1).getConsumedBy());
            assertEquals(second.getSignalAccepted().getValue(), done.getResult());
            assertFalse(peer.enqueueMatch("job", 107));
        }
    }

    @ParameterizedTest
    @EnumSource(DatabaseFixture.Backend.class)
    void invalidOversizedAndConflictingPayloadsCannotReserveOrReplaceReceipt(DatabaseFixture.Backend backend,
                                                                              @TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var loop = new WorkerLoop(db, StepProgram.compile(SOURCE));
            var start = START.toBuilder().setIntegerProfile(IntegerLimits.defaults().toBuilder()
                    .setSnapshotBytes(6000)).build();
            var initial = accept(loop, "start", start).getState();
            var valid = signal("a", "Sam");
            var malformed = valid.toBuilder().setSignalAccepted(valid.getSignalAccepted().toBuilder()
                    .setValue(StateValueCodec.toProto(1L))).build();
            var badType = valid.toBuilder().setSignalAccepted(valid.getSignalAccepted().toBuilder()
                    .setType("Order")).build();
            int attempt = 0;
            for (var input : List.of(malformed, badType, signal("a", "x".repeat(9000)))) {
                send(loop, "rejected-" + attempt++, input);
                assertTrue(loop.advance("job", 102).isEmpty());
                assertTrue(loop.signalReceipt("job", "a").isEmpty());
                assertTrue(loop.resourceLimit("job").isEmpty());
                assertEquals(initial, new WorkerStore(db).load("job").orElseThrow().state());
            }
            var accepted = accept(loop, "valid", valid);
            send(loop, "conflict", signal("a", "Pat"));
            assertTrue(loop.advance("job", 103).isEmpty());
            assertEquals(accepted, loop.signalReceipt("job", "a").orElseThrow());
            assertTrue(loop.enqueueMatch("job", 104));
            var done = loop.advance("job", 105).orElseThrow().getState();
            assertEquals(valid.getSignalAccepted().getValue(), done.getResult());
        }
    }

    private static void checkHandoff(WorkerLoop loop, WorkerDatabase db, Envelope frame, boolean known)
            throws IOException {
        var acknowledged = new AtomicBoolean();
        loop.receive(new Transport.Delivery() {
            @Override public ByteString frame() { return frame.encode(); }

            @Override public void ack() throws IOException {
                try {
                    if (known) {
                        var pending = new WorkerStore(db).pending(frame.executionId());
                        assertEquals(List.of(frame.messageId()), pending.stream().map(p -> p.input().id()).toList());
                    } else {
                        boolean rejected = db.transaction(c -> {
                            try (var sql = c.prepareStatement("SELECT 1 FROM worker_quarantine WHERE frame=?")) {
                                sql.setBytes(1, frame.encode().toByteArray());
                                try (var row = sql.executeQuery()) { return row.next(); }
                            }
                        });
                        assertTrue(rejected);
                    }
                    assertTrue(loop.signalReceipt(frame.executionId(), "a").isEmpty());
                    assertTrue(acknowledged.compareAndSet(false, true));
                } catch (SQLException failure) {
                    throw new IOException(failure);
                }
            }

            @Override public void retry() { fail("unexpected retry"); }
        }, 100);
        assertTrue(acknowledged.get());
    }

    @Test
    void brokerAckRequiresDurableHandoffOrRejectionAndCannotForgeAMatch(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = new WorkerLoop(db, StepProgram.compile(SOURCE));
        var input = signal("a", "Sam");
        checkHandoff(loop, db, WorkerLoop.event("job", "unknown", input), false);
        var state = accept(loop, "start", START).getState();
        send(loop, "unknown", input);
        assertTrue(loop.advance("job", 101).isEmpty());
        assertTrue(loop.signalReceipt("job", "a").isEmpty());
        String op = state.getReceives(0).getOperationId();
        var forged = StepRequest.newBuilder().setSignalMatched(SignalMatched.newBuilder()
                .setSignalId("a").setOperationId(op)).build();
        checkHandoff(loop, db, new Envelope(Envelope.Kind.EVENT, "job", "forged", op, forged.toByteString()), false);
        checkHandoff(loop, db, WorkerLoop.event("job", "offer", input), true);
        assertEquals("a", loop.advance("job", 102).orElseThrow().getAcceptedSignalId());
        assertTrue(loop.advance("job", 103).isEmpty());
        assertTrue(loop.enqueueMatch("job", 104));
        assertEquals(input.getSignalAccepted().getValue(), loop.advance("job", 105).orElseThrow().getState().getResult());
    }

    @Test
    void sameSignalIdIsIndependentForDifferentExecutions(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = new WorkerLoop(db, StepProgram.compile(SOURCE));
        for (String id : List.of("one", "two")) {
            var event = signal("a", id).getSignalAccepted().toBuilder().setExecutionId(id);
            try (var queue = new MemoryTransport(1)) {
                queue.publish(id, WorkerLoop.event(id, "start", START.toBuilder().setStart(id).build()).encode());
                loop.receive(queue.poll(Duration.ZERO).orElseThrow(), 100);
                loop.advance(id, 100).orElseThrow();
                queue.publish(id, WorkerLoop.event(id, "offer",
                        StepRequest.newBuilder().setSignalAccepted(event).build()).encode());
                loop.receive(queue.poll(Duration.ZERO).orElseThrow(), 101);
                loop.advance(id, 101).orElseThrow();
            }
            assertEquals(event.getValue(), loop.signalReceipt(id, "a").orElseThrow()
                    .getState().getSignals(0).getValue());
        }
        assertEquals(List.of("one", "two"), loop.pendingExecutions());
    }

    @Test
    void parkedTimerCannotBlockSignalReceiptOrReplay(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = new WorkerLoop(db, StepProgram.compile(CHANNEL + "await timer(1ms); await receive<Approval>()"));
        accept(loop, "start", START);
        assertEquals(1, loop.enqueueDue(110, 1));
        var pause = StepRequest.newBuilder().setSetBlockers(com.relang.proto.StepProtos.SetBlockers
                .newBuilder().addBlockers("InvalidPolicy")).build();
        loop.control(WorkerLoop.event("job", "pause", pause), 111);
        loop.advance("job", 111).orElseThrow();
        send(loop, "bad", signal("a", "Sam").toBuilder().setSignalAccepted(
                signal("a", "Sam").getSignalAccepted().toBuilder().setType("Missing")).build());
        send(loop, "offer", signal("a", "Sam"));
        send(loop, "again", signal("a", "Sam"));
        assertTrue(loop.advance("job", 112).isEmpty());
        var receipt = loop.advance("job", 113).orElseThrow();
        assertEquals("a", receipt.getAcceptedSignalId());
        assertEquals(receipt, loop.advance("job", 114).orElseThrow());
        assertEquals(1, new WorkerStore(db).pending("job").size());
        assertFalse(loop.enqueueMatch("job", 115));
        loop.control(WorkerLoop.event("job", "clear", pause.toBuilder().setSetBlockers(
                com.relang.proto.StepProtos.SetBlockers.getDefaultInstance()).build()), 116);
        loop.advance("job", 116).orElseThrow();
        assertEquals(110, loop.advance("job", 117).orElseThrow().getState().getTimers(0).getFiredAt());
        assertTrue(loop.enqueueMatch("job", 118));
        assertTrue(loop.advance("job", 119).orElseThrow().getState().hasResult());
    }

    @Test
    void rejectedEarlyOfferCannotReserveChildCreationMessage(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = new WorkerLoop(db, StepProgram.compile(CHANNEL + "fn child() = 42\nawait spawn child()"));
        var id = accept(loop, "start", START).getCommands(0).getOperationId();
        var offer = signal("a", "Sam");
        var request = offer.toBuilder().setSignalAccepted(offer.getSignalAccepted().toBuilder().setExecutionId(id)).build();
        var early = WorkerLoop.event(id, "creation-" + id, request);
        checkHandoff(loop, db, early, false);
        assertTrue(loop.children().create("job", id, 103));
        checkHandoff(loop, db, early, false);
        assertEquals(42, loop.advance(id, 104).orElseThrow().getState().getResult().getLongValue());
        assertTrue(loop.advance(id, 105).isEmpty());
        assertTrue(loop.signalReceipt(id, "a").isEmpty());
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"payment", ""})
    void stalledMatchAllowsLaterOffers(String action, @TempDir Path work) throws Exception {
        var db = sqlite(work);
        var module = StepProgram.compile(CHANNEL + "await receive<Approval>(); await dispatch(\"" + action + "\", 1)");
        var loop = new WorkerLoop(db, module);
        accept(loop, "start", START);
        var saved = accept(loop, "offer", signal("a", "Sam"));
        assertTrue(loop.enqueueMatch("job", 102));
        assertTrue(loop.advance("job", 103).isEmpty());
        assertFalse(loop.prepare("job", 104));
        var recovered = new WorkerLoop(db, module);
        send(recovered, "second", signal("b", "Pat"));
        send(recovered, "repeat", signal("a", "Sam"));
        var next = recovered.advance("job", 105).orElseThrow();
        assertEquals("b", next.getAcceptedSignalId());
        assertTrue(next.getState().getSignals(0).getConsumedBy().isEmpty());
        assertEquals(saved, recovered.advance("job", 106).orElseThrow());
        assertEquals(1, new WorkerStore(db).pending("job").size());
        var stop = StepRequest.newBuilder().setCancel(Continue.getDefaultInstance()).build();
        recovered.control(WorkerLoop.event("job", "stop", stop), 107);
        assertTrue(recovered.advance("job", 108).orElseThrow().getState().hasCanceled());
    }

    @Test
    void oversizedContinuationCannotBlockReceipt(@TempDir Path work) throws Exception {
        var module = StepProgram.compile(CHANNEL + "type Node { child: Node? }\nawait dispatch(\"echo\", 1); "
                + "Node(".repeat(33) + "none" + ")".repeat(33));
        var loop = new WorkerLoop(sqlite(work), module);
        var command = accept(loop, "start", START).getCommands(0);
        send(loop, "reply", StepRequest.newBuilder().setCompletion(com.relang.proto.StepProtos.Completion.newBuilder()
                .setOperationId(command.getOperationId()).setValue(command.getArgument())).build());
        assertTrue(loop.advance("job", 102).isEmpty());
        assertFalse(loop.prepare("job", 103));
        send(loop, "offer", signal("a", "Sam"));
        assertEquals("a", loop.advance("job", 104).orElseThrow().getAcceptedSignalId());
        assertFalse(loop.prepare("job", 105));
    }
}
