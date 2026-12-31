package com.relang.bytecode;

import com.relang.nodes.ReLangFailure;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.ListValue;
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
        assertEquals(1, early.getResolutionCount());
        assertEquals(2 + early.getJoinsCount(), early.getCheckpoint().getAwaitablesCount());
        var done = reply(module, early, a, false).getState();
        assertEquals(flat ? "((1 & 2) & 2)" : "(1 & (2 & 2))", StateValueCodec.fromProto(done.getResult(), null).toString());
        assertEquals(2, done.getResolutionCount());
        StepProgram.load(module).validate(done);
    }

    private static LocalValue nestedLists(int wrappers) {
        var value = LocalValue.newBuilder().setListValue(ListValue.getDefaultInstance()).build();
        for (int i = 0; i < wrappers; i++) {
            value = LocalValue.newBuilder().setListValue(ListValue.newBuilder().addElements(value)).build();
        }
        return value;
    }

    @Test
    void reservesTheDeepestSharedProductBeforeAcceptingAnEarlyReply() throws IOException {
        var module = StepProgram.compile("""
                let a = dispatch("first", 1)
                let b = dispatch("other", 2)
                let inner = a and b
                let outer = inner and a
                await outer
                await dispatch("gate", 3)
                await outer
                """);
        var program = StepProgram.load(module);
        var started = program.step(START);
        var a = started.getCommands(0);
        var state = started.getState();
        // Five checkpoint wrappers, two product pairs, 45 list pairs and one
        // empty list wrapper use all 100 levels. The outer alias is shallower.
        var fits = Completion.newBuilder().setOperationId(a.getOperationId()).setValue(nestedLists(45)).build();
        var deep = fits.toBuilder().setValue(nestedLists(46)).build();
        var request = StepRequest.newBuilder().setState(state).setCompletion(deep);
        assertEquals(StepException.Kind.TOO_LARGE, assertThrows(StepException.class,
                () -> program.validateReply(deep, state, a)).kind());
        // Direct delivery can also represent a previously admitted receipt.
        var parked = program.step(request.build()).getState();
        program.validate(parked);
        assertEquals(StepException.Kind.TOO_LARGE, assertThrows(StepException.class,
                () -> reply(module, parked, started.getCommands(1), false)).kind());
        assertEquals("INVALID_VALUE", StepWire.response(program.step(StepWire.request(
                request.clone().setValidateOnly(true).build()))).getInvalidReply());

        program.validateReply(fits, state, a);
        var early = program.step(request.setCompletion(fits).build()).getState();
        var forged = early.toBuilder();
        var oversized = nestedLists(48);
        forged.getOperationsBuilder(0).setReplyDigest(StepProgram.replyDigest(oversized));
        var handle = early.getCheckpoint().getAwaitablesOrThrow(a.getOperationId());
        forged.getCheckpointBuilder().putAwaitables(a.getOperationId(), handle.toBuilder().setResult(oversized).build());
        assertEquals(StepException.Kind.TOO_LARGE, assertThrows(StepException.class,
                () -> program.validate(forged.build())).kind());

        var gate = reply(module, early, started.getCommands(1), false);
        assertEquals("gate", gate.getCommands(0).getAction());
        var done = reply(module, gate.getState(), gate.getCommands(0), false);
        assertEquals(fits.getValue(), done.getState().getResult().getProductValue().getComponents(1));
    }

    @Test
    void admissionReservesProductDepthEvenWhenTheLastReplyWouldFinish() throws IOException {
        var module = StepProgram.compile("""
                let a = dispatch("first", 1)
                let b = dispatch("other", 2)
                await (a and b)
                42
                """);
        var program = StepProgram.load(module);
        var started = program.step(START);
        var waiting = reply(module, started.getState(), started.getCommands(1), false).getState();
        var a = started.getCommands(0);
        var deep = Completion.newBuilder().setOperationId(a.getOperationId()).setValue(nestedLists(47)).build();
        assertEquals(StepException.Kind.TOO_LARGE, assertThrows(StepException.class,
                () -> program.validateReply(deep, waiting, a)).kind());
        var fits = deep.toBuilder().setValue(nestedLists(46)).build();
        program.validateReply(fits, waiting, a);
        var done = program.step(StepRequest.newBuilder().setState(waiting).setNowMillis(3).setCompletion(fits).build());
        assertEquals(42, done.getState().getResult().getLongValue());
    }

    @Test
    void laterJoinCannotInvalidateAnAlreadyQueuedReceipt() throws IOException {
        var module = StepProgram.compile("""
                let a = dispatch("other", 1)
                let b = dispatch("gate", 2)
                let c = dispatch("last", 3)
                await b
                await (a and c)
                42
                """);
        var program = StepProgram.load(module);
        var started = program.step(START);
        var a = started.getCommands(0);
        var queued = Completion.newBuilder().setOperationId(a.getOperationId()).setValue(nestedLists(47)).build();
        program.validateReply(queued, started.getState(), a);
        var joined = reply(module, started.getState(), started.getCommands(1), false).getState();
        assertThrows(StepException.class, () -> program.validateReply(queued, joined, a));
        program.validateQueuedReply(queued, joined, a);
        assertThrows(StepException.class, () -> program.validateQueuedReply(queued, joined, started.getCommands(1)));
        var parked = program.step(StepRequest.newBuilder().setState(joined).setNowMillis(2).setCompletion(queued).build());
        var saved = StepState.parseFrom(parked.getState().toByteArray());
        program.validateReply(queued, saved, saved.getOperations(0).getCommand());
        var duplicate = program.step(StepRequest.newBuilder().setState(saved).setNowMillis(2).setCompletion(queued).build());
        assertEquals(saved, duplicate.getState());
        var done = reply(module, saved, started.getCommands(2), false);
        assertEquals(42, done.getState().getResult().getLongValue());
        program.validate(done.getState());
    }

    @ParameterizedTest
    @ValueSource(strings = {"dispatch(\"other\", 2)", "timer(1ms)"})
    void rejectsJoiningAnAlreadyResolvedDeepValueBeforePublishingNewWork(String leaf) throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                let a = dispatch("first", 1)
                await a
                await (a and %s)
                """.formatted(leaf)));
        var started = program.step(START);
        var response = Completion.newBuilder().setOperationId(started.getCommands(0).getOperationId())
                .setValue(nestedLists(47)).build();
        program.validateReply(response, started.getState(), started.getCommands(0));
        assertEquals(StepException.Kind.TOO_LARGE, assertThrows(StepException.class, () -> program.step(
                StepRequest.newBuilder().setState(started.getState()).setCompletion(response).build())).kind());
    }

    @Test
    void refusesAnOverdeepDynamicJoinBeforePublishingItsLeaf() throws IOException {
        var module = StepProgram.compile("""
                var group = await dispatch("seed", 1)
                let leaf = dispatch("other", 2)
                group = leaf
                for i in 0..48 { group = group and leaf }
                await group
                """);
        var started = StepProgram.load(module).step(START);
        assertEquals(1, started.getCommandsCount());
        assertEquals(StepException.Kind.TOO_LARGE, assertThrows(StepException.class,
                () -> reply(module, started.getState(), started.getCommands(0), false)).kind());
    }

    @Test
    void closedOwnerNeverMaterializesAnOutstandingJoin() throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                let group = dispatch("first", 1) and dispatch("other", 2)
                42
                """));
        var started = program.step(START);
        var command = started.getCommands(0);
        var reply = Completion.newBuilder().setOperationId(command.getOperationId()).setValue(nestedLists(47)).build();
        program.validateReply(reply, started.getState(), command);
        var late = program.step(StepRequest.newBuilder().setState(started.getState()).setCompletion(reply).build());
        var closed = program.settleClosed(started.getState(), late);
        assertEquals(42, closed.getResult().getLongValue());
        assertEquals(0, closed.getJoins(0).getResolutionOrder());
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
