package com.relang.nodes;

import com.google.gson.JsonParser;
import com.relang.execution.ExecutionProtocol.*;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static com.relang.nodes.SpawnSupport.withDeadlines;
import static org.junit.jupiter.api.Assertions.*;

class ChildDeadlineWorkerTest {
    @TempDir Path temp;
    private final AtomicLong time = new AtomicLong(1000);
    private static final String ECHO = "fn pure() = 42\nawait spawn pure()";
    private static final String PANIC = "fn pure(n: Int) = 42 / n\nawait spawn pure(0)";

    private CheckpointStore store(String format) {
        return new CheckpointStore(temp.resolve("state"), format);
    }

    private DurableWorker worker(String format, String code) {
        return new DurableWorker(store(format), Source.create("relang", code), "v1", time::get, ignored -> {});
    }

    private static String start(DurableWorker parent) throws Exception {
        return withDeadlines(Map.of("pure", 10L), () -> parent.run(null)).state().getAwaitedHandleId();
    }

    private static void timedOut(CheckpointStore.Loaded done, String id) {
        var handle = done.state().getAwaitableTable().get(id);
        assertTrue(handle.cancellationRequested());
        var failure = assertInstanceOf(ReLangFailure.class, handle.getResult());
        assertEquals("FunctionTimedOut", failure.getMessage());
        failure.requireOrigin(done.revision().executionId(), id);
        assertEquals(new ReLangDuration(10), failure.member("timeout"));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void deadlineBeforeCreationPublishesOneCancellationAndFencesCreators(String format) throws Exception {
        var parent = worker(format, ECHO);
        var id = start(parent);
        var initial = parent.load();
        assertEquals(1010, DurableWorker.nextWakeAt(initial.state(), java.util.Set.of()).orElseThrow());
        time.set(1009);
        assertEquals(initial.revision(), parent.fireTimer(id).revision());
        time.set(1010);
        var timeout = worker(format, ECHO).fireTimer(id);
        timedOut(timeout, id);
        assertEquals("FAILED", timeout.state().header().getLifecycle());
        var commands = store(format).commands();
        assertEquals(2, commands.size());
        var spawn = assertInstanceOf(Spawn.class, commands.getFirst().command());
        assertEquals(10L, spawn.timeoutMillis());
        assertEquals(1010L, spawn.deadlineMillis());
        assertEquals(new RequestCancellation(id), commands.getLast().command());
        assertThrows(IllegalStateException.class, () -> parent.findOrCreateChild(id));
        assertThrows(SnapshotException.class, () -> store(format).child(initial.revision(), id, true, IntegerLimits.defaults(), 1011));
        assertEquals(timeout.revision(), parent.reportChild(id).revision());
        assertEquals(timeout.revision(), parent.fireTimer(id).revision());
        assertEquals(commands, store(format).commands());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void reportWinsAtTheDeadlineAndDefeatsCancellationAndRetries(String format) throws Exception {
        var parent = worker(format, ECHO);
        var id = start(parent);
        var child = parent.findOrCreateChild(id);
        var completed = child.resume(id);
        time.set(1010);
        var done = parent.reportChild(id);
        assertEquals(42L, done.state().terminalResult());
        assertEquals(completed.revision(), child.cancel().revision());
        assertEquals(done.revision(), parent.reportChild(id).revision());
        assertEquals(done.revision(), parent.fireTimer(id).revision());
        assertEquals(done.revision(), parent.deliver("late", 1010,
                new Envelope(done.revision().executionId(), "late", 1010, new TimerFired(id, 1010))).revision());
        assertEquals(1, store(format).commands().size());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void lateSuccessRemainsVisibleAfterTimeoutAndCancellation(String format) throws Exception {
        var parent = worker(format, ECHO);
        var id = start(parent);
        var child = parent.findOrCreateChild(id);
        time.set(1010);
        var done = parent.fireTimers();
        timedOut(done, id);
        var late = child.resume(id);
        assertEquals(42L, late.state().terminalResult());
        var reopened = worker(format, ECHO);
        assertEquals(late.revision(), reopened.cancelChild(id).revision());
        assertEquals("Completed", reopened.child(id).describe(id).state());
        assertEquals(done.revision(), reopened.reportChild(id).revision());
        assertEquals(done.revision(), reopened.deliver("late", 1012, new Envelope(
                done.revision().executionId(), "late", 1012, new ChildReported(id, StateValueCodec.toProto(42L), null, null))).revision());
        assertEquals(2, store(format).commands().size());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void effectiveCancellationBeforeCreationSurvivesDeadlineAndStaleCreator(String format) throws Exception {
        var code = "fn pure() = 42\nlet h = spawn pure()\nawait timer(1ms)\nh.cancel()\nawait h";
        var parent = worker(format, code);
        var timer = start(parent);
        var before = parent.load();
        var id = AwaitableTable.stepOperationId(before.revision().executionId(), 0);
        time.incrementAndGet();
        parent.fireTimer(timer);
        var done = parent.reportChild(id);
        assertEquals("FunctionCanceled", assertInstanceOf(ReLangFailure.class, done.state().terminalResult()).getMessage());
        time.set(1020);
        var reopened = worker(format, code);
        assertEquals(done.revision(), reopened.fireTimer(id).revision());
        assertThrows(IllegalStateException.class, () -> reopened.findOrCreateChild(id));
        assertThrows(SnapshotException.class, () -> store(format).child(before.revision(), id, true, IntegerLimits.defaults(), 1020));
        assertEquals(1, store(format).commands().stream().filter(c -> c.command() instanceof RequestCancellation).count());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void ordinaryTimerRaceDoesNotImposeAChildDeadline(String format) throws Exception {
        var code = "fn pure() = 42\nlet h = spawn pure()\nawait (h or timer(1ms))\n7";
        var parent = worker(format, code);
        var root = parent.run(null);
        var id = AwaitableTable.stepOperationId(root.revision().executionId(), 0);
        time.incrementAndGet();
        var done = parent.fireTimers();
        assertEquals(7L, done.state().terminalResult());
        var handle = done.state().getAwaitableTable().get(id);
        assertTrue(handle.isPending());
        assertFalse(handle.cancellationRequested());
        assertNull(handle.operation().timeoutMillis());
        assertTrue(DurableWorker.nextWakeAt(done.state(), java.util.Set.of()).isEmpty());
        time.set(2000);
        assertEquals(done.revision(), parent.fireTimers().revision());
        parent.findOrCreateChild(id).resume(id);
        var late = parent.reportChild(id);
        assertEquals(42L, late.state().getAwaitableTable().get(id).getResult());
        assertEquals(7L, late.state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void unsafeEffectsAreRejectedBeforeDispatchIncludingOmittedDefaults(String format) throws Exception {
        var helper = "fn effect(): Int = await request(\"pay\", 42, 1, 1h)\n";
        var bodies = List.of(
                "fn job(): Int = await request(\"pay\", 42, 1, 1h)",
                "fn job(): Int = effect()",
                "fn job(n: Int = effect()): Int = n",
                "fn job(): Int { spawn effect(); 42 }");
        for (int i = 0; i < bodies.size(); i++) {
            var code = helper + bodies.get(i) + "\nawait spawn job()";
            var file = temp.resolve("state-" + i);
            var store = new CheckpointStore(file, format);
            var parent = new DurableWorker(store, Source.create("relang", code));
            var invalid = assertThrows(PaymentBinding.InvalidPolicy.class,
                    () -> withDeadlines(Map.of("job", 1L), () -> parent.run(null)), code);
            assertEquals("spawn:job", invalid.action());
            assertFalse(Files.exists(file));
            assertTrue(store.commands().isEmpty());
            var id = store.manifest().get("executionId").getAsString();
            assertEquals(List.of("InvalidPolicy"), parent.describe(id).blockers());
            var ordinary = parent.resume(id);
            assertFalse(ordinary.state().closed());
            assertEquals(1, store.commands().size());
        }
    }

    private static final String TWO = """
            fn first() = 41
            fn second() = 42
            let a = spawn first()
            await timer(1ms)
            let b = spawn second()
            await b
            """;

    public static final class Interrupted {
        public static void main(String[] args) throws Exception {
            var policy = args[2].equals("after-policy");
            var store = new CheckpointStore(Path.of(args[0], "state"), args[1], phase -> {
                if (phase.equals(args[2])) Runtime.getRuntime().halt(86);
            });
            var parent = new DurableWorker(store, Source.create("relang", policy ? TWO : PANIC), "v1",
                    () -> policy ? Long.MAX_VALUE - 10 : 1010, ignored -> {});
            withDeadlines(Map.of("second", 11L), parent::fireTimers);
            throw new AssertionError("Expected crash");
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void policyRepairAtUpperBoundPreservesTheEarlierCommittedDeadline(String format) throws Exception {
        var parent = worker(format, TWO);
        time.set(Long.MAX_VALUE - 11);
        var root = withDeadlines(Map.of("first", 8L), () -> parent.run(null));
        var first = AwaitableTable.stepOperationId(root.revision().executionId(), 0);
        GoldenRecoveryTest.run(Interrupted.class, temp, format, "after-policy", 86);
        var reopened = worker(format, TWO);
        var owner = root.revision().executionId();
        assertEquals(root.revision(), reopened.load().revision());
        assertEquals(List.of("InvalidPolicy", "Wait").stream().sorted().toList(),
                reopened.describe(owner).blockers().stream().sorted().toList());
        var inspection = JsonParser.parseString(StateInspection.read(temp.resolve("state"), format)).getAsJsonObject();
        var diagnostic = inspection.getAsJsonObject("policyError");
        assertEquals("spawn", diagnostic.get("family").getAsString());
        assertEquals("second", diagnostic.get("operation").getAsString());
        for (long bad : List.of(0L, -1L, 11L)) {
            assertThrows(PaymentBinding.InvalidPolicy.class, () ->
                    withDeadlines(Map.of("second", bad), () -> reopened.resume(owner)));
            assertEquals(root.revision(), reopened.load().revision());
            assertEquals(2, store(format).commands().size());
            assertEquals(2, reopened.load().state().getAwaitableTable().getAll().size());
        }
        time.set(Long.MAX_VALUE);
        var repaired = withDeadlines(Map.of("first", 1L, "second", 10L), () -> reopened.resume(owner));
        var second = repaired.state().getAwaitedHandleId();
        var table = repaired.state().getAwaitableTable();
        assertEquals(Long.MAX_VALUE - 3, table.get(first).operation().deadline());
        assertEquals(Long.MAX_VALUE, table.get(second).operation().deadline());
        assertEquals(3, store(format).commands().size());
        var created = reopened.findOrCreateChild(second).load();
        assertEquals(created.revision(), reopened.findOrCreateChild(second).load().revision());
        timedOut(reopened.fireTimer(second), second);
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void crashBeforeCancellationDeliveryLeavesLatePanicObservable(String format) throws Exception {
        var parent = worker(format, PANIC);
        var id = start(parent);
        var child = parent.findOrCreateChild(id);
        GoldenRecoveryTest.run(Interrupted.class, temp, format, "after-checkpoint", 86);
        var reopened = worker(format, PANIC);
        var done = reopened.load();
        timedOut(done, id);
        assertEquals(new RequestCancellation(id), store(format).commands().getLast().command());
        time.set(1011);
        var panic = child.resume(id);
        assertTrue(panic.state().header().hasPanic());
        assertEquals(panic.revision(), reopened.cancelChild(id).revision());
        assertEquals("Panicked", reopened.child(id).describe(id).state());
        assertEquals(done.revision(), reopened.reportChild(id).revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void requestedCancellationStillCompetesUntilEffective(String format) throws Exception {
        var code = "fn pure() = 42\nlet h = spawn pure()\nawait timer(1ms)\nh.cancel()\nawait h";
        var parent = worker(format, code);
        var timer = start(parent);
        var id = AwaitableTable.stepOperationId(parent.load().revision().executionId(), 0);
        parent.findOrCreateChild(id);
        time.incrementAndGet();
        var requested = parent.fireTimer(timer);
        assertTrue(requested.state().getAwaitableTable().get(id).isPending());
        time.set(1010);
        var done = parent.fireTimer(id);
        timedOut(done, id);
        var child = parent.cancelChild(id);
        assertEquals("CANCELED", child.state().header().getLifecycle());
        assertEquals(done.revision(), parent.reportChild(id).revision());
        assertEquals(1, store(format).commands().stream().filter(c -> c.command() instanceof RequestCancellation).count());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void retainedOversizedOutcomeReservesChildBeforeALaterTick(String format) throws Exception {
        var code = "fn pure(x: Int) = x * 2\nawait spawn pure(18446744073709551615)";
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(64).build();
        var file = temp.resolve("state");
        var store = new CheckpointStore(file, format, ignored -> {}, profile);
        var parent = new DurableWorker(store, Source.create("relang", code), "v1", time::get, ignored -> {});
        var id = start(parent);
        var child = parent.findOrCreateChild(id);
        assertThrows(IntegerLimits.Breach.class, () -> child.resume(id));
        var larger = child.migrateProfile(child.manifest().get("generation").getAsLong(), IntegerLimits.defaults());
        var result = larger.run(larger.load()).state().terminalResult();
        assertThrows(IntegerLimits.Breach.class, () -> parent.reportChild(id));
        var blocked = parent.manifest();
        time.set(1010);
        assertTrue(parent.fireTimer(id).state().getAwaitableTable().get(id).isPending());
        assertEquals(blocked, parent.manifest());
        var repaired = parent.migrateProfile(blocked.get("generation").getAsLong(), IntegerLimits.defaults());
        var done = repaired.reportChild(id);
        assertEquals(result, done.state().terminalResult());
        assertEquals(done.revision(), repaired.fireTimer(id).revision());
    }
}
