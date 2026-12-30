package com.relang.nodes;

import com.google.gson.JsonParser;
import com.relang.proto.ResumableStateProtos.RecordValue;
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

import static org.junit.jupiter.api.Assertions.*;

class FailureRecoveryTest {
    @TempDir Path dir;

    private static DurableWorker worker(Path dir, String format, String code) {
        return new DurableWorker(new CheckpointStore(dir.resolve("state"), format), Source.create("relang", code),
                "host-v1", () -> 1000, ignored -> {});
    }

    private static final String BATCH = """
            let a = request("pay", 1, 1, 1h);
            let b = request("pay", 2, 1, 1h);
            let first: Int | Failure = await a;
            let second: Int | Failure = await b;
            [first, second]
            """;

    public static class ProviderProcess {
        public static void main(String[] args) throws Exception {
            var host = worker(Path.of(args[0]), args[1], BATCH);
            var saved = host.load();
            var id = saved.state().getAwaitedHandleId();
            assertEquals(args[2], id);
            host.dispatch(id, req -> ReLangFailure.host(saved.revision().executionId(), id, 1000, req.name(), "offline"));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void distinctActionsSurviveFreshWorkersAsListData(String format) throws Exception {
        var host = worker(dir, format, BATCH);
        var start = host.run(null);
        var execution = start.revision().executionId();
        var ids = List.copyOf(start.state().getAwaitableTable().getAll().keySet());
        var first = ReLangFailure.host(execution, ids.getFirst(), 1000, "pay", "offline");
        var second = ReLangFailure.host(execution, ids.getLast(), 1000, "pay", "offline");
        assertNotEquals(first.id(), second.id());
        GoldenRecoveryTest.run(ProviderProcess.class, dir, format, first.sourceId(), 0);
        var midway = host.describe(execution);
        assertEquals(first.id(), midway.failureReport(first).orElseThrow().failureId());
        assertTrue(midway.failureReport(second).isEmpty());
        assertEquals("PENDING", midway.sourceOperation(second.sourceId()).orElseThrow().outcome());
        assertTrue(midway.sourceOperation("missing").isEmpty());
        GoldenRecoveryTest.run(ProviderProcess.class, dir, format, second.sourceId(), 0);
        var done = host.load().state();
        assertEquals("COMPLETED", done.header().getLifecycle());
        assertEquals(new ReLangList(List.of(first, second)), done.terminalResult());
        var description = host.describe(execution);
        assertTrue(description.causeIds().isEmpty());
        assertFalse(description.toString().contains("offline"));
        for (var failure : List.of(first, second)) {
            var report = description.failureReport(failure).orElseThrow();
            assertEquals(failure.id(), report.failureId());
            assertEquals("CONFIRMED", report.actionAttempts().getFirst().outcome());
            assertFalse(report.toString().contains("offline"));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"return result", "result"})
    void explicitAndImplicitReturnsPreserveTheActiveAlternative(String body) throws Exception {
        var source = """
                fn buy(): String | Failure {
                    let result: String | Failure = await request("pay", 1, 1, 1h);
                    %s
                }
                buy()
                """.formatted(body);
        for (var failed : List.of(true, false)) {
            var host = worker(Files.createDirectory(dir.resolve("case-" + failed)), "protobuf", source);
            var start = host.run(null);
            var id = start.state().getAwaitedHandleId();
            var failure = ReLangFailure.host(start.revision().executionId(), id, 1000, "pay", "offline");
            Object outcome = failed ? failure : "declined";
            host.dispatch(id, req -> outcome);
            var result = host.load().state();
            assertEquals(failed ? "FAILED" : "COMPLETED", result.header().getLifecycle());
            assertEquals(outcome, result.terminalResult());
        }
    }

    @Test
    void causeIdsKeepSourceOrderAndRepeatedReferences() {
        var a = ReLangFailure.host("job", "a", 1, "read", "offline");
        var b = ReLangFailure.host("job", "b", 2, "read", "offline");
        var race = ReLangFailure.create("OrFailed", "job", "r", 3, Map.of("causes", new ReLangList(List.of(a, b, a))));
        var parent = ReLangFailure.create("FunctionFailed", "outer", "spawn", 4,
                Map.of("functionName", "run", "childExecutionId", "job", "cause", race));
        assertEquals(List.of(parent.id(), race.id(), a.id(), b.id(), a.id()), ExecutionDescription.causes(parent));
        var shared = ReLangFailure.create("OrFailed", "job", "s", 5, Map.of("causes", new ReLangList(List.of(race, race))));
        assertEquals(List.of(shared.id(), race.id(), a.id(), b.id(), a.id(), race.id()), ExecutionDescription.causes(shared));
    }

    private static int field(RecordValue.Builder record, String name) {
        for (int i = 0; i < record.getFieldsCount(); i++) {
            if (record.getFields(i).getName().equals(name)) return i;
        }
        throw new AssertionError(name);
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void missingNestedSourcePreventsDispatchAndPreservesBytes(String format) throws Exception {
        var source = """
                let data = await request("history", 0, 1, 1h);
                await request("next", data, 1, 1h)
                """;
        var host = worker(dir, format, source);
        var start = host.run(null);
        var leaf = ReLangFailure.host("child", "pay", 990, "pay", "offline");
        var wrapper = ReLangFailure.create("FunctionFailed", "parent", "spawn", 1000,
                Map.of("functionName", "buy", "childExecutionId", "child", "cause", leaf));
        var ready = host.dispatch(start.state().getAwaitedHandleId(), req -> new ReLangList(List.of(wrapper)));
        var pending = ready.state().getAwaitedHandleId();
        var path = dir.resolve("state");
        var inbox = dir.resolve("state.inbox");
        var journal = Files.readAllBytes(inbox);
        var changed = ready.state().toProto().toBuilder().clearChecksum();
        var handle = changed.getAwaitablesOrThrow(pending).toBuilder();
        var outer = handle.getOperationBuilder().getArgumentBuilder().getListValueBuilder().getElementsBuilder(0).getFailureBuilder();
        var inner = outer.getFieldsBuilder(field(outer, "cause")).getValueBuilder().getFailureBuilder();
        var meta = inner.getFieldsBuilder(field(inner, "meta")).getValueBuilder().getRecordValueBuilder();
        meta.removeFields(field(meta, "sourceId"));
        changed.putAwaitables(pending, handle.build());
        changed.setChecksum(SnapshotCodec.checksum(changed.build()));
        if (format.equals("protobuf")) Files.write(path, changed.build().toByteArray());
        else {
            var root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            var op = root.getAsJsonObject("awaitables").getAsJsonObject(pending).getAsJsonObject("operation");
            op.getAsJsonObject("argument").getAsJsonArray("value").get(0).getAsJsonObject()
                    .getAsJsonObject("value").getAsJsonObject("fields").getAsJsonObject("cause")
                    .getAsJsonObject("value").getAsJsonObject("fields").getAsJsonObject("meta")
                    .getAsJsonObject("fields").remove("sourceId");
            root.addProperty("checksum", java.util.HexFormat.of().formatHex(changed.getChecksum().toByteArray()));
            Files.writeString(path, root.toString());
        }
        var corrupt = Files.readAllBytes(path);
        var error = assertThrows(IOException.class, () -> host.dispatch(pending, req -> fail("sent without provenance")));
        assertTrue(error.getMessage().contains("RL3006"), error::getMessage);
        assertInstanceOf(IllegalArgumentException.class, error.getCause());
        assertArrayEquals(corrupt, Files.readAllBytes(path));
        assertArrayEquals(journal, Files.readAllBytes(inbox));
    }
}
