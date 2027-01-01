package com.relang.bytecode;

import com.google.protobuf.ByteString;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.nodes.IntegerLimits;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepRestoreProfileTest {
    private static LocalValue number(long n) {
        return LocalValue.newBuilder().setLongValue(n).build();
    }

    private static StepRequest.Builder start() {
        return StepRequest.newBuilder().setStart("job").setIntegerProfile(
                IntegerLimits.defaults().toBuilder().setMagnitudeBits(8));
    }

    private static StepProgram named(String body) throws IOException {
        return StepProgram.load(StepProgram.compileModule("shop", "fn run(x: Int): Int { " + body + " }", "shop.run"));
    }

    private static void reject(StepProgram program, StepState state, long bits, long input) {
        program.validate(state);
        var changed = state.toBuilder().setIntegerProfile(state.getIntegerProfile().toBuilder()
                .setMagnitudeBits(bits).setNumericInputBytes(input)).build();
        var invalid = assertThrows(StepException.class, () -> program.validate(changed));
        assertEquals(StepException.Kind.INVALID_REQUEST, invalid.kind());
        assertThrows(StepException.class, () -> program.validate(changed.toByteArray()));
        var resume = StepRequest.newBuilder().setState(changed).setResume(Continue.getDefaultInstance()).build();
        assertThrows(StepException.class, () -> program.step(resume));
    }

    @Test
    void rejectsDuplicateRawResultEvenWhenBothValuesMatch() throws IOException {
        var program = StepProgram.load(StepProgram.compile("1;"));
        var state = program.step(start().build()).getState();
        program.validate(state.toByteArray());
        var duplicate = state.toByteString().concat(StepState.newBuilder()
                .setResult(state.getResult()).build().toByteString()).toByteArray();
        assertEquals(StepException.Kind.INVALID_REQUEST,
                assertThrows(StepException.class, () -> program.validate(duplicate)).kind());
    }

    @Test
    void rejectsUnsupportedSnapshotProfilesOnAdmissionAndRestore() throws IOException {
        var program = StepProgram.load(StepProgram.compile("1;"));
        var profile = IntegerLimits.defaults().toBuilder().setSnapshotBytes(StepProgram.MAX_STATE_BYTES + 1).build();
        var state = program.step(start().build()).getState().toBuilder().setIntegerProfile(profile).build();
        assertThrows(StepException.class, () -> program.validate(state));
        assertThrows(StepException.class, () -> program.step(start().setIntegerProfile(profile).build()));
    }

    @Test
    void reportsSnapshotPressureWhenBlockersWouldOverflowTheTransport() throws IOException {
        var program = StepProgram.load(StepProgram.compile(
                "let later = dispatch(\"later\", 0); await dispatch(\"first\", 1); await later;"));
        var first = program.step(start().build());
        var id = first.getCommands(0).getOperationId();
        int sample = 3 * 1024 * 1024;
        var probe = program.step(StepProtocol.request(first.getState(), page(id, sample), 1));
        int size = sample + StepProgram.MAX_STATE_BYTES
                - StepWire.frame(probe.toBuilder().clearSettledActions().build()).length;
        var response = program.step(StepProtocol.request(first.getState(), page(id, size), 1));
        assertEquals("snapshot", response.getResourceLimit().getKind());
        assertFalse(response.hasState());
    }

    private static Completion page(String id, int size) {
        return new Completion(id, LocalValue.newBuilder().setBytesValue(ByteString.copyFrom(new byte[size])).build());
    }

    @Test
    void listSizeAndCursorAreNotGuestIntegersAcrossResumes() throws IOException {
        checkListProgress("for x in [1, 0, 1] { await dispatch(\"work\", x); }; 1;");
    }

    @Test
    void predicateCursorsAreMetadataAcrossResumes() throws IOException {
        for (var method : List.of("filter", "find", "any", "all")) {
            checkListProgress("[1, 0, 1]." + method + " { await dispatch(\"work\", it); "
                    + !List.of("find", "any").contains(method) + " }; 1");
        }
    }

    private static void checkListProgress(String source) throws IOException {
        var module = StepProgram.compile(source);
        var response = StepProgram.load(module).step(start()
                .setIntegerProfile(IntegerLimits.defaults().toBuilder().setMagnitudeBits(1)).build());
        for (long expected : List.of(1L, 0L, 1L)) {
            var program = StepProgram.load(module);
            assertTrue(response.getState().hasCheckpoint());
            program.validate(response.getState().toByteArray());
            var command = response.getCommands(0);
            assertEquals(number(expected), command.getArgument());
            var reply = new Completion(command.getOperationId(), number(1));
            response = program.step(StepProtocol.request(response.getState(), reply, 5));
        }
        assertEquals(number(1), response.getState().getResult());
    }

    @Test
    void protocolRejectsArgumentsBeforeAdmittingAStart() throws IOException {
        var bytes = new byte[(int) IntegerLimits.defaults().getMagnitudeBits() / 8 + 1];
        bytes[0] = 1;
        var argument = LocalValue.newBuilder().setBigIntegerValue(ByteString.copyFrom(bytes)).build();
        var event = new Start("job", List.of(argument), List.of(), false);
        var rejected = assertInstanceOf(Rejected.class, StepProtocol.step(named("x"), null, event, 1));
        assertTrue(rejected.diagnostic().contains("ResourceLimit"));
    }

    @Test
    void protocolKeepsTheValidatedStartWhenEvaluationExceedsTheProfile() throws IOException {
        var source = new StringBuilder("let v0 = 2;");
        for (int i = 1; i <= 20; i++) {
            source.append("let v").append(i).append(" = v").append(i - 1).append(" * v").append(i - 1).append(";");
        }
        var program = StepProgram.load(StepProgram.compile(source + "v20;"));
        var event = new Start("job", List.of(), List.of(), false);
        var blocked = assertInstanceOf(Blocked.class, StepProtocol.step(program, null, event, 123));
        assertTrue(blocked.consumesInput());
        assertEquals(new ResumeFromStart(), blocked.retry());
        var state = (StepState) blocked.state();
        assertTrue(state.hasStart());
        assertEquals(123, state.getCreatedAt());
        assertEquals("job", state.getExecutionId());
        assertEquals(List.of("ResourceLimit"), state.getBlockersList());
        program.validate(state);
    }

    @Test
    void rechecksAllModuleLiteralsEvenInSkippedBranches() throws IOException {
        var program = StepProgram.load(StepProgram.compile("if false { let n = 0_255; }; 1;"));
        var state = program.step(start().setDeferStart(true).build()).getState();
        reject(program, state, 7, 5);
        reject(program, state, 8, 4);
    }

    @Test
    void rechecksAStateBeforeConsideringAnOversizedCompletion() throws IOException {
        var program = StepProgram.load(StepProgram.compile("await dispatch(\"work\", 255);"));
        var state = program.step(start().build()).getState();
        var changed = state.toBuilder().setIntegerProfile(state.getIntegerProfile().toBuilder()
                .setMagnitudeBits(1)).build();
        var reply = new Completion(state.getOperations(0).getCommand().getOperationId(), number(255));
        assertInstanceOf(Rejected.class, StepProtocol.step(program, changed, reply, 5));
    }

    @Test
    void rechecksDeferredArgumentsAndTerminalResults() throws IOException {
        var program = named("x");
        var request = start().addArguments(number(255));
        reject(program, program.step(request.setDeferStart(true).build()).getState(), 1, 1);
        var result = program.step(request.clearDeferStart().build()).getState();
        reject(program, result, 1, 1);
        // Persisted integers are not new numeric text inputs.
        program.validate(result.toBuilder().setIntegerProfile(result.getIntegerProfile().toBuilder()
                .setNumericInputBytes(1)).build());
    }

    @Test
    void rechecksPendingNestedArgumentsAndFrameLocals() throws IOException {
        var dispatched = named("dispatch(\"work\", [x]); 0");
        var request = start().addArguments(number(255)).build();
        reject(dispatched, dispatched.step(request).getState(), 1, 1);
        var waiting = named("await dispatch(\"wait\", 0); x");
        reject(waiting, waiting.step(request).getState(), 1, 1);
    }

    @Test
    void rechecksEarlyResultsEvenWhenOnlyTheHandleRetainsThem() throws IOException {
        var program = StepProgram.load(StepProgram.compile(
                "let later = dispatch(\"later\", 0); await dispatch(\"first\", 1); await later;"));
        var initial = program.step(start().build());
        var reply = new Completion(initial.getCommands(0).getOperationId(), number(255));
        var state = program.step(StepProtocol.request(initial.getState(), reply, 5)).getState();
        assertTrue(state.getCheckpoint().getAwaitablesOrThrow(reply.operationId()).hasResult());
        reject(program, state, 1, 1);
    }

    @Test
    void protocolRetainsAnOversizedCompletionAndThePriorState() throws IOException {
        var program = StepProgram.load(StepProgram.compile("await dispatch(\"first\", 1);"));
        var first = program.step(start().build());
        var reply = new Completion(first.getCommands(0).getOperationId(), number(256));
        var result = StepProtocol.step(program, first.getState(), reply, 10);
        var blocked = assertInstanceOf(Blocked.class, result);
        assertFalse(blocked.consumesInput());
        assertEquals(new Retain(reply), blocked.retry());
        assertTrue(blocked.diagnostic().contains("bits"));
        var state = (StepState) blocked.state();
        assertEquals(List.of("ResourceLimit"), state.getBlockersList());
        assertEquals(first.getState(), state.toBuilder().clearBlockers().build());
    }

    @Test
    void protocolConvertsControlOnlyPanicToTerminalStateWithCleanup() throws IOException {
        var program = StepProgram.load(StepProgram.compile(
                "dispatch(\"other\", 1); await dispatch(\"first\", 2); 1 / 0;"));
        var initial = program.step(start().setStart("e".repeat(4096))
                .setIntegerProfile(IntegerLimits.defaults().toBuilder().setSnapshotBytes(6000)).build());
        var reply = new Completion(initial.getCommands(1).getOperationId(), number(1));
        var result = StepProtocol.step(program, initial.getState(), reply, 10);
        var applied = assertInstanceOf(Applied.class, result);
        var state = (StepState) applied.state();
        assertTrue(state.hasPanic());
        assertEquals(1, state.getResolutionCount());
        assertEquals(List.of(new RequestCancellation(initial.getCommands(0).getOperationId())), applied.commands());
        program.validate(state);
    }
}
