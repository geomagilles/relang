package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SpawnDeadlineTransitionTest {
    private static final Source SOURCE = Source.create("relang", "fn child() = 42\nawait spawn child()");
    private static final Start START = new Start("job", List.of(), List.of(), false);

    private static Applied<ResumableStateProto> transition(Source source, ResumableStateProto before, long at, Event event) {
        var input = new Envelope("job", "event-" + at, at, event);
        var result = ManagedTransition.apply(source, "v1", before, input);
        if (result instanceof Applied<ResumableStateProto> applied) return applied;
        throw new AssertionError(result);
    }

    private static Applied<ResumableStateProto> start(Source source, long at, long timeout) {
        return SpawnSupport.withDeadlines(Map.of("child", timeout), () -> transition(source, null, at, START));
    }

    @Test
    void onlyNewIntentsConsultThePolicyAndDeadlineArithmeticIsExact() {
        var at = Long.MAX_VALUE - 10;
        var started = start(SOURCE, at, 10);
        var command = assertInstanceOf(Spawn.class, started.commands().getFirst());
        assertEquals(10L, command.timeoutMillis());
        assertEquals(Long.MAX_VALUE, command.deadlineMillis());
        for (long invalid : new long[]{-1, 0, 11}) {
            var failure = assertThrows(PaymentBinding.InvalidPolicy.class, () -> start(SOURCE, at, invalid));
            assertEquals("spawn:child", failure.action());
        }
        var pending = started.state();
        var id = command.operationId();
        var early = new Envelope("job", "early", Long.MAX_VALUE, new TimerFired(id, Long.MAX_VALUE - 1));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(SOURCE, "v1", pending, early));
        var fired = SpawnSupport.withDeadlines(Map.of("child", 0L), () -> transition(SOURCE, pending,
                Long.MAX_VALUE, new TimerFired(id, Long.MAX_VALUE)));
        assertEquals(List.of(new RequestCancellation(id)), fired.commands());
        assertNull(SpawnSupport.timeout("child", false, 1));
    }

    @Test
    void firstResolutionWinsAndTimeoutCarriesItsFiringTimeAcrossRestoration() {
        var started = start(SOURCE, 10, 5);
        var id = started.state().getAwaitedHandleId();
        var timer = new TimerFired(id, 17);
        var report = new ChildReported(id, StateValueCodec.toProto(42L), null, null);
        var timedOut = transition(SOURCE, started.state(), 20, timer);
        assertEquals(List.of(new RequestCancellation(id)), timedOut.commands());
        var restored = ResumableState.fromJson(ResumableState.fromProto(timedOut.state()).toJson());
        assertEquals(SpawnSupport.timeoutFailure("job", null, id, "child", 17, 5), restored.terminalResult());
        assertEquals(17, restored.getAwaitableTable().get(id).resolvedAt());
        assertTrue(restored.getAwaitableTable().get(id).cancellationRequested());
        assertEquals(restored.terminalResult(), restored.checkpointView().terminalResult());
        var forged = restored.toProto().toBuilder().clearChecksum();
        var handle = forged.getAwaitablesOrThrow(id).toBuilder().clearCancellationRequested().clearCancellationReason();
        forged.putAwaitables(id, handle.build());
        forged.setChecksum(SnapshotCodec.checksum(forged.build()));
        assertThrows(SnapshotException.class, () -> ResumableState.fromProto(forged.build()));
        var unchanged = new Applied<>(restored.toProto(), List.of());
        assertEquals(unchanged, transition(SOURCE, restored.toProto(), 21, report));
        assertEquals(unchanged, transition(SOURCE, restored.toProto(), 22, timer));
        var completed = transition(SOURCE, started.state(), 20, report);
        assertEquals(42, completed.state().getTerminalResult().getLongValue());
        assertEquals(completed, transition(SOURCE, completed.state(), 21, timer));
    }

    @Test
    void aCancellationRequestAloneDoesNotPreventTheDeadlineFromWinning() {
        var source = Source.create("relang", "fn child() = 42\nlet h = spawn child()\nh.cancel()\nawait h");
        var waiting = start(source, 0, 1);
        var id = waiting.state().getAwaitedHandleId();
        assertEquals(List.of(new RequestCancellation(id)), waiting.commands());
        var result = transition(source, waiting.state(), 1, new TimerFired(id, 1));
        assertTrue(result.commands().isEmpty());
        assertEquals("FunctionTimedOut", result.state().getTerminalResult().getFailure().getTypeName());

        var absence = transition(source, waiting.state(), 1, new ChildReported(id, null, null, 1L));
        assertEquals("FunctionCanceled", absence.state().getTerminalResult().getFailure().getTypeName());
        assertEquals(absence, transition(source, absence.state(), 2, new TimerFired(id, 2)));
    }

    @Test
    void canceledOwnerWaitsForProofOfChildCancellation() {
        var waiting = start(SOURCE, 0, 5);
        var id = waiting.state().getAwaitedHandleId();
        var closed = transition(SOURCE, waiting.state(), 1, new Cancel()).state();
        var timer = new Envelope("job", "late", 5, new TimerFired(id, 5));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(SOURCE, "v1", closed, timer));
        var reported = transition(SOURCE, closed, 6, new ChildReported(id, null, null, 6L)).state();
        assertEquals("CANCELED", reported.getHeader().getLifecycle());
        assertEquals("FunctionCanceled", reported.getAwaitablesOrThrow(id).getResult().getFailure().getTypeName());
    }

    @Test
    void deadlineAfterSuccessfulClosureDoesNotReplaceTheOwnersResult() {
        var source = Source.create("relang", "fn child() = 42\nspawn child()\n7");
        var done = start(source, -10, 10);
        var command = assertInstanceOf(Spawn.class, done.commands().getFirst());
        assertEquals(0L, command.deadlineMillis());
        var id = command.operationId();
        var expired = transition(source, done.state(), 1, new TimerFired(id, 0));
        assertEquals(List.of(new RequestCancellation(id)), expired.commands());
        assertEquals(7, expired.state().getTerminalResult().getLongValue());
        assertEquals("FunctionTimedOut", expired.state().getAwaitablesOrThrow(id).getResult().getFailure().getTypeName());
    }
}
