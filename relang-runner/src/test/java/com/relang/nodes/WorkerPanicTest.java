package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ResumableStateProtos.PanicRecord;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;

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
    void compoundRemainderPanicSurvivesReopening(String format) throws Exception {
        var code = "var total = 7; total %= 0";
        var path = temp.resolve("state");
        var terminal = worker(new CheckpointStore(path, format), code).run(null);
        var record = panic(terminal.state(), code, "%=");
        var reopened = worker(new CheckpointStore(path, format), code);
        assertEquals(record, reopened.load().state().header().getPanic());
        assertEquals(terminal.revision(), reopened.resume(terminal.revision().executionId()).revision());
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

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void interruptedAbsentOptionalRetainsTheBangSite(String format) throws Exception {
        var source = SOURCE.replace("divide(n);", "let missing: Int? = none; missing!;");
        checkInterruptedReceipt(format, source, "!", "ABSENT_OPTIONAL", List.of("before-checkpoint", "after-checkpoint"));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void interruptedSavedAbsencePanicsBeforeFailureFallback(String format) throws Exception {
        var source = "let saved: !(Int?) = none;\n" + SOURCE.replace("divide(n);", "saved! catch 42;");
        checkInterruptedReceipt(format, source, "!", "ABSENT_OPTIONAL", List.of("before-checkpoint", "after-checkpoint"));
    }

    private void checkInterruptedReceipt(String format, String source, String operator,
                                         String code, List<String> phases) throws Exception {
        checkInterruptedReceipt(format, source, operator, code, phases, 0L, null);
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void interruptedRecordCastPreservesOnlySchemaDetailInPanic(String format) throws Exception {
        var source = """
                type Item { id: Int }
                type Bundle { items: [Item] }
                request("later", 3, 1, 1h);
                timer(1h);
                let payload: Json = await request("echo", 0, 1, 1h);
                request("speculative", 7, 1, 1h);
                payload as Bundle;
                """;
        var reply = new ReLangJson("{\"items\":[{\"id\":1.00000000000000001,\"secret\":\"private\"}]}");
        checkInterruptedReceipt(format, source, "as", "INVALID_RECORD_CAST",
                List.of("before-checkpoint", "after-checkpoint"), reply, "$.items[0].id expected Int observed number");
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void limitsRecursiveRecordsOnlyWhenPersisted(String format) throws Exception {
        var prefix = """
                type Node { child: Node? }
                let raw: Json = await request("raw", 1, 1, 1h);
                let node = raw as Node;
                """;
        var reply = new ReLangJson("{\"child\":".repeat(20_000) + "{}" + "}".repeat(20_000));
        var local = worker(new CheckpointStore(temp.resolve("local"), format), prefix + "node.child != none;");
        var target = local.run(null).state().getAwaitedHandleId();
        assertEquals(true, local.dispatch(target, req -> reply).state().terminalResult());

        for (var body : List.of("node;", "await timer(1h); node.child != none;", "request(\"send\", node, 1, 1h); 42;")) {
            var path = Files.createTempDirectory(temp, "case").resolve("state");
            var store = new CheckpointStore(path, format);
            var host = worker(store, prefix + body);
            var id = host.run(null).state().getAwaitedHandleId();
            var error = assertThrows(PolyglotException.class, () -> host.dispatch(id, req -> reply), body);
            assertTrue(error.isGuestException(), body);
            assertTrue(error.getMessage().contains("protobuf nesting limit"), body);

            var reopened = worker(new CheckpointStore(path, format), prefix + body);
            assertEquals(reply, reopened.load().state().getAwaitableTable().get(id).getResult());
            assertEquals(1, store.commands().size());
            assertEquals("CANCELED", reopened.cancel().state().header().getLifecycle());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void reservesAnEmptyCollectionWrapperAtTheWorkerDepthLimit(String format) throws Exception {
        var source = """
                type Node { child: Node?, items: [Int]? }
                let raw: Json = await request("raw", 1, 1, 1h);
                raw as Node;
                """;
        // Terminal result starts at depth 1. Each of the 33 fields adds three
        // messages, leaving room for a scalar at depth 100 but no list wrapper.
        var prefix = "{\"child\":".repeat(32);
        var suffix = "}".repeat(32);
        var valid = worker(new CheckpointStore(temp.resolve("none"), format), source);
        var target = valid.run(null).state().getAwaitedHandleId();
        valid.dispatch(target, req -> new ReLangJson(prefix + "{}" + suffix));
        assertEquals("COMPLETED", valid.load().state().header().getLifecycle());

        var store = new CheckpointStore(temp.resolve("empty"), format);
        var host = worker(store, source);
        var id = host.run(null).state().getAwaitedHandleId();
        var reply = new ReLangJson(prefix + "{\"items\":[]}" + suffix);
        var error = assertThrows(PolyglotException.class, () -> host.dispatch(id, req -> reply));
        assertTrue(error.isGuestException());
        assertTrue(error.getMessage().contains("protobuf nesting limit"));
        assertEquals(reply, host.load().state().getAwaitableTable().get(id).getResult());
        assertEquals("CANCELED", host.cancel().state().header().getLifecycle());
    }

    @Test
    void recordCastRequiresABoundedDiagnosticAndStrictOperator() {
        var source = "fn read(x: Json) = x as Item;";
        var record = PanicRecord.newBuilder().setModule("module.re").setCode("INVALID_RECORD_CAST")
                .setPanicId(PanicRecords.id("root")).setStartUtf16(source.indexOf("as"))
                .setEndUtf16(source.indexOf("as") + 2).build();
        assertThrows(IllegalArgumentException.class, () -> PanicRecords.validate(record, "root"));
        var valid = record.toBuilder().setRecordError("$.rows expected [[a.Item?]]? observed missing").build();
        PanicRecords.validate(valid, "root", Map.of("module.re", source));
        assertThrows(IllegalArgumentException.class, () -> PanicRecords.validate(valid, "root",
                Map.of("module.re", source.replace("as ", "as? "))));
        assertThrows(IllegalArgumentException.class, () -> PanicRecords.validate(
                valid.toBuilder().setCode("INVALID_NUMERIC_CAST").build(), "root"));
        for (var detail : List.of("", "$.a[01] expected Int observed null", "$[\"private\"] expected Int observed missing",
                "$.id expected [Int observed array", "$.id expected Int observed 123", "$.id expected Int observed string\n",
                "$." + "a".repeat(513) + " expected Int observed missing")) {
            assertThrows(IllegalArgumentException.class, () -> PanicRecords.validate(
                    record.toBuilder().setRecordError(detail).build(), "root"));
        }
        assertEquals("$... expected Int observed array", PanicRecords.recordError("$." + "a".repeat(513), "Int", "array"));
        assertEquals("$... expected ... observed array", PanicRecords.recordError("$", "A".repeat(513), "array"));
    }

    private void checkInterruptedReceipt(String format, String source, String operator, String code,
                                         List<String> phases, Object reply, String detail) throws Exception {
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
            var receipt = new Confirmed(target, op.attempts().getFirst().id(), StateValueCodec.toProto(reply), "provider");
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
            assertEquals(reply, terminal.state().getAwaitableTable().get(target).getResult());
            var panicJson = store.manifest().getAsJsonObject("panic");
            assertEquals(detail != null, record.hasRecordError());
            assertEquals(detail != null, panicJson.has("recordError"));
            if (detail != null) {
                assertEquals(detail, record.getRecordError());
                assertEquals(detail, panicJson.get("recordError").getAsString());
            }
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
