package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ManagedInboxProtos.Ledger;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class WorkerJournalReviewTest {
    @TempDir Path directory;
    private final AtomicLong clock = new AtomicLong(1000);

    private CheckpointStore store() {
        return new CheckpointStore(directory.resolve("state"), "protobuf");
    }

    private Ledger ledger() throws IOException {
        return ManagedInbox.decode(Files.readAllBytes(directory.resolve("state.inbox"))).getPrevious();
    }

    private DurableWorker worker(String program) {
        return worker(store(), program, ignored -> {});
    }

    private DurableWorker worker(CheckpointStore store, String program, Consumer<DurableWorker.Boundary> hook) {
        return new DurableWorker(store, Source.create("relang", program), "binding", clock::get, hook);
    }

    enum Evidence { SEND, CONFIRM, INVALIDATE, EXPIRE_BEFORE_SEND, WITHDRAW }

    @ParameterizedTest @EnumSource(Evidence.class)
    void parkedFiringSurvivesUnrelatedProviderEvidence(Evidence action) throws Exception {
        var program = """
                let h = request("pay", 42, 2, 3600s);
                await timer(1s);
                let n = 0;
                1 / n;
                await h;
                """;
        var host = worker(program);
        var initial = host.run(null);
        var timer = initial.state().getAwaitedHandleId();
        var request = initial.state().getAwaitableTable().getAll().values().stream()
                .filter(h -> h.operation().kind() == Operation.Kind.REQUEST).findFirst().orElseThrow();
        var id = request.getId();
        clock.set(3000);
        var failure = assertThrows(PolyglotException.class, host::fireTimers);
        assertTrue(failure.getMessage().contains("RL3001"), failure::getMessage);
        var parked = ledger().getPending();
        assertTrue(parked.getParked());
        assertEquals(new TimerFired(timer, 3000), JournalCodec.envelope(parked.getEnvelope()).event());

        var sender = worker(store(), program, boundary -> {
            if (boundary != DurableWorker.Boundary.BEFORE_DISPATCH) return;
            if (action == Evidence.EXPIRE_BEFORE_SEND) clock.set(request.operation().deadline());
            if (action == Evidence.WITHDRAW) assertDoesNotThrow(() ->
                    host.suspend(initial.revision().executionId(), DurableWorker.HostBlocker.InvalidPolicy));
        });
        var sends = new AtomicInteger();
        DurableWorker.Provider provider = payment -> {
            sends.incrementAndGet();
            if (action != Evidence.SEND) throw new IOException("Missing response");
            return payment.argument();
        };
        switch (action) {
            case SEND -> sender.dispatch(id, provider);
            case CONFIRM, INVALIDATE -> {
                assertThrows(IOException.class, () -> sender.dispatch(id, provider));
                var operation = host.load().state().getAwaitableTable().get(id).operation();
                assertTrue(operation.uncertain());
                var attempt = operation.attempts().getLast().id();
                if (action == Evidence.CONFIRM) host.confirm(id, attempt, 42L, "receipt");
                else host.invalidate(id, new DurableWorker.Invalidation(attempt, "fenced", true, true));
            }
            case EXPIRE_BEFORE_SEND -> sender.dispatch(id, provider);
            case WITHDRAW -> assertThrows(SnapshotException.class, () -> sender.dispatch(id, provider));
        }

        var restarted = worker(program);
        var saved = restarted.load();
        var state = saved.state();
        assertEquals(parked, ledger().getPending());
        assertFalse(state.closed());
        assertEquals(timer, state.getAwaitedHandleId());
        assertTrue(state.getAwaitableTable().get(timer).isPending());
        assertEquals(initial.state().toProto().getFramesList(), state.toProto().getFramesList());
        assertThrows(IllegalStateException.class, () -> restarted.run(saved));
        assertEquals(parked, ledger().getPending());
        var payment = state.getAwaitableTable().get(id);
        var attempts = payment.operation().attempts();
        assertFalse(payment.operation().uncertain());
        assertEquals(action == Evidence.WITHDRAW || action == Evidence.EXPIRE_BEFORE_SEND ? 0 : 1, sends.get());
        switch (action) {
            case SEND, CONFIRM -> {
                assertEquals(Operation.Outcome.CONFIRMED, attempts.getLast().outcome());
                assertEquals(42L, payment.getResult());
                if (action == Evidence.SEND) assertTrue(store().acknowledged(saved.revision(), id));
            }
            case INVALIDATE, EXPIRE_BEFORE_SEND -> {
                assertEquals(Operation.Outcome.INVALIDATED, attempts.getLast().outcome());
                assertEquals(action == Evidence.INVALIDATE, payment.isPending());
            }
            case WITHDRAW -> {
                assertTrue(attempts.isEmpty());
                assertTrue(payment.isPending());
            }
        }
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void receiptRetiresAnObsoleteMatchButKeepsItsSignal(boolean race) throws Exception {
        var program = """
                signal Go { n: Int }
                let r = receive<Go>();
                let h = request("pay", 42, 2, 3600s);
                """ + (race ? "await (h or r); 42;" : "await h; await r; 42;");
        var host = worker(program);
        var root = host.run(null);
        var payment = root.state().getAwaitableTable().getAll().values().stream()
                .filter(h -> h.operation().kind() == Operation.Kind.REQUEST).findFirst().orElseThrow().getId();
        var queued = host.signal("A", "Go", new ReLangRecord("Go", java.util.Map.of("n", 7L)));
        var interrupted = new CheckpointStore(directory.resolve("state"), "protobuf", phase -> {
            if (phase.equals("after-admit")) throw new Interrupted();
        });
        assertThrows(Interrupted.class, () -> worker(interrupted, program, ignored -> {}).run(queued));
        assertInstanceOf(SignalMatched.class, JournalCodec.envelope(ledger().getPending().getEnvelope()).event());
        host.dispatch(payment, DurableWorker.Request::argument);
        assertFalse(ledger().hasPending());
        assertTrue(ledger().getConsumedList().stream().anyMatch(entry -> entry.getSuperseded()));
        assertEquals("", host.load().state().getAwaitableTable().signals().getFirst().consumedBy());
        var next = host.run(host.load());
        if (!race) next = host.run(next);
        assertEquals(42L, next.state().terminalResult());
        assertEquals(race, next.state().getAwaitableTable().signals().getFirst().consumedBy().isEmpty());
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void interruptedReceiptFencesConflictingVerdicts(boolean invalidate) throws Exception {
        var program = "await request(\"pay\", 42, 2, 3600s);";
        var host = worker(program);
        var id = host.run(null).state().getAwaitedHandleId();
        var interrupted = new CheckpointStore(directory.resolve("state"), "protobuf", phase -> {
            if (phase.equals("after-admit")) throw new Interrupted();
        });
        assertThrows(Interrupted.class, () -> worker(interrupted, program, ignored -> {}).dispatch(id, DurableWorker.Request::argument));
        var original = ledger();
        var reply = assertInstanceOf(Confirmed.class, JournalCodec.envelope(original.getPending().getEnvelope()).event());
        if (invalidate) {
            var proof = new DurableWorker.Invalidation(reply.attemptId(), "wrong", true, true);
            assertThrows(IllegalStateException.class, () -> host.invalidate(id, proof));
        } else {
            assertThrows(IllegalStateException.class, () -> host.confirm(id, reply.attemptId(), 99L, "other"));
        }
        assertEquals(original, ledger());
        assertEquals(42L, host.run(host.load()).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void siblingVerdictCannotInvalidateAnAdmittedWithdrawal(String format) throws Exception {
        var program = """
                let a = request("first", 1, 1, 10s);
                let b = request("second", 2, 1, 10s);
                await (a or b);
                42;
                """;
        var store = new CheckpointStore(directory.resolve("state"), format);
        var host = worker(store, program, ignored -> {});
        var root = host.run(null);
        var state = root.state();
        var table = state.getAwaitableTable();
        var requests = table.getAll().values().stream()
                .filter(h -> h.operation().kind() == Operation.Kind.REQUEST).toList();
        var a = requests.getFirst();
        var b = requests.getLast();
        // Seed two in-flight sends under one revision, independently of the serial dispatch helper.
        table.beginManaged(root.revision().executionId(), 1100, root.revision().version());
        a.operation().begin(1100, "a");
        b.operation().begin(1100, "b");
        state.advanceRevision(false);
        var revision = store.commit(root.revision(), state);
        var event = new Envelope(revision.executionId(), "withdraw", 1200, new Withdrawn(a.getId(), "a"));
        var ticket = new CheckpointStore.Ticket("sender", 1200, event, state.header().getCodeVersion(), false);
        store.admit(revision, ticket);
        assertThrows(IllegalStateException.class, () -> host.confirm(b.getId(), "b", 2L, "receipt"));
        assertEquals(ticket, store.pending(revision, ticket.build()));
        var recovered = host.run(host.load());
        assertTrue(recovered.state().getAwaitableTable().get(a.getId()).operation().attempts().isEmpty());
        assertEquals(42L, host.confirm(b.getId(), "b", 2L, "receipt").state().terminalResult());
    }

    @ParameterizedTest @ValueSource(longs = {1500, 2001})
    void admittedDeadlineFencesAnIntentEvenWithoutARevisionChange(long senderTime) throws Exception {
        var program = "await request(\"pay\", 42, 2, 1s);";
        var host = worker(program);
        var root = host.run(null);
        var id = root.state().getAwaitedHandleId();
        var interrupted = new CheckpointStore(directory.resolve("state"), "protobuf", phase -> {
            if (phase.equals("after-admit")) throw new Interrupted();
        });
        var sender = worker(store(), program, boundary -> {
            if (boundary != DurableWorker.Boundary.BEFORE_INTENT) return;
            clock.set(2000);
            assertThrows(Interrupted.class, () -> worker(interrupted, program, ignored -> {}).fireTimers());
            clock.set(senderTime);
        });
        clock.set(1999);
        var sends = new AtomicInteger();
        assertThrows(SnapshotException.class, () -> sender.dispatch(id, request -> {
            sends.incrementAndGet();
            return 42L;
        }));
        assertEquals(0, sends.get());
        assertEquals(root.revision(), host.load().revision());
        assertEquals(new TimerFired(id, 2000), JournalCodec.envelope(ledger().getPending().getEnvelope()).event());
        var result = host.fireTimers().state();
        assertEquals("ActionTimedOut", assertInstanceOf(ReLangFailure.class, result.terminalResult()).getMessage());
        assertTrue(result.getAwaitableTable().get(id).operation().attempts().isEmpty());
        assertFalse(ledger().hasPending());
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void committedAttemptKeepsTheDeadlineFromOvertakingItsReceipt(String format) throws Exception {
        var program = "await request(\"pay\", 42, 2, 1s);";
        var store = new CheckpointStore(directory.resolve("state"), format);
        var sender = worker(store, program, ignored -> {});
        var id = sender.run(null).state().getAwaitedHandleId();
        clock.set(1999);
        var done = sender.dispatch(id, request -> {
            clock.set(2001);
            var scheduler = worker(store, program, ignored -> {});
            assertEquals(scheduler.load().revision(), scheduler.fireTimer(id).revision());
            assertFalse(ledger().hasPending());
            return request.argument();
        });
        assertEquals(42L, done.state().terminalResult());
        assertFalse(ledger().hasPending());
        assertEquals(done.revision(), sender.run(sender.load()).revision());
    }

    private static class Interrupted extends RuntimeException {}

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void receiptCannotRunTheGuestAheadOfAnAdmittedTimer(String format) throws Exception {
        var program = """
                let t = timer(1s);
                let h = request("pay", 42, 2, 3600s);
                await h;
                await t;
                """;
        var file = directory.resolve("state");
        var initial = worker(new CheckpointStore(file, format), program, ignored -> {}).run(null);
        var payment = initial.state().getAwaitedHandleId();
        var interrupted = new CheckpointStore(file, format, boundary -> {
            if (boundary.equals("after-admit")) throw new Interrupted();
        });
        clock.set(3000);
        assertThrows(Interrupted.class, () -> worker(interrupted, program, ignored -> {}).fireTimers());
        var pending = ledger().getPending();
        var timer = assertInstanceOf(TimerFired.class, JournalCodec.envelope(pending.getEnvelope()).event());
        assertNotEquals(payment, timer.operationId());

        clock.set(4000);
        var reopened = worker(new CheckpointStore(file, format), program, ignored -> {});
        reopened.dispatch(payment, DurableWorker.Request::argument);
        var receipt = reopened.load().state();
        assertEquals(42L, receipt.getAwaitableTable().get(payment).getResult());
        assertEquals(payment, receipt.getAwaitedHandleId());
        assertEquals(initial.state().toProto().getFramesList(), receipt.toProto().getFramesList());
        assertTrue(receipt.getAwaitableTable().get(timer.operationId()).isPending());
        assertEquals(pending, ledger().getPending());

        var completed = reopened.fireTimers().state();
        assertTrue(completed.closed());
        assertEquals(new ReLangTimestamp(3000), completed.terminalResult());
        assertFalse(ledger().hasPending());
        assertEquals(pending, ledger().getConsumedList().getLast().getInput());
    }

    @ParameterizedTest @CsvSource({"false,3000", "false,4000", "true,3000", "true,4000"})
    void schedulerReplaysTheExactAdmittedFiring(boolean byId, long restartClock) throws Exception {
        var program = "await timer(1s);";
        var initial = worker(program).run(null);
        var id = initial.state().getAwaitedHandleId();
        var interrupted = new CheckpointStore(directory.resolve("state"), "protobuf", boundary -> {
            if (boundary.equals("after-admit")) throw new Interrupted();
        });
        clock.set(3000);
        var first = worker(interrupted, program, ignored -> {});
        assertThrows(Interrupted.class, () -> fire(first, id, byId));
        var pending = ledger().getPending();
        assertFalse(pending.getParked());
        assertEquals(new TimerFired(id, 3000), JournalCodec.envelope(pending.getEnvelope()).event());

        clock.set(restartClock);
        var reopened = worker(program);
        var finished = fire(reopened, id, byId);
        assertEquals(new ReLangTimestamp(3000), finished.state().terminalResult());
        assertEquals(initial.revision().version() + 1, finished.revision().version());
        assertEquals(finished.revision(), fire(reopened, id, byId).revision());
        var saved = ledger();
        assertFalse(saved.hasPending());
        assertEquals(2, saved.getConsumedCount());
        assertEquals(pending, saved.getConsumed(1).getInput());
    }

    private static CheckpointStore.Loaded fire(DurableWorker worker, String id, boolean byId) throws IOException {
        return byId ? worker.fireTimer(id) : worker.fireTimers();
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void idlePollingAddsNoHistoryButExternalResumeRemainsDeduplicated(String format) throws Exception {
        var program = "await timer(3600s);";
        var file = directory.resolve("state");
        var journal = directory.resolve("state.inbox");
        var host = worker(new CheckpointStore(file, format), program, ignored -> {});
        var waiting = host.run(null);
        var original = Files.readAllBytes(journal);
        for (int i = 0; i < 10; i++) {
            clock.incrementAndGet();
            assertEquals(waiting.revision(), host.run(waiting).revision());
        }
        assertArrayEquals(original, Files.readAllBytes(journal));
        var execution = waiting.revision().executionId();
        var input = new Envelope(execution, "poll", 2000, new Resume());
        assertEquals(waiting.revision(), host.deliver("producer", 1500, input).revision());
        var consumed = ledger();
        assertEquals(2, consumed.getConsumedCount());
        assertEquals(input, JournalCodec.envelope(consumed.getConsumed(1).getInput().getEnvelope()));
        var restarted = worker(new CheckpointStore(file, format), program, ignored -> {});
        assertEquals(waiting.revision(), restarted.deliver("producer", 3000, input).revision());
        var conflict = new Envelope(execution, "poll", 4000, new Cancel());
        assertThrows(IllegalStateException.class, () -> restarted.deliver("producer", 3000, conflict));
        assertEquals(consumed, ledger());
        assertEquals(waiting.revision(), restarted.load().revision());
    }
}
