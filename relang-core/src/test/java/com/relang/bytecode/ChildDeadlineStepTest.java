package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChildDeadlineStepTest {
    private static final String SOURCE = "fn child() = 42\nawait spawn child()";

    private static ChildTimeout policy(long timeout) {
        return ChildTimeout.newBuilder().setFunction("child").setTimeoutMillis(timeout).build();
    }

    private static StepRequest start(long time, long timeout) {
        return StepRequest.newBuilder().setStart("parent").setNowMillis(time).addChildTimeouts(policy(timeout)).build();
    }

    private static StepResponse tick(byte[] bytes, StepState state, long at) throws IOException {
        var request = StepRequest.newBuilder().setState(state).setNowMillis(at)
                .setTick(Tick.newBuilder().setFiredAt(at)).addChildTimeouts(policy(100)).build();
        return StepWire.response(StepProgram.load(bytes).step(StepWire.request(request)));
    }

    @Test
    void exactBoundAndInvalidPolicyLeaveNoPartialIntent() throws IOException {
        var program = StepProgram.load(StepProgram.compile(SOURCE));
        long at = Long.MAX_VALUE - 10;
        for (long invalid : new long[]{-1, 0, 11}) {
            var response = program.step(start(at, invalid));
            assertEquals("spawn", response.getInvalidPolicy().getFamily());
            assertEquals("child", response.getInvalidPolicy().getOperation());
            assertFalse(response.hasState());
            assertEquals(0, response.getCommandsCount());
        }
        var command = program.step(start(at, 10)).getCommands(0);
        assertEquals(Long.MAX_VALUE, command.getDeadlineMillis());
        assertEquals(10, command.getTimeoutMillis());
    }

    @Test
    void validateSafetyBeforeAnOmittedDefaultCanDispatch() throws IOException {
        for (var body : List.of("fn child(): Int { await dispatch(\"read\", 0); 1 }",
                "fn helper(): Int { await dispatch(\"read\", 0); 1 }\nfn child(x: Int = helper()) = x",
                "fn helper() = 1\nfn child(): Int { spawn helper(); 1 }")) {
            var program = StepProgram.load(StepProgram.compile(body + "\nawait spawn child()"));
            var rejected = program.step(start(0, 10));
            assertTrue(rejected.hasInvalidPolicy());
            assertEquals(0, rejected.getCommandsCount());
            var allowed = program.step(StepRequest.newBuilder().setStart("parent").build());
            assertEquals(1, allowed.getCommandsCount());
        }
    }

    @Test
    void firstResolutionWinsEvenWithACompletedChildAndDelayedReport() throws IOException {
        var bytes = StepProgram.compile(SOURCE);
        var program = StepProgram.load(bytes);
        var parent = program.step(start(10, 5)).getState();
        assertEquals(parent, tick(bytes, parent, 14).getState());
        var id = parent.getOperations(0).getCommand().getOperationId();
        var child = program.step(StepProtocol.childStart(parent, id, 11)).getState();
        assertEquals(42, child.getResult().getLongValue());
        var report = ChildReported.newBuilder().setOperationId(id).setValue(child.getResult());
        var success = program.step(StepRequest.newBuilder().setState(parent).setChildReported(report).build()).getState();
        assertEquals(success, tick(bytes, success, 15).getState());
        var fired = tick(bytes, parent, 15).getState();
        program.validate(fired);
        assertEquals("FunctionTimedOut", fired.getResult().getFailure().getTypeName());
        assertTrue(fired.getOperations(0).getCancellationRequested());
        assertEquals(15, fired.getOperations(0).getChildTimeoutAt());
        assertThrows(StepException.class, () -> StepProtocol.childStart(fired, id, 16));
        assertEquals(fired, program.step(StepRequest.newBuilder().setState(fired).setChildReported(report).build()).getState());
        var forged = fired.toBuilder();
        forged.getOperationsBuilder(0).clearCancellationRequested().clearCancellationReason();
        assertThrows(StepException.class, () -> program.validate(forged.build()));
        var missing = fired.toBuilder();
        missing.getOperationsBuilder(0).clearChildTimeoutAt();
        assertThrows(StepException.class, () -> program.validate(missing.build()));
        var result = StepProtocol.step(program, parent, new ExecutionProtocol.Tick(15, List.of()), 15);
        var applied = assertInstanceOf(ExecutionProtocol.Applied.class, result);
        assertEquals(List.of(new ExecutionProtocol.RequestCancellation(id)), applied.commands());
    }

    @Test
    void canceledOwnerLeavesSettlementToTheChildReport() throws IOException {
        var bytes = StepProgram.compile(SOURCE);
        var program = StepProgram.load(bytes);
        var parent = program.step(start(0, 5)).getState();
        var id = parent.getOperations(0).getCommand().getOperationId();
        var closed = program.step(StepRequest.newBuilder().setState(parent).setNowMillis(1)
                .setCancel(Continue.getDefaultInstance()).build()).getState();
        assertEquals(closed, tick(bytes, closed, 5).getState());
        var report = ChildReported.newBuilder().setOperationId(id).setCanceledAt(6);
        var settled = program.step(StepRequest.newBuilder().setState(closed).setNowMillis(7).setChildReported(report).build());
        assertEquals("FunctionCanceled", settled.getSettledActions(0).getValue().getFailure().getTypeName());
    }

    @Test
    void deadlineAfterSuccessOnlyChangesTheLedger() throws IOException {
        var bytes = StepProgram.compile("fn child() = 42\nspawn child(); 1");
        var program = StepProgram.load(bytes);
        var closed = program.step(start(0, 5)).getState();
        var projected = program.settleClosed(closed, tick(bytes, closed, 5));
        assertEquals(StateValueCodec.toProto(1L), projected.getResult());
        assertTrue(projected.getOperations(0).getCancellationRequested());
        assertEquals(projected, tick(bytes, projected, 6).getState());
    }
}
