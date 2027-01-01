package com.relang.bytecode;

import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepReconciliationTest {
    private static StepResponse step(byte[] module, StepRequest.Builder request) throws IOException {
        return StepWire.response(StepProgram.load(module).step(StepWire.request(request.build())));
    }

    private static StepRequest.Builder input(StepState state, long now, String... unknown) {
        return StepRequest.newBuilder().setState(state).setNowMillis(now).setControl(Control.newBuilder()
                .setGeneration(1).setRevision(now).setLifecycle("Running")
                .addAllUncertainOperationIds(List.of(unknown).stream().sorted().toList()));
    }

    private static Completion confirmed(String id) {
        return Completion.newBuilder().setOperationId(id).setValue(StateValueCodec.toProto(1L)).build();
    }

    @Test
    void twoLostRepliesKeepTheTimerWinnerParkedEvenWithDiscardedHandles() throws IOException {
        var module = StepProgram.compile("""
                let a = dispatch("first", 1)
                dispatch("second", 1)
                let winner = await (timer(1ms) or a)
                (winner & now())
                """);
        var first = step(module, StepRequest.newBuilder().setStart("order").setNowMillis(1));
        var a = first.getCommands(0).getOperationId();
        var b = first.getCommands(1).getOperationId();
        var id = first.getTimers(0).getOperationId();
        var ready = step(module, input(first.getState(), 3, a, b).setTimerFired(TimerFired.newBuilder()
                .setOperationId(id).setFiredAt(2))).getState();
        assertTrue(ready.getReconciliationReady());
        assertEquals(id, ready.getJoins(0).getWinner());
        assertThrows(StepException.class, () -> step(module, input(ready, 4).clearControl()
                .setResume(Continue.getDefaultInstance())));
        var resume = input(ready, 4).setResume(Continue.getDefaultInstance());
        assertThrows(StepException.class, () -> StepProgram.load(module).step(resume.clone()
                .setControl(Control.getDefaultInstance()).build()));
        // A locked journal may independently prove both earlier sends had no effect and fence them.
        assertTrue(StepProgram.load(module).step(resume.build()).getState().hasResult());
        assertThrows(StepException.class, () -> StepProgram.load(module).validate(ready.toBuilder()
                .clearReconciliationReady().build()));
        assertEquals(ready, step(module, input(ready, 4, a, b).setResume(Continue.getDefaultInstance())).getState());
        var one = step(module, input(ready, 5, a, b).setCompletion(confirmed(a))).getState();
        assertTrue(one.hasCheckpoint());
        assertEquals(id, one.getJoins(0).getWinner());
        assertThrows(StepException.class, () -> step(module, input(one, 6, a, b).setCompletion(confirmed(b))));
        var done = step(module, input(one, 7, b).setCompletion(confirmed(b))).getState();
        assertFalse(done.getReconciliationReady());
        assertTrue(done.hasResult());
        assertEquals(id, done.getJoins(0).getWinner());
        assertEquals(7, done.getResult().getProductValue().getComponents(1).getTimestampMillis());
    }

    @Test
    void reservedVerdictSurvivesParentCancellationOfChild() throws IOException {
        var module = StepProgram.compile("""
                fn child(): Int { await dispatch("first", 1); 1 }
                await spawn child()
                """);
        var parent = step(module, StepRequest.newBuilder().setStart("order"));
        var start = StepProtocol.childStart(parent.getState(), parent.getCommands(0).getOperationId(), 1);
        var child = step(module, start.toBuilder().addActionTimeouts(
                ActionTimeout.newBuilder().setActionName("first").setTimeoutMillis(5))).getState();
        var id = child.getOperations(0).getCommand().getOperationId();
        var timeout = step(module, input(child, 10).setTick(Tick.newBuilder().setFiredAt(10)))
                .getSettledActions(0).getValue();
        var canceled = step(module, input(child, 11).setCancel(Continue.getDefaultInstance())
                .setCanceledByParent(true)).getState();
        var late = input(canceled, 10, id).setNoEffect(NoEffect.newBuilder().setOperationId(id)
                .setFailure(timeout).setReservedBeforeClosure(true));
        late.getControlBuilder().addCanceledOperationIds(id);
        var settled = step(module, late);
        assertTrue(settled.getState().hasCanceled());
        assertEquals(timeout, settled.getSettledActions(0).getValue());
    }

    @Test
    void uncertainDeadlineNeedsAResultOrFencedVerdict() throws IOException {
        var module = StepProgram.compile("await dispatch(\"first\", 1)");
        var first = step(module, StepRequest.newBuilder().setStart("order").setNowMillis(1)
                .addActionTimeouts(ActionTimeout.newBuilder().setActionName("first").setTimeoutMillis(5)));
        var state = first.getState();
        var id = first.getCommands(0).getOperationId();
        var tick = Tick.newBuilder().setFiredAt(10);
        assertEquals(state, step(module, input(state, 10, id).setTick(tick)).getState());
        assertThrows(StepException.class, () -> step(module, input(state, 10, id, id).setTick(tick)));
        assertThrows(StepException.class, () -> step(module, input(state, 10, "missing").setTick(tick)));
        var conflict = input(state, 10, id).setTick(tick);
        conflict.getControlBuilder().addWithdrawableOperationIds(id);
        assertThrows(StepException.class, () -> step(module, conflict));
        assertEquals(1, step(module, input(state, 11, id).setCompletion(confirmed(id))).getState().getResult().getLongValue());
        var timeout = step(module, input(state, 10).setTick(tick)).getSettledActions(0).getValue();
        var unfenced = input(state, 10, id).setCompletion(Completion.newBuilder().setOperationId(id).setValue(timeout));
        assertEquals("INVALID_VALUE", step(module, unfenced.clone().setValidateOnly(true)).getInvalidReply());
        assertThrows(StepException.class, () -> step(module, unfenced));
        var verdict = NoEffect.newBuilder().setOperationId(id).setFailure(timeout);
        assertEquals(timeout, step(module, input(state, 10, id).setNoEffect(verdict)).getState().getResult());
        verdict.setReservedBeforeClosure(true);
        assertThrows(StepException.class, () -> step(module, input(state, 10, id).setNoEffect(verdict)));
        var canceled = StepProgram.load(module).step(StepRequest.newBuilder().setState(state)
                .setCancel(Continue.getDefaultInstance()).build()).getState();
        var late = input(canceled, 10, id).setNoEffect(verdict);
        late.getControlBuilder().addCanceledOperationIds(id);
        var settled = step(module, late);
        assertTrue(settled.getState().hasCanceled());
        assertEquals(timeout, settled.getSettledActions(0).getValue());
    }
}
