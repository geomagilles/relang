package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.*;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static com.relang.nodes.GoldenRecoveryTest.run;
import static org.junit.jupiter.api.Assertions.*;

class InboxCrashTest {
    private static final long HOUR = 3_600_000L;
    private static final long RECEIVED = 13 * HOUR + HOUR / 2;
    private static final long EMITTED = 14 * HOUR;
    private static final String TIMER = "await timer(1s); await timer(3600s);";
    private static final String ACTION = "await request(\"echo\", 7, 2, 3600s);";

    @TempDir Path dir;

    private static DurableWorker worker(CheckpointStore store, String code, long time) {
        return new DurableWorker(store, Source.create("relang", code), "test", () -> time, ignored -> {});
    }

    private static Envelope input(CheckpointStore.Loaded root) {
        return new Envelope(root.revision().executionId(), "fire", EMITTED,
                new TimerFired(root.state().getAwaitedHandleId(), RECEIVED));
    }

    @ParameterizedTest
    @ValueSource(strings = {"before-admit", "after-admit", "before-prepare", "after-prepare",
            "before-checkpoint", "after-checkpoint", "before-finalize", "after-finalize"})
    void interruptionKeepsOriginalDeadlineAndExactlyOneConsumption(String phase) throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), "protobuf");
        var root = worker(store, TIMER, 13 * HOUR).run(null);
        run(Probe.class, dir, "timer", phase, 86);
        var checkpoint = Files.readAllBytes(dir.resolve("state"));
        var journal = Files.readAllBytes(dir.resolve("state.inbox"));
        assertThrows(StateCodeMismatchException.class, () -> worker(store, ACTION, 16 * HOUR).load());
        var wrong = new DurableWorker(store, Source.create("relang", TIMER), "different", () -> 0, ignored -> {});
        assertThrows(SnapshotException.class, () -> wrong.dispatch("x", request -> fail("unexpected send")));
        assertArrayEquals(checkpoint, Files.readAllBytes(dir.resolve("state")));
        assertArrayEquals(journal, Files.readAllBytes(dir.resolve("state.inbox")));
        var recovered = worker(store, TIMER, 16 * HOUR);
        var current = recovered.load();
        var ticket = store.pending(current.revision(), current.state().header().getCodeVersion());
        if (phase.equals("before-admit")) {
            assertNull(ticket);
            current = recovered.deliver("scheduler/1", RECEIVED, input(root));
        } else if (current.revision().version() == 1) {
            assertEquals(input(root), ticket.input());
            assertEquals(RECEIVED, ticket.acceptedAt());
            current = recovered.run(current);
        }
        assertEquals(2, current.revision().version());
        assertEquals(2, store.consumedCount());
        assertEquals(2, store.commands().size());
        var id = current.state().getAwaitedHandleId();
        assertEquals(new Issued(new CommandId(root.revision().executionId(), "fire", 0),
                new RegisterTimer(id, 15 * HOUR)), store.commands().getLast());
        assertEquals(15 * HOUR, current.state().getAwaitableTable().get(id).operation().deadline());
        var saved = Files.readAllBytes(dir.resolve("state.inbox"));
        assertEquals(current.revision(), recovered.deliver("scheduler/1", 16 * HOUR, input(root)).revision());
        var conflict = new Envelope(root.revision().executionId(), "fire", EMITTED, new Cancel());
        assertThrows(IllegalStateException.class, () -> recovered.deliver("scheduler/1", RECEIVED, conflict));
        assertArrayEquals(saved, Files.readAllBytes(dir.resolve("state.inbox")));
        assertTrue(recovered.fireTimers().state().closed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"policy", "cancel", "intent", "late"})
    void commitPointSurvivesHostInterruption(String action) throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), "protobuf");
        var host = worker(store, ACTION, 1000);
        var root = host.run(null);
        var id = root.revision().executionId();
        var op = root.state().getAwaitedHandleId();
        var key = store.commandKey(root.revision(), op);
        if (action.equals("policy")) host.suspend(id, DurableWorker.HostBlocker.InvalidPolicy);
        if (action.equals("late")) {
            assertThrows(java.io.IOException.class, () -> host.dispatch(op, request -> {
                throw new java.io.IOException("lost reply");
            }));
            host.cancel();
        }
        var previous = host.load().revision();
        var pending = new CheckpointStore.Ticket("source", 1250,
                new Envelope(id, "queued", 1500, new Resume()), root.state().header().getCodeVersion(), false);
        if (!action.equals("late")) store.admit(previous, pending);
        run(Probe.class, dir, action, "after-checkpoint", 86);
        var saved = host.load();
        assertEquals(previous.version() + 1, saved.revision().version());
        assertEquals(saved.revision(), host.load().revision());
        var retained = store.pending(saved.revision(), pending.build());
        if (action.equals("policy") || action.equals("intent")) assertEquals(pending, retained);
        else assertNull(retained);
        assertEquals(key, store.commandKey(saved.revision(), op));
        assertFalse(Files.exists(dir.resolve("sent")));
        var operation = saved.state().getAwaitableTable().get(op).operation();
        switch (action) {
            case "policy" -> assertFalse(saved.state().hostBlocked());
            case "cancel" -> assertEquals("CANCELED", saved.state().header().getLifecycle());
            case "intent" -> {
                assertTrue(operation.uncertain());
                assertThrows(IllegalStateException.class, () -> host.dispatch(op, req -> fail("blind resend")));
            }
            case "late" -> {
                assertEquals("CANCELED", saved.state().header().getLifecycle());
                assertEquals(Operation.Outcome.CONFIRMED, operation.attempts().getLast().outcome());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void duplicateNoOpCannotRemoveANewerPolicyBlock(boolean withPending) throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), "protobuf");
        var host = worker(store, TIMER, 13 * HOUR);
        var root = host.run(null);
        var id = root.revision().executionId();
        var ticket = new CheckpointStore.Ticket("timer", RECEIVED, input(root),
                root.state().header().getCodeVersion(), false);
        if (withPending) store.admit(root.revision(), ticket);
        var event = new Envelope(id, "policy", EMITTED, new SetBlockers(List.of()));
        assertEquals(root.revision(), host.deliver("admin", RECEIVED, event).revision());
        var blocked = host.suspend(id, DurableWorker.HostBlocker.InvalidPolicy);
        var duplicate = host.deliver("admin", RECEIVED, event);
        assertTrue(duplicate.state().hostBlocked());
        assertEquals(blocked.revision(), duplicate.revision());
        assertEquals(withPending ? ticket : null, store.pending(blocked.revision(), ticket.build()));
        assertThrows(IllegalStateException.class, () -> host.deliver("admin", RECEIVED,
                new Envelope(id, "policy", EMITTED, new Cancel())));
    }

    @ParameterizedTest
    @ValueSource(strings = {"after-prepare", "before-checkpoint"})
    void incompatibleReadCannotDiscardFirstPreparation(String phase) throws Exception {
        run(Probe.class, dir, "start", phase, 86);
        var path = dir.resolve("state");
        var store = new CheckpointStore(path, "protobuf");
        var journal = dir.resolve("state.inbox");
        var before = Files.readAllBytes(journal);
        assertThrows(java.io.IOException.class, () -> worker(store, ACTION, 8000).load());
        assertThrows(SnapshotException.class, () -> worker(store, ACTION, 8000).run(null));
        assertFalse(Files.exists(path));
        assertArrayEquals(before, Files.readAllBytes(journal));
        var root = worker(store, TIMER, 8000).run(null);
        assertEquals(2000, root.state().header().getCreatedAt());
        assertEquals(1, store.consumedCount());
    }

    static class Probe {
        public static void main(String[] args) throws Exception {
            var dir = Path.of(args[0]);
            var store = new CheckpointStore(dir.resolve("state"), "protobuf", phase -> {
                if (phase.equals(args[2])) Runtime.getRuntime().halt(86);
            });
            if (args[1].equals("start")) {
                worker(store, TIMER, 2000).run(null);
                fail("Expected interruption");
            }
            var host = worker(store, args[1].equals("timer") ? TIMER : ACTION, 2000);
            var current = host.load();
            var handle = current.state().getAwaitableTable().getAll().values().iterator().next();
            switch (args[1]) {
                case "timer" -> host.deliver("scheduler/1", RECEIVED, input(current));
                case "policy" -> host.revalidatePolicy(current.revision().executionId());
                case "cancel" -> host.cancel();
                case "intent" -> host.dispatch(handle.getId(), request -> Files.createFile(dir.resolve("sent")));
                case "late" -> host.confirm(handle.getId(), handle.operation().attempts().getLast().id(), 7L, "ok");
                default -> throw new AssertionError(args[1]);
            }
        }
    }
}
