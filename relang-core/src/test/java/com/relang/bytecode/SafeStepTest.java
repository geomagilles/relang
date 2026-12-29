package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class SafeStepTest {
    @ParameterizedTest
    @ValueSource(strings = {"x", "18446744073709551615"})
    void restoresLeftOperandAndDeliversOnlyOneCommand(String text) throws IOException {
        var source = """
                fn right(): Int = await dispatch("echo", 1);
                Int.parse(s: "%s") +? right();
                """.formatted(text);
        var module = StepProgram.compile(source);
        var first = StepProgram.load(module).step(StepRequest.newBuilder().setStart("safe").build());
        assertTrue(first.getState().hasCheckpoint());
        assertEquals(1, first.getCommandsCount());
        var command = first.getCommands(0);
        assertEquals("echo", command.getAction());
        assertEquals(1, command.getArgument().getLongValue());
        var saved = StepState.parseFrom(first.getState().toByteArray());
        var reply = new Completion(command.getOperationId(), command.getArgument());
        var program = StepProgram.load(module);
        var done = program.step(StepProtocol.request(saved, reply, 456));
        assertEquals(0, done.getCommandsCount());
        assertEquals(1, done.getState().getResolutionCount());
        var result = done.getState().getResult();
        if (text.equals("x")) assertTrue(result.getNoneValue());
        else assertEquals("18446744073709551616", StateValueCodec.fromProto(result, null).toString());
        var replay = program.step(StepProtocol.request(done.getState(), reply, 999));
        assertEquals(done.getState(), replay.getState());
        assertEquals(0, replay.getCommandsCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"X +? (await dispatch(\"remote\", 2.0))", "(await dispatch(\"remote\", 2.0)) +? X"})
    void absentConstantStillConstrainsTheReply(String expression) throws IOException {
        var module = StepProgram.compileModule("app", """
                const X: Int? = none
                fn main(): Unit { %s; unit }
                """.formatted(expression), "app.main");
        var program = StepProgram.load(module);
        var first = program.step(StepRequest.newBuilder().setStart("safe").build());
        var command = first.getCommands(0);
        var reply = new Completion(command.getOperationId(), command.getArgument());
        var error = assertThrows(StepException.class, () -> program.step(StepProtocol.request(first.getState(), reply, 456)));
        assertEquals(StepException.Kind.PROGRAM_FAILED, error.kind());
    }

    @ParameterizedTest
    @ValueSource(strings = {"x +? (await dispatch(\"remote\", 1))", "(await dispatch(\"remote\", 1)) +? x",
            "(await dispatch(\"remote\", 1)) *? x"})
    void dynamicSignaturesRejectInvalidUsesBeforeDispatch(String expression) {
        var prefix = "let x = Int.parse(\"x\"); (" + expression + ")";
        for (var suffix : java.util.List.of(" +? 1.0;", " + 1;")) {
            var error = assertThrows(com.relang.parser.ReLangTypeCheckException.class,
                    () -> StepProgram.compile(prefix + suffix));
            assertTrue(error.getMessage().contains("RL2006"), error.getMessage());
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Int.parse(\"0007\")|input", "Int.parse(\"-0_7\")|input",
            "Int.parse(\"éé\")|input", "Int.parse(\"8\")|bits",
            "7 +? 1 -? 1|bits", "Int.parse(\"x\") +? (7 +? 1)|bits"
    })
    void evaluationBudgetIsNotAbsence(String expression, String kind) throws IOException {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).setNumericInputBytes(3);
        var request = StepRequest.newBuilder().setStart("budget").setIntegerProfile(profile).build();
        var module = StepProgram.compile("let work = dispatch(\"echo\", 1); " + expression + ";");
        var response = StepWire.response(StepWire.step(StepProgram.load(module), StepWire.request(request)));
        assertFalse(response.hasState());
        assertEquals(0, response.getCommandsCount());
        var limit = response.getResourceLimit();
        assertEquals(kind, limit.getKind());
        assertEquals(3, limit.getBound());
        assertEquals("suspend", limit.getDisposition());
        assertTrue(limit.hasLocation());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Int.parse(\"x\") +? (7 / 0)", "-? (7 / 0)", "7 /? (7 / 0)"})
    void strictOperandPanicRetainsItsLocation(String source) throws IOException {
        var program = StepProgram.load(StepProgram.compile(source + ";"));
        var result = program.step(StepRequest.newBuilder().setStart("panic").build());
        var panic = result.getState().getPanic();
        assertEquals("INTEGER_ZERO_DIVISOR", panic.getCode());
        assertEquals(source.lastIndexOf('/'), panic.getStartUtf16());
        assertEquals(source.lastIndexOf('/') + 1, panic.getEndUtf16());
    }
}
