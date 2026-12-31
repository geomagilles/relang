package com.relang.bytecode;

import com.relang.nodes.IntegerLimits;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangList;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.ListValue;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepRaceTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("race").setNowMillis(1).build();

    private static StepResponse reply(byte[] module, StepState state, Dispatch command, boolean fail) throws IOException {
        var value = fail ? StateValueCodec.toProto(ReLangFailure.dispatch(state.getExecutionId(), command.getOperationId(),
                2, command.getAction(), "unavailable")) : command.getArgument();
        var request = StepRequest.newBuilder().setState(state).setNowMillis(2)
                .setCompletion(Completion.newBuilder().setOperationId(command.getOperationId()).setValue(value));
        return StepWire.response(StepProgram.load(module).step(StepWire.request(request.build())));
    }

    private static List<String> causes(ReLangFailure failure) {
        assertEquals("OrFailed", failure.getMessage());
        return ((ReLangList) failure.member("causes")).elements().stream()
                .map(item -> ((ReLangFailure) item).sourceId()).toList();
    }

    @Test
    void sameTransitionUsesOperandOrderEvenWhenCreationOrderIsReversed() throws IOException {
        var module = StepProgram.compile("""
                let a = dispatch("echo", 1)
                let x = a or dispatch("echo", 2)
                let y = a or dispatch("echo", 3)
                let group = y or x
                await group
                await dispatch("gate", 4)
                let winner = wait group catch return
                winner == y
                """);
        var program = StepProgram.load(module);
        var first = program.step(START);
        var early = reply(module, first.getState(), first.getCommands(0), false);
        var saved = early.getState();
        assertEquals(1, saved.getResolutionCount());
        assertEquals(3, saved.getJoinsCount());
        assertTrue(saved.getJoinsList().stream().allMatch(j -> j.getRace() && j.getResolutionOrder() == 1));
        assertEquals(saved.getJoins(1).getId(), saved.getJoins(2).getWinner());
        assertFalse(saved.getOperationsList().stream().anyMatch(StepOperation::getCancellationRequested));
        var forged = saved.toBuilder();
        forged.getJoinsBuilder(2).setWinner(saved.getJoins(0).getId());
        assertThrows(StepException.class, () -> program.validate(forged.build()));
        var done = reply(module, saved, early.getCommands(0), false).getState();
        assertTrue(done.getResult().getBoolValue());
        var late = reply(module, done, first.getCommands(1), false).getState();
        assertEquals(done.getJoinsList(), late.getJoinsList());
        assertEquals(done.getResult(), late.getResult());
        program.validate(late);
    }

    @Test
    void formationAfterBothRepliesUsesDurableOrderAndItsOwnDecisionPosition() throws IOException {
        var module = StepProgram.compile("""
                let a = dispatch("echo", 1)
                let b = dispatch("echo", 1)
                await a
                let race = a or b
                let winner = wait race catch return
                winner == b
                """);
        var first = StepProgram.load(module).step(START);
        var b = first.getCommands(1);
        var early = reply(module, first.getState(), b, false).getState();
        assertEquals(0, early.getJoinsCount());
        var done = reply(module, early, first.getCommands(0), false).getState();
        assertTrue(done.getResult().getBoolValue());
        assertEquals(b.getOperationId(), done.getJoins(0).getWinner());
        assertEquals(3, done.getJoins(0).getResolutionOrder());
        var program = StepProgram.load(module);
        program.validate(done);
        var wrong = done.toBuilder();
        wrong.getJoinsBuilder(0).setWinner(first.getCommands(0).getOperationId());
        assertThrows(StepException.class, () -> program.validate(wrong.build()));
    }

    @Test
    void losingSharedOperandCanStillCompleteAJoinWhileCallerIsWaiting() throws IOException {
        var module = StepProgram.compile("""
                let a = dispatch("echo", 1)
                let b = dispatch("echo", 2)
                let c = dispatch("echo", 3)
                let race = a or b
                let pair = b and c
                await pair
                let winner = wait race catch return
                if winner == a { await pair } else { 0 }
                """);
        var started = StepProgram.load(module).step(START);
        var a = started.getCommands(0);
        var won = reply(module, started.getState(), a, false).getState();
        assertEquals(a.getOperationId(), won.getJoins(0).getWinner());
        assertFalse(won.getOperations(1).getCancellationRequested());
        var pending = reply(module, won, started.getCommands(1), false).getState();
        assertEquals(won.getJoins(0), pending.getJoins(0));
        var done = reply(module, pending, started.getCommands(2), false).getState();
        assertEquals("(2 & 3)", StateValueCodec.fromProto(done.getResult(), null).toString());
        assertEquals(won.getJoins(0), done.getJoins(0));
        StepProgram.load(module).validate(done);
    }

    @Test
    void flatFailureRetainsSourceOrderAcrossReverseReplies() throws IOException {
        var module = StepProgram.compile("""
                let a = dispatch("a", 1)
                let b = dispatch("b", 2)
                let c = dispatch("c", 3)
                await (a or b or c)
                """);
        var started = StepProgram.load(module).step(START);
        var state = started.getState();
        for (var command : started.getCommandsList().reversed()) state = reply(module, state, command, true).getState();
        assertEquals(1, state.getJoinsCount());
        var failure = (ReLangFailure) StateValueCodec.fromProto(state.getResult(), null);
        assertEquals(started.getCommandsList().stream().map(Dispatch::getOperationId).toList(), causes(failure));
        var forged = state.toBuilder();
        forged.getJoinsBuilder(0).setChildren(0, started.getCommands(1).getOperationId());
        var program = StepProgram.load(module);
        program.validate(state);
        assertThrows(StepException.class, () -> program.validate(forged.build()));
    }

    @Test
    void nestedRepeatedFailureSurvivesCheckpointAndPruning() throws IOException {
        var module = StepProgram.compile("""
                let a = dispatch("a", 1)
                let x = a or a
                let y = x or x
                let original = await y
                await dispatch("gate", 2)
                original
                """);
        var start = StepProgram.load(module).step(START);
        var failed = reply(module, start.getState(), start.getCommands(0), true);
        var done = reply(module, failed.getState(), failed.getCommands(0), false).getState();
        var x = done.getJoins(0).getId();
        var a = start.getCommands(0).getOperationId();
        var outer = (ReLangFailure) StateValueCodec.fromProto(done.getResult(), null);
        assertEquals(List.of(x, x), causes(outer));
        var children = ((ReLangList) outer.member("causes")).elements();
        assertEquals(children.getFirst(), children.getLast());
        assertEquals(List.of(a, a), causes((ReLangFailure) children.getFirst()));
        StepProgram.load(module).validate(done);
    }

    @Test
    void raceAddsNoProductWrapperButReservesTheEnclosingJoin() throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                let a = dispatch("a", 1)
                let race = a or dispatch("b", 2)
                await (race and dispatch("c", 3))
                """));
        var started = program.step(START);
        var a = started.getCommands(0);
        var reply = Completion.newBuilder().setOperationId(a.getOperationId());
        var value = LocalValue.newBuilder().setListValue(ListValue.getDefaultInstance()).build();
        for (int i = 0; i < 46; i++) value = LocalValue.newBuilder().setListValue(ListValue.newBuilder().addElements(value)).build();
        program.validateReply(reply.setValue(value).build(), started.getState(), a);
        var deep = reply.setValue(LocalValue.newBuilder().setListValue(ListValue.newBuilder().addElements(value))).build();
        assertEquals(StepException.Kind.TOO_LARGE, assertThrows(StepException.class,
                () -> program.validateReply(deep, started.getState(), a)).kind());
    }

    @Test
    void terminalPanicReplaysWinningPathWithoutCancelingTheWinner() throws IOException {
        var module = StepProgram.compile("""
                let a = dispatch("a", 1)
                let b = dispatch("b", 2)
                await (a or b)
                let zero = 0
                1 / zero
                """);
        var program = StepProgram.load(module);
        var start = program.step(START.toBuilder().setStart("x".repeat(4096))
                .setIntegerProfile(IntegerLimits.defaults().toBuilder().setSnapshotBytes(7000)).build());
        var b = start.getCommands(1);
        var terminal = reply(module, start.getState(), b, false);
        assertTrue(terminal.hasTerminalPanic());
        var closed = program.closePanic(start.getState(), terminal);
        assertEquals(b.getOperationId(), closed.getJoins(0).getWinner());
        assertEquals(1, closed.getResolutionCount());
        assertEquals("owner", closed.getOperations(0).getCancellationReason());
        assertFalse(closed.getOperations(1).getCancellationRequested());
        program.validate(closed);
    }
}
