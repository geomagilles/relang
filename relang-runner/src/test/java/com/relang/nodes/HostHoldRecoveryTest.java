package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.Confirmed;
import com.relang.execution.ExecutionProtocol.Envelope;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HostHoldRecoveryTest {
    @TempDir Path temp;

    private static DurableWorker worker(CheckpointStore store, long now) {
        var script = "signal Go { n: Int }\nawait request(\"echo\", 7, 1, 1s); 42;";
        return new DurableWorker(store, Source.create("relang", script), "binding", () -> now, ignored -> {});
    }

    private static Envelope reply(CheckpointStore.Loaded loaded) {
        var id = loaded.state().getAwaitedHandleId();
        var attempt = loaded.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var receipt = new Confirmed(id, attempt, StateValueCodec.toProto(7L), "provider");
        return new Envelope(loaded.revision().executionId(), "event", 1200, receipt);
    }

    public static final class Interrupted {
        public static void main(String[] args) throws Exception {
            var store = new CheckpointStore(Path.of(args[0], "state"), args[1], phase -> {
                if (phase.equals("after-admit")) Runtime.getRuntime().halt(86);
            });
            var host = worker(store, args[2].equals("timer") ? 2100 : 1200);
            switch (args[2]) {
                case "signal" -> host.signal("A", "Go", new ReLangRecord("Go", Map.of("n", 7L)));
                case "timer" -> host.fireTimers();
                case "external" -> host.deliver("producer", 1100, reply(host.load()));
                default -> {
                    var receipt = (Confirmed) reply(host.load()).event();
                    host.confirm(receipt.operationId(), receipt.attemptId(), 7L, receipt.receipt());
                }
            }
            throw new AssertionError("Admission did not run");
        }
    }

    private CheckpointStore interrupted(String format, String mode) throws Exception {
        var path = temp.resolve("state");
        var host = worker(new CheckpointStore(path, format), 1000);
        var root = host.run(null);
        if (!mode.equals("timer") && !mode.equals("signal")) host.beginPoll(root, root.state().getAwaitedHandleId());
        host.suspend(root.revision().executionId(), DurableWorker.HostBlocker.ResourceLimit);
        GoldenRecoveryTest.run(Interrupted.class, temp, format, mode, 86);
        return new CheckpointStore(path, format);
    }

    @ParameterizedTest
    @CsvSource({"json,run", "protobuf,run", "json,confirm", "protobuf,confirm", "json,external", "protobuf,external"})
    void validReceiptSettlesWithoutRunningTheGuest(String format, String mode) throws Exception {
        var store = interrupted(format, mode);
        var host = worker(store, 1500);
        var loaded = host.load();
        var envelope = reply(loaded);
        var receipt = (Confirmed) envelope.event();
        var id = receipt.operationId();
        var result = switch (mode) {
            case "external" -> host.deliver("producer", 1450, envelope);
            case "confirm" -> host.confirm(id, receipt.attemptId(), 7L, receipt.receipt());
            default -> host.run(loaded);
        };
        var handle = result.state().getAwaitableTable().get(id);
        assertFalse(handle.operation().uncertain());
        assertEquals(7L, handle.getResult());
        assertEquals(1200, handle.resolvedAt());
        assertTrue(result.state().hostBlocked());
        assertNull(result.state().terminalResult());
        assertEquals(1, store.manifest().getAsJsonArray("inputs").size());
        assertEquals(result.revision(), host.confirm(id, receipt.attemptId(), 7L, receipt.receipt()).revision());
        host.acknowledge(id, req -> fail("resent"));
        assertTrue(store.acknowledged(result.revision(), id));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void interruptedSignalBuffersAndReleasesAdmission(String format) throws Exception {
        var store = interrupted(format, "signal");
        var host = worker(store, 1500);
        var buffered = host.run(host.load());
        assertEquals(1, buffered.state().getAwaitableTable().signals().size());
        var next = host.signal("B", "Go", new ReLangRecord("Go", Map.of("n", 8L)));
        assertEquals(2, next.state().getAwaitableTable().signals().size());
        assertTrue(next.state().hostBlocked());
        assertNull(next.state().terminalResult());
        for (var item : store.manifest().getAsJsonArray("inputs")) {
            assertEquals("buffered", item.getAsJsonObject().get("state").getAsString());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void interruptedTimerReplaysAtItsOriginalFiringTime(String format) throws Exception {
        var store = interrupted(format, "timer");
        var host = worker(store, 2500);
        var id = host.load().state().getAwaitedHandleId();
        var settled = host.fireTimer(id);
        assertEquals(2100, settled.state().getAwaitableTable().get(id).resolvedAt());
        assertTrue(settled.state().hostBlocked());
        assertNull(settled.state().terminalResult());
    }
}
