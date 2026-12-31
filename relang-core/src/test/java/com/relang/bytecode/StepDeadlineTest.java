package com.relang.bytecode;

import com.relang.nodes.ReLangDuration;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.ReLangTimestamp;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StepDeadlineTest {
    private static StepProgram program(String source) throws IOException {
        return StepProgram.load(StepProgram.compile(source));
    }

    private static ActionTimeout timeout(String action, long value) {
        return ActionTimeout.newBuilder().setActionName(action).setTimeoutMillis(value).build();
    }

    private static StepRequest.Builder start(long time) {
        return StepRequest.newBuilder().setStart("run").setNowMillis(time);
    }

    private static StepResponse send(StepProgram program, StepRequest.Builder request) {
        return StepWire.response(StepWire.step(program, StepWire.request(request.build())));
    }

    private static StepRequest.Builder tick(StepState state, long firedAt, long now, String... excluded) {
        return StepRequest.newBuilder().setState(state).setNowMillis(now).setTick(Tick.newBuilder()
                .setFiredAt(firedAt).addAllExcludedOperationIds(java.util.List.of(excluded)));
    }

    private static LocalValue expired(String id, long at, long duration) {
        return StateValueCodec.toProto(ReLangFailure.create("ActionTimedOut", "run", id, at,
                Map.of("actionType", "dispatch", "actionName", "pay", "timeout", new ReLangDuration(duration))));
    }

    @Test
    void dynamicNamesMatchExactlyAndZeroDeadlineSurvivesRestore() throws Exception {
        var source = "let name = \"pa\" + \"y\"; dispatch(\"Pay\", 2); await dispatch(name, 1); now();";
        var first = send(program(source), start(-10).addActionTimeouts(timeout("pay", 10)));
        assertFalse(first.getCommands(0).hasDeadlineMillis());
        var pay = first.getCommands(1);
        assertTrue(pay.hasDeadlineMillis());
        assertEquals(0, pay.getDeadlineMillis());
        var state = first.getState();
        var op = state.getCheckpoint().getAwaitablesOrThrow(pay.getOperationId()).getOperation();
        assertEquals("REQUEST", op.getKind());
        assertEquals("pay", op.getName());
        assertEquals(10, op.getTimeoutMillis());
        assertEquals(state, send(program(source), tick(state, -1, 100)).getState());
        assertEquals(state, send(program(source), tick(state, 1, 100, pay.getOperationId())).getState());
        var done = send(program(source), tick(state, 1, 100).addActionTimeouts(timeout("pay", 200)));
        assertEquals(100, done.getState().getResult().getTimestampMillis());
        assertEquals(1, done.getSettledActionsCount());
        assertEquals(expired(pay.getOperationId(), 1, 10), done.getSettledActions(0).getValue());
        var corrupted = state.toBuilder();
        corrupted.getOperationsBuilder(1).getCommandBuilder().setDeadlineMillis(1);
        assertThrows(StepException.class, () -> program(source).validate(corrupted.build()));
    }

    @Test
    void discardsAllCandidateWorkOnPolicyFailure() throws Exception {
        var program = program("dispatch(\"first\", 1); await dispatch(\"pay\", 2);");
        for (var request : java.util.List.of(start(Long.MAX_VALUE).addActionTimeouts(timeout("pay", 1)),
                start(0).addActionTimeouts(timeout("pay", 0)), start(0).addActionTimeouts(timeout("pay", -1)),
                start(0).addActionTimeouts(timeout("pay", 1)).addActionTimeouts(timeout("pay", 2)))) {
            var response = send(program, request);
            assertEquals("pay", response.getInvalidPolicy().getOperation());
            assertFalse(response.hasState());
            assertEquals(0, response.getCommandsCount());
        }
    }

    @Test
    void tickSettlesAllEligibleActionsBeforePanic() throws Exception {
        var program = program("dispatch(\"pay\", 1); await dispatch(\"pay\", 2); 1 / 0;");
        var first = send(program, start(1).addActionTimeouts(timeout("pay", 2)));
        var response = send(program, tick(first.getState(), 3, 5));
        assertTrue(response.getState().hasPanic());
        assertEquals(2, response.getSettledActionsCount());
        for (int i = 0; i < 2; i++) {
            var id = first.getCommands(i).getOperationId();
            assertEquals(id, response.getSettledActions(i).getOperationId());
            assertEquals(expired(id, 3, 2), response.getSettledActions(i).getValue());
            assertEquals(i + 1, response.getState().getOperations(i).getResolutionOrder());
            assertFalse(response.getState().getOperations(i).getCancellationRequested());
        }
    }

    @Test
    void exclusionListsAreCanonicalAndBoundToTheExecution() throws Exception {
        var program = program("dispatch(\"pay\", 1); await dispatch(\"pay\", 2);");
        var first = send(program, start(1).addActionTimeouts(timeout("pay", 2)));
        var ids = first.getCommandsList().stream().map(Dispatch::getOperationId).sorted().toList();
        var state = first.getState();
        assertThrows(StepException.class, () -> send(program, tick(state, 3, 5, "foreign")));
        assertThrows(StepException.class, () -> send(program, tick(state, 3, 5, ids.getFirst(), ids.getFirst())));
        assertThrows(StepException.class, () -> send(program, tick(state, 3, 5, ids.getLast(), ids.getFirst())));
        assertEquals(state, send(program, tick(state, 3, 5, ids.getFirst(), ids.getLast())).getState());
    }

    @Test
    void committedCancellationOutranksOverdueTimeoutAndExhaustion() throws Exception {
        var program = program("await dispatch(\"pay\", 1);");
        var first = send(program, start(0).addActionTimeouts(timeout("pay", 1)));
        var id = first.getCommands(0).getOperationId();
        var control = Control.newBuilder().setLifecycle("Running").setGeneration(2).setRevision(2)
                .addCanceledOperationIds(id);
        var request = StepRequest.newBuilder().setState(first.getState()).setNowMillis(3).setControl(control);
        var proof = NoEffect.newBuilder().setOperationId(id);
        request.setNoEffect(proof.setFailure(expired(id, 3, 1)));
        assertThrows(StepException.class, () -> program.step(request.build()));
        var failure = StateValueCodec.toProto(ReLangFailure.create("ActionCanceled", "run", id, 3, Map.of(
                "actionType", "dispatch", "actionName", "pay", "canceledAt", new ReLangTimestamp(3),
                "reason", new ReLangRecord("CancellationReason", Map.of("code", "requested")))));
        var unsolicited = Completion.newBuilder().setOperationId(id).setValue(failure);
        assertThrows(StepException.class, () -> send(program, request.clone().setCompletion(unsolicited)));
        var response = send(program, request.setNoEffect(proof.setFailure(failure)));
        assertEquals(failure, response.getSettledActions(0).getValue());
        assertEquals(failure, response.getState().getResult());
    }

    @Test
    void materializesVerifiedHostCancellationAfterSuccess() throws Exception {
        var program = program("dispatch(\"pay\", 1); 7");
        var first = send(program, start(0));
        var id = first.getCommands(0).getOperationId();
        var control = Control.newBuilder().setLifecycle("Running").setGeneration(2).setRevision(2)
                .addCanceledOperationIds(id);
        var failure = StateValueCodec.toProto(ReLangFailure.create("ActionCanceled", "run", id, 3, Map.of(
                "actionType", "dispatch", "actionName", "pay", "canceledAt", new ReLangTimestamp(3),
                "reason", new ReLangRecord("CancellationReason", Map.of("code", "requested")))));
        var response = send(program, StepRequest.newBuilder().setState(first.getState()).setNowMillis(3)
                .setControl(control).setNoEffect(NoEffect.newBuilder().setOperationId(id).setFailure(failure)));
        var settled = program.settleClosed(first.getState(), response);
        assertEquals(first.getState().getResult(), settled.getResult());
        assertTrue(settled.getOperations(0).getFailed());
        program.validate(settled);
    }

    @Test
    void aFencedExhaustedActionWithoutDeadlinePreservesTheLocalDiagnostic() throws Exception {
        var program = program("await dispatch(\"pay\", 1);");
        var first = send(program, start(0).addActionTimeouts(ActionTimeout.newBuilder().setActionName("pay")));
        assertFalse(first.getCommands(0).hasTimeoutMillis());
        var id = first.getCommands(0).getOperationId();
        var failure = StateValueCodec.toProto(ReLangFailure.dispatch("run", id, 5, "pay", "Dispatch attempts exhausted"));
        var request = StepRequest.newBuilder().setState(first.getState()).setNowMillis(5)
                .setNoEffect(NoEffect.newBuilder().setOperationId(id).setFailure(failure));
        var result = send(program, request);
        assertEquals(failure, result.getState().getResult());
        assertEquals(failure, result.getSettledActions(0).getValue());
        assertEquals(request.build(), StepProtocol.request(first.getState(), StepProtocol.event(request.build()), 5));
    }

    @Test
    void malformedProofCannotBecomeARetainedOversizedReply() throws Exception {
        var program = program("await dispatch(\"pay\", 1);");
        var first = send(program, start(0).setIntegerProfile(
                com.relang.nodes.IntegerLimits.defaults().toBuilder().setMagnitudeBits(1)));
        var proof = NoEffect.newBuilder().setOperationId(first.getCommands(0).getOperationId())
                .setFailure(LocalValue.newBuilder().setLongValue(2));
        var request = StepRequest.newBuilder().setState(first.getState()).setNoEffect(proof);
        assertEquals(StepException.Kind.INVALID_REQUEST,
                assertThrows(StepException.class, () -> send(program, request)).kind());
    }

    @Test
    void acceptsOnlyMatchingFencedTimeoutAndNeverSettlesItTwice() throws Exception {
        var program = program("await dispatch(\"pay\", 1);");
        var first = send(program, start(0).addActionTimeouts(timeout("pay", 5)));
        var id = first.getCommands(0).getOperationId();
        var request = StepRequest.newBuilder().setState(first.getState()).setNowMillis(5);
        var proof = NoEffect.newBuilder().setOperationId(id);
        for (var bad : java.util.List.of(expired(id, 5, 6), expired("foreign", 5, 5),
                LocalValue.newBuilder().setLongValue(1).build())) {
            request.setNoEffect(proof.setFailure(bad));
            assertThrows(StepException.class, () -> program.step(request.build()));
        }
        var failure = expired(id, 5, 5);
        var result = send(program, request.setNoEffect(proof.setFailure(failure)));
        assertEquals(failure, result.getState().getResult());
        assertEquals(failure, result.getSettledActions(0).getValue());
        var replay = send(program, request.setState(result.getState()));
        assertEquals(result.getState(), replay.getState());
        assertEquals(0, replay.getSettledActionsCount());
    }
}
