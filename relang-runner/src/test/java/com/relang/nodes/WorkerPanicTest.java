package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ResumableStateProtos.PanicRecord;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class WorkerPanicTest {
    @TempDir Path temp;

    private static final String SOURCE = """
            fn divide(n: Int): Int = 42 / n;
            request("later", 3, 1, 1h);
            timer(1h);
            let n: Int = await request("echo", 0, 1, 1h);
            request("speculative", n, 1, 1h);
            divide(n);
            """;

    private static DurableWorker worker(CheckpointStore store, String code) {
        return new DurableWorker(store, Source.create("relang", code), "v1", () -> 1000, ignored -> {});
    }

    private static PanicRecord panic(ResumableState state, String source, String operator) {
        return panic(state, source, operator, "INTEGER_ZERO_DIVISOR");
    }

    private static PanicRecord panic(ResumableState state, String source, String operator, String code) {
        assertTrue(state.closed());
        assertTrue(state.isEmpty());
        assertNull(state.terminalResult());
        assertNull(state.getAwaitedHandleId());
        var header = state.header();
        assertEquals("PANICKED", header.getLifecycle());
        assertEquals(0, header.getHostBlockersCount());
        var record = header.getPanic();
        assertEquals("p1." + Base64.getUrlEncoder().withoutPadding().encodeToString(
                header.getExecutionId().getBytes(UTF_8)), record.getPanicId());
        assertEquals(code, record.getCode());
        assertEquals("module.re", record.getModule());
        assertTrue(record.hasStartUtf16() && record.hasEndUtf16());
        assertEquals(source.lastIndexOf(operator), record.getStartUtf16());
        assertEquals(record.getStartUtf16() + operator.length(), record.getEndUtf16());
        return record;
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void strictCastOfTypedReplyCommitsOnePanicAcrossReopen(String format) throws Exception {
        var code = """
                let value: Float = await request("echo", 1.5, 1, 1h);
                request("speculative", 7, 1, 1h);
                value as Int;
                """;
        var path = temp.resolve("state");
        var store = new CheckpointStore(path, format);
        var host = worker(store, code);
        var first = host.run(null);
        var operation = first.state().getAwaitedHandleId();
        var terminal = host.dispatch(operation, request -> request.argument());
        var record = panic(terminal.state(), code, "as", "INVALID_NUMERIC_CAST");
        assertEquals(1, store.commands().size());
        assertEquals(1.5, terminal.state().getAwaitableTable().get(operation).getResult());

        var reopened = worker(new CheckpointStore(path, format), code);
        var id = first.revision().executionId();
        assertEquals("Panicked", reopened.describe(id).state());
        assertEquals(terminal.revision(), reopened.resume(id).revision());
        assertEquals(record, reopened.load().state().header().getPanic());
        assertEquals(2, store.consumedCount());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void strictIndexWithTypedReplyCommitsOnePanicAcrossReopen(String format) throws Exception {
        var code = """
                let value: Int = await request("echo", 2, 1, 1h);
                request("speculative", 7, 1, 1h);
                [7][value];
                """;
        var path = temp.resolve("state");
        var store = new CheckpointStore(path, format);
        var host = worker(store, code);
        var first = host.run(null);
        var operation = first.state().getAwaitedHandleId();
        var terminal = host.dispatch(operation, request -> request.argument());
        var record = panic(terminal.state(), code, "[", "LIST_BOUNDS");
        assertEquals(1, store.commands().size());
        assertEquals(2L, terminal.state().getAwaitableTable().get(operation).getResult());

        var reopened = worker(new CheckpointStore(path, format), code);
        var id = first.revision().executionId();
        assertEquals("Panicked", reopened.describe(id).state());
        assertEquals(terminal.revision(), reopened.resume(id).revision());
        assertEquals(record, reopened.load().state().header().getPanic());
        assertEquals(2, store.consumedCount());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void immediatePanicDropsSpeculativeWorkAndClosesOnce(String format) throws Exception {
        var code = "request(\"speculative\", 7, 1, 1s); let n = 0; 1 % n;";
        var store = new CheckpointStore(temp.resolve("state"), format);
        var saved = worker(store, code).run(null);
        var record = panic(saved.state(), code, "%");
        assertTrue(saved.state().getAwaitableTable().isEmpty());
        assertTrue(store.commands().isEmpty());
        var host = worker(store, code);
        var id = saved.revision().executionId();
        assertEquals(record, host.load().state().header().getPanic());
        assertEquals("Panicked", host.describe(id).state());
        assertEquals(saved.revision(), host.resume(id).revision());
        assertEquals(saved.revision(), host.cancel(id).revision());
        assertEquals(1, store.consumedCount());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void terminalControlSurvivesAFullSnapshotBudget(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setSnapshotBytes(1).build();
        var store = new CheckpointStore(temp.resolve("state"), format, ignored -> {}, profile);
        var code = "let n = 0; 1 / n;";
        var saved = worker(store, code).run(null);
        var manifest = store.manifest();
        assertTrue(manifest.get("checkpoint").isJsonNull());
        assertEquals("Panicked", manifest.get("lifecycle").getAsString());
        assertTrue(manifest.has("panic"));
        var reopened = worker(new CheckpointStore(temp.resolve("state"), format, ignored -> {}, profile), code);
        assertEquals(saved.revision(), reopened.run(reopened.load()).revision());
        panic(reopened.load().state(), code, "/");
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void namedRootKeepsCheckedRelativeSourceOnReopen(String format) throws Exception {
        var store = new CheckpointStore(temp.resolve("state"), format);
        var code = "fn main(n: Int): Int = 1 / n";
        var bundle = new com.relang.module.ModuleBundle("app", java.util.Map.of("app", code));
        var id = DurableWorker.start(store, bundle, "app.main", "[0]");
        var saved = DurableWorker.open(store, bundle).resume(id);
        var panic = saved.state().header().getPanic();
        assertEquals("app.relang", panic.getModule());
        assertEquals(code.indexOf('/'), panic.getStartUtf16());
        assertEquals(saved.revision(), DurableWorker.open(store, bundle).resume(id).revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void rejectsForgedPanicEvenWithARecomputedChecksum(String format) throws Exception {
        var code = "let n = 0; 1 / n;";
        var host = worker(new CheckpointStore(temp.resolve("state"), format), code);
        var proto = host.run(null).state().toProto();
        var header = proto.getHeader();
        var panic = header.getPanic();
        for (var bad : List.of(header.toBuilder().clearPanic().build(),
                header.toBuilder().setLifecycle("CANCELED").build(),
                header.toBuilder().addHostBlockers("ResourceLimit").build(),
                header.toBuilder().setPanic(panic.toBuilder().clearStartUtf16()).build(),
                header.toBuilder().setPanic(panic.toBuilder().setEndUtf16(9000)).build(),
                header.toBuilder().setPanic(panic.toBuilder().setPanicId("other")).build(),
                header.toBuilder().setPanic(panic.toBuilder().setModule("/tmp/other")).build(),
                header.toBuilder().setPanic(panic.toBuilder().setCode("UNKNOWN")).build())) {
            var changed = proto.toBuilder().setHeader(bad).clearChecksum();
            changed.setChecksum(SnapshotCodec.checksum(changed.build()));
            assertThrows(SnapshotException.class, () -> ResumableState.fromProto(changed.build()).verify(code, "v1"));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void closedOwnerRetainsLateEvidenceOutsideSnapshotBudget(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setSnapshotBytes(8192).build();
        var code = "await request(\"echo\", 7, 1, 1h);";
        for (boolean confirm : List.of(true, false)) {
            var path = temp.resolve(confirm ? "receipt" : "invalidation");
            var store = new CheckpointStore(path, format, ignored -> {}, profile);
            var host = worker(store, code);
            var start = host.run(null);
            var id = start.state().getAwaitedHandleId();
            var sent = host.beginPoll(start, id);
            var attempt = sent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
            var closed = host.cancel();
            var checkpoint = store.manifest().get("checkpoint");
            assertEquals("CANCELED", closed.state().header().getLifecycle());
            var proof = "x".repeat(9000);
            var settled = confirm ? host.confirm(id, attempt, 7L, proof)
                    : host.invalidate(id, new DurableWorker.Invalidation(attempt, proof, true, true));
            var reopened = worker(new CheckpointStore(path, format, ignored -> {}, profile), code);
            assertEquals(settled.revision(), reopened.load().revision());
            assertEquals("CANCELED", reopened.load().state().header().getLifecycle());
            assertEquals(checkpoint, store.manifest().get("checkpoint"));
            var verified = reopened.load().state().getAwaitableTable().get(id).operation().attempts().getFirst();
            assertEquals(proof, verified.evidence());
            assertEquals(confirm ? Operation.Outcome.CONFIRMED : Operation.Outcome.INVALIDATED, verified.outcome());
            assertThrows(IllegalStateException.class, () -> reopened.confirm(id, "stale", 7L, proof));
            assertThrows(IllegalStateException.class, () -> reopened.dispatch(id, req -> fail("resent")));
            assertEquals(settled.revision(), reopened.load().revision());
        }
    }

    static class Crash {
        public static void main(String[] args) throws Exception {
            var store = new CheckpointStore(Path.of(args[0]).resolve("state"), args[1], phase -> {
                if (phase.equals(args[2])) Runtime.getRuntime().halt(86);
            });
            worker(store, Files.readString(Path.of(args[0]).resolve("program.re"))).run(store.read());
            fail("Missed " + args[2]);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void interruptedReceiptCommitsOnePanicAndFencesQueuedActions(String format) throws Exception {
        checkInterruptedReceipt(format, SOURCE, "/", "INTEGER_ZERO_DIVISOR", List.of("before-prepare",
                "after-prepare", "before-checkpoint", "after-checkpoint", "before-finalize", "after-finalize"));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void interruptedListPanicRetainsTheOriginalBoundsSite(String format) throws Exception {
        var source = SOURCE.replace("divide(n);", "[42][n + 1];");
        checkInterruptedReceipt(format, source, "[", "LIST_BOUNDS", List.of("before-checkpoint", "after-checkpoint"));
    }

    private void checkInterruptedReceipt(String format, String source, String operator,
                                         String code, List<String> phases) throws Exception {
        for (var phase : phases) {
            var dir = Files.createDirectory(temp.resolve(phase));
            Files.writeString(dir.resolve("program.re"), source);
            var path = dir.resolve("state");
            var store = new CheckpointStore(path, format);
            var host = worker(store, source);
            var root = host.run(null);
            var id = root.revision().executionId();
            var ids = List.copyOf(root.state().getAwaitableTable().getAll().keySet());
            var target = root.state().getAwaitedHandleId();
            var polled = host.beginPoll(root, target);
            var op = polled.state().getAwaitableTable().get(target).operation();
            var pollManifest = store.manifest();
            assertTrue(pollManifest.getAsJsonArray("outbox").isEmpty());
            var descriptor = pollManifest.getAsJsonArray("actions").get(1).getAsJsonObject();
            assertEquals("host/echo", descriptor.get("bindingId").getAsString());
            assertNotEquals(descriptor.get("intent"), descriptor.get("resultContract"));
            var snapshot = format.equals("json") ? ResumableState.fromJson(Files.readString(path))
                    : ResumableState.fromProtoBytes(Files.readAllBytes(path));
            assertTrue(snapshot.getAwaitableTable().get(target).operation().attempts().isEmpty());
            var receipt = new Confirmed(target, op.attempts().getFirst().id(), StateValueCodec.toProto(0L), "provider");
            var envelope = new Envelope(id, "receipt", 2000, receipt);
            store.admit(polled.revision(), new CheckpointStore.Ticket("external/provider", 1900, envelope,
                    polled.state().header().getCodeVersion(), false));

            GoldenRecoveryTest.run(Crash.class, dir, format, phase, 86);
            var restarted = worker(new CheckpointStore(path, format), source);
            var terminal = restarted.run(restarted.load());
            var record = panic(terminal.state(), source, operator, code);
            assertEquals(3, terminal.revision().version());
            assertEquals(2, store.consumedCount());
            assertTrue(store.acknowledged(terminal.revision(), target));
            assertEquals(record.getPanicId(), store.manifest().getAsJsonObject("panic").get("panicId").getAsString());
            assertEquals(ids, List.copyOf(terminal.state().getAwaitableTable().getAll().keySet()));
            assertEquals(0L, terminal.state().getAwaitableTable().get(target).getResult());
            assertEquals(List.of(new RequestCancellation(ids.get(0)), new Release(ids.get(1))),
                    store.commands().stream().skip(3).map(Issued::command).toList());
            assertThrows(IllegalStateException.class, () -> restarted.dispatch(ids.get(0), req -> fail("sent")));
            assertEquals(terminal.revision(), restarted.deliver("provider", 1900, envelope).revision());
            assertEquals(terminal.revision(), restarted.cancel(id).revision());
            assertEquals(record, restarted.load().state().header().getPanic());
            assertEquals(terminal.revision(), restarted.fireTimers().revision());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void competingCancelWinsBeforePanicCommit(String format) throws Exception {
        var code = "await timer(0ms); let n = 0; 42 / n;";
        var store = new CheckpointStore(temp.resolve("state"), format);
        var other = worker(store, code);
        var root = other.run(null);
        var contender = new DurableWorker(store, Source.create("relang", code), "v1", () -> 2000, boundary -> {
            if (boundary == DurableWorker.Boundary.BEFORE_TERMINAL) assertDoesNotThrow(() -> other.cancel());
        });
        assertThrows(SnapshotException.class, () -> contender.run(root));
        var saved = other.load();
        assertEquals("CANCELED", saved.state().header().getLifecycle());
        assertFalse(saved.state().header().hasPanic());
    }
}
