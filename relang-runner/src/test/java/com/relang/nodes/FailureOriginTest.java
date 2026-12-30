package com.relang.nodes;

import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FailureOriginTest {
    @TempDir Path dir;

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void successfulContainerCannotInventASiblingFailure(String format) throws Exception {
        var source = Source.create("relang", """
                let a = request("first", 1, 1, 1h);
                let b = request("other", 2, 1, 1h);
                let xs: [Failure] = await a;
                xs[0]
                """);
        var path = dir.resolve("state");
        var host = new DurableWorker(new CheckpointStore(path, format), source, "host-v1", () -> 1000, ignored -> {});
        var start = host.run(null);
        var id = start.state().getAwaitedHandleId();
        var intent = host.beginPoll(start, id);
        var table = intent.state().getAwaitableTable();
        var attempt = table.get(id).operation().attempts().getFirst().id();
        var sibling = table.getAll().keySet().stream().filter(key -> !key.equals(id)).findFirst().orElseThrow();
        var forged = ReLangFailure.host(table.executionId(), sibling, 1000, "other", "offline");
        var before = Files.readAllBytes(path);
        assertThrows(IllegalArgumentException.class, () ->
                host.confirm(id, attempt, new ReLangList(List.of(forged)), "receipt"));
        assertArrayEquals(before, Files.readAllBytes(path));
        assertEquals(intent.revision(), host.load().revision());
        var valid = ReLangFailure.host("foreign", sibling, 1000, "other", "offline");
        host.confirm(id, attempt, new ReLangList(List.of(valid)), "receipt");
        host.run(host.load());
        assertEquals(valid, host.load().state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void conflictingForeignFailureIsRejectedBeforeRecordingReceipt(String format) throws Exception {
        var source = Source.create("relang", """
                let a: [Failure] = await request("first", 1, 1, 1h);
                let b: [Failure] = await request("second", 2, 1, 1h);
                [a[0], b[0]]
                """);
        var path = dir.resolve("state");
        var host = new DurableWorker(new CheckpointStore(path, format), source, "host-v1", () -> 1000, ignored -> {});
        var result = new ReLangList(List.of(ReLangFailure.host("remote", "a", 1, "pay", "offline")));
        var start = host.run(null);
        var next = host.dispatch(start.state().getAwaitedHandleId(), ignored -> result);
        var id = next.state().getAwaitedHandleId();
        var intent = host.beginPoll(next, id);
        var attempt = intent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var altered = new ReLangList(List.of(ReLangFailure.host("remote", "a", 1, "pay", "changed")));
        var journal = dir.resolve("state.inbox");
        var before = Files.readAllBytes(journal);
        assertThrows(IllegalArgumentException.class, () -> host.confirm(id, attempt, altered, "receipt"));
        assertArrayEquals(before, Files.readAllBytes(journal));
        host.confirm(id, attempt, result, "receipt");
        host.run(host.load());
        assertEquals(new ReLangList(List.of(result.elements().getFirst(), result.elements().getFirst())),
                host.load().state().terminalResult());
    }
}
