package com.relang.bytecode;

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
        assertThrows(IllegalArgumentException.class,
                () -> program.step(reply(early.getState(), b.getOperationId(), number(21))));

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
        assertThrows(IllegalArgumentException.class, () -> other.step(reply(state, id, number(3))));
        assertThrows(IllegalArgumentException.class, () -> program.step(StepRequest.getDefaultInstance()));
        assertThrows(IllegalArgumentException.class, () -> program.step(START.toBuilder().setState(state).build()));
        assertThrows(IllegalArgumentException.class, () -> program.step(reply(state, "unknown", number(1))));
        assertThrows(IllegalArgumentException.class, () -> program.step(reply(state, id, LocalValue.getDefaultInstance())));
        assertThrows(IllegalArgumentException.class, () -> program.step(reply(state, id,
                LocalValue.newBuilder().setAwaitableRef(id).build())));
        assertThrows(IllegalArgumentException.class, () -> program.step(StepRequest.newBuilder()
                .setState(state).setResume(Continue.getDefaultInstance()).build()));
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
