package com.relang.bytecode;

import com.google.protobuf.ByteString;
import com.relang.execution.ExecutionProtocol;
import com.relang.nodes.IntegerLimits;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepClosedTest {
    private static final ActionTimeout TIMEOUT = ActionTimeout.newBuilder()
            .setActionName("pay").setTimeoutMillis(2).build();

    private static StepProgram program() throws IOException {
        return StepProgram.load(StepProgram.compile(
                "dispatch(\"pay\", 1); await dispatch(\"gate\", 0); \"" + "x".repeat(1024) + "\";"));
    }

    private static LocalValue number(long n) {
        return LocalValue.newBuilder().setLongValue(n).build();
    }

    private static StepRequest.Builder reply(StepState state, String id, long value) {
        return StepRequest.newBuilder().setState(state).setCompletion(
                Completion.newBuilder().setOperationId(id).setValue(number(value)));
    }

    private static StepResponse send(StepProgram program, StepRequest.Builder request) {
        return StepWire.response(program.step(StepWire.request(request.build())));
    }

    private static StepResponse close(StepProgram program, long bound) {
        var first = send(program, StepRequest.newBuilder().setStart("run").addActionTimeouts(TIMEOUT)
                .setIntegerProfile(IntegerLimits.defaults().toBuilder().setMagnitudeBits(1).setSnapshotBytes(bound)));
        return send(program, reply(first.getState(), first.getCommands(1).getOperationId(), 1))
                .toBuilder().clearSettledActions().build();
    }

    private static StepState exact(StepProgram program) {
        int length = StepWire.frame(close(program, 8192)).length;
        var closed = close(program, length);
        assertTrue(closed.getState().hasResult());
        assertEquals(length, StepWire.frame(closed).length);
        return closed.getState();
    }

    @Test
    void correlationPrecedesResourceAccountingOnLiveAndClosedPositions() throws IOException {
        var program = program();
        var live = send(program, StepRequest.newBuilder().setStart("run").setIntegerProfile(
                IntegerLimits.defaults().toBuilder().setMagnitudeBits(1))).getState();
        assertEquals("REJECTED_COMPLETION", send(program, reply(live, "foreign", 2)).getEventRefused());
        var closed = exact(program);
        for (String id : List.of("foreign", closed.getOperations(1).getCommand().getOperationId())) {
            assertEquals("REJECTED_COMPLETION", send(program, reply(closed, id, 2)).getEventRefused());
        }
    }

    @Test
    void aLateReceiptOverBudgetRetainsEvidenceWithoutReopeningTheOwner() throws IOException {
        var program = program();
        var closed = exact(program);
        var event = new ExecutionProtocol.Completion(closed.getOperations(0).getCommand().getOperationId(), number(2));
        var result = StepProtocol.step(program, closed, event, 2);
        var retained = assertInstanceOf(ExecutionProtocol.Blocked.class, result);
        assertEquals(new ExecutionProtocol.Retain(event), retained.retry());
        assertTrue(retained.diagnostic().contains("bits"));
        assertEquals(closed, retained.state());
    }

    @Test
    void lateSettlementsAtExactBoundSurviveReopenAndReplay() throws IOException {
        var program = program();
        var closed = exact(program);
        var id = closed.getOperations(0).getCommand().getOperationId();
        for (var event : List.of(new ExecutionProtocol.Completion(id, number(1)), new ExecutionProtocol.Tick(2, List.of()))) {
            var request = StepProtocol.request(closed, event, 2);
            var wire = send(program, request.toBuilder());
            assertEquals(closed, wire.getState());
            assertEquals(1, wire.getSettledActionsCount());
            assertEquals(id, wire.getSettledActions(0).getOperationId());
            var applied = assertInstanceOf(ExecutionProtocol.Applied.class, StepProtocol.step(program, closed, event, 2));
            var state = (StepState) applied.state();
            assertEquals(2, state.getResolutionCount());
            assertEquals(closed.getResult(), state.getResult());
            var reopened = program();
            reopened.validate(state.toByteArray());
            var replay = send(reopened, request.toBuilder().setState(state));
            assertEquals(state, replay.getState());
            assertEquals(0, replay.getSettledActionsCount());
        }
    }

    @Test
    void archivedOversizedEvidenceIsIdempotentAndCannotChangeTheOutcome() throws IOException {
        var program = program();
        var closed = exact(program);
        var id = closed.getOperations(0).getCommand().getOperationId();
        var receipt = reply(closed, id, 2).getCompletion();
        var archive = StepResponse.newBuilder().setState(closed).addSettledActions(receipt).build();
        var projected = program.settleClosed(closed, archive);
        program.validate(projected);
        assertEquals(2, projected.getResolutionCount());
        assertEquals(projected, send(program, reply(projected, id, 2)).getState());
        assertEquals("REJECTED_COMPLETION", send(program, reply(projected, id, 3)).getEventRefused());
        assertThrows(StepException.class, () -> program.settleClosed(closed,
                archive.toBuilder().addSettledActions(receipt).build()));
        assertThrows(StepException.class, () -> program.settleClosed(closed,
                archive.toBuilder().setState(closed.toBuilder().setResult(number(1))).build()));
    }

    @Test
    void lateChildTimeoutsRemainReloadableAtTheSnapshotCap() throws IOException {
        var program = StepProgram.load(StepProgram.compile("fn child() = 1\n" + "spawn child(); ".repeat(12) + "await dispatch(\"page\", 0);"));
        var first = program.step(StepRequest.newBuilder().setStart("run")
                .addChildTimeouts(ChildTimeout.newBuilder().setFunction("child").setTimeoutMillis(2)).build());
        var request = StepRequest.newBuilder().setState(first.getState());
        var completion = request.getCompletionBuilder().setOperationId(first.getCommands(12).getOperationId());
        int sample = 3 * 1024 * 1024;
        completion.setValue(page(sample));
        var probe = program.step(request.build()).toBuilder().clearSettledActions().build();
        int limit = sample + StepProgram.MAX_STATE_BYTES - StepWire.frame(probe).length;
        completion.setValue(page(limit));
        var full = program.step(request.build()).getState();
        assertTrue(full.hasResult());
        program.validate(full);
        var tick = StepRequest.newBuilder().setState(full).setNowMillis(2)
                .setTick(Tick.newBuilder().setFiredAt(2));
        var projected = program.settleClosed(full, program.step(tick.build()));
        assertTrue(projected.getSerializedSize() > StepProgram.MAX_STATE_BYTES);
        program.validate(projected.toByteArray());
        assertEquals(projected, program.step(tick.setState(projected).build()).getState());
    }

    @Test
    void onlyClosedLedgerGrowthMayCrossTheRawSnapshotCap() throws IOException {
        var program = StepProgram.load(StepProgram.compile("dispatch(\"pay\", 1); await dispatch(\"page\", 0);"));
        var first = program.step(StepRequest.newBuilder().setStart("run").build());
        var request = StepRequest.newBuilder().setState(first.getState());
        var completion = request.getCompletionBuilder().setOperationId(first.getCommands(1).getOperationId());
        int sample = 3 * 1024 * 1024;
        completion.setValue(page(sample));
        var probe = program.step(request.build()).toBuilder().clearSettledActions().build();
        int limit = sample + StepProgram.MAX_STATE_BYTES - StepWire.frame(probe).length;
        completion.setValue(page(limit));
        var full = program.step(request.build()).getState();
        assertTrue(full.hasResult());
        program.validate(full);
        var id = full.getOperations(0).getCommand().getOperationId();
        var response = program.step(reply(full, id, 1).build());
        var projected = program.settleClosed(full, response);
        assertTrue(projected.getSerializedSize() > StepProgram.MAX_STATE_BYTES);
        program.validate(projected.toByteArray());
        var replay = program.step(reply(projected, id, 1).build());
        assertEquals(projected, replay.getState());
        assertEquals(0, replay.getSettledActionsCount());
        var oversized = page(StepProgram.MAX_STATE_BYTES);
        assertEquals(StepException.Kind.TOO_LARGE, assertThrows(StepException.class,
                () -> program.validate(full.toBuilder().setResult(oversized).build().toByteArray())).kind());
        var pending = StepState.newBuilder().setModuleId(full.getModuleId()).setIntegerProfile(full.getIntegerProfile())
                .setCreatedAt(0).setExecutionId("run").setStart(StartRecord.newBuilder().addArguments(oversized)).build();
        assertEquals(StepException.Kind.TOO_LARGE,
                assertThrows(StepException.class, () -> program.validate(pending.toByteArray())).kind());
    }

    private static LocalValue page(int size) {
        return LocalValue.newBuilder().setBytesValue(ByteString.copyFrom(new byte[size])).build();
    }

    @Test
    void changedDeadlinePolicyCannotAffectAClosedOwner() throws IOException {
        var program = program();
        var closed = close(program, 8192).getState();
        var response = send(program, StepRequest.newBuilder().setState(closed).setTick(Tick.newBuilder().setFiredAt(2))
                .addActionTimeouts(TIMEOUT).addActionTimeouts(TIMEOUT));
        assertEquals(1, response.getSettledActionsCount());
        assertEquals(closed.getResult(), response.getState().getResult());
    }
}
