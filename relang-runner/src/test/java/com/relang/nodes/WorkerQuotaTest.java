package com.relang.nodes;

import com.google.gson.JsonParser;
import com.relang.execution.ExecutionProtocol.Envelope;
import com.relang.execution.ExecutionProtocol.TimerFired;
import com.relang.module.ModuleBundle;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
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
            boolean fitting = args[2].equals("fitting");
            String boundary = fitting ? "after-admit" : args[2];
            boolean retaining = !boundary.equals("after-checkpoint");
            var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(retaining ? 3 : 4).build();
            var store = new CheckpointStore(Path.of(args[0], "state"), args[1], phase -> {
                if (phase.equals(boundary)) Runtime.getRuntime().halt(86);
            }, profile);
            var host = worker(store, TWO_REQUESTS);
            if (retaining) {
                var ids = java.util.List.copyOf(host.load().state().getAwaitableTable().getAll().keySet());
                if (fitting) {
                    var first = host.load().state().getAwaitableTable().get(ids.getFirst());
                    host.confirm(ids.getFirst(), first.operation().attempts().getFirst().id(), 7L, "ok");
                } else {
                    host.dispatch(boundary.equals("after-admit") ? ids.getFirst() : ids.getLast(), req -> 32L);
                }
            } else {
                host.run(host.load());
            }
            throw new AssertionError("Crash boundary not reached");
        }
    }

    private CheckpointStore store(String format, IntegerProfile profile) {
        return new CheckpointStore(temp.resolve("state"), format, ignored -> {}, profile);
    }

    private static java.util.List<String> traceBlockers(String line) {
        return JsonParser.parseString(line).getAsJsonObject().getAsJsonArray("blockers").asList()
                .stream().map(reason -> reason.getAsString()).toList();
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void redeliveringBlockedTimerPreservesTheAdmission(String format) throws Exception {
        var store = store(format, IntegerLimits.defaults().toBuilder().setMagnitudeBits(8).build());
        var records = new ArrayList<String>();
        var host = worker(store, "await timer(0ms); 256.0 as? Int;").withTrace(records::add);
        var root = host.run(null);
        var id = root.revision().executionId();
        var timer = new TimerFired(root.state().getAwaitedHandleId(), 1001);
        var event = new Envelope(id, "original", 1001, timer);
        assertThrows(IntegerLimits.Breach.class, () -> host.deliver("p", 1001, event));
        var held = store.manifest();
        var blocked = JsonParser.parseString(records.getLast()).getAsJsonObject();
        assertEquals("blocked", blocked.get("phase").getAsString());
        assertEquals(root.revision(), host.deliver("p", 2000, new Envelope(id, "original", 2000, timer)).revision());
        assertEquals(held, store.manifest());
        assertEquals(3, records.size());
        blocked.addProperty("phase", "duplicate");
        blocked.remove("timestamp");
        assertEquals(blocked, JsonParser.parseString(records.getLast()));
    }

    @ParameterizedTest @CsvSource({"protobuf,true", "protobuf,false", "json,true", "json,false"})
    void tracesRetainedLimitWithoutCommittingSpeculativeCommands(String format, boolean timer) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(8).build();
        var store = store(format, profile);
        var code = (timer ? "await timer(0ms); " : "") + "request(\"speculative\", 1, 1, 1h); 256.0 as? Int;";
        var records = new ArrayList<String>();
        var host = worker(store, code).withTrace(records::add);
        var root = timer ? host.run(null) : null;
        records.clear();
        assertThrows(IntegerLimits.Breach.class, () -> host.run(root));
        assertEquals(1, records.size());
        var blocked = JsonParser.parseString(records.getFirst()).getAsJsonObject();
        var id = blocked.get("executionId").getAsString();
        assertEquals("blocked", blocked.get("phase").getAsString());
        assertEquals(timer ? "TimerFired" : "Start", blocked.get("event").getAsString());
        assertEquals(timer ? 1 : 0, blocked.get("revision").getAsLong());
        assertEquals("Suspended", blocked.get("state").getAsString());
        assertTrue(blocked.getAsJsonArray("commands").isEmpty());
        assertTrue(traceBlockers(records.getFirst()).contains("ResourceLimit"));
        assertEquals(host.describe(id).blockers(), traceBlockers(records.getFirst()));
        if (timer) {
            assertEquals(root.state().getAwaitedHandleId(), blocked.get("operationId").getAsString());
            assertEquals(root.revision(), host.resume(id).revision());
        } else {
            assertThrows(IllegalStateException.class, () -> host.run(null));
        }
        assertEquals(2, records.size());
        blocked.addProperty("phase", "idle");
        assertEquals(blocked, JsonParser.parseString(records.getLast()));
    }

    @ParameterizedTest @CsvSource({"protobuf,true", "protobuf,false", "json,true", "json,false"})
    void laterBreachDoesNotHoldEarlierValidReceipt(String format, boolean manualHold) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var host = worker(store(format, profile), TWO_REQUESTS);
        var root = host.run(null);
        var ids = java.util.List.copyOf(root.state().getAwaitableTable().getAll().keySet());
        var sent = host.beginPoll(root, ids.getFirst());
        var attempt = sent.state().getAwaitableTable().get(ids.getFirst()).operation().attempts().getFirst().id();
        if (manualHold) host.suspend(root.revision().executionId(), DurableWorker.HostBlocker.ResourceLimit);
        GoldenRecoveryTest.run(InterruptedWorker.class, temp, format, "fitting", 86);

        var reopened = store(format, profile);
        var recovered = worker(reopened, TWO_REQUESTS);
        assertThrows(IntegerLimits.Breach.class, () -> recovered.dispatch(ids.getLast(), req -> 32L));
        var prior = recovered.load();
        var last = ids.getLast();
        var second = prior.state().getAwaitableTable().get(last).operation().attempts().getFirst().id();
        var held = reopened.manifest();
        var duplicates = new ArrayList<String>();
        var observer = recovered.withTrace(duplicates::add);
        assertEquals(prior.revision(), observer.confirm(last, second, 32L, "provider response").revision());
        assertEquals(1, duplicates.size());
        var duplicate = JsonParser.parseString(duplicates.getFirst()).getAsJsonObject();
        assertEquals("duplicate", duplicate.get("phase").getAsString());
        assertEquals(last, duplicate.get("operationId").getAsString());
        assertTrue(duplicate.getAsJsonArray("commands").isEmpty());
        assertEquals(observer.describe(root.revision().executionId()).blockers(), traceBlockers(duplicates.getFirst()));
        assertThrows(IllegalStateException.class, () -> recovered.confirm(last, second, 32L, "other"));
        assertThrows(IllegalStateException.class, () -> recovered.confirm(last, second, 7L, "provider response"));
        assertThrows(IllegalStateException.class, () ->
                recovered.invalidate(last, new DurableWorker.Invalidation(second, "fenced", true, true)));
        assertEquals(held, reopened.manifest());
        var trace = new ArrayList<String>();
        var traced = recovered.withTrace(trace::add);
        var settled = traced.run(recovered.load());
        var expected = recovered.describe(root.revision().executionId());
        assertTrue(expected.blockers().contains("ResourceLimit"));
        assertFalse(expected.blockers().contains("OutcomeUnknown"));
        assertEquals(expected.blockers(), traceBlockers(trace.getLast()));
        // The same receipt has moved to the front of the queue.
        assertEquals(settled.revision(), observer.confirm(last, second, 32L, "provider response").revision());
        assertEquals(2, duplicates.size());
        var promoted = JsonParser.parseString(duplicates.getLast()).getAsJsonObject();
        assertEquals("duplicate", promoted.get("phase").getAsString());
        assertEquals(duplicate.get("eventId"), promoted.get("eventId"));
        assertFalse(promoted.has("timestamp"));
        assertEquals(7L, settled.state().getAwaitableTable().get(ids.getFirst()).getResult());
        assertEquals(manualHold, settled.state().hostBlocked());
        assertEquals(ids.getFirst(), settled.state().getAwaitedHandleId());
        assertTrue(settled.state().getAwaitableTable().get(ids.getLast()).isPending());
        assertEquals(settled.revision(), recovered.confirm(ids.getFirst(), attempt, 7L, "ok").revision());
        recovered.acknowledge(ids.getFirst(), req -> fail("resent"));
        assertTrue(reopened.acknowledged(settled.revision(), ids.getFirst()));
        assertEquals(settled.revision(), traced.run(settled).revision());
        assertEquals(2, trace.size());
        assertEquals(expected.blockers(), traceBlockers(trace.getLast()));
        recovered.cancel();
        var canceled = recovered.load();
        assertEquals(32L, canceled.state().getAwaitableTable().get(ids.getLast()).getResult());
        for (var id : ids) assertTrue(reopened.acknowledged(canceled.revision(), id));
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void staleSignalMatchPromotesRetainedReplyAcrossCrash(String format) throws Exception {
        var script = """
                signal Go { n: Int }
                let b = request("b", 7, 1, 1h);
                let c = request("c", 3, 1, 1h);
                await (receive<Go>() or c);
                await b;
                """;
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var store = store(format, profile);
        var host = worker(store, script);
        var root = host.run(null);
        var execution = root.revision().executionId();
        var ids = java.util.List.copyOf(root.state().getAwaitableTable().getAll().keySet());
        var queued = host.signal("A", "Go", new ReLangRecord("Go", Map.of("n", 7L)));
        var interrupted = new CheckpointStore(temp.resolve("state"), format, phase -> {
            if (phase.equals("after-admit")) throw new IllegalStateException("interrupted");
        }, profile);
        assertEquals("interrupted", assertThrows(IllegalStateException.class,
                () -> worker(interrupted, script).run(queued)).getMessage());
        host.suspend(execution, DurableWorker.HostBlocker.ResourceLimit);
        assertThrows(IntegerLimits.Breach.class, () -> host.dispatch(ids.getFirst(), req -> 32L));
        var pending = store.manifest().getAsJsonArray("inputs").get(2);
        var checkpoints = new java.util.concurrent.atomic.AtomicInteger();
        var race = new CheckpointStore(temp.resolve("state"), format, phase -> {
            if (phase.equals("after-checkpoint") && checkpoints.incrementAndGet() == 2) {
                throw new IllegalStateException("interrupted");
            }
        }, profile);
        assertEquals("interrupted", assertThrows(IllegalStateException.class,
                () -> worker(race, script).dispatch(ids.get(1), req -> 7L)).getMessage());

        var reopened = store(format, profile);
        var manifest = reopened.manifest();
        var inputs = manifest.getAsJsonArray("inputs");
        assertEquals("buffered", inputs.get(0).getAsJsonObject().get("state").getAsString());
        assertEquals("rejected", inputs.get(1).getAsJsonObject().get("state").getAsString());
        assertEquals(pending, inputs.get(2));
        assertEquals(2, manifest.getAsJsonArray("blockers").size());
        var successor = IntegerLimits.defaults().toBuilder().setSnapshotBytes(profile.getSnapshotBytes() + 1).build();
        reopened.migrateProfile(execution, manifest.get("generation").getAsLong(), successor);
        var repaired = worker(store(format, successor), script);
        var result = repaired.run(repaired.load());
        assertEquals(32L, result.state().terminalResult());
        assertEquals("", result.state().getAwaitableTable().signals().getFirst().consumedBy());
    }

    @ParameterizedTest @CsvSource({"protobuf,true", "protobuf,false", "json,true", "json,false"})
    void obsoleteMeasuredScheduleDoesNotStrandItsBlocker(String format, boolean signal) throws Exception {
        var script = """
                signal Go { n: Int }
                let c = request("c", 3, 1, 1h);
                await (%s or c);
                let n = 7; n + 1;
                """.formatted(signal ? "receive<Go>()" : "timer(0ms)");
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var store = store(format, profile);
        var host = worker(store, script);
        var root = host.run(null);
        var id = root.state().getAwaitableTable().getAll().keySet().iterator().next();
        if (signal) host.signal("A", "Go", new ReLangRecord("Go", Map.of("n", 7L)));
        assertThrows(IntegerLimits.Breach.class, () -> host.run(host.load()));
        host.dispatch(id, req -> 7L);
        var held = host.load();
        assertEquals(held.revision(), host.run(held).revision());
        var manifest = store.manifest();
        assertEquals(1, manifest.getAsJsonArray("blockers").size());
        store.migrateProfile(root.revision().executionId(), manifest.get("generation").getAsLong(), IntegerLimits.defaults());
        var repaired = worker(store(format, IntegerLimits.defaults()), script);
        var result = repaired.run(repaired.load());
        assertEquals(8L, result.state().terminalResult());
    }

    @ParameterizedTest @CsvSource({"protobuf,true", "protobuf,false", "json,true", "json,false"})
    void laterBreachDoesNotHoldEarlierTimer(String format, boolean cancel) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var script = "let a = request(\"a\", 3, 1, 1h); await timer(0ms); await a;";
        var host = worker(store(format, profile), script);
        var root = host.run(null);
        var timer = root.state().getAwaitedHandleId();
        var request = root.state().getAwaitableTable().getAll().keySet().iterator().next();
        host.suspend(root.revision().executionId(), DurableWorker.HostBlocker.ResourceLimit);
        var interrupted = new CheckpointStore(temp.resolve("state"), format, phase -> {
            if (phase.equals("after-admit")) throw new IllegalStateException("interrupted");
        }, profile);
        assertEquals("interrupted", assertThrows(IllegalStateException.class,
                () -> worker(interrupted, script).fireTimers()).getMessage());
        var recovered = worker(store(format, profile), script);
        assertThrows(IntegerLimits.Breach.class, () -> recovered.dispatch(request, req -> 32L));
        if (cancel) {
            var canceled = recovered.cancel();
            assertEquals("CANCELED", canceled.state().header().getLifecycle());
            assertEquals(32L, canceled.state().getAwaitableTable().get(request).getResult());
            assertTrue(store(format, profile).acknowledged(canceled.revision(), request));
            return;
        }
        var fired = recovered.fireTimer(timer);
        assertFalse(fired.state().getAwaitableTable().get(timer).isPending());
        assertTrue(fired.state().getAwaitableTable().get(request).isPending());
        assertEquals(timer, fired.state().getAwaitedHandleId());
        assertEquals(fired.revision(), recovered.run(fired).revision());
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void earlierOversizedReceiptGetsItsOwnBlockerAfterRestart(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var host = worker(store(format, profile), TWO_REQUESTS);
        var root = host.run(null);
        var ids = java.util.List.copyOf(root.state().getAwaitableTable().getAll().keySet());
        host.suspend(root.revision().executionId(), DurableWorker.HostBlocker.ResourceLimit);
        GoldenRecoveryTest.run(InterruptedWorker.class, temp, format, "after-admit", 86);
        var reopened = store(format, profile);
        var recovered = worker(reopened, TWO_REQUESTS);
        assertThrows(IntegerLimits.Breach.class, () -> recovered.dispatch(ids.getLast(), req -> 32L));
        assertThrows(IntegerLimits.Breach.class, () -> recovered.run(recovered.load()));
        var measured = reopened.manifest();
        assertEquals(3, measured.getAsJsonArray("blockers").size());
        var held = recovered.run(recovered.load());
        assertEquals(measured, reopened.manifest());
        for (var id : ids) assertTrue(held.state().getAwaitableTable().get(id).isPending());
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
        var partial = profile.toBuilder().setMagnitudeBits(4).build();
        reopened.migrateProfile(execution, generation, partial);
        var middle = store(format, partial);
        var blocked = middle.manifest();
        assertEquals(manifest.get("inputs"), blocked.get("inputs"));
        assertEquals(1, blocked.getAsJsonArray("archived").size());
        assertEquals(manifest.getAsJsonArray("blockers").get(0), blocked.getAsJsonArray("archived").get(0));
        assertEquals(1, blocked.getAsJsonArray("blockers").size());
        var remaining = blocked.getAsJsonArray("blockers").get(0).getAsJsonObject();
        assertEquals(ids.getLast(), remaining.get("operationId").getAsString());
        assertEquals(4, remaining.getAsJsonObject("diagnostic").get("bound").getAsLong());
        var stillBlocked = worker(middle, code);
        GoldenRecoveryTest.run(InterruptedWorker.class, temp, format, "after-checkpoint", 86);
        var first = stillBlocked.load();
        assertEquals(8L, first.state().getAwaitableTable().get(ids.getFirst()).getResult());
        assertTrue(first.state().getAwaitableTable().get(ids.getLast()).isPending());
        assertEquals(ids.getFirst(), first.state().getAwaitedHandleId(), "guest must remain suspended");
        assertEquals(first.revision(), stillBlocked.run(first).revision());
        var promoted = middle.manifest();
        assertEquals(blocked.get("blockers"), promoted.get("blockers"));
        middle.migrateProfile(execution, promoted.get("generation").getAsLong(), IntegerLimits.defaults());
        var migrated = store(format, IntegerLimits.defaults());
        var repaired = worker(migrated, code);
        assertEquals(2, migrated.manifest().getAsJsonArray("archived").size());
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

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void oversizedReceiptInterruptedUnderManualHoldIsMeasuredOnce(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var host = worker(store(format, profile), TWO_REQUESTS);
        var root = host.run(null);
        var execution = root.revision().executionId();
        host.suspend(execution, DurableWorker.HostBlocker.ResourceLimit);
        GoldenRecoveryTest.run(InterruptedWorker.class, temp, format, "after-admit", 86);
        var reopened = store(format, profile);
        var recovered = worker(reopened, TWO_REQUESTS);
        var before = recovered.load();
        assertThrows(IntegerLimits.Breach.class, () -> recovered.run(before));
        var blocked = reopened.manifest();
        assertEquals(2, recovered.describe(execution).blockerDetails().size());
        assertEquals(before.revision(), recovered.run(recovered.load()).revision());
        assertEquals(blocked, reopened.manifest());
        assertTrue(recovered.load().state().getAwaitableTable().get(root.state().getAwaitedHandleId()).isPending());
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void snapshotMigrationRechecksReceiptAdmittedImmediatelyBeforeCrash(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var host = worker(store(format, profile), TWO_REQUESTS);
        var root = host.run(null);
        var execution = root.revision().executionId();
        var id = root.state().getAwaitedHandleId();
        host.suspend(execution, DurableWorker.HostBlocker.ResourceLimit);
        GoldenRecoveryTest.run(InterruptedWorker.class, temp, format, "after-admit", 86);

        var reopened = store(format, profile);
        var recovered = worker(reopened, TWO_REQUESTS);
        var before = reopened.manifest();
        assertEquals(1, before.getAsJsonArray("blockers").size());
        assertEquals("snapshot", recovered.describe(execution).blockerDetails().getFirst().diagnostic().getKind());
        // Migrate before any recovery attempt measures the admitted value.
        var snapshotOnly = profile.toBuilder().setSnapshotBytes(profile.getSnapshotBytes() + 1).build();
        reopened.migrateProfile(execution, before.get("generation").getAsLong(), snapshotOnly);

        var migrated = store(format, snapshotOnly);
        var blocked = worker(migrated, TWO_REQUESTS);
        var after = migrated.manifest();
        assertEquals(before.get("blockers"), after.get("archived"));
        assertEquals(before.get("inputs"), after.get("inputs"));
        var details = blocked.describe(execution).blockerDetails();
        assertEquals(1, details.size());
        var limit = details.getFirst();
        assertEquals(id, limit.operationId());
        assertEquals(after.getAsJsonArray("inputs").get(0).getAsJsonObject().get("deliveryId").getAsString(), limit.deliveryId());
        assertEquals("bits", limit.diagnostic().getKind());
        assertEquals(3L, limit.diagnostic().getBound());
        assertEquals("retain", limit.diagnostic().getDisposition());
        assertEquals(blocked.load().revision(), blocked.run(blocked.load()).revision());
        assertEquals(after, migrated.manifest());

        var sufficient = snapshotOnly.toBuilder().setMagnitudeBits(6).build();
        migrated.migrateProfile(execution, after.get("generation").getAsLong(), sufficient);
        var repaired = worker(store(format, sufficient), TWO_REQUESTS);
        var waiting = repaired.run(repaired.load());
        assertEquals(32L, waiting.state().getAwaitableTable().get(id).getResult());
        assertEquals(7L, repaired.dispatch(waiting.state().getAwaitedHandleId(), DurableWorker.Request::argument)
                .state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void bitsOnlyMigrationPreservesTheHostSnapshotHold(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var store = store(format, profile);
        var host = worker(store, "await request(\"echo\", 7, 1, 1h);");
        var execution = host.run(null).revision().executionId();
        host.suspend(execution, DurableWorker.HostBlocker.ResourceLimit);
        var before = store.manifest();
        var successor = profile.toBuilder().setMagnitudeBits(4).build();
        store.migrateProfile(execution, before.get("generation").getAsLong(), successor);
        var migrated = store(format, successor);
        assertEquals(before.get("blockers"), migrated.manifest().get("blockers"));
        assertTrue(migrated.manifest().getAsJsonArray("archived").isEmpty());
        assertTrue(migrated.read().state().header().getHostBlockersList().contains("ResourceLimit"));
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void remainingHostHoldAllowsAnIndependentOversizedReceipt(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var store = store(format, profile);
        var host = worker(store, TWO_REQUESTS);
        var root = host.run(null);
        var ids = java.util.List.copyOf(root.state().getAwaitableTable().getAll().keySet());
        var execution = root.revision().executionId();
        host.suspend(execution, DurableWorker.HostBlocker.ResourceLimit);
        assertThrows(IntegerLimits.Breach.class, () -> host.dispatch(ids.getFirst(), req -> 8L));
        var successor = profile.toBuilder().setMagnitudeBits(4).build();
        store.migrateProfile(execution, store.manifest().get("generation").getAsLong(), successor);
        var migrated = store(format, successor);
        var reopened = worker(migrated, TWO_REQUESTS);
        assertThrows(IntegerLimits.Breach.class, () -> reopened.dispatch(ids.getLast(), req -> 32L));
        assertEquals(2, migrated.manifest().getAsJsonArray("inputs").size());
        var details = reopened.describe(execution).blockerDetails();
        assertEquals(2, details.size());
        assertTrue(details.stream().anyMatch(b -> ids.getLast().equals(b.operationId()) && b.diagnostic().getBound() == 4));
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void hostLimitDoesNotHideTheRetainedInputDiagnostic(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var store = store(format, profile);
        var script = "await request(\"echo\", 7, 1, 1h);";
        var host = worker(store, script);
        var root = host.run(null);
        var execution = root.revision().executionId();
        var id = root.state().getAwaitedHandleId();
        var sent = host.beginPoll(root, id);
        var attempt = sent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        host.suspend(execution, DurableWorker.HostBlocker.ResourceLimit);
        assertThrows(IntegerLimits.Breach.class, () -> host.confirm(id, attempt, 32L, "ok"));
        var details = host.describe(execution).blockerDetails();
        assertEquals(2, details.size());
        var limit = details.stream().filter(b -> id.equals(b.operationId())).findFirst().orElseThrow();
        assertNotNull(limit.deliveryId());
        assertEquals("bits", limit.diagnostic().getKind());
        var successor = profile.toBuilder().setMagnitudeBits(64).build();
        store.migrateProfile(execution, store.manifest().get("generation").getAsLong(), successor);
        var migrated = store(format, successor);
        var partial = migrated.manifest();
        assertEquals(1, partial.getAsJsonArray("archived").size());
        assertEquals(limit.id(), partial.getAsJsonArray("archived").get(0).getAsJsonObject().get("id").getAsString());
        var held = worker(migrated, script);
        var blockers = held.describe(execution).blockerDetails();
        assertEquals(1, blockers.size());
        assertNull(blockers.getFirst().deliveryId());
        assertEquals("snapshot", blockers.getFirst().diagnostic().getKind());
        assertEquals(profile.getSnapshotBytes(), blockers.getFirst().diagnostic().getBound());
        var settled = held.run(held.load());
        assertEquals(32L, settled.state().getAwaitableTable().get(id).getResult());
        assertTrue(settled.state().hostBlocked());
        assertNull(settled.state().terminalResult());
        assertEquals(partial.get("blockers"), migrated.manifest().get("blockers"));
        assertEquals(settled.revision(), held.run(settled).revision());

        var repaired = successor.toBuilder().setSnapshotBytes(successor.getSnapshotBytes() + 1).build();
        migrated.migrateProfile(execution, migrated.manifest().get("generation").getAsLong(), repaired);
        var released = store(format, repaired);
        assertEquals(2, released.manifest().getAsJsonArray("archived").size());
        assertTrue(released.manifest().getAsJsonArray("blockers").isEmpty());
        var reopened = worker(released, script);
        assertEquals(32L, reopened.run(reopened.load()).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void sendAtExactBudgetKeepsChargedImageAcrossRevisionWidthChange(String format) throws Exception {
        var script = "await request(\"a\", 1, 1, 1h);";
        var probe = temp.resolve("probe");
        var seed = IntegerLimits.defaults().toBuilder().setSnapshotBytes(8192).build();
        worker(new CheckpointStore(probe, format, ignored -> {}, seed), script).run(null);
        var profile = seed.toBuilder().setSnapshotBytes(java.nio.file.Files.size(probe)).build();
        var store = store(format, profile);
        var host = worker(store, script);
        var saved = host.run(null);
        long boundary = format.equals("json") ? 10 : 128;
        while (saved.revision().version() < boundary - 1) {
            saved.state().getAwaitableTable().beginManaged(saved.revision().executionId(), 1000, saved.revision().version());
            saved.state().advanceRevision(false);
            saved = new CheckpointStore.Loaded(store.commit(saved.revision(), saved.state()), saved.state());
        }
        var image = java.nio.file.Files.readAllBytes(temp.resolve("state"));
        assertEquals(profile.getSnapshotBytes(), image.length);
        var id = saved.state().getAwaitedHandleId();
        var sent = host.beginPoll(saved, id);
        assertEquals(boundary, sent.revision().version());
        assertArrayEquals(image, java.nio.file.Files.readAllBytes(temp.resolve("state")));
        var restored = store(format, profile).read();
        assertEquals(sent.revision(), restored.revision());
        assertTrue(restored.state().getAwaitableTable().get(id).operation().uncertain());
        assertThrows(IllegalStateException.class, () -> host.dispatch(id, req -> fail("resent")));
    }

    private static DurableWorker worker(CheckpointStore store, String code) {
        return new DurableWorker(store, Source.create("relang", code), "v1", () -> 1000, ignored -> {});
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void optionalCastPreservesTheMagnitudeDiagnosticAcrossReopen(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(8).build();
        var code = "await timer(0ms); request(\"speculative\", 1, 1, 1h); 256.0 as? Int;";
        var original = store(format, profile);
        var host = worker(original, code);
        var before = host.run(null);
        var commands = original.commands();
        var failure = assertThrows(IntegerLimits.Breach.class, () -> host.run(before));
        var diagnostic = failure.diagnostic();
        assertEquals("bits", diagnostic.getKind());
        assertEquals(8, diagnostic.getBound());
        assertEquals("suspend", diagnostic.getDisposition());
        assertTrue(diagnostic.getLocation().endsWith(":" + code.indexOf("as?")), diagnostic::getLocation);

        var reopened = store(format, profile);
        var recovered = worker(reopened, code);
        var status = recovered.describe(before.revision().executionId());
        assertEquals("Suspended", status.state());
        assertEquals(diagnostic, status.blockerDetails().getFirst().diagnostic());
        assertEquals(before.revision(), recovered.run(recovered.load()).revision());
        assertEquals(commands, reopened.commands());
        assertNull(recovered.load().state().terminalResult());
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
    void explicitCancellationSurvivesPanic(String format) throws Exception {
        var store = store(format, IntegerLimits.defaults());
        var host = worker(store, """
                let a = request("a", 3, 1, 1h);
                await (a or timer(0ms));
                a.cancel();
                await timer(0ms);
                let n = 0;
                1 / n;
                """);
        var next = host.run(host.run(null));
        var cancel = store.manifest().getAsJsonArray("ledger").get(0).getAsJsonObject();
        assertEquals("cancel", cancel.get("kind").getAsString());
        var digest = cancel.getAsJsonObject("body").get("sha256").getAsString();
        assertEquals("requested", java.nio.file.Files.readString(temp.resolve("state.blobs").resolve(digest)));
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
        var partial = profile.toBuilder().setMagnitudeBits(4).build();
        store.migrateProfile(start.revision().executionId(), blocked.get("generation").getAsLong(), partial);
        var migrated = store(format, partial);
        assertEquals(4, migrated.manifest().getAsJsonArray("blockers").get(0).getAsJsonObject()
                .getAsJsonObject("diagnostic").get("bound").getAsLong());
        var canceled = worker(migrated, code).cancel();
        var restored = worker(store(format, partial), code).load();
        var handle = restored.state().getAwaitableTable().get(id);
        assertEquals(canceled.revision(), restored.revision());
        assertFalse(handle.operation().uncertain());
        assertEquals("ok", handle.operation().attempts().getFirst().evidence());
        assertTrue(migrated.acknowledged(canceled.revision(), id));
        assertEquals("CANCELED", restored.state().header().getLifecycle());
        assertFalse(migrated.manifest().getAsJsonArray("archived").isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"protobuf,success", "json,success", "protobuf,failure", "json,failure", "protobuf,proof", "json,proof"})
    void canceledRaceRetainsLaterVerdictsWithoutDecidingTheRace(String format, String outcome) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var code = """
                let a = request("a", 3, 1, 1h)
                let b = request("b", 7, 1, 1h)
                await (a or b)
                """;
        var host = worker(store(format, profile), code);
        var started = host.run(null);
        var race = started.state().getAwaitedHandleId();
        var children = started.state().getAwaitableTable().get(race).operation().children();
        var a = children.getFirst();
        var b = children.getLast();
        var first = host.beginPoll(started, a).state().getAwaitableTable().get(a).operation().attempts().getFirst();
        assertThrows(IntegerLimits.Breach.class, () -> host.confirm(a, first.id(), 32L, "retained"));
        var second = host.beginPoll(host.load(), b).state().getAwaitableTable().get(b).operation().attempts().getFirst();
        var canceled = host.cancel().state().getAwaitableTable();
        assertEquals(32L, canceled.get(a).getResult());
        assertTrue(canceled.get(race).isPending());

        var recovered = worker(store(format, profile), code);
        if (outcome.equals("proof")) {
            recovered.invalidate(b, new DurableWorker.Invalidation(second.id(), "fenced", true, true));
        } else {
            var value = outcome.equals("success") ? 7L
                    : ReLangFailure.host(started.revision().executionId(), b, 1000, "b", "offline");
            recovered.confirm(b, second.id(), value, "late");
        }
        var state = worker(store(format, profile), code).load().state();
        assertEquals("CANCELED", state.header().getLifecycle());
        var table = state.getAwaitableTable();
        assertTrue(table.get(race).isPending());
        assertEquals("", table.get(race).operation().winner());
        assertFalse(table.get(b).operation().uncertain());
        assertEquals(32L, table.get(a).getResult());
        switch (outcome) {
            case "success" -> assertEquals(7L, table.get(b).getResult());
            case "failure" -> assertEquals("ActionFailed", ((ReLangFailure) table.get(b).getResult()).getMessage());
            case "proof" -> assertEquals("ActionCanceled", ((ReLangFailure) table.get(b).getResult()).getMessage());
        }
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
