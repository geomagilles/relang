package com.relang.bytecode;

import com.relang.nodes.IntegerLimits;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.ListValue;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepPositionalTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("positions").setNowMillis(1).build();
    private static final String INPUT = """
            let a = dispatch("echo", 1)
            let b = dispatch("echo", 0)
            """;

    private static StepResponse send(byte[] module, StepRequest request) throws IOException {
        return StepWire.response(StepProgram.load(module).step(StepWire.request(request)));
    }

    private static Completion receipt(Dispatch command, LocalValue value) {
        return Completion.newBuilder().setOperationId(command.getOperationId()).setValue(value).build();
    }

    private static StepResponse resume(byte[] module, StepState state, Completion reply) throws IOException {
        return send(module, StepRequest.newBuilder().setState(state).setCompletion(reply).setNowMillis(2).build());
    }

    private static void positions(StepState state, int index, List<String> expected) {
        var checkpoint = state.getCheckpoint();
        var frame = checkpoint.getFrames(0);
        assertEquals(index, frame.getLocalsOrThrow(BytecodePlan.POSITION).getLongValue());
        assertEquals(expected, frame.getLocalsOrThrow(BytecodePlan.POSITIONS).getListValue()
                .getElementsList().stream().map(LocalValue::getAwaitableRef).toList());
        assertEquals(expected.get(index), checkpoint.getAwaitedHandleId());
        assertEquals(2, state.getNextOperation());
        assertEquals(0, state.getJoinsCount());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void retainsPositionalFailuresAndAliasesAcrossEveryReply(boolean failureFirst) throws IOException {
        var module = StepProgram.compile(INPUT + """
                let outcomes = await [a, a, b]
                await dispatch("gate", 1)
                outcomes
                """);
        var first = send(module, START);
        assertEquals(2, first.getCommandsCount());
        var a = first.getCommands(0);
        var b = first.getCommands(1);
        var expected = List.of(a.getOperationId(), a.getOperationId(), b.getOperationId());
        positions(first.getState(), 0, expected);
        var success = receipt(a, a.getArgument());
        var failure = receipt(b, StateValueCodec.toProto(ReLangFailure.dispatch("positions",
                b.getOperationId(), 2, "echo", "offline")));
        var early = failureFirst ? failure : success;
        var partial = resume(module, first.getState(), early);
        assertEquals(0, partial.getCommandsCount());
        positions(partial.getState(), failureFirst ? 0 : 2, expected);
        var live = partial.getState().getCheckpoint();
        assertEquals(failureFirst ? 0 : 2, live.getAwaitablesOrThrow(a.getOperationId()).getObservations());
        assertEquals(0, live.getAwaitablesOrThrow(b.getOperationId()).getObservations());
        assertEquals(early.getValue(), live.getAwaitablesOrThrow(early.getOperationId()).getResult());
        assertEquals(partial.getState(), resume(module, partial.getState(), early).getState());
        var gate = resume(module, partial.getState(), failureFirst ? success : failure);
        assertEquals(1, gate.getCommandsCount());
        assertEquals("gate", gate.getCommands(0).getAction());
        var finalReply = receipt(gate.getCommands(0), gate.getCommands(0).getArgument());
        var done = resume(module, gate.getState(), finalReply).getState();
        assertEquals(List.of(a.getArgument(), a.getArgument(), failure.getValue()),
                done.getResult().getListValue().getElementsList());
        assertEquals(3, done.getResolutionCount());
        StepProgram.load(module).validate(done);
    }

    @Test
    void withdrawalIsRepeatedOnlyInTheResultAndCursorIsNotAGuestInteger() throws IOException {
        var module = StepProgram.compile(INPUT + "a.cancel(); await [a, a, b]");
        var first = send(module, START.toBuilder().setIntegerProfile(
                IntegerLimits.defaults().toBuilder().setMagnitudeBits(1)).build());
        assertEquals(1, first.getCommandsCount());
        var a = first.getState().getOperations(0).getCommand().getOperationId();
        var b = first.getCommands(0);
        positions(first.getState(), 2, List.of(a, a, b.getOperationId()));
        var done = resume(module, first.getState(), receipt(b, b.getArgument())).getState();
        var items = done.getResult().getListValue().getElementsList();
        assertEquals(3, items.size());
        assertEquals(items.getFirst(), items.get(1));
        var failure = (ReLangFailure) StateValueCodec.fromProto(items.getFirst(), null);
        assertEquals("ActionCanceled", failure.getMessage());
        assertEquals(a, failure.sourceId());
        assertEquals(b.getArgument(), items.get(2));
        StepProgram.load(module).validate(done);
    }

    @Test
    void rejectsForgedCursorSkippedPendingPrefixAndForeignPosition() throws IOException {
        var module = StepProgram.compile(INPUT + "await [a, a, b]");
        var program = StepProgram.load(module);
        var first = send(module, START);
        var initial = first.getState();
        var a = first.getCommands(0);
        var b = first.getCommands(1);
        var partial = resume(module, initial, receipt(a, a.getArgument())).getState();
        var undercounted = partial.toBuilder();
        var observed = partial.getCheckpoint().getAwaitablesOrThrow(a.getOperationId());
        undercounted.getCheckpointBuilder().putAwaitables(a.getOperationId(),
                observed.toBuilder().setObservations(1).build());
        assertThrows(StepException.class, () -> program.validate(undercounted.build()));
        for (long cursor : new long[]{-1, 0, 1, 3, Long.MAX_VALUE}) {
            var bad = partial.toBuilder();
            bad.getCheckpointBuilder().getFramesBuilder(0).putLocals(BytecodePlan.POSITION,
                    LocalValue.newBuilder().setLongValue(cursor).build());
            assertThrows(StepException.class, () -> program.validate(bad.build()));
        }
        var skipped = initial.toBuilder();
        skipped.getCheckpointBuilder().setAwaitedHandleId(b.getOperationId()).getFramesBuilder(0)
                .putLocals(BytecodePlan.POSITION, LocalValue.newBuilder().setLongValue(2).build());
        assertThrows(StepException.class, () -> program.validate(skipped.build()));
        for (var id : List.of("foreign", a.getOperationId())) {
            var altered = partial.toBuilder();
            var frame = altered.getCheckpointBuilder().getFramesBuilder(0);
            var positions = frame.getLocalsOrThrow(BytecodePlan.POSITIONS).toBuilder();
            positions.getListValueBuilder().setElements(2, LocalValue.newBuilder().setAwaitableRef(id));
            frame.putLocals(BytecodePlan.POSITIONS, positions.build());
            assertThrows(StepException.class, () -> program.validate(altered.build()));
        }
    }

    @Test
    void emptyTypedListDoesNotSuspendOrDispatch() throws IOException {
        var result = send(StepProgram.compile("let tasks: [*Int] = []; await tasks"), START);
        assertEquals(0, result.getCommandsCount());
        assertEquals(0, result.getState().getNextOperation());
        assertEquals(LocalValue.newBuilder().setListValue(ListValue.getDefaultInstance()).build(),
                result.getState().getResult());
    }

    @Test
    void replyAdmissionReservesTheListAndNestedJoinBeforeAnotherWait() throws IOException {
        var module = StepProgram.compile(INPUT + """
                let pair = a and b
                let values = await [pair, pair]
                await dispatch("gate", 1)
                values
                """);
        var program = StepProgram.load(module);
        var start = send(module, START);
        var a = start.getCommands(0);
        var b = start.getCommands(1);
        var value = LocalValue.newBuilder().setListValue(ListValue.getDefaultInstance()).build();
        for (int i = 0; i < 45; i++) {
            value = LocalValue.newBuilder().setListValue(ListValue.newBuilder().addElements(value)).build();
        }
        var fit = receipt(a, value);
        var deep = receipt(a, LocalValue.newBuilder().setListValue(ListValue.newBuilder().addElements(value)).build());
        assertEquals(StepException.Kind.TOO_LARGE, assertThrows(StepException.class,
                () -> program.validateReply(deep, start.getState(), a)).kind());
        program.validateReply(fit, start.getState(), a);
        var partial = resume(module, start.getState(), fit).getState();
        var gate = resume(module, partial, receipt(b, b.getArgument()));
        var done = resume(module, gate.getState(), receipt(gate.getCommands(0), gate.getCommands(0).getArgument()));
        var results = done.getState().getResult().getListValue().getElementsList();
        assertEquals(2, results.size());
        assertEquals(results.getFirst(), results.getLast());
        assertEquals(value, results.getFirst().getProductValue().getComponents(0));
    }
}
