package com.relang.bytecode;

import com.relang.nodes.IntegerLimits;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class StepWireTest {
    private static StepProgram program(String source) throws IOException {
        return StepProgram.load(StepProgram.compile(source));
    }

    private static StepResponse send(StepProgram program, StepRequest.Builder request) {
        return StepWire.response(StepWire.step(program, StepWire.request(request.build())));
    }

    private static Control.Builder admitted() {
        return Control.newBuilder().setLifecycle("Running").setGeneration(2).setRevision(3);
    }

    @Test
    void requiresTheMapFrameVersionInBothDirections() throws IOException {
        var program = program("let m: Map<Int, Int> = { 1: 2 }; m");
        var request = StepWire.request(StepRequest.newBuilder().setStart("map").build());
        var response = StepWire.step(program, request);
        assertEquals(0x524c5333, ByteBuffer.wrap(request).getInt());
        assertEquals(0x524c5333, ByteBuffer.wrap(response).getInt());
        assertTrue(StepWire.response(response).getState().getResult().hasMapValue());
        for (byte version : new byte[]{'2', '4'}) {
            request[3] = version;
            response[3] = version;
            assertThrows(StepException.class, () -> StepWire.step(program, request));
            assertThrows(StepException.class, () -> StepWire.response(response));
        }
    }

    @Test
    void preAdmissionAloneUsesZeroRevisionsAndCompletionValidationDoesNotResume() throws IOException {
        var program = program("await dispatch(\"pay\", 1); 1 / 0;");
        var start = StepRequest.newBuilder().setStart("run").setValidateOnly(true);
        assertTrue(send(program, start).getValidated());
        assertThrows(StepException.class, () -> send(program, start.setControl(admitted())));
        var first = send(program, start.clearControl().clearValidateOnly());
        var id = first.getCommands(0).getOperationId();
        var completion = Completion.newBuilder().setOperationId(id).setValue(LocalValue.newBuilder().setLongValue(5));
        var request = StepRequest.newBuilder().setState(first.getState()).setCompletion(completion).setValidateOnly(true);
        assertTrue(send(program, request).getValidated());
        assertThrows(StepException.class, () -> send(program, request.setControl(admitted().clearRevision())));
        assertThrows(StepException.class, () -> send(program, request.setControl(admitted().clearGeneration())));
        var blocked = admitted().setLifecycle("Suspended").addBlockerIds("wait");
        assertTrue(send(program, request.setControl(blocked)).getValidated());
        assertThrows(StepException.class, () -> send(program, request.clearValidateOnly()));
        request.setValidateOnly(true).setControl(admitted());
        assertEquals("INVALID_VALUE", send(program, request.setCompletion(completion.clearValue())).getInvalidReply());
        assertThrows(StepException.class, () -> send(program, request.addArguments(LocalValue.getDefaultInstance())));
        assertThrows(StepException.class, () -> send(program, request.clearArguments().setCompletion(
                completion.setOperationId("foreign"))));
    }

    @Test
    void oversizedValidationReplyIsRetainedInsteadOfBeingMarkedCorrectable() throws IOException {
        var program = program("await dispatch(\"pay\", 1);");
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3);
        var first = send(program, StepRequest.newBuilder().setStart("id").setIntegerProfile(profile));
        var response = send(program, StepRequest.newBuilder().setState(first.getState()).setValidateOnly(true)
                .setCompletion(Completion.newBuilder().setOperationId(first.getCommands(0).getOperationId())
                        .setValue(LocalValue.newBuilder().setLongValue(8))));
        assertEquals("retain", response.getResourceLimit().getDisposition());
        assertFalse(response.getValidated());
        assertTrue(response.getInvalidReply().isEmpty());
    }

    @Test
    void refusesExecutionIdentityThatCannotCloseBeforeAdmission() throws IOException {
        var program = program("1 / 0;");
        // Either spelling occupies eight MiB in UTF-8 before deriving the unpadded panic ID.
        for (var id : java.util.List.of("x".repeat(8 * 1024 * 1024), "é".repeat(4 * 1024 * 1024))) {
            var start = StepRequest.newBuilder().setStart(id);
            assertEquals(StepException.Kind.TOO_LARGE,
                    assertThrows(StepException.class, () -> send(program, start.setValidateOnly(true))).kind());
            assertEquals(StepException.Kind.TOO_LARGE, assertThrows(StepException.class,
                    () -> send(program, start.clearValidateOnly().setDeferStart(true))).kind());
        }
    }

    @Test
    void deferredPanicReopensForLargeExecutionIdentity() throws IOException {
        var program = program("1 / 0;");
        var start = StepRequest.newBuilder().setStart("x".repeat(6 * 1024 * 1024))
                .setIntegerProfile(IntegerLimits.defaults().toBuilder().setSnapshotBytes(7 * 1024 * 1024))
                .setDeferStart(true);
        var saved = send(program, start).getState();
        assertTrue(saved.hasStart());
        var terminal = send(program, StepRequest.newBuilder().setState(saved).setResume(Continue.getDefaultInstance()));
        assertTrue(terminal.hasTerminalPanic());
        var closed = StepProgram.closePanic(saved, terminal);
        program.validate(closed.toByteArray());
    }

    @Test
    void refusesNewWorkThatWouldCrowdOutPanicAndCancellation() throws IOException {
        var program = program("dispatch(\"other\", self.id); await dispatch(\"gate\", 1); 1 / 0;");
        // The workflow and two copies of the argument fit S. Pending evidence and panic do not.
        var request = StepRequest.newBuilder().setStart("x".repeat(5 * 1024 * 1024));
        var response = send(program, request);
        assertEquals("snapshot", response.getResourceLimit().getKind());
        assertFalse(response.hasState());
        assertEquals(0, response.getCommandsCount());
    }

    @Test
    void terminalControlPreservesVerifiedSettlementsWhenPanicDoesNotFit() throws IOException {
        var program = program("dispatch(\"other\", 1); await dispatch(\"pay\", 2); dispatch(\"discard\", 3); 1 / 0;");
        var start = StepRequest.newBuilder().setStart("x".repeat(4096))
                .setIntegerProfile(IntegerLimits.defaults().toBuilder().setSnapshotBytes(6000));
        var first = send(program, start);
        var id = first.getCommands(1).getOperationId();
        var reply = Completion.newBuilder().setOperationId(id).setValue(LocalValue.newBuilder().setLongValue(12)).build();
        var state = first.getState();
        var terminal = send(program, StepRequest.newBuilder().setState(state).setCompletion(reply));
        assertTrue(terminal.hasTerminalPanic());
        assertFalse(terminal.hasState());
        assertEquals(0, terminal.getCommandsCount());
        assertEquals(java.util.List.of(reply), terminal.getSettledActionsList());
        var closed = StepProgram.closePanic(state, terminal);
        assertTrue(closed.hasPanic());
        assertEquals(2, closed.getOperationsCount());
        assertTrue(closed.getOperations(0).getCancellationRequested());
        assertFalse(closed.getOperations(1).getCancellationRequested());
        assertFalse(closed.getOperations(1).getCommand().hasArgument());
        assertEquals(StepProgram.replyDigest(reply.getValue()), closed.getOperations(1).getReplyDigest());
        assertEquals(1, closed.getOperations(1).getResolutionOrder());
        program.validate(closed);
        for (var bad : java.util.List.of(terminal.toBuilder().addSettledActions(reply),
                terminal.toBuilder().setSettledActions(0, reply.toBuilder().setOperationId("other")),
                terminal.toBuilder().setSettledActions(0, reply.toBuilder().clearValue()),
                terminal.toBuilder().addCommands(first.getCommands(0)),
                terminal.toBuilder().setState(state))) {
            assertThrows(StepException.class, () -> StepProgram.closePanic(state, bad.build()));
        }
        assertThrows(StepException.class, () -> StepProgram.closePanic(closed, terminal));
    }

    @Test
    void repeatedScalarOrUnknownFieldsCannotHideInAFrame() throws IOException {
        var program = program("1;");
        var valid = StepWire.request(StepRequest.newBuilder().setStart("test").setNowMillis(1).build());
        var invalid = Arrays.copyOf(valid, valid.length + 2);
        ByteBuffer.wrap(invalid).putInt(4, invalid.length - 8);
        invalid[valid.length] = 40;
        invalid[valid.length + 1] = 1;
        assertThrows(StepException.class, () -> StepWire.step(program, invalid));
        var success = StepWire.frame(StepResponse.newBuilder().setValidated(true).build());
        var repeated = Arrays.copyOf(success, success.length + 2);
        ByteBuffer.wrap(repeated).putInt(4, repeated.length - 8);
        repeated[success.length] = 48;
        repeated[success.length + 1] = 1;
        assertThrows(StepException.class, () -> StepWire.response(repeated));
    }
}
