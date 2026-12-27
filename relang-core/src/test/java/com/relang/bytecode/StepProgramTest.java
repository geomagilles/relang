package com.relang.bytecode;

import com.google.protobuf.ByteString;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import static com.relang.bytecode.StepException.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class StepProgramTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("job-1").setNowMillis(123).build();

    private static StepProgram program(String source) throws IOException {
        return StepProgram.load(StepProgram.compile(source));
    }

    private static StepRequest reply(StepState state, String id, LocalValue value) {
        return StepRequest.newBuilder().setState(state).setNowMillis(456)
                .setCompletion(Completion.newBuilder().setOperationId(id).setValue(value)).build();
    }

    private static LocalValue number(long n) {
        return LocalValue.newBuilder().setLongValue(n).build();
    }

    private static StepException assertRejected(StepException.Kind kind, StepProgram program, StepRequest request) {
        var error = assertThrows(StepException.class, () -> program.step(request));
        assertEquals(kind, error.kind());
        return error;
    }

    private static LocalValue bytes(int size) {
        return LocalValue.newBuilder().setBytesValue(ByteString.copyFrom(new byte[size])).build();
    }

    @Test
    void reportsGuestErrorsSeparatelyFromHostMistakes() throws IOException {
        var program = program("let n = await dispatch(\"load\", 1); 10 / n;");
        var start = program.step(START);
        var id = start.getCommands(0).getOperationId();
        var error = assertRejected(PROGRAM_FAILED, program, reply(start.getState(), id, number(0)));
        assertTrue(error.getMessage().contains("error[RL3001]"), error::getMessage);
        assertTrue(error.getMessage().contains("module.re:1:36"), error::getMessage);
        // The host still holds a usable state.
        assertEquals(number(5), program.step(reply(start.getState(), id, number(2))).getState().getResult());
        assertRejected(PROGRAM_FAILED, program("dispatch(\"\", 1); 2;"), START);
    }

    @Test
    void acceptedStatesAlwaysHaveRoomForAnotherReply() throws IOException {
        var program = program("""
                let a = await dispatch("load", 1);
                let b = await dispatch("load", 2);
                bodySize(a) + bodySize(b);
                """);
        int size = 9 * 1024 * 1024;
        var start = program.step(START);
        var first = program.step(reply(start.getState(), start.getCommands(0).getOperationId(), bytes(size)));
        var second = reply(first.getState(), first.getCommands(0).getOperationId(), bytes(size));
        assertTrue(second.getSerializedSize() > StepProgram.MAX_STATE_BYTES);
        assertEquals(number(2L * size), program.step(second).getState().getResult());

        var retaining = program("""
                let a = await dispatch("load", 1);
                let b = await dispatch("load", 2);
                await dispatch("wait", 3);
                bodySize(a) + bodySize(b);
                """);
        start = retaining.step(START);
        first = retaining.step(reply(start.getState(), start.getCommands(0).getOperationId(), bytes(size)));
        var id = first.getCommands(0).getOperationId();
        assertRejected(TOO_LARGE, retaining, reply(first.getState(), id, bytes(size)));
        // A smaller reply still advances the last accepted state.
        assertTrue(retaining.step(reply(first.getState(), id, bytes(1))).getState().hasCheckpoint());
        assertRejected(TOO_LARGE, program, reply(first.getState(), id, bytes(StepProgram.MAX_REQUEST_BYTES)));
    }

    @Test
    void rejectsAwaitablesInResultsAndActionArguments() {
        for (var source : List.of(
                "dispatch(\"log\", 1);",
                "let h = dispatch(\"log\", 1);",
                "1 & dispatch(\"log\", 1);",
                "[dispatch(\"log\", 1)];",
                "if (true) { dispatch(\"log\", 1); } else { 2; }",
                "while (true) { return dispatch(\"log\", 1); } 3;",
                "fn send() { return dispatch(\"log\", 1); } send();",
                "type Job { reply: *Any } Job { reply: dispatch(\"log\", 1) };",
                "let a = dispatch(\"a\", 1); dispatch(\"b\", a); 2;",
                "let a = dispatch(\"a\", 1); for i in 0..2 { dispatch(\"b\", 1 & a); } 2;")) {
            var error = assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(source), source);
            assertTrue(error.getMessage().contains("cannot contain an awaitable"), error::getMessage);
        }
        var error = assertThrows(ReLangTypeCheckException.class,
                () -> StepProgram.compile("let a = 1;\n  dispatch(\"log\", a);")).getErrors().getFirst();
        assertEquals(2, error.line());
        assertEquals(2, error.column());
    }

    @Test
    void acceptsUnawaitedHandlesOutsideTheResult() throws IOException {
        for (var source : List.of(
                "dispatch(\"log\", 1); unit;",
                "if (true) { dispatch(\"log\", 1); } unit;",
                "for i in 0..1 { dispatch(\"log\", 1); }",
                "fn send() { return dispatch(\"log\", 1); } send(); 2;")) {
            var done = program(source).step(START);
            assertTrue(done.getState().hasResult(), source);
            assertEquals(1, done.getCommandsCount(), source);
        }
    }

    @Test
    void refusesToCombineHandlesHiddenBehindUnknownTypes() throws IOException {
        var program = program("""
                let a = await resolved(dispatch("a", 1));
                let b = await resolved(dispatch("b", 2));
                await (a and b);
                """);
        var error = assertRejected(PROGRAM_FAILED, program, START);
        assertTrue(error.getMessage().contains("durable worker"));
    }

    @Test
    void generatedFailuresReplayAcrossReloadsAndStayDistinct() throws IOException {
        var bytes = StepProgram.compile("""
                fn fail() { return none!; }
                await dispatch("log", fail());
                await dispatch("log", fail());
                """);
        var program = StepProgram.load(bytes);
        var first = program.step(START);
        assertTrue(first.getCommands(0).getArgument().hasFailure());
        assertEquals(first, StepProgram.load(bytes).step(START));
        var request = reply(first.getState(), first.getCommands(0).getOperationId(), number(1))
                .toBuilder().setNowMillis(START.getNowMillis()).build();
        var second = program.step(request);
        assertEquals(second, StepProgram.load(bytes).step(request));
        assertNotEquals(first.getCommands(0).getArgument(), second.getCommands(0).getArgument());
    }

    @Test
    void dispatchesAtCreationAndJoinsOutOfOrderAfterReload() throws IOException {
        var bytes = StepProgram.compile("""
                let a = dispatch("load", 1);
                let b = dispatch("load", 2);
                let first = await a;
                let second = await b;
                first + second;
                """);
        var program = StepProgram.load(bytes);
        var start = program.step(START);
        assertEquals(start, StepResponse.parseFrom(program.step(START.toByteArray())));
        assertEquals(2, start.getCommandsCount());
        var a = start.getCommands(0);
        var b = start.getCommands(1);
        assertEquals("load", a.getAction());
        assertEquals(number(1), a.getArgument());
        assertEquals(number(2), b.getArgument());
        assertNotEquals(a.getOperationId(), b.getOperationId());
        var other = program.step(START.toBuilder().setStart("job-2").build());
        assertNotEquals(a.getOperationId(), other.getCommands(0).getOperationId());

        var early = program.step(reply(start.getState(), b.getOperationId(), number(20)));
        assertEquals(0, early.getCommandsCount());
        assertEquals(a.getOperationId(), early.getState().getCheckpoint().getAwaitedHandleId());
        assertEquals(early, program.step(reply(early.getState(), b.getOperationId(), number(20))));
        assertRejected(REJECTED_COMPLETION, program, reply(early.getState(), b.getOperationId(), number(21)));

        var reloaded = StepProgram.load(bytes);
        var done = reloaded.step(reply(early.getState(), a.getOperationId(), number(10)));
        assertEquals(number(30), done.getState().getResult());
        assertEquals(0, done.getCommandsCount());
        assertFalse(done.getState().hasCheckpoint());
        assertEquals(done, reloaded.step(reply(done.getState(), a.getOperationId(), number(10))));
        // The same two events in the opposite order require no additional dispatch.
        var first = program.step(reply(start.getState(), a.getOperationId(), number(10)));
        assertEquals(0, first.getCommandsCount());
        assertEquals(b.getOperationId(), first.getState().getCheckpoint().getAwaitedHandleId());
        assertEquals(done, program.step(reply(first.getState(), b.getOperationId(), number(20))));
    }

    @Test
    void resumesNestedExpressionsWithoutRecreatingActions() throws IOException {
        var program = program("""
                fn load(x: Int) { return 2 + await dispatch("load", x); }
                await dispatch("store", load(3));
                """);
        var start = program.step(START);
        assertEquals(1, start.getCommandsCount());
        assertEquals(number(3), start.getCommands(0).getArgument());
        var second = program.step(reply(start.getState(), start.getCommands(0).getOperationId(), number(40)));
        assertEquals(1, second.getCommandsCount());
        assertEquals("store", second.getCommands(0).getAction());
        assertEquals(number(42), second.getCommands(0).getArgument());
        assertEquals(1, second.getState().getCheckpoint().getAwaitablesCount());
        var failure = LocalValue.newBuilder().setFailureMessage("unavailable").build();
        assertEquals(failure, program.step(reply(second.getState(), second.getCommands(0).getOperationId(), failure))
                .getState().getResult());
    }

    @Test
    void earlyCompletionDoesNotConsumeManualCheckpoint() throws IOException {
        var program = program("""
                type Item { label: String, n: Int }
                let item = Item { label: "abc", n: -2 };
                let h = dispatch("item", item);
                let saved = now();
                checkpoint;
                item.n & saved & now() & await h;
                """);
        var start = program.step(START);
        assertFalse(start.getState().getCheckpoint().hasAwaitedHandleId());
        assertEquals("Item", start.getCommands(0).getArgument().getRecordValue().getTypeName());
        var early = program.step(reply(start.getState(), start.getCommands(0).getOperationId(), number(7)));
        assertTrue(early.getState().hasCheckpoint());
        var done = program.step(StepRequest.newBuilder().setState(early.getState())
                .setResume(Continue.getDefaultInstance()).setNowMillis(789).build());
        var values = done.getState().getResult().getProductValue();
        assertEquals(number(-2), values.getComponents(0));
        assertEquals(123, values.getComponents(1).getTimestampMillis());
        assertEquals(789, values.getComponents(2).getTimestampMillis());
        assertEquals(number(7), values.getComponents(3));
    }

    @Test
    void deliversUnawaitedWorkOnceEvenOnCompletion() throws IOException {
        var program = program("dispatch(\"notify\", 8); 7;");
        var done = program.step(START);
        assertEquals(number(7), done.getState().getResult());
        assertEquals(1, done.getCommandsCount());
        var late = program.step(reply(done.getState(), done.getCommands(0).getOperationId(), number(42)));
        assertEquals(done.getState(), late.getState());
        assertEquals(0, late.getCommandsCount());
    }

    @Test
    void rejectsWrongModuleInvalidEventsAndNonPortableValues() throws IOException {
        var bytes = StepProgram.compile("await pending();");
        var program = StepProgram.load(bytes);
        var state = program.step(START).getState();
        var id = state.getCheckpoint().getAwaitedHandleId();
        var other = program("await pending() + 1;");
        assertRejected(WRONG_MODULE, other, reply(state, id, number(3)));
        assertRejected(INVALID_REQUEST, program, StepRequest.getDefaultInstance());
        assertRejected(INVALID_REQUEST, program, START.toBuilder().setState(state).build());
        assertRejected(REJECTED_COMPLETION, program, reply(state, "unknown", number(1)));
        assertRejected(INVALID_REQUEST, program, reply(state, id, LocalValue.getDefaultInstance()));
        assertRejected(INVALID_REQUEST, program, reply(state, id, LocalValue.newBuilder().setAwaitableRef(id).build()));
        assertRejected(INVALID_REQUEST, program, StepRequest.newBuilder()
                .setState(state).setResume(Continue.getDefaultInstance()).build());
        var corrupt = state.toBuilder();
        corrupt.getCheckpointBuilder().clearFrames();
        assertRejected(INVALID_REQUEST, program, reply(corrupt.build(), id, number(1)));
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.step(new byte[]{1})).kind());
        assertEquals(TOO_LARGE, assertThrows(StepException.class,
                () -> program.step(new byte[StepProgram.MAX_REQUEST_BYTES + 1])).kind());
        assertThrows(IOException.class, () -> StepProgram.load(Arrays.copyOf(bytes, bytes.length - 1)));
        assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile("dispatch(1, 2);"));
    }

    @Test
    void keepsTheHostClockAndListBindingsAcrossSteps() throws IOException {
        var program = program("""
                let xs = [1, 2];
                let first = dispatch("first", xs);
                await first;
                await dispatch("second", xs);
                first.resolvedAt();
                """);
        var first = program.step(START);
        var next = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), number(1)));
        assertEquals(first.getCommands(0).getArgument(), next.getCommands(0).getArgument());
        var done = program.step(reply(next.getState(), next.getCommands(0).getOperationId(), number(2)));
        assertEquals(456, done.getState().getResult().getTimestampMillis());
    }

    @Test
    void rejectsManagedOperationsWithoutAStepEvent() {
        assertThrows(IllegalArgumentException.class, () -> StepProgram.compile("await timer(1s);"));
        assertThrows(IllegalArgumentException.class, () -> StepProgram.compile("await (pending() or pending());"));
    }

    @Test
    void rejectsManagedOperationsInsideLoops() {
        for (var operation : List.of("timer(1s)", "request(\"a\", 1, 1, 1s)", "(pending() or pending())")) {
            for (var loop : List.of("for i in 0..3 { %s }", "while (true) { %s }",
                    "for i in 0..3 { for j in 0..3 { if (j == 1) { %s } } }")) {
                var source = loop.formatted("let x = await " + operation + ";") + " 1;";
                assertThrows(IllegalArgumentException.class, () -> StepProgram.compile(source), source);
            }
        }
    }

    @Test
    void failedActionsStayReadableInAnnotatedBindings() throws IOException {
        var program = program("""
                let n: Int = await dispatch("A", 1);
                let m = await dispatch("B", 2);
                3;
                """);
        var first = program.step(START);
        var failure = LocalValue.newBuilder().setFailureMessage("unavailable").build();
        var second = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), failure));
        var done = program.step(reply(second.getState(), second.getCommands(0).getOperationId(), number(1)));
        assertEquals(number(3), done.getState().getResult());
    }

    @Test
    void combinesBooleanRepliesOfUnknownType() throws IOException {
        var program = program("(await dispatch(\"a\", 1)) and (await dispatch(\"b\", 2));");
        var yes = LocalValue.newBuilder().setBoolValue(true).build();
        var first = program.step(START);
        var second = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), yes));
        var done = program.step(reply(second.getState(), second.getCommands(0).getOperationId(), yes));
        assertEquals(yes, done.getState().getResult());
    }

    @Test
    void repeatedEventsRetainOnlyTheLiveOperation() throws IOException {
        var program = program("""
                let n = 0;
                while (n < 1001) { n = n + await dispatch("next", n); }
                n;
                """);
        var response = program.step(START);
        int startSize = response.getState().getSerializedSize();
        for (int i = 0; i < 1001; i++) {
            var state = response.getState();
            assertEquals(1, response.getCommandsCount());
            assertEquals(1, state.getCheckpoint().getAwaitablesCount());
            assertEquals(number(i), response.getCommands(0).getArgument());
            // The timestamp, handle sequence, next operation, n and its saved operand each
            // grow by one varint byte. No checkpoint data grows after the last threshold.
            assertTrue(state.getSerializedSize() <= startSize + 5);
            if (i >= 128) assertEquals(startSize + 5, state.getSerializedSize());
            response = program.step(reply(state, response.getCommands(0).getOperationId(), number(1)));
        }
        assertEquals(number(1001), response.getState().getResult());
    }
}
