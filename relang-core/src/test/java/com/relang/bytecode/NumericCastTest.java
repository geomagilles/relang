package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.module.ModuleBundle;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.StateValueCodec;
import com.relang.nodes.WideInt;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NumericCastTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("cast").build();

    private static StepResponse evaluate(String expression) throws IOException {
        return StepProgram.load(StepProgram.compile(expression + ";")).step(START);
    }

    private static LocalValue result(String expression) throws IOException {
        var response = evaluate(expression);
        assertTrue(response.getState().hasResult(), response::toString);
        return response.getState().getResult();
    }

    private static void integer(BigInteger expected, String expression) throws IOException {
        var value = result(expression);
        assertEquals(StateValueCodec.toProto(WideInt.compact(expected)), value, expression);
    }

    @Test
    void convertsStoredBinary64RatherThanItsPrintedDecimal() throws IOException {
        integer(new BigInteger("1000000000000000019884624838656"), "1e30 as Int");
        integer(BigInteger.ZERO, "-0.0 as Int");
        var two63 = BigInteger.ONE.shiftLeft(63);
        var maximum = BigInteger.ONE.shiftLeft(1024).subtract(BigInteger.ONE.shiftLeft(971));
        for (var n : List.of(two63.subtract(BigInteger.valueOf(1024)), two63,
                two63.add(BigInteger.valueOf(2048)), two63.shiftLeft(1), maximum)) {
            for (var signed : List.of(n, n.negate())) {
                var literal = Double.toString(signed.doubleValue()).replace('E', 'e');
                integer(signed, literal + " as Int");
                integer(signed, literal + " as? Int");
            }
        }
    }

    @Test
    void preservesIdentitiesAndRoundsIntOnceIncludingTiesAndOverflow() throws IOException {
        integer(BigInteger.valueOf(42), "42 as Int");
        assertTrue(result("let n: Int? = none; n as Int?").getNoneValue());
        assertTrue(result("let n: Float? = none; n as Float?").getNoneValue());
        assertEquals("ok", result("\"ok\" as? String").getStringValue());
        assertEquals(-0.0, result("-0.0 as Float").getDoubleValue());
        assertTrue(Double.isNaN(result("(0.0 / 0.0) as? Float").getDoubleValue()));
        integer(BigInteger.valueOf(9007199254740992L), "9007199254740993 as Float as Int");
        integer(BigInteger.valueOf(9007199254740996L), "9007199254740995 as Float as Int");
        var overflow = BigInteger.ONE.shiftLeft(1024);
        assertEquals(Double.POSITIVE_INFINITY, result(overflow + " as Float").getDoubleValue());
        assertEquals(Double.NEGATIVE_INFINITY, result("-" + overflow + " as? Float").getDoubleValue());
        assertEquals(-84, result("-42.0 as Int * 2").getLongValue());
    }

    @Test
    void distinguishesMismatchFromAbsenceAndPointsAtStrictOperator() throws IOException {
        for (var input : List.of("1.5", "-1.5", "5e-324", "(1.0 / 0.0)", "(-1.0 / 0.0)", "(0.0 / 0.0)")) {
            assertTrue(result(input + " as? Int").getNoneValue());
            var source = "let f = " + input + "; f as Int";
            var state = evaluate(source).getState();
            assertTrue(state.hasPanic());
            assertEquals("INVALID_NUMERIC_CAST", state.getPanic().getCode());
            assertEquals(source.indexOf("as"), state.getPanic().getStartUtf16());
            assertEquals(source.indexOf("as") + 2, state.getPanic().getEndUtf16());
        }
        assertTrue(result("let x: Float? = none; x as? Int").getNoneValue());
        assertEquals(42, result("let x: Float? = 42.0; x as? Int").getLongValue());
        assertTrue(result("Int.parse(\"x\") as? Float").getNoneValue());
        assertEquals(42.0, result("Int.parse(\"42\") as? Float").getDoubleValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.5 as Int", "\"result = ${1.5 as Int}\""})
    void restoredPanicRequiresAnExactStrictCastToken(String expression) throws IOException {
        var source = """
                let base = "😀 as text";
                let x = 1.5 as? Int;
                let note = "😀 ${2.5 as? Int}";
                // as Int
                """ + expression;
        var program = StepProgram.load(StepProgram.compile(source));
        var state = program.step(START).getState();
        assertTrue(state.hasPanic());
        assertEquals(source.lastIndexOf("as"), state.getPanic().getStartUtf16());
        program.validate(state);
        for (int offset : List.of(source.indexOf("ase"), source.indexOf("as text"),
                source.indexOf("as?"), source.lastIndexOf("as?"), source.indexOf("as Int"))) {
            var forged = state.toBuilder().setPanic(state.getPanic().toBuilder()
                    .setStartUtf16(offset).setEndUtf16(offset + 2)).build();
            assertEquals(StepException.Kind.INVALID_REQUEST,
                    assertThrows(StepException.class, () -> program.validate(forged), "offset " + offset).kind());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"import", "export"})
    void restoredPanicRejectsModuleAliases(String directive) throws IOException {
        var source = directive + " read as first from lib\nfn main(): Int = first() as Int";
        var bundle = new ModuleBundle("app", Map.of("app", source, "lib", "fn read(): Float = 1.5"));
        var program = StepProgram.load(StepProgram.compileModule(bundle, "app.main"));
        var state = program.step(START).getState();
        assertEquals("app.relang", state.getPanic().getModule());
        assertEquals(source.lastIndexOf("as"), state.getPanic().getStartUtf16());
        program.validate(state);

        int alias = source.indexOf("as");
        var forged = state.toBuilder().setPanic(state.getPanic().toBuilder()
                .setStartUtf16(alias).setEndUtf16(alias + 2)).build();
        assertEquals(StepException.Kind.INVALID_REQUEST,
                assertThrows(StepException.class, () -> program.validate(forged)).kind());
    }

    @Test
    void scriptIdentifiersDoNotStartAModuleDirective() throws IOException {
        var program = StepProgram.load(StepProgram.compile("let import = 1.5; import as Int;"));
        var state = program.step(START).getState();
        assertTrue(state.hasPanic());
        program.validate(state);
    }

    @Test
    void optionalConversionDoesNotHideAnIntegerLimitOrPublishWork() throws IOException {
        var request = START.toBuilder().setIntegerProfile(IntegerLimits.defaults().toBuilder().setMagnitudeBits(8)).build();
        for (var cast : List.of("as", "as?")) {
            var bytes = StepProgram.compile("dispatch(\"send\", 1); -256.0 " + cast + " Int;");
            var response = StepProgram.load(bytes).step(request);
            assertEquals("bits", response.getResourceLimit().getKind());
            assertEquals("suspend", response.getResourceLimit().getDisposition());
            assertFalse(response.hasState());
            assertEquals(0, response.getCommandsCount());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "let n: Int = await dispatch(\"read\", 42); n as? Float",
            "fn f(n: Int) = n as Float; f(await dispatch(\"read\", 42))",
            "fn f(n: Int = await dispatch(\"read\", 42)) = n as? Float; f()",
            "fn f(): Int = await dispatch(\"read\", 42); f() as Float",
            "fn f(): Int { await dispatch(\"read\", 42); } f() as? Float",
            "type Box { n: Int } let b = Box { n: await dispatch(\"read\", 42) }; b.n as Float"
    })
    void dynamicReplyMustSatisfyItsDeclaredSourceBeforeAnyCast(String source) throws IOException {
        var program = StepProgram.load(StepProgram.compile(source));
        var first = program.step(START);
        var command = first.getCommands(0);
        // A Float would satisfy the target but not the declared Int source.
        var reply = new Completion(command.getOperationId(), StateValueCodec.toProto(42.0));
        var request = StepProtocol.request(first.getState(), reply, 1);
        assertEquals(StepException.Kind.PROGRAM_FAILED,
                assertThrows(StepException.class, () -> program.step(request)).kind());
    }

    @Test
    void castsSuspendingOperandOnceAndPreservesEarlierValues() throws IOException {
        var bytes = StepProgram.compile("""
                fn source(): Float = await dispatch("read", 42.0);
                let x = 1e30;
                let n = 9007199254740993;
                (x & x as Int & n & n as Float & source() as Int)
                """);
        var first = StepProgram.load(bytes).step(START);
        assertEquals(1, first.getCommandsCount());
        var command = first.getCommands(0);
        var reply = new Completion(command.getOperationId(), command.getArgument());
        var saved = StepState.parseFrom(first.getState().toByteArray());
        var done = StepProgram.load(bytes).step(StepProtocol.request(saved, reply, 1));
        assertEquals(0, done.getCommandsCount());
        var output = done.getState().getResult().getProductValue();
        assertEquals(42, output.getComponents(1).getLongValue());
        var rounded = output.getComponents(0).getProductValue();
        assertEquals(9007199254740992.0, rounded.getComponents(1).getDoubleValue());
        var original = rounded.getComponents(0).getProductValue();
        assertEquals(9007199254740993L, original.getComponents(1).getLongValue());
        var pair = original.getComponents(0).getProductValue();
        assertEquals(1e30, pair.getComponents(0).getDoubleValue());
        assertEquals(new BigInteger("1000000000000000019884624838656"),
                new BigInteger(pair.getComponents(1).getBigIntegerValue().toByteArray()));
    }
}
