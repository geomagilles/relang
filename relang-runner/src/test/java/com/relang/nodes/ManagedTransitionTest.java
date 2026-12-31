package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.*;
import com.relang.module.ModuleBundle;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static com.relang.nodes.StateValueCodec.toProto;
import static org.junit.jupiter.api.Assertions.*;

class ManagedTransitionTest {
    @TempDir Path temp;

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void samplesOneClockForEachAdmissionAndAwakenedContinuation(String format) throws Exception {
        var clock = new AtomicLong(100);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var bundle = new ModuleBundle("app", Map.of("app", """
                fn main(): Timestamp & Timestamp & Timestamp & Timestamp {
                    let before = now();
                    await timer(0ms);
                    return (self.createdAt & before & now() & now());
                }
                """));
        var id = DurableWorker.start(store, bundle, "app.main", "[]", "v1", clock::getAndIncrement);
        assertEquals(101, clock.get());
        var host = DurableWorker.open(store, bundle, "v1", clock::getAndIncrement);
        assertEquals(100, host.describe(id).createdAt());
        assertEquals(101, clock.get());
        var wait = host.resume(id);
        assertEquals(102, clock.get());
        var restarted = DurableWorker.open(store, bundle, "v1", clock::getAndIncrement);
        var result = restarted.fireTimer(wait.state().getAwaitedHandleId());
        assertEquals(103, clock.get());
        assertEquals(102, result.state().header().getCapturedAt());
        assertEquals(ReLangProduct.fold(List.of(new ReLangTimestamp(100), new ReLangTimestamp(101),
                new ReLangTimestamp(102), new ReLangTimestamp(102))), result.state().terminalResult());
    }

    private static Applied<ResumableStateProto> apply(Source source, ResumableStateProto before, Envelope input) {
        var result = ManagedTransition.apply(source, "v1", before, input);
        if (result instanceof Applied<ResumableStateProto> applied) return applied;
        return fail(result.toString());
    }

    @Test
    void rejectsNonHeadSignalAndEarlyFiringWithoutConsumingThePriorState() throws Exception {
        var source = Source.create("relang", """
                signal Go { n: Int }
                timer(1s);
                let reply = await receive<Go>() catch return;
                reply.n
                """);
        var root = apply(source, null, new Envelope("job", "start", 10, new Start("job", List.of(), List.of(), false)));
        var timer = root.commands().getFirst().operationId();
        var receive = root.state().getAwaitedHandleId();
        var first = new SignalAccepted("A", "Go", toProto(new ReLangRecord("Go", Map.of("n", 7L))));
        var second = new SignalAccepted("B", "Go", toProto(new ReLangRecord("Go", Map.of("n", 5L))));
        var queued = apply(source, root.state(), new Envelope("job", "A", 20, first));
        var prior = apply(source, queued.state(), new Envelope("job", "B", 30, second)).state();
        var bytes = prior.toByteArray();
        for (var event : List.of(new SignalMatched(receive, "B"), new TimerFired(timer, 1009))) {
            var rejected = ManagedTransition.apply(source, "v1", prior, new Envelope("job", "bad", 2000, event));
            assertInstanceOf(Rejected.class, rejected);
            assertArrayEquals(bytes, prior.toByteArray());
        }
        var input = new Envelope("job", "match", 40, new SignalMatched(receive, "A"));
        var done = apply(source, prior, input);
        assertEquals(toProto(7L), done.state().getTerminalResult());
        assertEquals(List.of(new Release(timer)), done.commands());
        assertEquals(done, apply(source, ResumableStateProto.parseFrom(bytes), input));
        assertEquals(new Applied<>(done.state(), List.of()), apply(source, done.state(), input));
        assertArrayEquals(bytes, prior.toByteArray());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void duplicateReceiptAfterGuestErrorDoesNotRunGuestOrReplaceEvidence(String format) throws Exception {
        var path = temp.resolve("state");
        var source = Source.create("relang", """
                await request("echo", 7, 1, 10s);
                request("speculative", 9, 1, 10s);
                var probe = request("probe", 1, 1, 1s).value(); probe = "bad"; let bad: Int = probe!; bad;
                """);
        var store = new CheckpointStore(path, format);
        var host = new DurableWorker(store, source);
        var id = host.run(null).state().getAwaitedHandleId();
        assertThrows(IOException.class, () -> host.dispatch(id, req -> { throw new IOException("lost"); }));
        var prior = host.load().state().toProto();
        var attempt = prior.getAwaitablesOrThrow(id).getOperation().getAttemptsList().getLast().getId();
        assertThrows(PolyglotException.class, () -> host.confirm(id, attempt, 7L, "receipt"));
        var saved = Files.readAllBytes(path);
        var restarted = new DurableWorker(store, source);
        var confirmed = restarted.confirm(id, attempt, 7L, "receipt");
        assertEquals(1, confirmed.state().getAwaitableTable().getAll().size());
        assertEquals(prior.getFramesList(), confirmed.state().toProto().getFramesList());
        assertThrows(IllegalStateException.class, () -> restarted.confirm(id, attempt, 7L, "other"));
        assertThrows(IllegalStateException.class, () -> restarted.confirm(id, attempt, 8L, "receipt"));
        assertThrows(IllegalStateException.class, () -> restarted.confirm(id, "other", 7L, "receipt"));
        assertArrayEquals(saved, Files.readAllBytes(path));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void retiringAStaleIntentCommitsExplicitCancellationBeforeAnySend(String format) throws Exception {
        var source = Source.create("relang", """
                let b = request("echo", 9, 2, 1h)
                await timer(1ms)
                b.cancel()
                b.hasFailed()
                """);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var clock = new AtomicLong(100);
        var host = new DurableWorker(store, source, "v1", clock::get, ignored -> {});
        var waiting = host.run(null);
        var id = waiting.state().getAwaitableTable().getAll().keySet().iterator().next();
        var sender = new DurableWorker(store, source, "v1", clock::get, boundary -> {
            if (boundary == DurableWorker.Boundary.BEFORE_DISPATCH) {
                clock.incrementAndGet();
                var blocked = assertDoesNotThrow(() -> host.fireTimers());
                assertTrue(blocked.state().getAwaitableTable().get(id).operation().uncertain());
            }
        });
        assertThrows(SnapshotException.class, () -> sender.dispatch(id, req -> fail("sent")));
        var restored = new DurableWorker(store, source, "v1", clock::get, ignored -> {}).load().state();
        assertEquals(true, restored.terminalResult());
        var canceled = restored.getAwaitableTable().get(id);
        assertEquals(List.of(), canceled.operation().attempts());
        assertEquals("requested", canceled.cancellationReason());
        assertEquals(canceled.canceledFailure(101), canceled.getResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void withdrawingAnUnsentAttemptReplaysOnlyVerifiedCleanup(String format) throws Exception {
        var source = Source.create("relang", """
                request("notify", 7, 1, 10s);
                await timer(0ms);
                request("speculative", 9, 1, 10s);
                var probe = request("probe", 1, 1, 1s).value(); probe = "bad"; let bad: Int = probe!; bad;
                """);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var host = new DurableWorker(store, source, "v1", () -> 100, ignored -> {});
        var waiting = host.run(null);
        var request = waiting.state().getAwaitableTable().getAll().keySet().iterator().next();
        // An unrelated resolution settles the wait while the physical send is still provisional.
        var sender = new DurableWorker(store, source, "v1", () -> 100, boundary -> {
            if (boundary == DurableWorker.Boundary.BEFORE_DISPATCH) throw new IllegalStateException("interrupted");
        });
        assertThrows(IllegalStateException.class, () -> sender.dispatch(request, req -> fail("sent")));
        var before = host.fireTimer(waiting.state().getAwaitedHandleId()).state().toProto();
        var attempt = before.getAwaitablesOrThrow(request).getOperation().getAttemptsList().getLast().getId();
        var input = new Envelope(waiting.revision().executionId(), "withdraw", 110, new Withdrawn(request, attempt));
        var result = ManagedTransition.apply(source, "v1", before, input);
        if (!(result instanceof EvidenceCommitted<ResumableStateProto> evidence)) fail(result.toString());
        else {
            assertTrue(evidence.diagnostic().contains("RL3001"));
            assertEquals(List.of(), evidence.cleanup());
            assertEquals(before.getFramesList(), evidence.state().getFramesList());
            assertEquals(before.getAwaitablesMap().keySet(), evidence.state().getAwaitablesMap().keySet());
            assertEquals(0, evidence.state().getAwaitablesOrThrow(request).getOperation().getAttemptsCount());
            assertEquals(result, ManagedTransition.apply(source, "v1", ResumableStateProto.parseFrom(before.toByteArray()), input));
            assertInstanceOf(Rejected.class, ManagedTransition.apply(source, "v1", evidence.state(), input));
        }
        assertEquals(before, store.read().state().toProto());
    }
}
