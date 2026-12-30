package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.Envelope;
import com.relang.execution.ExecutionProtocol.TimerFired;
import com.relang.nodes.CheckpointStore.Loaded;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static com.relang.nodes.DurableWorker.HostBlocker.InvalidPolicy;
import static org.junit.jupiter.api.Assertions.*;

class RejectedInputRecoveryTest {
    @TempDir Path temp;

    private static DurableWorker worker(CheckpointStore store, long time) {
        var source = Source.create("relang", """
                await timer(1s);
                request("speculative", 7, 1, 10s);
                var probe = request("probe", 1, 1, 1s).value(); probe = "bad"; let bad: Int = probe!; bad;
                """);
        return new DurableWorker(store, source, "v1", () -> time, ignored -> {});
    }

    private static Envelope firing(Loaded initial) {
        return new Envelope(initial.revision().executionId(), "firing", 3000,
                new TimerFired(initial.state().getAwaitedHandleId(), 2000));
    }

    public static class InterruptedWorker {
        public static void main(String[] args) throws Exception {
            var store = new CheckpointStore(Path.of(args[0]).resolve("state"), args[1], phase -> {
                if (phase.equals(args[2])) Runtime.getRuntime().halt(86);
            });
            var host = worker(store, 6000);
            var input = firing(host.load());
            if (args[2].endsWith("park")) host.deliver("scheduler", 2100, input);
            else host.correctNext(input.eventId(), input.event());
            fail("Missed interruption at " + args[2]);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void rejectedFiringSurvivesProcessDeathUntilExplicitRetryCommits(String format) throws Exception {
        for (var phase : List.of("before-park", "after-park", "before-checkpoint", "after-checkpoint")) {
            var dir = Files.createDirectory(temp.resolve(phase));
            var file = dir.resolve("state");
            var store = new CheckpointStore(file, format);
            var first = worker(store, 1000);
            var waiting = first.run(null);
            var issued = store.commands();
            var event = firing(waiting);
            var build = waiting.state().header().getCodeVersion();
            boolean retry = phase.endsWith("checkpoint");
            if (retry) {
                var error = assertThrows(PolyglotException.class, () -> first.deliver("scheduler", 2100, event));
                assertTrue(error.getMessage().contains("RL3001"), error::getMessage);
                first.suspend(event.executionId(), InvalidPolicy);
            }
            var before = store.read().revision();
            GoldenRecoveryTest.run(InterruptedWorker.class, dir, format, phase, 86);

            var reopened = new CheckpointStore(file, format);
            var host = worker(reopened, 9000);
            var saved = host.load();
            var pending = reopened.pending(saved.revision(), build);
            if (phase.equals("after-checkpoint")) {
                assertEquals(before.version() + 1, saved.revision().version());
                assertNull(pending);
            } else {
                assertEquals(before, saved.revision());
                assertNotNull(pending);
                assertEquals(event, pending.input());
                assertEquals("external/scheduler", pending.sourceId());
                assertEquals(2100, pending.acceptedAt());
                assertEquals(!phase.equals("before-park"), pending.parked());
                if (!pending.parked()) {
                    // Interrupted before rejection was durable. Replay once and park.
                    assertThrows(PolyglotException.class, () -> host.run(saved));
                }
                assertThrows(IllegalStateException.class, () -> host.run(saved));
                assertEquals(before, host.load().revision());
                assertEquals(issued, reopened.commands());
                // Policy now permits recording the resolution but prevents running the failing continuation.
                if (!retry) host.suspend(event.executionId(), InvalidPolicy);
                host.correctNext(event.eventId(), event.event());
            }

            var result = host.load();
            assertTrue(result.state().hostBlocked());
            assertEquals(3000, result.state().header().getCapturedAt());
            var selected = result.state().getAwaitableTable().get(waiting.state().getAwaitedHandleId());
            assertEquals(new ReLangTimestamp(2000), selected.getResult());
            assertNull(reopened.pending(result.revision(), build));
            assertEquals(3, reopened.consumedCount()); // Start, policy change and one firing.
            assertEquals(issued, reopened.commands());
            assertEquals(result.revision(), host.deliver("scheduler", 2100, event).revision());
            assertThrows(IllegalStateException.class, () -> host.correctNext(event.eventId(), event.event()));
        }
    }
}
