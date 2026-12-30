package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class SafeStepTest {
    @ParameterizedTest
    @ValueSource(strings = {"(x & (y *? 2))", "((y *? 2) & x)"})
    void nestedReplyCannotHideAnInvalidTypedEdge(String initial) throws IOException {
        var bytes = StepProgram.compile("""
                let x = await dispatch("r", (1 & 2));
                let y = await dispatch("s", 3);
                var result = %s;
                result = await dispatch("invalid", ("bad" & 2 & "bad"));
                result
                """.formatted(initial));
        var program = StepProgram.load(bytes);
        var step = program.step(StepRequest.newBuilder().setStart("safe").build());
        for (int i = 0; i < 2; i++) {
            var cmd = step.getCommands(0);
            var echo = new Completion(cmd.getOperationId(), cmd.getArgument());
            step = program.step(StepProtocol.request(step.getState(), echo, 10));
        }
        var invalid = step.getCommands(0);
        var reply = new Completion(invalid.getOperationId(), invalid.getArgument());
        var request = StepProtocol.request(step.getState(), reply, 11);
        assertEquals(StepException.Kind.PROGRAM_FAILED, assertThrows(StepException.class, () -> program.step(request)).kind());
    }

    @Test
    void dynamicSubtreeCannotSpillIntoAnIntegerSlot() throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                let x = await dispatch("r", (1 & 2));
                var r = (x & 3);
                r = (x & x);
                r
                """));
        var first = program.step(StepRequest.newBuilder().setStart("safe").build());
        var command = first.getCommands(0);
        var echo = new Completion(command.getOperationId(), command.getArgument());
        var next = StepProtocol.request(first.getState(), echo, 1);
        assertEquals(StepException.Kind.PROGRAM_FAILED,
                assertThrows(StepException.class, () -> program.step(next)).kind());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "var r = (x & x); r = (x & 1); r|((1 & 2) & 1)",
            "var r = (x & y); r = (x & x); r|((1 & 2) & (1 & 2))",
            "var r = (x & (y *? 2)); r = (x & 4); r|((1 & 2) & 4)",
            "var r = ((y *? 2) & x); r = (4 & x); r|(4 & (1 & 2))",
            "let p = if (1 == 1) { (1 & 2) } else { none }; var r = (p & y); r = (p & (y *? 2)); r|((1 & 2) & 6)",
            "let p = if (1 == 2) { (1 & 2) } else { none }; var r = (p & y); r = (p & (y *? 2)); r|(none & 6)",
            "let p = if (1 == 1) { (x & 2) } else { none }; var r = (p & 3); r = (p & y); r|(((1 & 2) & 2) & 3)",
            "let p = if (1 == 1) { (1 & 2) } else { none }; var r = (p & 3); r = (p & y); r|((1 & 2) & 3)",
            "let p = if (1 == 1) { (1 & 2) } else { none }; var r = (3 & p); r = (y & p); r|(3 & (1 & 2))"
    })
    void assignmentsPreserveProductReplies(String body, String expected) throws IOException {
        var bytes = StepProgram.compile("""
                let x = await dispatch("r", (1 & 2));
                let y = await dispatch("s", 3);
                """ + body);
        var step = StepProgram.load(bytes).step(StepRequest.newBuilder().setStart("safe").build());
        for (var action : java.util.List.of("r", "s")) {
            assertEquals(1, step.getCommandsCount());
            var cmd = step.getCommands(0);
            assertEquals(action, cmd.getAction());
            var saved = StepState.parseFrom(step.getState().toByteArray());
            var echo = new Completion(cmd.getOperationId(), cmd.getArgument());
            step = StepProgram.load(bytes).step(StepProtocol.request(saved, echo, 10));
        }
        assertEquals(expected, StateValueCodec.fromProto(step.getState().getResult(), null).toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"var r = x *? 3; r = \"text\";", "var r = x *? 3; r = 1.5;",
            "var r = [x *? 3]; r = [\"text\"];", "var r = x *? 3; r = now() +? x;"})
    void deferredAssignmentsRejectIncompatibleValues(String body) {
        var error = assertThrows(com.relang.parser.ReLangTypeCheckException.class, () ->
                StepProgram.compile("let x = await dispatch(\"r\", 2); " + body + " r"));
        assertTrue(error.getMessage().contains("RL2001"), error.getMessage());
        assertTrue(error.getMessage().contains("Int | Duration"), error.getMessage());
        assertFalse(error.getMessage().contains("Unknown"), error.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"var r = x *? 3; r = y;", "var r = [x *? 3]; r = [y];"})
    void deferredAssignmentsCheckUnknownReplies(String body) throws IOException {
        var bytes = StepProgram.compile("let x = await dispatch(\"r\", 2); let y = await dispatch(\"s\", 1); " + body + " r");
        var program = StepProgram.load(bytes);
        var first = program.step(StepRequest.newBuilder().setStart("safe").build());
        var cmd = first.getCommands(0);
        var second = program.step(StepProtocol.request(first.getState(), new Completion(cmd.getOperationId(), cmd.getArgument()), 1));
        var next = second.getCommands(0);
        var wrong = new Completion(next.getOperationId(), next.getArgument().toBuilder().setStringValue("wrong").build());
        var failure = assertThrows(StepException.class, () -> program.step(StepProtocol.request(second.getState(), wrong, 2)));
        assertEquals(StepException.Kind.PROGRAM_FAILED, failure.kind());
        var ok = new Completion(next.getOperationId(), next.getArgument());
        assertTrue(program.step(StepProtocol.request(second.getState(), ok, 2)).getState().hasResult());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-? (await dispatch(\"r\", 2))", "-? h.value()"})
    void dynamicNegationIsAlwaysOptional(String expr) {
        var prefix = "let h = dispatch(\"r\", 2); ";
        for (var use : java.util.List.of("let t: Int = %s; t", "(%s) + 1", "let t: Timestamp? = %s; t")) {
            var error = assertThrows(com.relang.parser.ReLangTypeCheckException.class,
                    () -> StepProgram.compile(prefix + use.formatted(expr)));
            assertTrue(error.getMessage().contains(use.startsWith("let") ? "RL2001" : "RL2006"), error.getMessage());
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "var r = x *? 3; r = 1; r|1", "let r = x *? 3; r +? 1|7", "let r: Int? = x *? 3; r|6",
            "let t: Int? = x +? x; t|4", "let t: Int? = -? x; t|-2"
    })
    void dynamicArithmeticChecksDeferredTypes(String use, long expected) throws IOException {
        var program = StepProgram.load(StepProgram.compile("let x = await dispatch(\"r\", 2); " + use));
        var first = program.step(StepRequest.newBuilder().setStart("safe").build());
        var cmd = first.getCommands(0);
        var answer = new Completion(cmd.getOperationId(), cmd.getArgument());
        var result = program.step(StepProtocol.request(first.getState(), answer, 10));
        assertEquals(expected, result.getState().getResult().getLongValue());
        if (use.startsWith("var")) return;
        var wrong = new Completion(cmd.getOperationId(), cmd.getArgument().toBuilder()
                .setDurationMillis(2).build());
        var failure = assertThrows(StepException.class, () -> program.step(StepProtocol.request(first.getState(), wrong, 10)));
        assertEquals(StepException.Kind.PROGRAM_FAILED, failure.kind());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deferredProductSurvivesASecondCheckpoint(boolean duration) throws IOException {
        var module = StepProgram.compile("""
                let x = await dispatch("r", 2);
                let r = x *? 3;
                await dispatch("gate", 1);
                r +? 1
                """);
        var program = StepProgram.load(module);
        var first = program.step(StepRequest.newBuilder().setStart("safe").build());
        var cmd = first.getCommands(0);
        var value = duration ? cmd.getArgument().toBuilder().setDurationMillis(2).build() : cmd.getArgument();
        var second = program.step(StepProtocol.request(first.getState(), new Completion(cmd.getOperationId(), value), 10));
        assertEquals(1, second.getCommandsCount());
        var gate = second.getCommands(0);
        assertEquals("gate", gate.getAction());
        var saved = StepState.parseFrom(second.getState().toByteArray());
        var resume = StepProtocol.request(saved, new Completion(gate.getOperationId(), gate.getArgument()), 20);
        var restored = StepProgram.load(module);
        if (duration) {
            var failure = assertThrows(StepException.class, () -> restored.step(resume));
            assertEquals(StepException.Kind.PROGRAM_FAILED, failure.kind());
        } else {
            assertEquals(7, restored.step(resume).getState().getResult().getLongValue());
        }
    }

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
