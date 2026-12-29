package com.relang.nodes;

import com.relang.module.ModuleBundle;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WorkerQuotaTest {
    @TempDir Path temp;

    private static final String TWO_REQUESTS = """
            let a = request("a", 3, 1, 1h);
            let b = request("b", 7, 1, 1h);
            await a;
            await b;
            """;

    public static final class InterruptedWorker {
        public static void main(String[] args) throws Exception {
            boolean retaining = args[2].equals("after-block");
            var profile = IntegerLimits.defaults();
            if (retaining) profile = profile.toBuilder().setMagnitudeBits(3).build();
            var store = new CheckpointStore(Path.of(args[0], "state"), args[1], phase -> {
                if (phase.equals(args[2])) Runtime.getRuntime().halt(86);
            }, profile);
            var host = worker(store, TWO_REQUESTS);
            if (retaining) {
                var ids = java.util.List.copyOf(host.load().state().getAwaitableTable().getAll().keySet());
                host.dispatch(ids.getLast(), req -> 32L);
            } else {
                host.run(host.load());
            }
            throw new AssertionError("Crash boundary not reached");
        }
    }

    private CheckpointStore store(String format, IntegerProfile profile) {
        return new CheckpointStore(temp.resolve("state"), format, ignored -> {}, profile);
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void independentOversizedReceiptsSurviveRestartAndReplayInOrder(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var store = store(format, profile);
        var code = TWO_REQUESTS;
        var host = worker(store, code);
        var start = host.run(null);
        var ids = java.util.List.copyOf(start.state().getAwaitableTable().getAll().keySet());
        assertThrows(IntegerLimits.Breach.class, () -> host.dispatch(ids.getFirst(), req -> 8L));
        GoldenRecoveryTest.run(InterruptedWorker.class, temp, format, "after-block", 86);
        var reopened = store(format, profile);
        var manifest = reopened.manifest();
        assertEquals(2, manifest.getAsJsonArray("blockers").size());
        var description = worker(reopened, code).describe(start.revision().executionId());
        assertFalse(description.blockers().contains("OutcomeUnknown"));
        assertEquals(2, description.blockerDetails().size());
        assertTrue(description.outstanding().stream().allMatch(work -> work.outcome().equals("Retained")));
        for (int i = 0; i < 2; i++) {
            var detail = description.blockerDetails().get(i);
            assertEquals(manifest.getAsJsonArray("blockers").get(i).getAsJsonObject().get("id").getAsString(), detail.id());
            assertEquals(ids.get(i), detail.operationId());
            assertEquals("ResourceLimit", detail.reason());
            assertEquals("bits", detail.diagnostic().getKind());
            assertEquals(3L, detail.diagnostic().getBound());
            assertEquals("reply", detail.diagnostic().getLocation());
            assertEquals("retain", detail.diagnostic().getDisposition());
        }
        for (var item : manifest.getAsJsonArray("blockers")) {
            assertEquals("ResourceLimit", item.getAsJsonObject().get("reason").getAsString());
        }
        for (var id : ids) {
            assertTrue(reopened.read().state().getAwaitableTable().get(id).isPending());
            assertThrows(IllegalStateException.class, () -> host.dispatch(id, req -> fail("resent")));
        }
        var generation = manifest.get("generation").getAsLong();
        var execution = start.revision().executionId();
        assertThrows(IntegerLimits.Breach.class, () -> reopened.migrateProfile(execution,
                generation, profile.toBuilder().setMagnitudeBits(4).build()));
        assertEquals(manifest, reopened.manifest());
        reopened.migrateProfile(execution, generation, IntegerLimits.defaults());
        var migrated = store(format, IntegerLimits.defaults());
        var repaired = worker(migrated, code);
        assertEquals(2, migrated.manifest().getAsJsonArray("archived").size());
        GoldenRecoveryTest.run(InterruptedWorker.class, temp, format, "after-checkpoint", 86);
        var first = repaired.load();
        assertEquals(8L, first.state().getAwaitableTable().get(ids.getFirst()).getResult());
        assertEquals(32L, repaired.run(repaired.load()).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void cancellationArchivesEachRetainedOutcomeExactlyOnce(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var store = store(format, profile);
        var code = TWO_REQUESTS;
        var host = worker(store, code);
        var ids = host.run(null).state().getAwaitableTable().getAll().keySet();
        for (var id : ids) {
            assertThrows(IntegerLimits.Breach.class, () -> host.dispatch(id, req -> 8L));
        }
        worker(store(format, profile), code).cancel();
        var restored = store.read();
        assertEquals("CANCELED", restored.state().header().getLifecycle());
        assertEquals(2, store.manifest().getAsJsonArray("archived").size());
        for (var id : ids) {
            var handle = restored.state().getAwaitableTable().get(id);
            assertFalse(handle.operation().uncertain());
            assertEquals(8L, handle.getResult());
            assertTrue(store.acknowledged(restored.revision(), id));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void namedStartRestoresItsOriginalArgumentsAfterMigration(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setSnapshotBytes(1).build();
        var bundle = new ModuleBundle("app", Map.of("app", "fn main(x: Int): Int = x"));
        var store = store(format, profile);
        var id = DurableWorker.start(store, bundle, "app.main", "[7]");
        store.migrateProfile(id, store.manifest().get("generation").getAsLong(), IntegerLimits.defaults());
        var reopened = DurableWorker.open(store(format, IntegerLimits.defaults()), bundle);
        assertThrows(IllegalArgumentException.class, () -> reopened.resume("other"));
        var restored = format.equals("protobuf") ? reopened.resume(id) : reopened.run(null);
        assertEquals(id, restored.revision().executionId());
        assertEquals(7L, restored.state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void manualTimerDeliveryCannotReevaluateABlockedInput(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(1).build();
        var store = store(format, profile);
        var host = worker(store, "await timer(0ms); let n = 1; n + 1;");
        var start = host.run(null);
        assertThrows(IntegerLimits.Breach.class, host::fireTimers);
        var blocked = store.manifest();
        assertEquals(start.revision(), host.fireTimers().revision());
        assertEquals(start.revision(), host.fireTimer(start.state().getAwaitedHandleId()).revision());
        assertEquals(blocked, store.manifest());
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void queuedRequestDeadlineSurvivesCompletionWithItsOriginalFiringTime(String format) throws Exception {
        var clock = new java.util.concurrent.atomic.AtomicLong(1000);
        var source = Source.create("relang", "request(\"a\", 1, 1, 100ms); await timer(0ms); 1 + 1;");
        var limited = IntegerLimits.defaults().toBuilder().setMagnitudeBits(1).build();
        var store = store(format, limited);
        var host = new DurableWorker(store, source, "v1", clock::get, ignored -> {});
        var start = host.run(null);
        assertThrows(IntegerLimits.Breach.class, host::fireTimers);
        clock.set(1111);
        host.fireTimers();
        var manifest = store.manifest();
        var tick = manifest.getAsJsonArray("inputs").get(1).getAsJsonObject();
        assertEquals(1111, tick.get("acceptedAt").getAsLong());
        store.migrateProfile(start.revision().executionId(), manifest.get("generation").getAsLong(), IntegerLimits.defaults());

        var migrated = store(format, IntegerLimits.defaults());
        var repaired = new DurableWorker(migrated, source, "v1", clock::get, ignored -> {});
        var completed = repaired.run(repaired.load());
        assertEquals(2L, completed.state().terminalResult());
        assertEquals(tick, migrated.manifest().getAsJsonArray("inputs").get(1));

        clock.set(5000);
        var reopened = new DurableWorker(store(format, IntegerLimits.defaults()), source, "v1", clock::get, ignored -> {});
        var result = reopened.fireTimers();
        assertEquals("COMPLETED", result.state().header().getLifecycle());
        assertEquals(2L, result.state().terminalResult());
        var id = tick.get("operationId").getAsString();
        var handle = result.state().getAwaitableTable().get(id);
        assertEquals(1111, handle.resolvedAt());
        assertEquals("ActionTimedOut", assertInstanceOf(ReLangFailure.class, handle.getResult()).getMessage());
        var finalManifest = migrated.manifest();
        var inputs = finalManifest.getAsJsonArray("inputs");
        assertEquals(2, inputs.size());
        tick.addProperty("state", "consumed");
        assertEquals(tick, inputs.get(1));
        assertEquals(1, finalManifest.getAsJsonArray("ledger").asList().stream()
                .map(item -> item.getAsJsonObject()).filter(entry -> entry.get("kind").getAsString().equals("terminal")
                        && entry.get("operationId").getAsString().equals(id)).count());
        assertEquals(result.revision(), reopened.fireTimers().revision());
    }

    private static DurableWorker worker(CheckpointStore store, String code) {
        return new DurableWorker(store, Source.create("relang", code), "v1", () -> 1000, ignored -> {});
    }

    @org.junit.jupiter.api.Test
    void defaultProfileRejectsAnOversizedLiteralEvenInSkippedCode() {
        var store = store("protobuf", IntegerLimits.defaults());
        String token = "0".repeat(1 + Math.toIntExact(IntegerLimits.defaults().getNumericInputBytes()));
        var host = worker(store, "if false { " + token + " } else { 42 };");
        var failure = assertThrows(IntegerLimits.Breach.class, () -> host.run(null));
        assertEquals("input", failure.diagnostic().getKind());
        assertFalse(java.nio.file.Files.exists(temp.resolve("state.inbox")));
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void siblingCancellationRemainsASiblingDecisionAfterPanic(String format) throws Exception {
        var store = store(format, IntegerLimits.defaults());
        var host = worker(store, """
                let a = request("a", 3, 1, 1h);
                await (a or timer(0ms));
                await timer(0ms);
                let n = 0;
                1 / n;
                """);
        var next = host.run(host.run(null));
        var cancel = store.manifest().getAsJsonArray("ledger").get(0).getAsJsonObject();
        assertEquals("cancel", cancel.get("kind").getAsString());
        var digest = cancel.getAsJsonObject("body").get("sha256").getAsString();
        assertEquals("sibling", java.nio.file.Files.readString(temp.resolve("state.blobs").resolve(digest)));
        assertEquals("PANICKED", host.run(next).state().header().getLifecycle());
        assertEquals(cancel, store.manifest().getAsJsonArray("ledger").get(0));
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void blockedNamedStartCanReopenAndCancel(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setSnapshotBytes(1).build();
        var bundle = new ModuleBundle("app", Map.of("app", "fn main(x: Int): Int = x"));
        var id = DurableWorker.start(store(format, profile), bundle, "app.main", "[7]");
        var reopened = DurableWorker.open(store(format, profile), bundle);
        assertEquals("Suspended", reopened.describe(id).state());
        assertEquals(0, reopened.describe(id).revision());
        assertThrows(IllegalArgumentException.class, () -> reopened.cancel("other"));
        var saved = reopened.cancel(id);
        assertEquals("CANCELED", saved.state().header().getLifecycle());
        assertEquals(saved.revision(), DurableWorker.open(store(format, profile), bundle).resume(id).revision());
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void completedOwnerPreservesLateOversizedOutcome(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setSnapshotBytes(8192).build();
        var store = store(format, profile);
        var code = "request(\"echo\", 7, 1, 1h); 42;";
        var host = worker(store, code);
        var start = host.run(null);
        var id = start.state().getAwaitableTable().getAll().keySet().iterator().next();
        var sent = host.beginPoll(start, id);
        var attempt = sent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var checkpoint = store.manifest().get("checkpoint");
        var result = "y".repeat(9000);
        var proof = "x".repeat(9000);
        host.confirm(id, attempt, result, proof);
        var reopened = worker(store(format, profile), code);
        var state = reopened.load().state();
        assertEquals(42L, state.terminalResult());
        var handle = state.getAwaitableTable().get(id);
        assertEquals(result, handle.getResult());
        assertEquals(proof, handle.operation().attempts().getFirst().evidence());
        assertFalse(handle.operation().uncertain());
        assertEquals(checkpoint, store.manifest().get("checkpoint"));
        assertThrows(IllegalStateException.class, () -> reopened.dispatch(id, req -> fail("resent")));
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void cancellationCommitsRetainedReceiptAndMigrationChecksTheActualMagnitude(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var store = store(format, profile);
        var code = "await request(\"echo\", 7, 1, 1h);";
        var host = worker(store, code);
        var start = host.run(null);
        var id = start.state().getAwaitedHandleId();
        var sent = host.beginPoll(start, id);
        var attempt = sent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        assertThrows(IntegerLimits.Breach.class, () -> host.confirm(id, attempt, 32L, "ok"));
        var blocked = store.manifest();
        assertEquals(sent.revision(), host.confirm(id, attempt, 32L, "ok").revision());
        assertEquals(blocked, store.manifest());
        assertThrows(IntegerLimits.Breach.class, () -> store.migrateProfile(start.revision().executionId(),
                blocked.get("generation").getAsLong(), profile.toBuilder().setMagnitudeBits(4).build()));
        assertEquals(blocked, store.manifest());
        var canceled = host.cancel();
        var restored = worker(store(format, profile), code).load();
        var handle = restored.state().getAwaitableTable().get(id);
        assertEquals(canceled.revision(), restored.revision());
        assertFalse(handle.operation().uncertain());
        assertEquals("ok", handle.operation().attempts().getFirst().evidence());
        assertTrue(store.acknowledged(canceled.revision(), id));
        assertEquals("CANCELED", restored.state().header().getLifecycle());
        assertFalse(store.manifest().getAsJsonArray("archived").isEmpty());
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void laterAttemptCannotReorderLedgerOrChangeAnEarlierInput(String format) throws Exception {
        var store = store(format, IntegerLimits.defaults());
        var host = worker(store, """
                let a = request("a", 3, 1, 1h);
                let b = request("b", 7, 1, 1h);
                await b;
                await a;
                """);
        var start = host.run(null);
        var ids = java.util.List.copyOf(start.state().getAwaitableTable().getAll().keySet());
        var sent = host.beginPoll(start, ids.getLast());
        var attempt = sent.state().getAwaitableTable().get(ids.getLast()).operation().attempts().getFirst().id();
        var waiting = host.confirm(ids.getLast(), attempt, 7L, "ok");
        var prior = store.manifest();
        host.beginPoll(waiting, ids.getFirst());
        var manifest = store.manifest();
        assertEquals(prior.get("inputs"), manifest.get("inputs"));
        var ledger = prior.getAsJsonArray("ledger");
        for (int i = 0; i < ledger.size(); i++) assertEquals(ledger.get(i), manifest.getAsJsonArray("ledger").get(i));
    }
}
