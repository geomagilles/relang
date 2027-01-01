package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.Applied;
import com.relang.execution.ExecutionProtocol.Release;
import com.relang.execution.ExecutionProtocol.SignalMatched;
import com.relang.execution.ExecutionProtocol.TimerFired;
import com.relang.module.ModuleBundle;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static com.relang.nodes.ResumableState.DEFAULT_BINDINGS;
import static org.junit.jupiter.api.Assertions.*;

class ApprovalSignalTest {
    private static final String REQUEST = "signal Approval { approved: Bool, reviewer: String }\n";
    private static final String ONCE = REQUEST + "await receive<Approval>()";
    private static final long DAY = 86_400_000;
    @TempDir Path temp;

    private CheckpointStore store(String format) {
        return new CheckpointStore(temp.resolve("state"), format);
    }

    private DurableWorker worker(String code, String format) {
        return new DurableWorker(store(format), Source.create("relang", code), "v1", () -> 100, ignored -> {});
    }

    private static ReLangRecord approval(boolean approved) {
        return new ReLangRecord("Approval", Map.of("approved", approved, "reviewer", "Sam"));
    }

    private static ModuleBundle bundle() throws IOException {
        var path = Path.of("../examples/signals/approval.relang").toAbsolutePath().normalize();
        return ModuleBundle.load(path.getParent(), path, Map.of());
    }

    @ParameterizedTest
    @CsvSource({"json,true,approved", "protobuf,false,declined"})
    void acceptsBeforeRegistrationAndDeduplicatesAfterClosure(String format, boolean approved, String expected)
            throws Exception {
        var id = DurableWorker.start(store(format), bundle(), "approval.decide", "[]", DEFAULT_BINDINGS, () -> 100);
        var worker = DurableWorker.open(store(format), bundle(), DEFAULT_BINDINGS, () -> 101);
        var request = approval(approved);
        var original = worker.load().revision();
        assertThrows(IllegalArgumentException.class, () -> worker.signal("unknown", "A", "Approval", request));
        assertEquals(original, worker.load().revision());
        var early = worker.signal(id, "A", "Approval", request);
        assertTrue(early.state().getAwaitableTable().getAll().isEmpty());
        assertEquals("", early.state().toProto().getSignals(0).getConsumedBy());
        var waiting = worker.resume(id);
        var match = ManagedTransition.nextMatch(waiting.state().getAwaitableTable());
        assertNotNull(match);
        assertEquals("A", match.signalId());
        var restarted = DurableWorker.open(store(format), bundle(), DEFAULT_BINDINGS, () -> 102);
        var done = restarted.submit(restarted.load(), match);
        assertEquals(expected, done.state().terminalResult());
        assertEquals(match.operationId(), done.state().toProto().getSignals(0).getConsumedBy());
        var timer = done.state().getAwaitableTable().getAll().values().stream()
                .filter(h -> h.operation().kind() == Operation.Kind.TIMER).findFirst().orElseThrow();
        assertEquals("owner", timer.cancellationReason());
        var terminal = done.state().toProto();
        assertEquals(new Applied<>(terminal, List.of(new Release(timer.getId()))),
                ManagedProtocol.project(waiting.state().toProto(), match, terminal));
        var closed = DurableWorker.open(store(format), bundle());
        assertEquals(done.revision(), closed.signal(id, "A", "Approval", request).revision());
        assertThrows(IllegalArgumentException.class, () -> closed.signal(id, "A", "Approval", approval(!approved)));
        assertThrows(IllegalStateException.class, () -> closed.signal(id, "B", "Approval", request));
        assertEquals(done.revision(), closed.load().revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void escalatesAtTheCapturedDeadlineAndReleasesReceive(String format) throws Exception {
        var id = DurableWorker.start(store(format), bundle(), "approval.decide", "[]", DEFAULT_BINDINGS, () -> 100);
        var host = DurableWorker.open(store(format), bundle(), DEFAULT_BINDINGS, () -> 101);
        var waiting = host.resume(id);
        var handles = waiting.state().getAwaitableTable().getAll().values();
        var timer = handles.stream().filter(h -> h.operation().kind() == Operation.Kind.TIMER).findFirst().orElseThrow();
        assertEquals(101 + DAY, timer.operation().deadline());
        var approval = handles.stream().filter(h -> h.operation().kind() == Operation.Kind.RECEIVE).findFirst().orElseThrow();
        var restarted = DurableWorker.open(store(format), bundle(), DEFAULT_BINDINGS, () -> 101 + DAY);
        var done = restarted.fireTimer(timer.getId());
        assertEquals("escalated", done.state().terminalResult());
        var released = restarted.load().state().getAwaitableTable().get(approval.getId());
        assertEquals("owner", released.cancellationReason());
        var terminal = done.state().toProto();
        assertEquals(new Applied<>(terminal, List.of(new Release(approval.getId()))),
                ManagedProtocol.project(waiting.state().toProto(), new TimerFired(timer.getId(), 101 + DAY), terminal));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void bothWithdrawalsResolveTheRaceWithOrFailed(String format) throws Exception {
        var code = REQUEST + """
                let approval = receive<Approval>()
                let cutoff = timer(24h)
                let decision = approval or cutoff
                await timer(1ms)
                approval.cancel()
                cutoff.cancel()
                match await decision {
                    f: OrFailed -> "both failed",
                    _ -> "unexpected"
                }
                """;
        var first = worker(code, format).run(null);
        var restarted = new DurableWorker(store(format), Source.create("relang", code), "v1", () -> 101, ignored -> {});
        var done = restarted.fireTimer(first.state().getAwaitedHandleId());
        assertEquals("both failed", done.state().terminalResult());
        assertTrue(restarted.load().state().closed());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void commitsOneMatchWithWithdrawalBeforeAnotherCanConsume(String format) throws Exception {
        var code = REQUEST + """
                let first = receive<Approval>()
                let second = receive<Approval>()
                await first
                second.cancel()
                await receive<Approval>()
                """;
        var host = worker(code, format);
        var waiting = host.run(null);
        var ids = List.copyOf(waiting.state().getAwaitableTable().getAll().keySet());
        host.signal("A", "Approval", approval(false));
        var queued = host.signal("B", "Approval", approval(true));
        assertThrows(IllegalArgumentException.class, () -> host.submit(queued, new SignalMatched(ids.get(1), "A")));
        assertThrows(IllegalArgumentException.class, () -> host.submit(queued, new SignalMatched(ids.getFirst(), "B")));
        var next = host.submit(queued, new SignalMatched(ids.getFirst(), "A"));
        var reopened = worker(code, format);
        var saved = reopened.load();
        assertEquals(next.revision(), saved.revision());
        var table = saved.state().getAwaitableTable();
        assertEquals(ids.getFirst(), table.signals().getFirst().consumedBy());
        assertEquals("", table.signals().getLast().consumedBy());
        assertEquals("requested", table.get(ids.get(1)).cancellationReason());
        var finalId = saved.state().getAwaitedHandleId();
        assertNotEquals(ids.get(1), finalId);
        assertThrows(IllegalArgumentException.class, () -> reopened.submit(saved, new SignalMatched(ids.get(1), "B")));
        var done = reopened.submit(saved, new SignalMatched(finalId, "B"));
        assertEquals(approval(true), done.state().terminalResult());
        assertEquals(finalId, done.state().getAwaitableTable().signals().getLast().consumedBy());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void constructorSpellingPreservesFieldsAndSignalIdentity(String format) throws Exception {
        var positional = new DurableWorker(new CheckpointStore(temp.resolve("positional"), format),
                Source.create("relang", REQUEST + "Approval(true, \"Sam\")")).run(null).state().terminalResult();
        var named = new DurableWorker(new CheckpointStore(temp.resolve("named"), format),
                Source.create("relang", REQUEST + "Approval(reviewer: \"Sam\", approved: true)"))
                .run(null).state().terminalResult();
        assertEquals(approval(true), positional);
        assertEquals(StateValueCodec.toProto(positional), StateValueCodec.toProto(named));
        var host = worker(ONCE, format);
        host.run(null);
        var original = host.signal("A", "Approval", positional);
        var reopened = worker(ONCE, format);
        var retried = reopened.signal("A", "Approval", named);
        assertEquals(original.revision(), retried.revision());
        var queue = retried.state().toProto().getSignalsList();
        assertEquals(1, queue.size());
        assertEquals("Approval", queue.getFirst().getType());
        assertEquals("A", queue.getFirst().getId());
        assertEquals(positional, reopened.run(retried).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void verifiesQueueAgainstCommittedReceiveAfterRestart(String format) throws Exception {
        var host = worker(ONCE, format);
        host.run(null);
        host.signal("A", "Approval", approval(true));
        var queued = host.signal("B", "Approval", approval(false));
        var stored = host.run(queued).state().toProto();
        var first = stored.getSignals(0);
        var second = stored.getSignals(1);
        var checker = new ManagedPayloads(Source.create("relang", ONCE));
        checker.validate(ResumableState.fromProto(stored));
        for (var forged : List.of(
                stored.toBuilder().clearSignals(),
                stored.toBuilder().setSignals(0, first.toBuilder().setId(" ")),
                stored.toBuilder().setSignals(0, first.toBuilder().setValue(second.getValue())),
                stored.toBuilder().setSignals(0, second).setSignals(1, first))) {
            forged.clearChecksum();
            forged.setChecksum(SnapshotCodec.checksum(forged.build()));
            assertThrows(SnapshotException.class, () -> checker.validate(ResumableState.fromProto(forged.build())));
        }
    }

    public static final class Interrupted {
        public static void main(String[] args) throws Exception {
            var store = new CheckpointStore(Path.of(args[0], "state"), args[1]);
            var host = new DurableWorker(store, Source.create("relang", ONCE), "v1", () -> 100, phase -> {
                if (phase.name().equals(args[2])) Runtime.getRuntime().halt(86);
            });
            if (args[2].endsWith("SIGNAL")) host.signal("A", "Approval", approval(true));
            else host.run(host.load());
            throw new AssertionError("Expected crash at " + args[2]);
        }
    }

    @ParameterizedTest
    @CsvSource({"json,BEFORE_SIGNAL", "protobuf,AFTER_SIGNAL", "json,BEFORE_TERMINAL", "protobuf,AFTER_TERMINAL"})
    void replayAfterCrashAroundAcceptanceAndConsumption(String format, String phase) throws Exception {
        var host = worker(ONCE, format);
        var waiting = host.run(null);
        if (phase.endsWith("TERMINAL")) host.signal("A", "Approval", approval(true));
        GoldenRecoveryTest.run(Interrupted.class, temp, format, phase, 86);
        var recovered = worker(ONCE, format);
        var saved = recovered.load();
        assertEquals(phase.equals("BEFORE_SIGNAL") ? 0 : 1, saved.state().toProto().getSignalsCount());
        assertEquals(phase.equals("AFTER_TERMINAL"), saved.state().closed());
        if (phase.startsWith("BEFORE")) saved = recovered.run(saved);
        if (!saved.state().closed()) saved = recovered.run(saved);
        assertEquals(approval(true), saved.state().terminalResult());
        assertEquals(waiting.revision().version() + 2, saved.revision().version());
        assertEquals(saved.revision(), recovered.signal("A", "Approval", approval(true)).revision());
        assertEquals(waiting.state().getAwaitedHandleId(), saved.state().toProto().getSignals(0).getConsumedBy());
    }
}
