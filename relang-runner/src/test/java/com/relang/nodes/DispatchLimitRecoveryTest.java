package com.relang.nodes;

import com.relang.nodes.CheckpointStore.Loaded;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DispatchLimitRecoveryTest {
    @TempDir Path temp;

    private DurableWorker worker(String code, String format) {
        return new DurableWorker(new CheckpointStore(temp.resolve("state"), format), Source.create("relang", code),
                "v1", () -> 1000, ignored -> {});
    }

    private static DispatchLimits.Group group(Loaded loaded) {
        var groups = loaded.state().getAwaitableTable().dispatchLimits().groups();
        assertEquals(1, groups.size());
        return groups.getFirst();
    }

    private static String attempt(DurableWorker worker, String id) throws Exception {
        var sent = worker.beginPoll(worker.load(), id);
        return sent.state().getAwaitableTable().get(id).operation().attempts().getLast().id();
    }

    private static void blocked(DurableWorker worker, String id) {
        assertThrows(IllegalStateException.class, () -> worker.dispatch(id, request -> fail("Queued action sent")));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void readyCallerWithdrawsBeforeRefillEvenWhenReconciliationDefersIt(String format) throws Exception {
        var code = """
                let a = request("echo", 1, 1, 10s)
                let b = request("echo", 2, 1, 10s)
                let c = request("echo", 3, 1, 10s)
                [b, a, b].concurrency(1)
                let n: Int = await a catch return
                b.cancel()
                n
                """;
        var first = worker(code, format);
        var started = first.run(null);
        var ids = List.copyOf(started.state().getAwaitableTable().getAll().keySet());
        var a = ids.get(0);
        var b = ids.get(1);
        var c = ids.get(2);
        assertEquals(new DispatchLimits.Group(1L, List.of(a, b), List.of(a)), group(started));
        var sendA = attempt(first, a);
        var sendC = attempt(first, c);
        var paused = worker(code, format).confirm(a, sendA, 1L, "A");
        assertTrue(group(paused).occupied().isEmpty());
        assertEquals(a, paused.state().getAwaitedHandleId());
        var reopened = worker(code, format);
        blocked(reopened, b);
        var done = reopened.confirm(c, sendC, 3L, "C");
        assertEquals(1L, done.state().terminalResult());
        var restart = worker(code, format);
        var saved = restart.load();
        assertTrue(group(saved).occupied().isEmpty());
        var withdrawn = saved.state().getAwaitableTable().get(b);
        assertTrue(withdrawn.operation().attempts().isEmpty());
        assertEquals("ActionCanceled", assertInstanceOf(ReLangFailure.class, withdrawn.getResult()).getMessage());
        blocked(restart, b);
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void refillsOnLaterFailureWithoutStartingItsFallbackUntilTheFirstReply(String format) throws Exception {
        var code = """
                fn backup(): Int { let n: Int = await request("backup", 20, 1, 10s) catch 0; n }
                let jobs = [1, 2, 3, 4].map { request("echo", it, 1, 10s) }.concurrency(3)
                jobs.map { let value: Int = await it catch backup(); value }
                """;
        var first = worker(code, format);
        var started = first.run(null);
        var ids = group(started).members();
        assertEquals(4, ids.size());
        assertEquals(ids.subList(0, 3), group(started).occupied());
        blocked(first, ids.get(3));
        var sendA = attempt(first, ids.get(0));
        var sendB = attempt(first, ids.get(1));
        var failure = ReLangFailure.host(started.revision().executionId(), ids.get(1), 1000, "echo", "offline");
        var paused = worker(code, format).confirm(ids.get(1), sendB, failure, "B");
        assertEquals(List.of(ids.get(0), ids.get(2), ids.get(3)), group(paused).occupied());
        assertEquals(4, paused.state().getAwaitableTable().getAll().size());
        var reopened = worker(code, format);
        reopened.dispatch(ids.get(3), DurableWorker.Request::argument);
        var fallback = reopened.confirm(ids.get(0), sendA, 1L, "A");
        var backup = fallback.state().getAwaitedHandleId();
        assertEquals("backup", fallback.state().getAwaitableTable().get(backup).operation().name());
        reopened.dispatch(ids.get(2), DurableWorker.Request::argument);
        var done = worker(code, format).dispatch(backup, DurableWorker.Request::argument);
        assertEquals(new ReLangList(List.of(1L, 20L, 3L, 4L)), done.state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void retriesShareOneSlotAfterSuccessfulClosure(String format) throws Exception {
        var code = """
                [1, 2].map { request("echo", it, 2, 10s) }.concurrency(1)
                42
                """;
        var first = worker(code, format);
        var started = first.run(null);
        var ids = group(started).members();
        assertEquals(42L, started.state().terminalResult());
        var lost = attempt(first, ids.getFirst());
        blocked(worker(code, format), ids.getLast());
        var retry = worker(code, format).invalidate(ids.getFirst(),
                new DurableWorker.Invalidation(lost, "no effect", true, true));
        assertEquals(List.of(ids.getFirst()), group(retry).occupied());
        var reopened = worker(code, format);
        blocked(reopened, ids.getLast());
        var second = attempt(reopened, ids.getFirst());
        assertNotEquals(lost, second);
        var settled = reopened.confirm(ids.getFirst(), second, 1L, "receipt");
        assertEquals(List.of(ids.getLast()), group(settled).occupied());
        assertEquals(settled.revision(), reopened.confirm(ids.getFirst(), second, 1L, "receipt").revision());
        var done = worker(code, format).dispatch(ids.getLast(), DurableWorker.Request::argument);
        assertEquals(42L, done.state().terminalResult());
        assertTrue(group(done).occupied().isEmpty());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void failedOwnerNeverStartsAQueuedSibling(String format) throws Exception {
        var code = """
                let jobs = [1, 2].map { request("echo", it, 1, 10s) }.concurrency(1)
                await jobs[0]
                """;
        var first = worker(code, format);
        var started = first.run(null);
        var ids = group(started).members();
        var failure = ReLangFailure.host(started.revision().executionId(), ids.getFirst(), 1000, "echo", "offline");
        var failed = first.dispatch(ids.getFirst(), request -> failure);
        assertEquals("FAILED", failed.state().header().getLifecycle());
        assertTrue(group(failed).occupied().isEmpty());
        blocked(worker(code, format), ids.getLast());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void excludesChildrenTimersAndReceivesAndPreservesSpawnArguments(String format) throws Exception {
        var code = """
                signal Go { n: Int }
                fn child(n: Int): Int { await timer(0ms); n }
                var index = 0
                let children = [10, 20].map { index += 1; spawn child(index) }
                let t = timer(1h)
                let r = receive<Go>()
                let a = request("echo", 3, 1, 10s)
                let b = request("echo", 4, 1, 10s)
                [children[0], t, r, a, children[1], b].concurrency(1)
                await children
                """;
        var first = worker(code, format);
        var started = first.run(null);
        var ids = List.copyOf(started.state().getAwaitableTable().getAll().keySet());
        assertEquals(new DispatchLimits.Group(1L, ids.subList(4, 6), List.of(ids.get(4))), group(started));
        for (var id : ids.subList(0, 2)) first.findOrCreateChild(id).resume(id);
        var refilled = worker(code, format).dispatch(ids.get(4), DurableWorker.Request::argument);
        assertEquals(List.of(ids.get(5)), group(refilled).occupied());
        var parent = worker(code, format);
        for (var id : ids.subList(0, 2).reversed()) {
            parent.child(id).fireTimers();
            parent.reportChild(id);
        }
        assertEquals(new ReLangList(List.of(1L, 2L)), parent.load().state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void partialMapCommitLeavesEarlierActionsUnrestricted(String format) throws Exception {
        var code = """
                fn make(n: Int) {
                    let a = request("echo", n, 1, 10s)
                    if n == 1 { await timer(0ms) }
                    a
                }
                let jobs = [1, 2, 3].map { make(it) }.concurrency(1)
                await jobs
                """;
        var first = worker(code, format);
        var started = first.run(null);
        assertTrue(started.state().getAwaitableTable().dispatchLimits().groups().isEmpty());
        var resumed = worker(code, format).fireTimers();
        var ids = List.copyOf(resumed.state().getAwaitableTable().getAll().keySet());
        assertEquals(new DispatchLimits.Group(1L, ids.subList(2, 4), List.of(ids.get(2))), group(resumed));
        var reopened = worker(code, format);
        blocked(reopened, ids.get(3));
        for (int i : List.of(2, 3, 0)) reopened.dispatch(ids.get(i), DurableWorker.Request::argument);
        assertEquals(new ReLangList(List.of(1L, 2L, 3L)), reopened.load().state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void preservesExactLimitsAndBothReservationsThroughRestart(String format) throws Exception {
        var code = """
                let jobs = [1, 2].map { request("echo", it, 1, 10s) }.concurrency(18446744073709551617)
                await jobs
                """;
        var first = worker(code, format);
        var started = first.run(null);
        var ids = group(started).members();
        assertEquals(2, ids.size());
        var a = attempt(first, ids.getFirst());
        var reopened = worker(code, format);
        var b = attempt(reopened, ids.getLast());
        var restored = group(reopened.load());
        assertEquals("18446744073709551617", restored.limit().toString());
        assertEquals(ids, restored.occupied());
        reopened.confirm(ids.getLast(), b, 2L, "B");
        var done = worker(code, format).confirm(ids.getFirst(), a, 1L, "A");
        assertEquals(new ReLangList(List.of(1L, 2L)), done.state().terminalResult());
    }
}
