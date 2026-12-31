package com.relang.nodes;

import com.relang.module.ModuleBundle;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static com.relang.nodes.DurableWorker.HostBlocker.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkerLifecycleTest {
    @TempDir Path dir;

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresBlockedRootWithCheckedArgumentsAndNoWork(String format) throws Exception {
        var path = dir.resolve("state");
        var store = new CheckpointStore(path, format);
        var bundle = new ModuleBundle("app", Map.of("app", """
                fn main(secret: String): String {
                    request("send", secret, 1, 10s);
                    await timer(0ms);
                    return secret;
                }
                """));
        for (var args : List.of("[]", "[1]", "[false", "[{}, 1]")) {
            assertThrows(IllegalArgumentException.class, () -> DurableWorker.start(store, bundle, "app.main", args));
            assertFalse(Files.exists(path));
        }
        var hidden = new ModuleBundle("app", Map.of("app", "fn main(x: Int | *Int): Int = 1"));
        assertThrows(IllegalArgumentException.class, () -> DurableWorker.start(store, hidden, "app.main", "[1]"));
        assertFalse(Files.exists(path));
        var id = DurableWorker.start(store, bundle, "app.main", "[\"sensitive\"]");
        var host = DurableWorker.open(store, bundle);
        var root = host.describe(id);
        var otherStore = new CheckpointStore(dir.resolve("other"), format);
        var otherId = DurableWorker.start(otherStore, bundle, "app.main", "[\"another\"]");
        assertEquals(root.codeVersion(), DurableWorker.open(otherStore, bundle).describe(otherId).codeVersion(),
                "The public code identifier must not fingerprint private arguments");
        assertEquals("Running", root.state());
        assertEquals(id, root.executionId());
        assertNull(root.parentId());
        assertTrue(root.outstanding().isEmpty());
        assertFalse(root.toString().contains("sensitive"));
        var blocked = host.suspend(id, InvalidPolicy);
        var restarted = DurableWorker.open(store, bundle);
        var description = restarted.describe(id);
        assertEquals("Suspended", description.state());
        assertEquals(List.of("InvalidPolicy"), description.blockers());
        assertTrue(description.waitIds().isEmpty());
        assertTrue(description.diagnostics().getFirst().contains("policy"));
        assertEquals(blocked.revision(), restarted.resume(id).revision());
        assertEquals(blocked.revision(), restarted.run(blocked).revision());
        assertEquals(description, restarted.describe(id));
        restarted.revalidatePolicy(id);
        assertTrue(restarted.describe(id).outstanding().isEmpty());
        var checkpoint = restarted.resume(id);
        assertEquals(root.createdAt(), checkpoint.state().getAwaitableTable().createdAt());
        assertEquals(List.of("Wait"), restarted.describe(id).blockers());
        assertEquals(2, restarted.describe(id).outstanding().size());
        var completed = restarted.fireTimers();
        assertEquals("sensitive", completed.state().terminalResult());
        var done = restarted.describe(id);
        assertEquals(root.codeVersion(), done.codeVersion());
        assertEquals("Completed", done.state());
        assertFalse(done.toString().contains("sensitive"));
        var result = restarted.dispatch(done.outstanding().getFirst().id(), DurableWorker.Request::argument);
        assertEquals("sensitive", result.state().terminalResult());
        assertTrue(restarted.describe(id).outstanding().isEmpty());
        assertEquals(result.revision(), restarted.cancel(id).revision());
        assertEquals(result.revision(), restarted.resume(id).revision());
        var replacement = new ResumableState();
        replacement.capture(result.state().getSourceHash(), ResumableState.DEFAULT_BINDINGS,
                result.state().header(), result.state().getAwaitableTable(), "changed");
        assertThrows(SnapshotException.class, () -> store.commit(result.revision(), replacement));
        assertEquals(result.revision(), restarted.load().revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void describesDecisionsIndependentlyOfBlockersAndRedactsEvidence(String format) throws Exception {
        var time = new AtomicLong(1000);
        var source = org.graalvm.polyglot.Source.create("relang", """
                let charge = request("pay", "secret", 2, 10s);
                await (charge or timer(1s));
                42
                """);
        var store = new CheckpointStore(dir.resolve("state"), format);
        var host = new DurableWorker(store, source, "v1", time::get, ignored -> {});
        var waiting = host.run(null);
        var id = waiting.revision().executionId();
        var wait = waiting.state().getAwaitedHandleId();
        var description = host.describe(id);
        assertEquals(1000, description.createdAt());
        assertEquals(List.of(wait), description.waitIds());
        assertEquals(waiting.revision(), host.resume(id).revision());
        assertThrows(IllegalArgumentException.class, () -> host.resume("other"));
        assertThrows(IllegalArgumentException.class, () -> host.describe("other"));
        assertThrows(IllegalArgumentException.class, () -> host.cancel("other"));
        assertThrows(IllegalArgumentException.class, () -> host.signal("other", "s", "Go", 1L));
        assertEquals(waiting.revision(), host.load().revision());
        var request = description.outstanding().getFirst().id();
        assertThrows(IOException.class, () -> host.dispatch(request, req -> { throw new IOException("lost"); }));
        host.suspend(id, InvalidPolicy);
        assertTrue(host.describe(id).blockers().containsAll(List.of("Wait", "OutcomeUnknown", "InvalidPolicy")));
        time.set(2000);
        var won = host.fireTimers();
        var blocked = host.describe(id);
        assertTrue(blocked.waitIds().isEmpty());
        assertEquals(2, blocked.blockers().size());
        assertTrue(blocked.blockers().containsAll(List.of("OutcomeUnknown", "InvalidPolicy")));
        assertEquals(wait, blocked.decisions().getFirst().id());
        assertEquals(description.outstanding().get(1).id(), blocked.decisions().getFirst().winner());
        assertEquals(1, blocked.outstanding().size());
        var pending = blocked.outstanding().getFirst();
        assertFalse(pending.cancellationRequested());
        assertEquals(2, pending.maxAttempts());
        assertEquals(11000, pending.deadline());
        assertEquals("UNKNOWN", pending.attempts().getFirst().outcome());
        assertEquals(won.revision(), host.resume(id).revision());
        var reconciled = host.confirm(request, pending.attempts().getFirst().id(), "secret", "secret proof");
        assertEquals(reconciled.revision(), host.resume(id).revision());
        assertFalse(host.describe(id).toString().contains("secret"));
        host.revalidatePolicy(id);
        assertEquals(42L, host.resume(id).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void namedRootPinsHostBindingsAndUsesSuppliedClock(String format) throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), format);
        var bundle = new ModuleBundle("app", Map.of("app", "fn main(): Timestamp = self.createdAt"));
        var time = new AtomicLong(100);
        var id = DurableWorker.start(store, bundle, "app.main", "[]", "provider-v1", time::get);
        var before = store.read().revision();
        time.set(900);
        assertThrows(SnapshotException.class, () -> DurableWorker.open(store, bundle, "provider-v2", time::get));
        assertThrows(SnapshotException.class, () -> DurableWorker.open(store, bundle));
        assertEquals(before, store.read().revision());
        var host = DurableWorker.open(store, bundle, "provider-v1", time::get);
        assertEquals(100, host.describe(id).createdAt());
        var result = host.resume(id).state();
        assertEquals(new ReLangTimestamp(100), result.terminalResult());
        assertEquals(900, result.header().getCapturedAt());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void closedOwnerReleasesLocalTimers(String format) throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), format);
        var source = org.graalvm.polyglot.Source.create("relang", "timer(10s); 42");
        var id = new DurableWorker(store, source).run(null).revision().executionId();
        var closed = new DurableWorker(store, source).describe(id);
        assertEquals("Completed", closed.state());
        assertTrue(closed.outstanding().isEmpty());
        assertEquals("Released", closed.history().getFirst().outcome());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void cancellationWinsAgainstACompetingCompletion(String format) throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), format);
        var source = org.graalvm.polyglot.Source.create("relang", """
                request("unsent", 1, 1, 10s);
                await timer(0ms);
                42
                """);
        var canceler = new DurableWorker(store, source);
        var waiting = canceler.run(null);
        var id = waiting.revision().executionId();
        var competing = new DurableWorker(store, source, ResumableState.DEFAULT_BINDINGS, System::currentTimeMillis,
                boundary -> {
                    if (boundary == DurableWorker.Boundary.BEFORE_TERMINAL) assertDoesNotThrow(() -> canceler.cancel(id));
                });
        assertThrows(SnapshotException.class, competing::fireTimers);
        var restarted = new DurableWorker(store, source);
        var description = restarted.describe(id);
        assertEquals("Canceled", description.state());
        assertTrue(description.outstanding().isEmpty());
        var request = description.history().getFirst();
        assertEquals("ActionCanceled", request.outcome());
        assertTrue(request.cancellationRequested());
        assertThrows(IllegalStateException.class, () -> restarted.dispatch(request.id(), req -> fail("sent")));
        assertEquals(description.revision(), restarted.cancel(id).revision().version());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void failureFencesUnsentWorkAndRedactsTheFailureMessage(String format) throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), format);
        var source = org.graalvm.polyglot.Source.create("relang", """
                request("unsent", "secret", 1, 10s);
                await request("charge", 1, 1, 10s)
                """);
        var host = new DurableWorker(store, source);
        var waiting = host.run(null);
        var failed = host.dispatch(waiting.state().getAwaitedHandleId(), req -> ReLangFailure.host(
                waiting.revision().executionId(), req.operationId(), System.currentTimeMillis(), req.name(), "secret failure"));
        var description = host.describe(failed.revision().executionId());
        assertEquals("Failed", description.state());
        assertFalse(description.toString().contains("secret"));
        assertTrue(description.outstanding().isEmpty());
        var request = description.history().getFirst();
        assertEquals("ActionCanceled", request.outcome());
        assertTrue(request.cancellationRequested());
        assertThrows(IllegalStateException.class, () -> host.dispatch(request.id(), req -> fail("sent")));
        assertEquals(failed.revision(), host.cancel(description.executionId()).revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void cancellationFencesBlockedRootAndCompetingResume(String format) throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), format);
        var bundle = new ModuleBundle("app", Map.of("app", "fn main(): Int = 42"));
        var id = DurableWorker.start(store, bundle, "app.main", "[]", ResourceLimit, InvalidPolicy);
        var host = DurableWorker.open(store, bundle);
        var stale = host.load();
        assertEquals(1, stale.revision().version());
        assertEquals(List.of("ResourceLimit", "InvalidPolicy"), host.describe(id).blockers());
        var limited = host.revalidatePolicy(id);
        assertEquals(List.of("ResourceLimit"), host.describe(id).blockers());
        assertTrue(host.describe(id).diagnostics().getFirst().contains("migration"));
        assertEquals(limited.revision(), host.resume(id).revision());
        var canceled = host.cancel(id);
        var restarted = DurableWorker.open(store, bundle);
        assertThrows(SnapshotException.class, () -> restarted.run(stale));
        assertEquals(canceled.revision(), restarted.resume(id).revision());
        assertEquals(canceled.revision(), restarted.cancel(id).revision());
        assertEquals("Canceled", restarted.describe(id).state());
        assertTrue(restarted.describe(id).blockers().isEmpty());
    }
}
