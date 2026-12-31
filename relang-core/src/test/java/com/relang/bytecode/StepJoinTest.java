package com.relang.bytecode;

import com.relang.nodes.ReLangFailure;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepJoinTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("join").setNowMillis(1).build();

    private static StepResponse reply(byte[] module, StepState state, Dispatch command, boolean fail) throws IOException {
        var value = fail ? StateValueCodec.toProto(ReLangFailure.dispatch("join", command.getOperationId(),
                2, command.getAction(), "unavailable")) : command.getArgument();
        var request = StepRequest.newBuilder().setState(state).setNowMillis(2)
                .setCompletion(Completion.newBuilder().setOperationId(command.getOperationId()).setValue(value));
        return StepWire.response(StepProgram.load(module).step(StepWire.request(request.build())));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a and b and b", "a and (b and b)", "a and pair"})
    void restoresDirectEdgesAndCollectsInSourceOrder(String expression) throws IOException {
        boolean flat = expression.equals("a and b and b");
        var module = StepProgram.compile("""
                let a = dispatch("echo", 1)
                let b = dispatch("echo", 2)
                """ + (expression.endsWith("pair") ? "let pair = b and b\n" : "") + "await (" + expression + ")");
        var start = StepProgram.load(module).step(START);
        var a = start.getCommands(0);
        var b = start.getCommands(1);
        var state = start.getState();
        assertEquals(2, start.getCommandsCount());
        assertEquals(flat ? 1 : 2, state.getJoinsCount());
        var outer = state.getJoinsList().getLast();
        assertEquals(outer.getId(), state.getCheckpoint().getAwaitedHandleId());
        assertEquals(flat ? List.of(a.getOperationId(), b.getOperationId(), b.getOperationId())
                : List.of(a.getOperationId(), state.getJoins(0).getId()), outer.getChildrenList());
        var early = reply(module, state, b, false).getState();
        assertTrue(early.hasCheckpoint());
        assertEquals(flat ? 1 : 2, early.getResolutionCount());
        assertEquals(2 + early.getJoinsCount(), early.getCheckpoint().getAwaitablesCount());
        var done = reply(module, early, a, false).getState();
        assertEquals(flat ? "((1 & 2) & 2)" : "(1 & (2 & 2))", StateValueCodec.fromProto(done.getResult(), null).toString());
        assertEquals(2 + done.getJoinsCount(), done.getResolutionCount());
        StepProgram.load(module).validate(done);
    }

    @Test
    void failedJoinLeavesSiblingLiveAndKeepsTheOriginalCause() throws IOException {
        var module = StepProgram.compile("""
                let a = dispatch("load", 1)
                let b = dispatch("notify", 2)
                let group = a and b
                let result = await group
                await b
                result
                """);
        var program = StepProgram.load(module);
        var start = program.step(START);
        var a = start.getCommands(0);
        var b = start.getCommands(1);
        var failed = reply(module, start.getState(), a, true).getState();
        assertEquals(b.getOperationId(), failed.getCheckpoint().getAwaitedHandleId());
        assertFalse(failed.getOperations(1).getCancellationRequested());
        assertEquals(a.getOperationId(), failed.getJoins(0).getWinner());
        var done = reply(module, failed, b, false).getState();
        var result = (ReLangFailure) StateValueCodec.fromProto(done.getResult(), null);
        assertEquals("AndFailed", result.getMessage());
        assertEquals(done.getJoins(0).getId(), result.sourceId());
        assertEquals(a.getOperationId(), ((ReLangFailure) result.member("cause")).sourceId());
        program.validate(done);
        for (var forged : List.of(done.getJoins(0).toBuilder().setWinner(b.getOperationId()),
                done.getJoins(0).toBuilder().setChildren(0, done.getJoins(0).getId()),
                done.getJoins(0).toBuilder().setResolutionOrder(1),
                done.getJoins(0).toBuilder().setFailureDigest(done.getOperations(0).getReplyDigest()))) {
            assertThrows(StepException.class, () -> program.validate(done.toBuilder().setJoins(0, forged).build()));
        }
    }

    @Test
    void createsRightOperandEvenWhenTheLeftFailureIsAlreadyKnown() throws IOException {
        var module = StepProgram.compile("""
                let a = dispatch("first", 1)
                await a
                let group = a and dispatch("other", 2)
                let result = await group
                await dispatch("gate", 3)
                result
                """);
        var started = StepProgram.load(module).step(START);
        var first = started.getCommands(0);
        var decision = reply(module, started.getState(), first, true);
        assertEquals(List.of("other", "gate"), decision.getCommandsList().stream().map(Dispatch::getAction).toList());
        assertEquals(first.getOperationId(), decision.getState().getJoins(0).getWinner());
        assertFalse(decision.getState().getOperations(1).getCancellationRequested());
        var closed = reply(module, decision.getState(), decision.getCommands(1), false).getState();
        assertEquals("AndFailed", closed.getResult().getFailure().getTypeName());
        StepProgram.load(module).validate(closed);
    }

    @Test
    void failureClosingOwnerRequestsCancellationButKeepsLateEvidence() throws IOException {
        var module = StepProgram.compile("await (dispatch(\"load\", 1) and dispatch(\"notify\", 2))");
        var start = StepProgram.load(module).step(START);
        var failed = reply(module, start.getState(), start.getCommands(0), true).getState();
        assertEquals("owner", failed.getOperations(1).getCancellationReason());
        var late = reply(module, failed, start.getCommands(1), false).getState();
        assertEquals(failed.getResult(), late.getResult());
        assertEquals(failed.getJoinsList(), late.getJoinsList());
        assertEquals(3, late.getResolutionCount());
        StepProgram.load(module).validate(late);
    }

    @Test
    void refusesMissingJoinHistoryAfterSuccessfulClosure() throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                let a = dispatch("echo", 1)
                let b = dispatch("echo", 2)
                let group = a and b
                42
                """));
        var done = program.step(START).getState();
        assertEquals(1, done.getJoinsCount());
        program.validate(done);
        assertThrows(StepException.class, () -> program.validate(done.toBuilder().clearJoins().build()));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reconstructsTheSameJoinDecisionWhenPanicExceedsSnapshotBudget(boolean tick) throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                let a = dispatch("echo", 1)
                let b = dispatch("echo", 2)
                await (a and b)
                let n = 0
                1 / n
                """));
        var execution = "x".repeat(4096);
        var start = START.toBuilder().setStart(execution)
                .addActionTimeouts(ActionTimeout.newBuilder().setActionName("echo").setTimeoutMillis(1));
        var state = program.step(start.setIntegerProfile(IntegerLimits.defaults().toBuilder()
                .setSnapshotBytes(7000)).build()).getState();
        assertTrue(state.hasCheckpoint());
        var first = state.getOperations(0).getCommand().getOperationId();
        var request = StepRequest.newBuilder().setState(state).setNowMillis(7);
        if (tick) request.setTick(Tick.newBuilder().setFiredAt(3));
        else request.setCompletion(Completion.newBuilder().setOperationId(first).setValue(StateValueCodec.toProto(
                ReLangFailure.dispatch(execution, first, 2, "echo", "unavailable"))));
        var terminal = StepWire.response(program.step(StepWire.request(request.build())));
        assertTrue(terminal.hasTerminalPanic());
        assertEquals(tick ? 3 : 7, terminal.getJoinResolutionTime());
        var closed = program.closePanic(state, terminal);
        program.validate(closed);
        assertEquals(first, closed.getJoins(0).getWinner());
        assertEquals(2, closed.getJoins(0).getResolutionOrder());
        assertEquals(tick ? 3 : 2, closed.getResolutionCount());
        assertThrows(StepException.class, () -> program.closePanic(state,
                terminal.toBuilder().clearJoinResolutionTime().build()));
        var roomy = state.toBuilder().setIntegerProfile(IntegerLimits.defaults()).build();
        var direct = program.step(request.setState(roomy).build()).getState();
        assertTrue(direct.hasPanic());
        assertEquals(direct, closed.toBuilder().setIntegerProfile(IntegerLimits.defaults()).build());
    }

    @Test
    void tickInterleavesAggregateDecisionsAndPrimitiveFailures() throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                let a = dispatch("echo", 1)
                let b = dispatch("echo", 2)
                await (a and b)
                """));
        var start = program.step(START.toBuilder().addActionTimeouts(
                ActionTimeout.newBuilder().setActionName("echo").setTimeoutMillis(1)).build());
        var done = program.step(StepRequest.newBuilder().setState(start.getState())
                .setNowMillis(3).setTick(Tick.newBuilder().setFiredAt(2)).build()).getState();
        assertEquals(1, done.getOperations(0).getResolutionOrder());
        assertEquals(2, done.getJoins(0).getResolutionOrder());
        assertEquals(3, done.getOperations(1).getResolutionOrder());
        assertEquals(start.getCommands(0).getOperationId(), done.getJoins(0).getWinner());
        program.validate(done);
    }
}
