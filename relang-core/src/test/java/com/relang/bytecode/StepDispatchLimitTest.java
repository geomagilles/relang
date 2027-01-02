package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.StateValueCodec;
import com.relang.nodes.WideInt;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigInteger;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepDispatchLimitTest {
    private static final String PAIR = """
            let a = dispatch("echo", 1)
            let b = dispatch("echo", 2)
            let jobs = [b, a, b]
            jobs.concurrency(1)
            """;

    private static StepRequest.Builder start() {
        return StepRequest.newBuilder().setStart("shop").setNowMillis(1);
    }

    private static StepResponse send(byte[] module, StepRequest.Builder request) throws IOException {
        var input = StepWire.request(request.build());
        var bytes = StepProgram.load(module).step(input);
        // Retry before commit with the same event, in a fresh program instance.
        assertArrayEquals(bytes, StepProgram.load(module).step(input));
        var response = StepWire.response(bytes);
        if (response.hasState()) StepProgram.load(module).validate(response.getState().toByteArray());
        return response;
    }

    private static StepRequest.Builder reply(StepState state, int position) {
        var command = state.getOperations(position).getCommand();
        return StepRequest.newBuilder().setState(state).setNowMillis(5).setCompletion(Completion.newBuilder()
                .setOperationId(command.getOperationId()).setValue(command.getArgument()));
    }

    private static StepRequest.Builder failure(StepState state, int position) {
        var command = state.getOperations(position).getCommand();
        var error = ReLangFailure.dispatch("shop", command.getOperationId(), 5, command.getAction(), "offline");
        var request = reply(state, position);
        request.getCompletionBuilder().setValue(StateValueCodec.toProto(error));
        return request;
    }

    private static Control.Builder uncertain(StepState state, int position) {
        return Control.newBuilder().setGeneration(1).setRevision(2).setLifecycle("Running")
                .addUncertainOperationIds(state.getOperations(position).getCommand().getOperationId());
    }

    @Test
    void closedRefillRemainsUsableAtExactSnapshotBound() throws IOException {
        var module = StepProgram.compile(PAIR + "42");
        var profile = IntegerLimits.defaults().toBuilder().setSnapshotBytes(8192);
        var size = StepWire.frame(send(module, start().setIntegerProfile(profile))).length;
        var initial = send(module, start().setIntegerProfile(profile.setSnapshotBytes(size)));
        assertEquals(size, StepWire.frame(initial).length);
        var refill = send(module, reply(initial.getState(), 0));
        assertEquals(1, refill.getCommandsCount());
        assertFalse(refill.getState().getOperations(1).getQueued());
        var done = send(module, reply(refill.getState(), 1));
        assertEquals(42, done.getState().getResult().getLongValue());
        assertEquals(2, done.getState().getResolutionCount());
    }

    @Test
    void creationOrderWinsAndAliasesSurviveRefillAndReplay() throws IOException {
        var module = StepProgram.compile(PAIR + "await jobs");
        var step = send(module, start());
        var state = step.getState();
        assertEquals(List.of(0L, 1L), state.getDispatchLimits(0).getOrdinalsList());
        assertEquals(List.of(state.getOperations(0).getCommand()), step.getCommandsList());
        assertTrue(state.getOperations(1).getQueued());
        assertEquals("REJECTED_COMPLETION", send(module, reply(state, 1)).getEventRefused());
        var first = reply(state, 0);
        var refill = send(module, first);
        assertEquals(List.of(state.getOperations(1).getCommand()), refill.getCommandsList());
        assertFalse(refill.getState().getOperations(1).getQueued());
        var replay = send(module, first.setState(refill.getState()));
        assertEquals(refill.getState(), replay.getState());
        assertEquals(0, replay.getCommandsCount());
        var done = send(module, reply(replay.getState(), 1)).getState();
        assertEquals(List.of(2L, 1L, 2L).stream().map(StateValueCodec::toProto).toList(),
                done.getResult().getListValue().getElementsList());
    }

    @Test
    void uncertaintyDefersRefillOnlyWhenTheCallerIsReadyToWithdraw() throws IOException {
        var prefix = PAIR + "let c = dispatch(\"outside\", 3)\n";
        var module = StepProgram.compile(prefix + "await a; b.cancel(); await b");
        var first = send(module, start());
        var state = first.getState();
        assertEquals(List.of(state.getOperations(0).getCommand(), state.getOperations(2).getCommand()), first.getCommandsList());
        var parked = send(module, reply(state, 0).setControl(uncertain(state, 2)));
        assertTrue(parked.getState().getReconciliationReady());
        assertTrue(parked.getState().getOperations(1).getQueued());
        assertEquals(0, parked.getCommandsCount());
        var done = send(module, reply(parked.getState(), 2).setControl(uncertain(state, 2)));
        assertEquals(0, done.getCommandsCount());
        assertEquals("ActionCanceled", done.getState().getResult().getFailure().getTypeName());
        assertFalse(done.getState().getOperations(1).getQueued());

        var unsatisfied = StepProgram.compile(prefix + "await b");
        var waiting = send(unsatisfied, start()).getState();
        var refill = send(unsatisfied, reply(waiting, 0).setControl(uncertain(waiting, 2)));
        assertFalse(refill.getState().getReconciliationReady());
        assertEquals(List.of(waiting.getOperations(1).getCommand()), refill.getCommandsList());
    }

    @Test
    void failureRefillsImmediatelyButFallbackRunsOnlyInListOrder() throws IOException {
        var module = StepProgram.compile("""
                let jobs = [1,2,3,4].map { dispatch("echo", it) }.concurrency(3)
                jobs.map { await it catch { e -> await dispatch("fallback", 0) } }
                """);
        var first = send(module, start());
        assertEquals(3, first.getCommandsCount());
        var refill = send(module, failure(first.getState(), 1));
        assertEquals(List.of(first.getState().getOperations(3).getCommand()), refill.getCommandsList());
        var fallback = send(module, reply(refill.getState(), 0));
        assertEquals(1, fallback.getCommandsCount());
        assertEquals("fallback", fallback.getCommands(0).getAction());
        var third = send(module, reply(fallback.getState(), 4));
        var fourth = send(module, reply(third.getState(), 2));
        var done = send(module, reply(fourth.getState(), 3));
        assertEquals(List.of(1L, 0L, 3L, 4L).stream().map(StateValueCodec::toProto).toList(),
                done.getState().getResult().getListValue().getElementsList());
    }

    @Test
    void lateSettlementsRefillOnlyAfterSuccessfulClosure() throws IOException {
        var module = StepProgram.compile(PAIR + "42");
        var first = send(module, start());
        assertEquals(42L, first.getState().getResult().getLongValue());
        assertEquals(1, first.getCommandsCount());
        var late = send(module, failure(first.getState(), 0));
        var program = StepProgram.load(module);
        var next = program.settleClosed(first.getState(), late);
        assertEquals(42L, next.getResult().getLongValue());
        assertEquals(List.of(first.getState().getOperations(1).getCommand()), late.getCommandsList());
        assertThrows(StepException.class, () -> program.settleClosed(first.getState(), late.toBuilder().clearCommands().build()));
        var settled = send(module, reply(next, 1));
        assertEquals(0, settled.getCommandsCount());
        assertEquals(2, settled.getState().getResolutionCount());

        var failed = StepProgram.compile(PAIR + "let outcome = await a; dispatch(\"never\", 0); outcome");
        var waiting = send(failed, start());
        var failure = send(failed, failure(waiting.getState(), 0));
        assertTrue(failure.getState().getResult().hasFailure());
        assertEquals(0, failure.getCommandsCount());
        for (int i : List.of(1, 2)) {
            assertTrue(failure.getState().getOperations(i).getQueued());
            assertTrue(failure.getState().getOperations(i).getCancellationRequested());
        }
    }

    @Test
    void exactIntegerBoundsAndOverlapAreCheckedBeforeDispatch() throws IOException {
        var huge = StepProgram.compile(PAIR.replace("concurrency(1)", "concurrency(18446744073709551617)") + "await jobs");
        var step = send(huge, start());
        assertEquals(2, step.getCommandsCount());
        var value = new WideInt(BigInteger.ONE.shiftLeft(64).add(BigInteger.ONE));
        assertEquals(StateValueCodec.toProto(value), step.getState().getDispatchLimits(0).getLimit());
        assertEquals(0, send(huge, reply(step.getState(), 0)).getCommandsCount());
        for (var n : List.of("0", "-18446744073709551615")) {
            var empty = StepProgram.compile("let xs: [*Int] = []; xs.concurrency(" + n + "); 42");
            var panic = send(empty, start());
            assertEquals("INVALID_CONCURRENCY", panic.getState().getPanic().getCode());
            assertEquals(0, panic.getCommandsCount());
        }
        var overlap = send(StepProgram.compile(PAIR + "[a].concurrency(1); await a"), start());
        assertEquals("OVERLAPPING_LIMITS", overlap.getState().getPanic().getCode());
        assertEquals(0, overlap.getCommandsCount());
    }

    @Test
    void onlyUncommittedActionsReceiveNewMembershipAcrossPartialMap() throws IOException {
        var module = StepProgram.compile("""
                fn make(n: Int) {
                    let a = dispatch("echo", n)
                    if n == 1 { await dispatch("gate", 0) }
                    a
                }
                let jobs = [1,2,3].map { make(it) }.concurrency(1)
                await jobs
                """);
        var first = send(module, start());
        assertEquals(2, first.getCommandsCount());
        assertEquals(0, first.getState().getDispatchLimitsCount());
        var second = send(module, reply(first.getState(), 1));
        assertEquals(List.of(2L, 3L), second.getState().getDispatchLimits(0).getOrdinalsList());
        assertEquals(List.of(second.getState().getOperations(2).getCommand()), second.getCommandsList());
        var third = send(module, reply(second.getState(), 2));
        assertEquals(List.of(second.getState().getOperations(3).getCommand()), third.getCommandsList());
        var fourth = send(module, reply(third.getState(), 0));
        assertEquals(0, fourth.getCommandsCount());
        var done = send(module, reply(fourth.getState(), 3));
        assertEquals(List.of(1L, 2L, 3L).stream().map(StateValueCodec::toProto).toList(),
                done.getState().getResult().getListValue().getElementsList());
    }

    @Test
    void mixedGroupExcludesSpawnsTimersAndReceives() throws IOException {
        var module = StepProgram.compile("""
                signal Reply { n: Int }
                fn child() = 1
                let c = spawn child()
                let t = timer(1ms)
                let r = receive<Reply>()
                let a = dispatch("echo", 1)
                let b = dispatch("echo", 2)
                [c,t,r,a,b].concurrency(1)
                await b
                """);
        var first = send(module, start());
        var state = first.getState();
        assertEquals(1, first.getTimersCount());
        assertEquals(1, state.getReceivesCount());
        assertEquals(2, first.getCommandsCount());
        assertTrue(first.getCommands(0).getIsSpawn());
        assertEquals(List.of(3L, 4L), state.getDispatchLimits(0).getOrdinalsList());
        var second = send(module, reply(state, 1));
        assertEquals(List.of(state.getOperations(2).getCommand()), second.getCommandsList());
        var bad = state.toBuilder();
        bad.getDispatchLimitsBuilder(0).setOrdinals(0, 0);
        reject(StepProgram.load(module), bad);
    }

    @Test
    void synchronousAwaitLeavesNewWorkEligibleAndLaterCallsCannotReconfigureCommittedWork() throws IOException {
        var module = StepProgram.compile("""
                let ready = dispatch("old", 0)
                ready.cancel()
                let a = dispatch("echo", 1)
                let b = dispatch("echo", 2)
                await ready catch 0
                let jobs = [a,b].concurrency(1)
                await dispatch("gate", 3)
                jobs.concurrency(2)
                await jobs
                """);
        var first = send(module, start());
        assertEquals(List.of(1L, 2L), first.getState().getDispatchLimits(0).getOrdinalsList());
        assertEquals(2, first.getCommandsCount());
        var gated = send(module, reply(first.getState(), 3));
        assertEquals(first.getState().getDispatchLimitsList(), gated.getState().getDispatchLimitsList());
        assertEquals(0, gated.getCommandsCount());
        var second = send(module, reply(gated.getState(), 1));
        assertEquals(List.of(gated.getState().getOperations(2).getCommand()), second.getCommandsList());
    }

    @Test
    void cancellationRequestAloneDoesNotReleaseAnAdmittedSlot() throws IOException {
        var module = StepProgram.compile(PAIR + "await dispatch(\"gate\", 0); a.cancel(); await b");
        var first = send(module, start());
        var canceled = send(module, reply(first.getState(), 2));
        assertTrue(canceled.getState().getOperations(0).getCancellationRequested());
        assertTrue(canceled.getState().getOperations(1).getQueued());
        assertEquals(0, canceled.getCommandsCount());
        var released = send(module, reply(canceled.getState(), 0));
        assertEquals(List.of(first.getState().getOperations(1).getCommand()), released.getCommandsList());
    }

    @Test
    void clockCanExpireAQueuedActionWithoutEverAdmittingIt() throws IOException {
        var module = StepProgram.compile(PAIR + "42");
        var closed = send(module, start().addActionTimeouts(ActionTimeout.newBuilder()
                .setActionName("echo").setTimeoutMillis(5))).getState();
        var late = send(module, StepRequest.newBuilder().setState(closed).setNowMillis(7)
                .setTick(Tick.newBuilder().setFiredAt(6)));
        assertEquals(2, late.getSettledActionsCount());
        assertEquals(0, late.getCommandsCount());
        var state = StepProgram.load(module).settleClosed(closed, late);
        assertFalse(state.getOperations(1).getQueued());
        assertTrue(state.getOperations(1).getFailed());
        assertEquals(42, state.getResult().getLongValue());
    }

    @Test
    void rejectsForgedLimitsReservationsAndUncertainty() throws IOException {
        var module = StepProgram.compile(PAIR + "await jobs");
        var program = StepProgram.load(module);
        var state = send(module, start().setIntegerProfile(IntegerLimits.defaults().toBuilder().setMagnitudeBits(64))).getState();
        var bad = state.toBuilder();
        bad.getOperationsBuilder(1).clearQueued();
        reject(program, bad);
        bad.getOperationsBuilder(0).setQueued(true);
        reject(program, bad);
        reject(program, state.toBuilder().clearDispatchLimits());
        reject(program, state.toBuilder().addDispatchLimits(state.getDispatchLimits(0)));
        var duplicate = state.toBuilder();
        duplicate.getCheckpointBuilder().getDispatchLimitsBuilder();
        reject(program, duplicate);
        for (var ordinals : List.of(List.<Long>of(), List.of(1L, 1L), List.of(1L, 0L), List.of(0L, 2L))) {
            var changed = state.toBuilder();
            changed.getDispatchLimitsBuilder(0).clearOrdinals().addAllOrdinals(ordinals);
            reject(program, changed);
        }
        for (var n : List.of(0L, -1L, 2L, "1", new WideInt(BigInteger.ONE.shiftLeft(64)))) {
            var changed = state.toBuilder();
            changed.getDispatchLimitsBuilder(0).setLimit(StateValueCodec.toProto(n));
            reject(program, changed);
        }
        assertThrows(StepException.class, () -> send(module, reply(state, 0).setControl(uncertain(state, 1))));
        var redundant = Control.newBuilder().setGeneration(1).setRevision(2).setLifecycle("Running")
                .addWithdrawableOperationIds(state.getOperations(1).getCommand().getOperationId());
        assertThrows(StepException.class, () -> send(module, reply(state, 0).setControl(redundant)));
    }

    private static void reject(StepProgram program, StepState.Builder state) {
        assertEquals(StepException.Kind.INVALID_REQUEST,
                assertThrows(StepException.class, () -> program.validate(state.build())).kind());
    }

    @Test
    void logicalEventAdapterProjectsExactlyTheNewAdmissions() throws IOException {
        var program = StepProgram.load(StepProgram.compile(PAIR + "await jobs"));
        var first = (ExecutionProtocol.Applied<StepState>) StepProtocol.step(program, null,
                new ExecutionProtocol.Start("shop", List.of(), List.of(), false), 1);
        assertEquals(1, first.commands().size());
        var echo = new ExecutionProtocol.Completion(first.commands().getFirst().operationId(), StateValueCodec.toProto(1L));
        var next = (ExecutionProtocol.Applied<StepState>) StepProtocol.step(program, first.state(), echo, 2);
        assertEquals(1, next.commands().size());
        assertEquals(first.state().getOperations(1).getCommand().getOperationId(), next.commands().getFirst().operationId());
    }
}
