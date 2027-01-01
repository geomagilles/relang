package com.relang.nodes;

import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepProtocol;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SpawnTransitionTest {
    private static final Source SOURCE = Source.create("relang", """
            fn child(n: Int = 7): String? { await timer(1ms); self.parentId }
            await spawn child()
            """);
    private static final Envelope START = new Envelope("job", "start", 10,
            new Start("job", List.of(), List.of(), false));

    private static Applied<ResumableStateProto> transition(ResumableStateProto before, Envelope input) {
        var result = ManagedTransition.apply(SOURCE, "v1", before, input);
        if (result instanceof Applied<ResumableStateProto> applied) return applied;
        throw new AssertionError(result);
    }

    private static ResumableStateProto roundTrip(ResumableStateProto snapshot) throws IOException {
        var json = ResumableState.fromProto(snapshot).toJson();
        var bytes = ResumableState.fromJson(json).toProtoBytes();
        var restored = ResumableState.fromProtoBytes(bytes).toProto();
        assertEquals(snapshot, restored);
        return restored;
    }

    private static ResumableStateProto admit(ResumableStateProto parent) {
        var id = parent.getAwaitedHandleId();
        var args = List.of(StateValueCodec.toProto(7L));
        var input = new Envelope(id, "create", 20, new Start(id, args, List.of(), true));
        var child = ManagedTransition.admitChild(parent, id, input);
        assertEquals(new Applied<>(child, List.of()), ManagedProtocol.project(null, input, child));
        return child;
    }

    @Test
    void childFailuresKeepTheirParentOnBothBackends() throws IOException {
        var code = """
                fn direct(): Timestamp | Failure {
                    let clock = timer(1h)
                    clock.cancel()
                    await clock
                }
                await spawn direct()
                """;
        var source = Source.create("relang", code);
        var parent = ((Applied<ResumableStateProto>) ManagedTransition.apply(source, "v1", null, START)).state();
        var id = parent.getAwaitedHandleId();
        var child = ManagedTransition.admitChild(parent, id,
                new Envelope(id, "create", 20, new Start(id, List.of(), List.of(), true)));
        var result = ((Applied<ResumableStateProto>) ManagedTransition.apply(source, "v1", child,
                new Envelope(id, "run", 30, new Resume()))).state();
        var program = StepProgram.load(StepProgram.compile(code));
        var state = ((Applied<com.relang.proto.StepProtos.StepState>) StepProtocol.step(program, null, START)).state();
        var raw = program.step(StepProtocol.childStart(state, id, 30)).getState();
        assertEquals(roundTrip(result).getTerminalResult(), raw.getResult());
        var failure = (ReLangFailure) StateValueCodec.fromProto(raw.getResult(), null);
        var ref = (ReLangRecord) ((ReLangRecord) failure.member("meta")).getField("execution");
        assertEquals("job", ref.getField("parentExecutionId"));
        program.validate(raw);

        var forged = new ChildReported(id, StateValueCodec.toProto(failure.withParent("other")), null, null);
        assertInstanceOf(Rejected.class, ManagedTransition.apply(source, "v1", parent,
                new Envelope("job", "invalid", 40, forged)));
        assertThrows(com.relang.bytecode.StepException.class,
                () -> program.step(StepProtocol.request(state, forged, 40)));

        var report = new ChildReported(id, raw.getResult(), null, null);
        var wrapper = (ReLangFailure) SpawnSupport.outcome("job", "grandparent", "direct", 40, report);
        wrapper.requireParent("grandparent");
        assertEquals(failure, wrapper.member("cause"));
    }

    @Test
    void parentAndChildRemainIndependentAcrossAdmissionWaitAndReport() throws IOException {
        var started = transition(null, START);
        var parent = roundTrip(started.state());
        var id = AwaitableTable.stepOperationId("job", 0);
        assertEquals(id, parent.getAwaitedHandleId());
        var profile = parent.getHeader().getIntegerProfile();
        assertEquals(List.of(new Spawn(id, "child", StateValueCodec.toProto(new ReLangList(List.of(7L))), profile)),
                started.commands());
        var child = roundTrip(admit(parent));
        assertEquals("job", child.getHeader().getParentExecutionId());
        assertEquals(id, child.getHeader().getExecutionId());
        var waiting = transition(child, new Envelope(id, "run", 30, new Resume()));
        var timer = waiting.state().getAwaitedHandleId();
        assertEquals(List.of(new RegisterTimer(timer, 31)), waiting.commands());
        var done = transition(roundTrip(waiting.state()), new Envelope(id, "wake", 33, new TimerFired(timer, 32)));
        assertEquals(StateValueCodec.toProto("job"), done.state().getTerminalResult());
        assertFalse(parent.hasTerminalResult());
        var report = new ChildReported(id, done.state().getTerminalResult(), null, null);
        var result = transition(parent, new Envelope("job", "report", 40, report));
        assertEquals(done.state().getTerminalResult(), result.state().getTerminalResult());
        assertEquals(result, transition(roundTrip(result.state()), new Envelope("job", "retry", 50, report)));
    }

    @Test
    void rejectsForgedChildIdentityUnboundArgumentsAndMistypedResults() {
        var parent = transition(null, START).state();
        var id = parent.getAwaitedHandleId();
        var forged = admit(parent).toBuilder().clearChecksum();
        forged.getHeaderBuilder().setChildOrdinal(1);
        forged.setChecksum(SnapshotCodec.checksum(forged.build()));
        assertThrows(SnapshotException.class, () -> ResumableState.fromProto(forged.build()));
        var corrupted = parent.toBuilder().clearChecksum();
        var handle = parent.getAwaitablesOrThrow(id).toBuilder();
        handle.getOperationBuilder().clearSpawnProfile();
        corrupted.putAwaitables(id, handle.build());
        corrupted.setChecksum(SnapshotCodec.checksum(corrupted.build()));
        assertThrows(SnapshotException.class, () -> ResumableState.fromProto(corrupted.build()));
        var start = new Envelope(id, "invalid", 20, new Start(id, List.of(), List.of(), true));
        assertThrows(IllegalArgumentException.class, () -> ManagedTransition.admitChild(parent, id, start));
        for (var event : List.of(new Completion(id, StateValueCodec.toProto("job")),
                new ChildReported(id, StateValueCodec.toProto(1L), null, null),
                new ChildReported(id, null, "another-panic", null), new Cancel(true))) {
            var input = new Envelope("job", "invalid", 30, event);
            assertInstanceOf(Rejected.class, ManagedTransition.apply(SOURCE, "v1", parent, input));
        }
    }

    @Test
    void parentCancellationLeavesAnIntentPendingUntilDurableEvidenceArrives() throws IOException {
        var parent = transition(null, START).state();
        var id = parent.getAwaitedHandleId();
        var canceled = transition(parent, new Envelope("job", "cancel", 20, new Cancel()));
        assertEquals(List.of(new RequestCancellation(id)), canceled.commands());
        var closed = roundTrip(canceled.state());
        assertFalse(closed.getAwaitablesOrThrow(id).hasResult());
        assertThrows(IllegalArgumentException.class, () -> admit(closed));
        var report = new ChildReported(id, null, null, 25L);
        var settled = transition(closed, new Envelope("job", "absence", 30, report));
        assertEquals(settled, transition(settled.state(), new Envelope("job", "again", 40, report)));
        var snapshot = roundTrip(settled.state());
        assertEquals(20, snapshot.getHeader().getCanceledAt());
        var value = snapshot.getAwaitablesOrThrow(id).getResult();
        var failure = (ReLangFailure) StateValueCodec.fromProto(value, null);
        assertEquals("FunctionCanceled", failure.getMessage());
        assertEquals(new ReLangTimestamp(25), failure.member("canceledAt"));
    }
}
