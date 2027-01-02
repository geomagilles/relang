package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProgram;
import com.relang.module.ModuleBundle;
import com.relang.nodes.ActionRunner.Confirmed;
import com.relang.nodes.ActionRunner.Fenced;
import com.relang.nodes.ActionRunner.Provider;
import com.relang.nodes.ActionRunner.Request;
import com.relang.nodes.ActionRunner.Unknown;
import com.relang.nodes.ActionRunner.Verdict;
import com.relang.nodes.HttpBinding;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.ActionTimeout;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.SetBlockers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class WorkerActionTest {
    private static final String PAYMENTS = """
            type ChargeResult = Receipt | Declined
            type Receipt { id: String }
            type Declined { reason: String }
            type Order { id: String, total: Int }
            fn charge(order: Order): *ChargeResult = boundAction("payments.charge", order)
            """;
    private static final String CHECKOUT = """
            import * as payments from payments
            import ChargeResult, Order from payments
            fn process(order: Order): ChargeResult | Failure = await payments.charge(order)
            """;
    private static final LocalValue ORDER = StateValueCodec.toProto(
            new ReLangRecord("payments.Order", Map.of("id", "o1", "total", 5L)));
    private static final LocalValue RECEIPT = StateValueCodec.toProto(
            new ReLangRecord("payments.Receipt", Map.of("id", "r1")));
    private static final List<ActionTimeout> POLICIES = List.of(ActionTimeout.newBuilder()
            .setActionName("payments").setTimeoutMillis(100).setMaxAttempts(2).setDelayMillis(5).build());

    private static byte[] compile(String source) throws IOException {
        return StepProgram.compileModule(new ModuleBundle("checkout", Map.of(
                "payments", PAYMENTS, "checkout", source)), "checkout.process");
    }

    private static WorkerDatabase sqlite(Path work) throws Exception {
        var db = new WorkerDatabase(DatabaseFixture.source("jdbc:sqlite:" + work.resolve("action.db"), ""));
        db.migrate();
        return db;
    }

    private static WorkerLoop payments(WorkerDatabase db) throws Exception {
        return new WorkerLoop(db, compile(CHECKOUT), 0, POLICIES);
    }

    private static Dispatch start(WorkerLoop loop, LocalValue argument) throws Exception {
        var request = StepRequest.newBuilder().setStart("run").addArguments(argument).build();
        try (var queue = new MemoryTransport(1)) {
            queue.publish("run", WorkerLoop.event("run", "start", request).encode());
            loop.receive(queue.poll(Duration.ZERO).orElseThrow(), 100);
        }
        return loop.advance("run", 100).orElseThrow().getCommands(0);
    }

    private static ByteString deliver(WorkerLoop loop) throws Exception {
        try (var queue = new MemoryTransport(1)) {
            assertTrue(loop.relay("run", queue, 101));
            var delivery = queue.poll(Duration.ZERO).orElseThrow();
            var frame = delivery.frame();
            assertTrue(loop.actions().receive(delivery, 102));
            queue.expire();
            assertTrue(queue.poll(Duration.ZERO).isEmpty());
            return frame;
        }
    }

    private static void replay(WorkerLoop loop, ByteString frame, long now) throws Exception {
        try (var queue = new MemoryTransport(1)) {
            queue.publish("run", frame);
            loop.actions().receive(queue.poll(Duration.ZERO).orElseThrow(), now);
            queue.expire();
            assertTrue(queue.poll(Duration.ZERO).isEmpty());
        }
    }

    private static class Script implements Provider {
        final List<Request> sends = new ArrayList<>();
        final List<Request> lookups = new ArrayList<>();
        Verdict outcome = new Unknown();
        Verdict lookup = new Unknown();

        @Override public Verdict send(Request request) throws IOException {
            sends.add(request);
            return outcome;
        }

        @Override public Verdict reconcile(Request request) {
            lookups.add(request);
            return lookup;
        }
    }

    @ParameterizedTest
    @EnumSource(DatabaseFixture.Backend.class)
    void lostReceiptSurvivesProcessDeathAndDuplicateCommand(DatabaseFixture.Backend backend, @TempDir Path work)
            throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var database = new WorkerDatabase(fixture.source());
            database.migrate();
            var module = compile(CHECKOUT);
            var loop = new WorkerLoop(database, module, 0, POLICIES);
            var command = start(loop, ORDER);
            var frame = deliver(loop);
            Files.write(work.resolve("module"), module);
            var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp", System.getProperty("relang.test.classpath"), WorkerActionTest.class.getName(), work.toString());
            fixture.configureChild(process);
            var child = process.inheritIO().start();
            try {
                assertTrue(child.waitFor(45, TimeUnit.SECONDS));
                assertEquals(86, child.exitValue());
            } finally {
                if (child.isAlive()) child.destroyForcibly();
            }

            var recovered = new WorkerLoop(new WorkerDatabase(fixture.source()), module, 0, POLICIES);
            replay(recovered, frame, 104);
            var receipt = Files.readAllLines(work.resolve("effect"));
            assertEquals(command.getOperationId(), receipt.getFirst());
            var provider = new Script();
            provider.lookup = new Confirmed(RECEIPT, "ledger-r1");
            recovered.actions().run("run", provider, 105);
            assertEquals(List.of(new Request("run", receipt.get(1), receipt.get(2), command)), provider.lookups);
            replay(recovered, frame, 106);
            recovered.actions().run("run", provider, 107);
            var state = recovered.advance("run", 108).orElseThrow().getState();
            assertEquals(RECEIPT, state.getResult());
            assertEquals(1, state.getResolutionCount());
            replay(recovered, frame, 109);
            recovered.actions().run("run", provider, 110);
            assertTrue(recovered.advance("run", 111).isEmpty());
            assertTrue(provider.sends.isEmpty());
            assertEquals(1, provider.lookups.size());
        }
    }

    public static void main(String[] args) throws Exception {
        var work = Path.of(args[0]);
        var database = new WorkerDatabase(DatabaseFixture.source(System.getenv("WORKER_TEST_URL"),
                System.getenv("WORKER_TEST_PASSWORD")));
        var loop = new WorkerLoop(database, Files.readAllBytes(work.resolve("module")), 0, POLICIES);
        loop.actions().run("run", new Script() {
            @Override public Verdict send(Request request) throws IOException {
                Files.write(work.resolve("effect"), List.of(request.command().getOperationId(), request.commandKey(),
                        request.attemptId()), StandardOpenOption.CREATE_NEW);
                Runtime.getRuntime().halt(86);
                throw new AssertionError();
            }
        }, 103);
    }

    @Test
    void unrelatedCommandAndUntrustedReceiptCannotSettleAnAction(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = payments(db);
        var command = start(loop, ORDER);
        var unrelated = new Envelope(Envelope.Kind.COMMAND, "run", "forged", command.getOperationId(),
                command.toByteString());
        replay(loop, unrelated.encode(), 101);
        var provider = new Script();
        loop.actions().run("run", provider, 101);
        assertTrue(provider.sends.isEmpty());
        deliver(loop);
        loop.actions().run("run", provider, 103);
        var reply = StepRequest.newBuilder().setCompletion(Completion.newBuilder()
                .setOperationId(command.getOperationId()).setValue(RECEIPT)).build();
        try (var queue = new MemoryTransport(1)) {
            queue.publish("run", WorkerLoop.event("run", "fake", reply).encode());
            loop.receive(queue.poll(Duration.ZERO).orElseThrow(), 104);
        }
        assertTrue(loop.advance("run", 105).isEmpty());
        assertTrue(new WorkerStore(db).load("run").orElseThrow().state().hasCheckpoint());
        provider.lookup = new Confirmed(RECEIPT, "provider record");
        loop.actions().run("run", provider, 106);
        assertEquals(RECEIPT, loop.advance("run", 107).orElseThrow().getState().getResult());
        assertEquals(1, provider.sends.size());
        assertEquals(provider.sends, provider.lookups);
    }

    @Test
    void retriesNeedFencingAndRespectCapturedDelayAndBudget(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = payments(db);
        var command = start(loop, ORDER);
        assertEquals(2, command.getMaxAttempts());
        assertEquals(5, command.getDelayMillis());
        assertEquals(200, command.getDeadlineMillis());
        var frame = deliver(loop);
        var provider = new Script();
        loop.actions().run("run", provider, 103);
        replay(loop, frame, 110);
        loop.actions().run("run", provider, 120);
        var first = provider.sends.getFirst();
        assertEquals(List.of(first), provider.lookups);
        assertEquals(1, provider.sends.size());
        assertTrue(loop.advance("run", 121).isEmpty());

        provider.lookup = new Fenced("invalidated at provider");
        var times = java.util.stream.LongStream.of(121, 122).iterator();
        loop.actions().run("run", provider, times::nextLong);
        var recovered = payments(db);
        recovered.actions().run("run", provider, 126);
        assertEquals(1, provider.sends.size());
        recovered.actions().run("run", provider, 127);
        assertEquals(2, provider.sends.size());
        var second = provider.sends.getLast();
        assertEquals(command, second.command());
        assertEquals(first.commandKey(), second.commandKey());
        assertNotEquals(first.attemptId(), second.attemptId());
        recovered.actions().run("run", provider, 128);
        assertEquals(second, provider.lookups.getLast());
        var failed = recovered.advance("run", 129).orElseThrow().getState();
        assertEquals("ActionFailed", failed.getResult().getFailure().getTypeName());
        recovered.actions().run("run", provider, 140);
        assertEquals(2, provider.sends.size());
    }

    @Test
    void staleSenderCannotConsumeReplacementAttempt(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var first = payments(db);
        var other = payments(db);
        start(first, ORDER);
        deliver(first);
        var sending = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var delayed = new Script() {
            @Override public Verdict send(Request request) throws IOException {
                super.send(request);
                sending.countDown();
                try {
                    assertTrue(release.await(20, TimeUnit.SECONDS));
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw new IOException(stopped);
                }
                return new Fenced("stale send rejected");
            }
        };
        var current = new Script();
        current.lookup = new Fenced("all prior attempts invalidated");
        try (var pool = Executors.newSingleThreadExecutor()) {
            var stale = pool.submit(() -> first.actions().run("run", delayed, 103));
            try {
                assertTrue(sending.await(10, TimeUnit.SECONDS));
                other.actions().run("run", current, 104);
                assertEquals(delayed.sends, current.lookups);
                other.actions().run("run", current, 109);
                assertEquals(1, current.sends.size());
                assertNotEquals(delayed.sends.getFirst().attemptId(), current.sends.getFirst().attemptId());
            } finally {
                release.countDown();
            }
            stale.get(10, TimeUnit.SECONDS);
        }
        assertTrue(other.advance("run", 110).isEmpty());
        current.lookup = new Confirmed(RECEIPT, "second attempt reached the provider");
        other.actions().run("run", current, 111);
        assertEquals(current.sends.getFirst(), current.lookups.getLast());
        assertEquals(RECEIPT, other.advance("run", 112).orElseThrow().getState().getResult());
    }

    @Test
    void timerWinnerIsSavedWhileDiscardedChargeIsUncertain(@TempDir Path work) throws Exception {
        var module = compile("""
                import * as payments from payments
                import Order from payments
                fn process(order: Order): Int {
                    let payment = payments.charge(order)
                    await timer(5ms)
                    42
                }
                """);
        var db = sqlite(work);
        var loop = new WorkerLoop(db, module, 0, POLICIES);
        start(loop, ORDER);
        deliver(loop);
        var provider = new Script();
        loop.actions().run("run", provider, 103);
        assertEquals(1, loop.enqueueDue(105, 1));
        var waiting = loop.advance("run", 106).orElseThrow().getState();
        assertTrue(waiting.hasCheckpoint());
        assertTrue(waiting.getReconciliationReady());
        assertEquals(105, waiting.getTimers(0).getFiredAt());

        var recovered = new WorkerLoop(db, module, 0, POLICIES);
        provider.lookup = new Confirmed(RECEIPT, "verified");
        recovered.actions().run("run", provider, 107);
        var done = recovered.advance("run", 108).orElseThrow().getState();
        assertEquals(42, done.getResult().getLongValue());
        assertEquals(105, done.getTimers(0).getFiredAt());
        assertEquals(2, done.getResolutionCount());
    }

    @Test
    void priorOutcomeDoesNotBlockResumeAfterFence(@TempDir Path work) throws Exception {
        var module = compile("""
                import * as payments from payments
                import Order from payments
                fn process(order: Order): Int {
                    let first = await payments.charge(order)
                    let second = payments.charge(order)
                    await timer(5ms)
                    42
                }
                """);
        var loop = new WorkerLoop(sqlite(work), module, 0, POLICIES);
        start(loop, ORDER);
        deliver(loop);
        var provider = new Script();
        provider.outcome = new Confirmed(RECEIPT, "first");
        loop.actions().run("run", provider, 103);
        assertEquals(1, loop.advance("run", 104).orElseThrow().getCommandsCount());
        deliver(loop);
        provider.outcome = new Unknown();
        loop.actions().run("run", provider, 106);
        assertEquals(1, loop.enqueueDue(109, 1));
        assertTrue(loop.advance("run", 110).orElseThrow().getState().getReconciliationReady());
        var pause = StepRequest.newBuilder().setSetBlockers(SetBlockers.newBuilder().addBlockers("InvalidPolicy")).build();
        var clear = StepRequest.newBuilder().setSetBlockers(SetBlockers.getDefaultInstance()).build();
        loop.control(WorkerLoop.event("run", "pause", pause), 110);
        loop.advance("run", 110).orElseThrow();
        provider.lookup = new Fenced("second invalidated");
        loop.actions().run("run", provider, 111);
        assertTrue(loop.advance("run", 111).isEmpty());
        loop.control(WorkerLoop.event("run", "clear", clear), 111);
        loop.advance("run", 112).orElseThrow();
        assertEquals(42, loop.advance("run", 112).orElseThrow().getState().getResult().getLongValue());
        loop.actions().run("run", provider, 116);
        assertEquals(3, provider.sends.size());
    }

    @Test
    void repairLinkedTimeoutWithoutChangingDeployment(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var policy = POLICIES.getFirst().toBuilder();
        var module = compile(CHECKOUT);
        assertThrows(IllegalArgumentException.class, () -> new WorkerLoop(db, module, 0,
                List.of(policy.setMaxAttempts(0).build())));
        var loop = payments(db);
        var start = StepRequest.newBuilder().setStart("run").addArguments(ORDER).build();
        try (var queue = new MemoryTransport(1)) {
            queue.publish("run", WorkerLoop.event("run", "start", start).encode());
            loop.receive(queue.poll(Duration.ZERO).orElseThrow(), 100);
        }
        assertTrue(loop.advance("run", Long.MAX_VALUE - 5).orElseThrow().hasInvalidPolicy());
        loop.resumePolicy("run", 0, List.of(policy.setMaxAttempts(2).setTimeoutMillis(5).build()));
        var command = payments(db).advance("run", Long.MAX_VALUE).orElseThrow().getCommands(0);
        assertEquals(Long.MAX_VALUE, command.getDeadlineMillis());
        assertEquals(2, command.getMaxAttempts());
    }

    @Test
    void misroutedEchoRemainsAvailable(@TempDir Path work) throws Exception {
        var loop = new WorkerLoop(sqlite(work), StepProgram.compile("await dispatch(\"echo\", 42)"));
        try (var queue = new MemoryTransport(1)) {
            var start = StepRequest.newBuilder().setStart("run").build();
            queue.publish("run", WorkerLoop.event("run", "start", start).encode());
            loop.receive(queue.poll(Duration.ZERO).orElseThrow(), 100);
            loop.advance("run", 100).orElseThrow();
            assertTrue(loop.relay("run", queue, 101));
            var echo = queue.poll(Duration.ZERO).orElseThrow();
            assertThrows(IOException.class, () -> loop.actions().receive(echo, 102));
            var retry = queue.poll(Duration.ZERO).orElseThrow();
            var reply = WorkerLoop.echo(Envelope.decode(retry.frame()));
            retry.ack();
            queue.publish("run", reply.encode());
            loop.receive(queue.poll(Duration.ZERO).orElseThrow(), 103);
            assertEquals(42, loop.advance("run", 104).orElseThrow().getState().getResult().getLongValue());
        }
    }

    private static void cancel(WorkerLoop loop) throws Exception {
        var request = StepRequest.newBuilder().setCancel(Continue.getDefaultInstance()).build();
        loop.control(WorkerLoop.event("run", "stop", request), 110);
        assertTrue(loop.advance("run", 111).orElseThrow().getState().hasCanceled());
    }

    @Test
    void cancelAfterDeliveryBeforeSendPreventsAnEffect(@TempDir Path work) throws Exception {
        var loop = payments(sqlite(work));
        start(loop, ORDER);
        var frame = deliver(loop);
        cancel(loop);
        replay(loop, frame, 112);
        var provider = new Script();
        loop.actions().run("run", provider, 113);
        assertTrue(provider.sends.isEmpty());
        assertTrue(provider.lookups.isEmpty());
    }

    @Test
    void lateReceiptAfterCancellationDoesNotReopenOwner(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var loop = payments(db);
        start(loop, ORDER);
        deliver(loop);
        var provider = new Script() {
            @Override public Verdict send(Request request) throws IOException {
                super.send(request);
                throw new IOException("lost confirmation");
            }
        };
        assertThrows(IOException.class, () -> loop.actions().run("run", provider, 103));
        cancel(loop);
        provider.lookup = new Confirmed(RECEIPT, "confirmed after close");
        var recovered = payments(db);
        recovered.actions().run("run", provider, 220);
        recovered.advance("run", 221).orElseThrow();
        var state = new WorkerStore(db).load("run").orElseThrow().state();
        assertTrue(state.hasCanceled());
        assertFalse(state.getOperations(0).getReplyDigest().isEmpty());
        assertEquals(provider.sends, provider.lookups);
    }

    @Test
    void uncertaintyOutlivesDeadlineUntilFenced(@TempDir Path work) throws Exception {
        var loop = payments(sqlite(work));
        start(loop, ORDER);
        deliver(loop);
        var provider = new Script();
        loop.actions().run("run", provider, 103);
        loop.enqueueDue(200, 1);
        loop.advance("run", 201);
        provider.lookup = new Fenced("no earlier send can take effect");
        loop.actions().run("run", provider, 202);
        var state = loop.advance("run", 203).orElseThrow().getState();
        assertEquals("ActionTimedOut", state.getResult().getFailure().getTypeName());
        assertEquals(provider.sends, provider.lookups);
    }

    @Test
    void httpStatusFailureUsesTheCorrelatedTypedReply(@TempDir Path work) throws Exception {
        var module = StepProgram.compileModule("http", """
                type HttpResponse { status: Int, statusText: String, headers: Json, body: Bytes }
                fn get(url: String): *HttpResponse = boundAction("http.get", url)
                fn run(url: String): HttpResponse | Failure = await get(url)
                """, "http.run");
        var loop = new WorkerLoop(sqlite(work), module);
        var url = "https://example.test/missing";
        var command = start(loop, StateValueCodec.toProto(url));
        var frame = deliver(loop);
        var provider = new Script();
        var status = StateValueCodec.toProto(HttpBinding.fixture("run", command.getOperationId(), 103, url));
        provider.outcome = new Confirmed(status, "404");
        loop.actions().run("run", provider, 103);
        replay(loop, frame, 104);
        var done = loop.advance("run", 105).orElseThrow();
        assertEquals(status, done.getState().getResult());
        assertEquals("ActionFailed", status.getFailure().getTypeName());
        assertEquals(List.of(command), provider.sends.stream().map(Request::command).toList());
        assertTrue(provider.lookups.isEmpty());
    }

    @Test
    void stalledReplyRefusesControlAndPreventsNewSends(@TempDir Path work) throws Exception {
        var db = sqlite(work);
        var module = compile("""
                import * as payments from payments
                import Order from payments
                fn process(order: Order): Int {
                    let payment = payments.charge(order)
                    await dispatch("echo", 1)
                    await dispatch("unsupported", 1)
                    42
                }
                """);
        var loop = new WorkerLoop(db, module);
        start(loop, ORDER);
        deliver(loop);
        try (var queue = new MemoryTransport(1)) {
            assertTrue(loop.relay("run", queue, 103));
            var echo = queue.poll(Duration.ZERO).orElseThrow();
            var reply = WorkerLoop.echo(Envelope.decode(echo.frame()));
            echo.ack();
            queue.publish("run", reply.encode());
            loop.receive(queue.poll(Duration.ZERO).orElseThrow(), 104);
        }
        assertTrue(loop.advance("run", 105).isEmpty());
        var recovered = new WorkerLoop(db, module);
        var pause = StepRequest.newBuilder().setSetBlockers(com.relang.proto.StepProtos.SetBlockers
                .newBuilder().addBlockers("InvalidPolicy")).build();
        var resume = StepRequest.newBuilder().setResume(Continue.getDefaultInstance()).build();
        for (var control : List.of(pause, resume)) {
            assertThrows(java.sql.SQLException.class, () -> recovered.control(WorkerLoop.event("run", "control", control), 106));
        }
        assertEquals(1, new WorkerStore(db).pending("run").size());
        var provider = new Script();
        assertFalse(recovered.actions().run("run", provider, 107));
        assertTrue(provider.sends.isEmpty());
        cancel(recovered);
    }
}
