package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.ChildReported;
import com.relang.execution.ExecutionProtocol.Envelope;
import com.relang.execution.ExecutionProtocol.Spawn;
import com.relang.module.ModuleBundle;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class SpawnWorkerTest {
    @TempDir Path temp;
    private final AtomicLong time = new AtomicLong(1000);
    private static final String ECHO = """
            fn echo(x: Int): Int { await timer(1ms); x }
            var n = 41
            let task = spawn echo(n)
            n = 0
            let answer = await task catch return
            1 + answer
            """;

    private static IntegerProfile bits(int count) {
        return IntegerLimits.defaults().toBuilder().setMagnitudeBits(count).build();
    }

    private CheckpointStore store(String format, IntegerProfile profile) {
        return new CheckpointStore(temp.resolve("state"), format, ignored -> {}, profile);
    }

    private DurableWorker worker(String format, String source) {
        return worker(format, source, IntegerLimits.defaults());
    }

    private DurableWorker worker(String format, String source, IntegerProfile profile) {
        return new DurableWorker(store(format, profile), Source.create("relang", source),
                "v1", time::get, ignored -> {});
    }

    private static long generation(DurableWorker worker) throws Exception {
        return worker.manifest().get("generation").getAsLong();
    }

    public static final class Interrupted {
        public static void main(String[] args) throws Exception {
            var store = new CheckpointStore(Path.of(args[0], "state"), args[1], phase -> {
                if (phase.equals(args[2])) Runtime.getRuntime().halt(86);
            });
            var parent = new DurableWorker(store, Source.create("relang", ECHO), "v1", () -> 1002, boundary -> {
                if (boundary.name().equals(args[2])) Runtime.getRuntime().halt(86);
            });
            var id = parent.load().state().getAwaitedHandleId();
            if (args[2].endsWith("RESOLUTION")) parent.reportChild(id);
            else parent.findOrCreateChild(id);
            throw new AssertionError("Expected crash");
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restartAroundAdmissionAndDeliveryRetainsTwoDistinctContinuations(String format) throws Exception {
        var root = worker(format, ECHO).run(null);
        var id = root.state().getAwaitedHandleId();
        var parentId = root.revision().executionId();
        assertEquals(AwaitableTable.stepOperationId(parentId, 0), id);
        var commands = store(format, IntegerLimits.defaults()).commands();
        assertEquals(1, commands.size());
        var spawn = assertInstanceOf(Spawn.class, commands.getFirst().command());
        assertEquals(List.of(StateValueCodec.toProto(41L)), spawn.argument().getListValue().getElementsList());
        GoldenRecoveryTest.run(Interrupted.class, temp, format, "before-checkpoint", 86);
        var parent = worker(format, ECHO);
        assertThrows(IllegalStateException.class, () -> parent.child(id));
        GoldenRecoveryTest.run(Interrupted.class, temp, format, "after-checkpoint", 86);
        var child = parent.child(id);
        var created = child.load();
        assertTrue(created.state().starting());
        assertEquals(id, created.revision().executionId());
        assertEquals(parentId, child.describe(id).parentId());
        time.set(1002);
        assertEquals(created.revision(), parent.findOrCreateChild(id).load().revision());
        var timer = child.resume(id).state().getAwaitedHandleId();
        assertNotNull(timer);
        assertEquals(root.revision(), parent.load().revision());
        assertThrows(IllegalStateException.class, () -> parent.reportChild(id));
        assertThrows(IllegalStateException.class, () -> parent.deliver("fake", 1002,
                new Envelope(parentId, "fake", 1002, new ChildReported(id, StateValueCodec.toProto(42L), null, null))));
        time.incrementAndGet();
        assertEquals(41L, worker(format, ECHO).child(id).fireTimer(timer).state().terminalResult());
        GoldenRecoveryTest.run(Interrupted.class, temp, format, "BEFORE_RESOLUTION", 86);
        assertEquals(root.revision(), parent.load().revision());
        GoldenRecoveryTest.run(Interrupted.class, temp, format, "AFTER_RESOLUTION", 86);
        var done = worker(format, ECHO).load();
        assertEquals(42L, done.state().terminalResult());
        assertEquals(done.revision(), parent.reportChild(id).revision());
        assertEquals(2, store(format, IntegerLimits.defaults()).consumedCount());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void parentDefaultsSuspendBeforeCreatingAnyIntent(String format) throws Exception {
        var code = """
                fn delay(): Int { await timer(1ms); 7 }
                fn child(caller: String = self.id, n: Int = delay()): String = caller
                let h = spawn child()
                await h
                """;
        var root = worker(format, code).run(null);
        assertEquals(1, root.state().getAwaitableTable().getAll().size());
        var parent = worker(format, code);
        time.incrementAndGet();
        var wait = parent.fireTimer(root.state().getAwaitedHandleId());
        var id = wait.state().getAwaitedHandleId();
        var child = parent.findOrCreateChild(id);
        var arguments = child.load().state().header().getChildArgumentsList();
        assertEquals(List.of(StateValueCodec.toProto(root.revision().executionId()), StateValueCodec.toProto(7L)), arguments);
        assertEquals(root.revision().executionId(), child.resume(id).state().terminalResult());
        assertEquals(root.revision().executionId(), parent.reportChild(id).state().terminalResult());
        assertEquals(2, store(format, IntegerLimits.defaults()).commands().size());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void linkedTargetAndExplicitArgumentsSkipDefaults(String format) throws Exception {
        var bundle = new ModuleBundle("app", Map.of(
                "app", "import child from lib\nfn main(): String | Failure = await spawn child(\"given\", 3)",
                "lib", """
                        private fn delay(): Int { await timer(1ms); 7 }
                        fn child(caller: String = self.id, n: Int = delay()): String = caller + self.parentId!
                        """));
        var store = store(format, IntegerLimits.defaults());
        var parentId = DurableWorker.start(store, bundle, "app.main", "[]");
        var parent = DurableWorker.open(store, bundle);
        var id = parent.resume(parentId).state().getAwaitedHandleId();
        var child = parent.findOrCreateChild(id);
        assertEquals(1, store.commands().size());
        assertEquals("given" + parentId, child.resume(id).state().terminalResult());
        assertEquals("given" + parentId, DurableWorker.open(store, bundle).reportChild(id).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void successfulClosureSurvivesLostReplyAndSmallerPlacement(String format) throws Exception {
        var original = bits(128);
        var number = BigInteger.ONE.shiftLeft(99);
        var code = "fn echo(n: Int) = n\nspawn echo(" + number + ")\n42";
        var store = store(format, original);
        var before = new DurableWorker(store, Source.create("relang", code), "v1", time::get, boundary -> {
            if (boundary == DurableWorker.Boundary.AFTER_TERMINAL) throw new IllegalStateException("lost");
        });
        assertEquals("lost", assertThrows(IllegalStateException.class, () -> before.run(null)).getMessage());
        var parent = worker(format, code, original);
        var root = parent.load();
        var id = AwaitableTable.stepOperationId(root.revision().executionId(), 0);
        assertEquals(42L, root.state().terminalResult());
        assertThrows(IllegalStateException.class, () -> parent.findOrCreateChild(id, bits(64)));
        assertEquals(root.revision(), parent.load().revision());
        assertThrows(IllegalStateException.class, () -> parent.child(id));
        var child = parent.findOrCreateChild(id, original);
        assertEquals(original, child.load().state().header().getIntegerProfile());
        var result = child.resume(id);
        assertEquals(number, WideInt.exact(result.state().terminalResult()));
        assertEquals(result.revision(), parent.findOrCreateChild(id).load().revision());
        assertEquals(42L, parent.reportChild(id).state().terminalResult());
        assertTrue(parent.describe(root.revision().executionId()).outstanding().isEmpty());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void migrationBeforeAdmissionRetainsOriginalChildBudget(String format) throws Exception {
        var code = "fn echo(x: Int) = x\nawait spawn echo(42)";
        var parent = worker(format, code, bits(64));
        var root = parent.run(null);
        var id = root.state().getAwaitedHandleId();
        parent.suspend(root.revision().executionId(), DurableWorker.HostBlocker.ResourceLimit);
        var successor = bits(128).toBuilder().setSnapshotBytes(1L << 25).build();
        var migrated = parent.migrateProfile(generation(parent), successor);
        var created = migrated.findOrCreateChild(id).load();
        assertEquals(bits(64), created.state().header().getIntegerProfile());
        assertEquals(created.revision(), migrated.findOrCreateChild(id).load().revision());
        assertEquals(bits(64), assertInstanceOf(Spawn.class, store(format, successor).commands().getFirst().command()).profile());
        migrated.child(id).resume(id);
        assertEquals(42L, migrated.reportChild(id).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void oversizedChildOutcomeIsRetainedOnceAcrossBothMigrations(String format) throws Exception {
        var code = "fn doubleIt(n: Int) = n * 2\nawait spawn doubleIt(18446744073709551615)";
        var parent = worker(format, code, bits(64));
        var root = parent.run(null);
        var id = root.state().getAwaitedHandleId();
        var child = parent.findOrCreateChild(id);
        assertThrows(IntegerLimits.Breach.class, () -> child.resume(id));
        var bigger = child.migrateProfile(generation(child), bits(128));
        var result = bigger.run(bigger.load());
        assertEquals(65, WideInt.exact(result.state().terminalResult()).bitLength());
        assertEquals(result.revision(), parent.findOrCreateChild(id).load().revision());
        assertThrows(IntegerLimits.Breach.class, () -> parent.reportChild(id));
        var reopened = worker(format, code, bits(64));
        assertEquals(root.revision(), reopened.reportChild(id).revision());
        var manifest = reopened.manifest();
        assertEquals(1, manifest.getAsJsonArray("blockers").size());
        var block = manifest.getAsJsonArray("blockers").get(0).getAsJsonObject();
        assertEquals(id, block.get("operationId").getAsString());
        assertEquals("retain", block.getAsJsonObject("diagnostic").get("disposition").getAsString());
        assertEquals(1, manifest.getAsJsonArray("inputs").size());
        var pending = manifest.getAsJsonArray("inputs").get(0).getAsJsonObject();
        assertEquals("child", pending.get("kind").getAsString());
        assertEquals("pending", pending.get("state").getAsString());
        var migrated = reopened.migrateProfile(generation(reopened), bits(128));
        assertEquals(result.state().terminalResult(), migrated.reportChild(id).state().terminalResult());
        assertEquals(1, migrated.manifest().getAsJsonArray("archived").size());
    }

    private static ReLangFailure failure(String kind, Object value) {
        var result = assertInstanceOf(ReLangFailure.class, value);
        assertEquals(kind, result.getMessage());
        return result;
    }

    private static final String CANCELLATION = """
            fn child(): Int = await request("echo", 42, 1, 1h)
            let h = spawn child()
            await timer(1ms)
            h.cancel()
            await h
            """;

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void absenceFencesAStaleCreatorAndSurvivesRestart(String format) throws Exception {
        var parent = worker(format, CANCELLATION);
        var state = parent.run(null);
        var id = AwaitableTable.stepOperationId(state.revision().executionId(), 0);
        time.incrementAndGet();
        var canceled = parent.fireTimers();
        assertTrue(canceled.state().getAwaitableTable().get(id).isPending());
        assertThrows(SnapshotException.class, () -> store(format, IntegerLimits.defaults())
                .child(state.revision(), id, true, IntegerLimits.defaults(), 1002));
        assertThrows(IllegalStateException.class, () -> parent.findOrCreateChild(id));
        var result = worker(format, CANCELLATION).reportChild(id);
        failure("FunctionCanceled", result.state().terminalResult());
        assertThrows(IllegalStateException.class, () -> parent.findOrCreateChild(id));
        assertEquals(result.revision(), parent.reportChild(id).revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void creationWinsAndCancellationPropagatesToRunningChild(String format) throws Exception {
        var parent = worker(format, CANCELLATION);
        var state = parent.run(null);
        var id = AwaitableTable.stepOperationId(state.revision().executionId(), 0);
        var child = parent.findOrCreateChild(id);
        var request = child.resume(id).state().getAwaitedHandleId();
        assertThrows(IllegalStateException.class, () -> parent.cancelChild(id));
        time.incrementAndGet();
        parent.fireTimers();
        assertThrows(IllegalStateException.class, () -> parent.reportChild(id));
        var before = Files.readAllBytes(temp.resolve(".relang-child-" + id + ".inbox"));
        Files.writeString(temp.resolve(".relang-child-" + id + ".inbox"), "corrupt");
        assertThrows(SnapshotException.class, () -> parent.reportChild(id));
        assertThrows(SnapshotException.class, () -> parent.findOrCreateChild(id));
        Files.write(temp.resolve(".relang-child-" + id + ".inbox"), before);
        time.incrementAndGet();
        var canceled = worker(format, CANCELLATION).cancelChild(id);
        assertEquals("CANCELED", canceled.state().header().getLifecycle());
        assertEquals("parent", canceled.state().getAwaitableTable().get(request).cancellationReason());
        assertEquals(canceled.revision(), parent.findOrCreateChild(id).load().revision());
        time.incrementAndGet();
        var failure = failure("FunctionCanceled", parent.reportChild(id).state().terminalResult());
        assertEquals(new ReLangTimestamp(1002), failure.member("canceledAt"));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void wrapOnlyTopLevelFailuresAndPreserveInlineIdentity(String format) throws Exception {
        var code = """
                fn direct(): Timestamp | Failure {
                    let clock = timer(1h)
                    clock.cancel()
                    await clock
                }
                fn propagate(): Timestamp | Failure {
                    let value = direct() catch return
                    value
                }
                fn nested() = [direct()]
                let inline = direct()
                let a = spawn direct()
                let b = spawn propagate()
                let c = spawn nested()
                await a
                await b
                await c
                inline
                """;
        var parent = worker(format, code);
        var root = parent.run(null);
        var ids = root.state().getAwaitableTable().getAll().values().stream()
                .filter(h -> h.operation().kind() == Operation.Kind.SPAWN).map(AwaitableHandle::getId).toList();
        assertEquals(3, ids.size());
        for (var id : ids) {
            var child = parent.findOrCreateChild(id);
            var outcome = child.resume(id).state().terminalResult();
            var reported = parent.reportChild(id).state().getAwaitableTable().get(id).getResult();
            if (id.equals(ids.getLast())) {
                assertEquals(outcome, reported);
                var value = assertInstanceOf(ReLangList.class, reported).elements().getFirst();
                assertEquals(id, failure("ActionCanceled", value).executionId());
            } else {
                var cause = failure("ActionCanceled", outcome);
                var wrapper = failure("FunctionFailed", reported);
                assertEquals(cause, wrapper.member("cause"));
                assertEquals(id, wrapper.member("childExecutionId"));
                assertEquals(id, cause.executionId());
                assertNotEquals(cause.id(), wrapper.id());
                wrapper.requireOrigin(root.revision().executionId(), id);
            }
        }
        var inline = failure("ActionCanceled", parent.load().state().terminalResult());
        inline.requireOrigin(root.revision().executionId(), AwaitableTable.stepOperationId(root.revision().executionId(), 0));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void childPanicIsReportedByIdWithoutPanickingParent(String format) throws Exception {
        var code = "fn divide(n: Int) = 42 / n\nawait spawn divide(0)";
        var parent = worker(format, code);
        var id = parent.run(null).state().getAwaitedHandleId();
        var child = parent.findOrCreateChild(id);
        var panic = child.resume(id).state().header().getPanic();
        assertFalse(panic.getPanicId().isEmpty());
        var result = worker(format, code).reportChild(id).state();
        assertEquals("FAILED", result.header().getLifecycle());
        var failure = failure("FunctionPanicked", result.terminalResult());
        assertEquals(panic.getPanicId(), failure.member("panicId"));
        assertEquals(id, failure.member("childExecutionId"));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void repeatedNominalArgumentsPreserveSourceValuesInOneIntent(String format) throws Exception {
        var code = """
                type AccountId { n: Int }
                fn pay(sender: AccountId, amount: Float, recipient: AccountId) = sender.n
                let sender = AccountId(1)
                let recipient = AccountId(2)
                let payment = spawn pay(recipient, 1.0, sender)
                await payment
                """;
        var parent = worker(format, code);
        var id = parent.run(null).state().getAwaitedHandleId();
        var commands = store(format, IntegerLimits.defaults()).commands();
        assertEquals(1, commands.size());
        var spawn = assertInstanceOf(Spawn.class, commands.getFirst().command());
        assertEquals(id, spawn.operationId());
        var bound = assertInstanceOf(ReLangList.class, ManagedTransition.decode(spawn.argument())).elements();
        assertEquals(2L, assertInstanceOf(ReLangRecord.class, bound.getFirst()).getField("n"));
        assertEquals(1.0, bound.get(1));
        assertEquals(1L, assertInstanceOf(ReLangRecord.class, bound.getLast()).getField("n"));
        assertEquals(2L, parent.findOrCreateChild(id).resume(id).state().terminalResult());
        assertEquals(2L, parent.reportChild(id).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void closedOwnerArchivesAnOversizedOutcomeWithoutOpeningItsContinuation(String format) throws Exception {
        var code = "fn doubleIt(n: Int) = n * 2\nspawn doubleIt(18446744073709551615)\n7";
        var parent = worker(format, code, bits(64));
        var root = parent.run(null);
        var id = AwaitableTable.stepOperationId(root.revision().executionId(), 0);
        var child = parent.findOrCreateChild(id);
        assertThrows(IntegerLimits.Breach.class, () -> child.resume(id));
        var bigger = child.migrateProfile(generation(child), bits(128));
        var result = bigger.run(bigger.load());
        var late = parent.reportChild(id);
        assertEquals(7L, late.state().terminalResult());
        assertEquals(result.state().terminalResult(), late.state().getAwaitableTable().get(id).getResult());
        var reopened = worker(format, code, bits(64));
        assertEquals(late.revision(), reopened.reportChild(id).revision());
        assertEquals(1, reopened.manifest().getAsJsonArray("archived").size());
        assertEquals(0, reopened.manifest().getAsJsonArray("blockers").size());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void cancellationPreservesRetainedChildEvidence(String format) throws Exception {
        var code = "fn doubleIt(n: Int) = n * 2\nawait spawn doubleIt(18446744073709551615)";
        var parent = worker(format, code, bits(64));
        var root = parent.run(null);
        var id = root.state().getAwaitedHandleId();
        var child = parent.findOrCreateChild(id);
        assertThrows(IntegerLimits.Breach.class, () -> child.resume(id));
        var bigger = child.migrateProfile(generation(child), bits(128));
        var result = bigger.run(bigger.load());
        assertThrows(IntegerLimits.Breach.class, () -> parent.reportChild(id));
        assertEquals("Retained", parent.describe(root.revision().executionId()).sourceOperation(id).orElseThrow().outcome());
        var closed = worker(format, code, bits(64)).cancel();
        assertEquals("CANCELED", closed.state().header().getLifecycle());
        assertEquals(result.state().terminalResult(), parent.load().state().getAwaitableTable().get(id).getResult());
        assertEquals(1, parent.manifest().getAsJsonArray("archived").size());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void closingRaceConsumesBothRetainedChildrenAtTheFirstWinner(String format) throws Exception {
        closingRace(format, false);
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void closingRaceSupersedesTimerBehindRetainedReports(String format) throws Exception {
        closingRace(format, true);
    }

    private void closingRace(String format, boolean withTimer) throws Exception {
        var code = """
                fn doubleIt(n: Int) = n * 2
                let a = spawn doubleIt(18446744073709551615)
                let b = spawn doubleIt(18446744073709551614)
                await (a or b%s)
                """.formatted(withTimer ? " or timer(1h)" : "");
        var parent = worker(format, code, bits(64));
        var root = parent.run(null);
        var ids = root.state().getAwaitableTable().getAll().values().stream()
                .filter(h -> h.operation().kind() == Operation.Kind.SPAWN).map(AwaitableHandle::getId).toList();
        assertEquals(2, ids.size());
        for (var id : ids) {
            var child = parent.findOrCreateChild(id);
            assertThrows(IntegerLimits.Breach.class, () -> child.resume(id));
            var bigger = child.migrateProfile(generation(child), bits(128));
            bigger.run(bigger.load());
            assertThrows(IntegerLimits.Breach.class, () -> parent.reportChild(id));
        }
        assertEquals(2, parent.manifest().getAsJsonArray("blockers").size());
        if (withTimer) {
            time.addAndGet(3_600_000);
            parent.fireTimers();
            assertEquals(3, parent.manifest().getAsJsonArray("inputs").size());
        }
        var migrated = parent.migrateProfile(generation(parent), bits(128));
        var closed = migrated.reportChild(ids.getFirst());
        assertEquals("COMPLETED", closed.state().header().getLifecycle());
        var reopened = worker(format, code, bits(128));
        var graph = reopened.load().state().getAwaitableTable();
        assertEquals(ids.getFirst(), graph.get(root.state().getAwaitedHandleId()).operation().winner());
        for (var id : ids) {
            assertEquals(reopened.child(id).load().state().terminalResult(), graph.get(id).getResult());
            assertEquals(closed.revision(), reopened.reportChild(id).revision());
        }
        var events = reopened.manifest().getAsJsonArray("inputs");
        assertEquals(withTimer ? 3 : 2, events.size());
        for (int i = 0; i < 2; i++) assertEquals("consumed", events.get(i).getAsJsonObject().get("state").getAsString());
        if (withTimer) assertEquals("superseded", events.get(2).getAsJsonObject().get("rejection").getAsString());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void providerReplayPanicPreservesRetainedChildReport(String format) throws Exception {
        var code = """
                fn doubleIt(n: Int) = n * 2
                let child = spawn doubleIt(18446744073709551615)
                let value: Int = await request("echo", 1, 1, 1h)
                value / 0
                """;
        var parent = worker(format, code, bits(64));
        var root = parent.run(null);
        var id = AwaitableTable.stepOperationId(root.revision().executionId(), 0);
        var child = parent.findOrCreateChild(id);
        assertThrows(IntegerLimits.Breach.class, () -> child.resume(id));
        var bigger = child.migrateProfile(generation(child), bits(128));
        var outcome = bigger.run(bigger.load()).state().terminalResult();
        var request = root.state().getAwaitedHandleId();
        assertThrows(IntegerLimits.Breach.class, () -> parent.dispatch(request, ignored -> outcome));
        assertThrows(IntegerLimits.Breach.class, () -> parent.reportChild(id));
        var migrated = parent.migrateProfile(generation(parent), bits(128));
        var closed = migrated.run(migrated.load());
        assertTrue(closed.state().header().hasPanic());
        var reopened = worker(format, code, bits(128));
        assertEquals(outcome, reopened.load().state().getAwaitableTable().get(id).getResult());
        assertEquals(closed.revision(), reopened.reportChild(id).revision());
        assertTrue(reopened.describe(root.revision().executionId()).outstanding().isEmpty());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void bindChildProviderFailureToItsParentBeforeCommit(String format) throws Exception {
        var code = "fn child(): Int | Failure = await request(\"echo\", 42, 1, 1h)\nawait spawn child()";
        var parent = worker(format, code);
        var root = parent.run(null);
        var id = root.state().getAwaitedHandleId();
        var child = parent.findOrCreateChild(id);
        var request = child.resume(id).state().getAwaitedHandleId();
        var done = child.dispatch(request, ignored -> ReLangFailure.host(id, request, 1000, "echo", "offline"));
        var cause = failure("ActionFailed", done.state().terminalResult());
        cause.requireParent(root.revision().executionId());
        var wrapper = failure("FunctionFailed", parent.reportChild(id).state().terminalResult());
        assertEquals(cause, wrapper.member("cause"));
    }
}
