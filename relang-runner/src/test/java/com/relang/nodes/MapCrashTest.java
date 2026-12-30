package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.Confirmed;
import com.relang.execution.ExecutionProtocol.Envelope;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapCrashTest {
    @TempDir Path temp;

    private static DurableWorker worker(CheckpointStore store, String program) {
        return new DurableWorker(store, Source.create("relang", program), "v1", () -> 1000, ignored -> {});
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void consumesOneReplyAcrossAnInterruptedMapCommit(String format) throws Exception {
        var prefix = """
                fn read(): Int { return await request("echo", 2, 1, 1h) }
                let m: Map<Int, Int?> = { 1: none, 2: 42 };
                """;
        var expressions = List.of("m[read()] ?? 0", "m?[read()] ?? 0",
                "m.put(read(), 42)[2] ?? 0", "m.put(1, read() + 40)[1] ?? 0",
                "let n: Map<Int, Int> = { 1: 5, 2: read() + 40 }; n[2] ?? 0");
        for (var expr : expressions) {
            var program = prefix + expr;
            var baseline = worker(new CheckpointStore(Files.createTempDirectory(temp, "base").resolve("state"), format), program);
            var expected = baseline.dispatch(baseline.run(null).state().getAwaitedHandleId(), req -> req.argument());
            assertEquals(42L, expected.state().terminalResult(), expr);
            for (var phase : List.of("before-checkpoint", "after-checkpoint")) {
                var dir = Files.createTempDirectory(temp, phase);
                Files.writeString(dir.resolve("program.re"), program);
                var path = dir.resolve("state");
                var store = new CheckpointStore(path, format);
                var host = worker(store, program);
                var first = host.run(null);
                var id = first.revision().executionId();
                var operation = first.state().getAwaitedHandleId();
                var polled = host.beginPoll(first, operation);
                var op = polled.state().getAwaitableTable().get(operation).operation();
                assertEquals(2L, op.argument());
                var receipt = new Confirmed(operation, op.attempts().getFirst().id(), StateValueCodec.toProto(2L), "provider");
                var event = new Envelope(id, "receipt", 2000, receipt);
                store.admit(polled.revision(), new CheckpointStore.Ticket("external/provider", 1900, event,
                        polled.state().header().getCodeVersion(), false));

                GoldenRecoveryTest.run(WorkerPanicTest.Crash.class, dir, format, phase, 86);
                var restarted = worker(new CheckpointStore(path, format), program);
                var terminal = restarted.run(restarted.load());
                assertEquals(expected.state().terminalResult(), terminal.state().terminalResult(), expr);
                assertEquals(id, terminal.revision().executionId());
                assertEquals(1, store.commands().size());
                assertEquals(2, store.consumedCount());
                assertFalse(store.acknowledged(terminal.revision(), operation));
                restarted.acknowledge(operation, req -> fail("resent while acknowledging"));
                assertTrue(store.acknowledged(terminal.revision(), operation));
                assertEquals(terminal.revision(), restarted.deliver("provider", 1900, event).revision());
                assertThrows(IllegalStateException.class, () -> restarted.dispatch(operation, req -> fail("resent")));
            }
        }
    }
}
