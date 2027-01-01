package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.Envelope;
import com.relang.execution.ExecutionProtocol.TimerFired;
import com.relang.execution.ExecutionProtocol.SignalMatched;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class ReconciliationTest {
    @TempDir Path temp;
    private final AtomicLong now = new AtomicLong(100);

    private DurableWorker worker(String code, String format) {
        return new DurableWorker(new CheckpointStore(temp.resolve("state"), format),
                Source.create("relang", code), "v1", now::get, ignored -> {});
    }

    @Test
    void providerCannotSubstituteTimeoutForAnAttemptFence() throws Exception {
        var host = worker("await request(\"pay\", 7, 1, 1s)", "protobuf");
        var first = host.run(null);
        var id = first.state().getAwaitedHandleId();
        var attempt = lose(host, id);
        now.set(1100);
        var timeout = ReLangFailure.create("ActionTimedOut", first.revision().executionId(), id, now.get(),
                Map.of("actionType", "host", "actionName", "pay", "timeout", new ReLangDuration(1000)));
        assertThrows(IllegalArgumentException.class, () -> host.confirm(id, attempt.attemptId(), timeout, "lookup"));
        assertTrue(host.load().state().getAwaitableTable().blocked());
        var proof = new DurableWorker.Invalidation(attempt.attemptId(), "fence", true, true);
        assertEquals(timeout, host.invalidate(id, proof).state().terminalResult());
    }

    private static DurableWorker.Request lose(DurableWorker worker, String id) {
        var requests = new ArrayList<DurableWorker.Request>();
        assertThrows(IOException.class, () -> worker.dispatch(id, req -> {
            requests.add(req);
            throw new IOException("lost reply");
        }));
        assertEquals(1, requests.size());
        return requests.getFirst();
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void commitsFreshSignalOnAnotherChannelBehindReadyTimerWinner(String format) throws Exception {
        var code = """
                signal Approval { approved: Bool }
                signal Reminder { n: Int }
                request("charge", 7, 1, 10s)
                let approval = receive<Approval>()
                let other = receive<Reminder>()
                let winner = await (approval or timer(1s))
                other.cancel()
                await receive<Reminder>()
                """;
        var first = worker(code, format);
        var started = first.run(null);
        var execution = started.revision().executionId();
        var ids = List.copyOf(started.state().getAwaitableTable().getAll().keySet());
        var attempt = lose(first, ids.getFirst());
        now.set(1100);
        var race = started.state().getAwaitedHandleId();
        var winner = worker(code, format).fireTimer(ids.get(3));
        assertEquals(ids.get(3), winner.state().getAwaitableTable().get(race).operation().winner());

        var sender = worker(code, format);
        var reminder = new ReLangRecord("Reminder", Map.of("n", 7L));
        var accepted = sender.signal(execution, "fresh", "Reminder", reminder);
        var paused = worker(code, format);
        var saved = paused.load();
        assertEquals(accepted.revision(), saved.revision());
        assertEquals("", saved.state().toProto().getSignals(0).getConsumedBy());
        assertEquals(List.of("OutcomeUnknown"), paused.describe(execution).blockers());
        assertThrows(IllegalStateException.class, () -> paused.submit(saved, new SignalMatched(ids.get(2), "fresh")));
        assertEquals(saved.revision(), paused.resume(execution).revision());
        var cleared = paused.confirm(attempt.operationId(), attempt.attemptId(), 42L, "receipt");
        var table = cleared.state().getAwaitableTable();
        assertEquals(ids.get(3), table.get(race).operation().winner());
        assertEquals("requested", table.get(ids.get(2)).cancellationReason());
        assertEquals("", table.signals().getFirst().consumedBy());

        var resumed = worker(code, format);
        var done = resumed.run(resumed.load());
        assertEquals(reminder, done.state().terminalResult());
        assertEquals(cleared.state().getAwaitedHandleId(), done.state().toProto().getSignals(0).getConsumedBy());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void timerWinnerWaitsForEveryLostReplyBeforeWithdrawingAnotherReceive(String format) throws Exception {
        var code = """
                signal Go { n: Int }
                let charge = request("pay", 7, 1, 10s)
                request("notify", 8, 1, 1h)
                let go = receive<Go>()
                let winner = await (charge or timer(1s))
                go.cancel()
                request("after", 9, 1, 1h)
                winner
                """;
        var first = worker(code, format);
        var started = first.run(null);
        var execution = started.revision().executionId();
        var ids = List.copyOf(started.state().getAwaitableTable().getAll().keySet());
        var pay = lose(first, ids.get(0));
        var notify = lose(worker(code, format), ids.get(1));
        assertEquals(List.of("OutcomeUnknown", "Wait"), worker(code, format).describe(execution).blockers());
        now.set(1100);
        var won = worker(code, format).fireTimer(ids.get(3));
        var race = started.state().getAwaitedHandleId();
        assertEquals(ids.get(3), won.state().getAwaitableTable().get(race).operation().winner());
        var paused = worker(code, format);
        assertEquals(List.of("OutcomeUnknown"), paused.describe(execution).blockers());
        paused.signal("accepted", "Go", new ReLangRecord("Go", Map.of("n", 7L)));
        var partial = worker(code, format).confirm(pay.operationId(), pay.attemptId(), 7L, "receipt");
        assertEquals(5, partial.state().getAwaitableTable().getAll().size());
        assertEquals("", partial.state().toProto().getSignals(0).getConsumedBy());
        var reopened = worker(code, format);
        assertEquals(partial.revision(), reopened.resume(execution).revision());
        assertEquals(List.of("OutcomeUnknown"), reopened.describe(execution).blockers());
        now.set(1200);
        var fence = new DurableWorker.Invalidation(notify.attemptId(), "provider fence", true, true);
        var done = reopened.invalidate(notify.operationId(), fence);
        assertEquals(new ReLangTimestamp(1100), done.state().terminalResult());
        var restored = worker(code, format);
        assertEquals(done.revision(), restored.invalidate(notify.operationId(), fence).revision());
        var state = restored.load().state();
        var table = state.getAwaitableTable();
        assertEquals(ReLangFailure.host(execution, notify.operationId(), 1200, "notify", "Retry budget exhausted"),
                table.get(notify.operationId()).getResult());
        assertEquals("requested", table.get(ids.get(2)).cancellationReason());
        assertEquals("", state.toProto().getSignals(0).getConsumedBy());
        assertEquals(1, table.getAll().values().stream().filter(h -> h.operation().name().equals("after")).count());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void rejectsForgedAttemptHistoryWithARecomputedChecksum(String format) throws Exception {
        var host = worker("await request(\"pay\", 7, 2, 1s)", format);
        var started = host.run(null);
        var id = started.state().getAwaitedHandleId();
        var unknown = host.beginPoll(started, id).state().toProto();
        var handle = unknown.getAwaitablesOrThrow(id);
        var op = handle.getOperation();
        var sent = op.getAttempts(0);
        var invalidated = sent.toBuilder().setOutcome("INVALIDATED").setEvidence("fenced");
        for (var forged : List.of(
                op.toBuilder().setAttempts(0, sent.toBuilder().setStartedAt(op.getDeadline())),
                op.toBuilder().setAttempts(0, invalidated.clone().setEvidence(" ")),
                op.toBuilder().setAttempts(0, sent.toBuilder().setOutcome("CONFIRMED").setEvidence("ok")),
                op.toBuilder().setAttempts(0, invalidated).addAttempts(sent))) {
            var damaged = unknown.toBuilder().putAwaitables(id, handle.toBuilder().setOperation(forged).build())
                    .clearChecksum();
            damaged.setChecksum(SnapshotCodec.checksum(damaged.build()));
            assertThrows(SnapshotException.class, () -> ResumableState.fromProto(damaged.build()));
        }
    }

    private void assertOneTerminal(String format, String id) throws IOException {
        var ledger = new CheckpointStore(temp.resolve("state"), format).manifest().getAsJsonArray("ledger");
        assertEquals(1, ledger.asList().stream().map(item -> item.getAsJsonObject()).filter(entry ->
                entry.get("kind").getAsString().equals("terminal")
                        && entry.get("operationId").getAsString().equals(id)).count());
    }

    @ParameterizedTest @CsvSource({"json,true", "json,false", "protobuf,true", "protobuf,false"})
    void completedOwnerKeepsItsBudgetAndAbsoluteDeadlineAcrossTakeover(String format, boolean expired) throws Exception {
        var code = "request(\"notify\", 7, 2, 1s); 42;";
        var host = worker(code, format);
        var owner = host.run(null);
        var execution = owner.revision().executionId();
        var id = host.describe(execution).outstanding().getFirst().id();
        assertThrows(NullPointerException.class, () -> host.dispatch(id, null));
        assertEquals(owner.revision(), host.load().revision());
        var first = lose(host, id);
        var takeover = worker(code, format);
        assertThrows(IllegalStateException.class, () -> takeover.dispatch(id, request -> fail("unsafe resend")));
        for (var invalid : List.of(new DurableWorker.Invalidation(first.attemptId(), "key", false, false),
                new DurableWorker.Invalidation(first.attemptId(), "absent", true, false),
                new DurableWorker.Invalidation(first.attemptId(), "fence only", false, true))) {
            assertThrows(IllegalArgumentException.class, () -> takeover.invalidate(id, invalid));
        }
        now.set(expired ? 1101 : 1099);
        var proof = new DurableWorker.Invalidation(first.attemptId(), "provider fence", true, true);
        var fenced = takeover.invalidate(id, proof);
        var restored = worker(code, format);
        assertEquals(fenced.revision(), restored.invalidate(id, proof).revision());
        if (expired) {
            var expected = ReLangFailure.create("ActionTimedOut", execution, id, 1101, Map.of(
                    "actionType", "host", "actionName", "notify", "timeout", new ReLangDuration(1000)));
            assertEquals(expected, restored.load().state().getAwaitableTable().get(id).getResult());
        } else {
            var second = lose(restored, id);
            assertEquals(first.commandKey(), second.commandKey());
            assertEquals(first.deadline(), second.deadline());
            assertNotEquals(first.attemptId(), second.attemptId());
            var staleFailure = ReLangFailure.host(execution, id, 1099, "notify", "late failure");
            for (var value : List.of(7L, staleFailure)) {
                assertThrows(IllegalStateException.class, () -> restored.confirm(id, first.attemptId(), value, "late"));
            }
            var committed = restored.confirm(id, second.attemptId(), 7L, "receipt");
            assertEquals(committed.revision(), restored.confirm(id, second.attemptId(), 7L, "receipt").revision());
            assertThrows(IllegalStateException.class, () -> restored.confirm(id, second.attemptId(), 7L, "re-signed"));
            assertEquals(List.of(Operation.Outcome.INVALIDATED, Operation.Outcome.CONFIRMED),
                    committed.state().getAwaitableTable().get(id).operation().attempts().stream()
                            .map(Operation.Attempt::outcome).toList());
        }
        var done = worker(code, format);
        assertTrue(done.describe(execution).outstanding().isEmpty());
        assertEquals(42L, done.load().state().terminalResult());
        assertOneTerminal(format, id);
        assertThrows(IllegalStateException.class, () -> done.dispatch(id, req -> fail("duplicate")));
    }

    @ParameterizedTest @CsvSource({"json,true", "json,false", "protobuf,true", "protobuf,false"})
    void cancellationWinsAfterFenceEvenIfDeadlineElapsed(String format, boolean expired) throws Exception {
        var code = "await request(\"pay\", 7, 1, 1s)";
        var worker = worker(code, format);
        var start = worker.run(null);
        var id = start.state().getAwaitedHandleId();
        var first = lose(worker, id);
        worker.cancel();
        now.set(expired ? 1101 : 1099);
        var fence = new DurableWorker.Invalidation(first.attemptId(), "provider fence", true, true);
        worker(code, format).invalidate(id, fence);
        var closed = worker(code, format);
        var state = closed.load().state();
        assertEquals("CANCELED", state.header().getLifecycle());
        var expected = AwaitableHandle.canceledFailure(start.revision().executionId(), id, now.get(),
                "host", "pay", "owner");
        assertEquals(expected, state.getAwaitableTable().get(id).getResult());
        assertTrue(closed.describe(start.revision().executionId()).outstanding().isEmpty());
        assertOneTerminal(format, id);
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void reservedReceiptFencesTheSenderWithoutChangingRevision(String format) throws Exception {
        var path = temp.resolve("state");
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var store = new CheckpointStore(path, format, ignored -> {}, profile);
        var source = Source.create("relang", """
                signal Go { n: Int }
                await request("pay", 7, 2, 1s)
                """);
        var observer = new DurableWorker(store, source, "v1", now::get, ignored -> {});
        var started = observer.run(null);
        var id = started.state().getAwaitedHandleId();
        var sender = new DurableWorker(store, source, "v1", now::get, phase -> {
            if (phase != DurableWorker.Boundary.BEFORE_DISPATCH) return;
            var intent = assertDoesNotThrow(observer::load);
            var attempt = intent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
            assertThrows(IntegerLimits.Breach.class, () -> observer.confirm(id, attempt, 8L, "receipt"));
            assertEquals(intent.revision(), assertDoesNotThrow(observer::load).revision());
        });
        assertThrows(CheckpointStore.Occupied.class, () -> sender.dispatch(id, req -> fail("stale send")));
        var execution = started.revision().executionId();
        assertEquals("Retained", observer.describe(execution).outstanding().getFirst().outcome());
        var buffered = observer.signal("s", "Go", new ReLangRecord("Go", Map.of("n", 1L)));
        assertEquals("", buffered.state().toProto().getSignals(0).getConsumedBy());
        store.migrateProfile(execution, store.manifest().get("generation").getAsLong(), IntegerLimits.defaults());
        var recovered = new DurableWorker(new CheckpointStore(path, format), source, "v1", now::get, ignored -> {});
        assertEquals(8L, recovered.run(recovered.load()).state().terminalResult());
        assertOneTerminal(format, id);
    }

    private static class Interrupted extends RuntimeException {}

    @ParameterizedTest @ValueSource(strings = {"COMPLETED", "FAILED", "CANCELED", "PANICKED"})
    void reservedSuccessSurvivesEveryClosure(String closure) throws Exception {
        var code = """
                let canceled = request("seed", 7, 1, 1s)
                canceled.cancel()
                await request("notify", 7, 1, 1s)
                """ + switch (closure) {
            case "FAILED" -> "await canceled";
            case "PANICKED" -> "let n = 0; 1 / n";
            default -> "42";
        };
        var first = worker(code, "protobuf");
        var started = first.run(null);
        var execution = started.revision().executionId();
        var id = started.state().getAwaitedHandleId();
        var sent = first.beginPoll(started, id);
        var attempt = sent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var interrupted = new CheckpointStore(temp.resolve("state"), "protobuf", phase -> {
            if (phase.equals("after-admit")) throw new Interrupted();
        });
        var receiver = new DurableWorker(interrupted, Source.create("relang", code), "v1", now::get, ignored -> {});
        assertThrows(Interrupted.class, () -> receiver.confirm(id, attempt, 7L, "receipt"));
        var resumed = worker(code, "protobuf");
        var closed = closure.equals("CANCELED") ? resumed.cancel() : resumed.run(resumed.load());
        assertEquals(closure, closed.state().header().getLifecycle());
        var recovered = worker(code, "protobuf");
        assertEquals(closed.revision(), recovered.confirm(id, attempt, 7L, "receipt").revision());
        assertEquals(closed.state().toProto(), recovered.load().state().toProto());
        assertEquals(7L, recovered.load().state().getAwaitableTable().get(id).getResult());
        assertTrue(recovered.describe(execution).outstanding().isEmpty());
        assertThrows(IllegalStateException.class, () -> recovered.dispatch(id, req -> fail("resent")));
        assertOneTerminal("protobuf", id);
    }

    @Test
    void cancellationAfterSafeReturnToDispatchCannotSendAgain() throws Exception {
        var code = "await request(\"pay\", 7, 2, 1s)";
        var first = worker(code, "protobuf");
        var root = first.run(null);
        var id = root.state().getAwaitedHandleId();
        var request = lose(first, id);
        var saved = first.invalidate(id, new DurableWorker.Invalidation(request.attemptId(), "fenced", true, true));
        assertFalse(saved.state().getAwaitableTable().blocked());
        var store = new CheckpointStore(temp.resolve("state"), "protobuf");
        var forged = new Envelope(root.revision().executionId(), "forged", 1500, new TimerFired(id, 1500));
        assertThrows(IllegalArgumentException.class, () -> store.admit(saved.revision(), new CheckpointStore.Ticket(
                "internal/excluded/forged", 1500, forged, saved.state().header().getCodeVersion(), false)));
        worker(code, "protobuf").cancel();
        var recovered = worker(code, "protobuf");
        assertThrows(IllegalStateException.class, () -> recovered.dispatch(id, req -> fail("resent")));
        var canceled = recovered.describe(root.revision().executionId());
        assertTrue(canceled.outstanding().isEmpty());
        assertEquals("ActionCanceled", canceled.history().getFirst().outcome());
        assertEquals(1, canceled.history().getFirst().attempts().size());
        assertOneTerminal("protobuf", id);
    }
}
