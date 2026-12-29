package com.relang.bytecode;

import com.relang.nodes.IntegerLimits;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SafeArithmeticTest {
    private static StepResponse evaluate(String expression, long bits, long input, long now) throws IOException {
        var program = StepProgram.load(StepProgram.compile(expression + ";"));
        var request = StepRequest.newBuilder().setStart("run").setNowMillis(now).setIntegerProfile(
                IntegerLimits.defaults().toBuilder().setMagnitudeBits(bits).setNumericInputBytes(input));
        return program.step(request.build());
    }

    private static LocalValue result(String source) throws IOException {
        var response = evaluate(source, 128, 128, 0);
        assertTrue(response.getState().hasResult(), response::toString);
        return response.getState().getResult();
    }

    @Test
    void acceptsSignedAsciiDecimalsWithSingleSeparatorsAndRejectsOtherText() throws IOException {
        assertEquals(42, result("Int.parse(\"+0_04_2\")").getLongValue());
        assertEquals(-42, result("Int.parse(\"-0_42\")").getLongValue());
        assertTrue(result("Int.parse(\"-0\")").hasLongValue());
        for (var invalid : List.of("", "+", "-", " 1", "1 ", "1__0", "1_", "_1", "+_1",
                "1.0", "1e2", "0x10", "١", "５", "--1", "+-1")) {
            assertTrue(result("Int.parse(\"" + invalid + "\")").getNoneValue(), invalid);
        }
    }

    @Test
    void evaluatesEachSafeOperatorIndependently() throws IOException {
        assertEquals(7, result("1 +? 2 *? 3").getLongValue());
        assertEquals(6, result("9 -? 2 -? 1").getLongValue());
        assertEquals(-2, result("-7 /? 3").getLongValue());
        assertEquals(-1, result("-7 %? 3").getLongValue());
        assertEquals(7, result("-? Int.parse(\"-7\")").getLongValue());
        assertEquals(-2, result("7\n-? 2").getLongValue());
        assertEquals(5, result("7 -?\n2").getLongValue());
        assertEquals(Double.POSITIVE_INFINITY, result("1.0 /? 0.0").getDoubleValue());
        assertTrue(Double.isNaN(result("0.0 /? 0.0").getDoubleValue()));
        assertEquals(-1.5, result("-? 1.5").getDoubleValue());
        for (var op : List.of("+?", "-?", "*?", "/?", "%?")) {
            assertTrue(result("Int.parse(\"x\") " + op + " 1").getNoneValue(), op);
            assertTrue(result("1 " + op + " Int.parse(\"x\")").getNoneValue(), op);
        }
        for (var source : List.of("1 /? 0", "1 %? 0", "-? Int.parse(\"x\")", "1 +? (2 /? 0)")) {
            assertTrue(result(source).getNoneValue(), source);
        }
        assertEquals("INTEGER_ZERO_DIVISOR", evaluate("Int.parse(\"x\") +? (1 / 0)", 8, 8, 0)
                .getState().getPanic().getCode());
    }

    @Test
    void keepsWideIntegersExactAndReturnsToCompactStorage() throws IOException {
        var high = "18446744073709551615";
        for (var sign : List.of("", "-")) {
            var source = "Int.parse(\"" + sign + high + "\")";
            var parsed = evaluate(source, 64, 21, 0).getState().getResult();
            assertTrue(parsed.hasBigIntegerValue());
            assertEquals(sign + high, new java.math.BigInteger(parsed.getBigIntegerValue().toByteArray()).toString());
            assertEquals("bits", evaluate(source + " *? 2", 64, 21, 0).getResourceLimit().getKind());
        }
        assertEquals(1, result("Int.parse(\"" + high + "\") %? 2").getLongValue());
        assertEquals(Long.MIN_VALUE, result("-? (9223372036854775808)").getLongValue());
        assertTrue(result("-9223372036854775808 /? -1").hasBigIntegerValue());
    }

    @Test
    void rawUtf8InputPrecedesSyntaxAndExactMagnitude() throws IOException {
        var ok = evaluate("Int.parse(\"+0_01\")", 1, 5, 0);
        assertEquals(1, ok.getState().getResult().getLongValue());
        for (var input : List.of("+0_01", "00001", "0000x", "ééé")) {
            var response = evaluate("Int.parse(\"" + input + "\")", 1, 4, 0);
            assertEquals("input", response.getResourceLimit().getKind(), input);
            assertEquals("suspend", response.getResourceLimit().getDisposition());
            assertFalse(response.hasState());
        }
        assertTrue(evaluate("Int.parse(\"99999x\")", 1, 6, 0).getState().getResult().getNoneValue());
        for (var source : List.of("Int.parse(\"-256\")", "Int.parse(\"123456789\")",
                "255 +? 1 -? 1", "Int.parse(\"x\") +? (255 +? 1)")) {
            var response = evaluate(source, 8, 10, 0);
            assertEquals("bits", response.getResourceLimit().getKind(), source);
            assertEquals("suspend", response.getResourceLimit().getDisposition());
            assertFalse(response.hasState());
        }
    }

    @Test
    void checkedTimeOperatorsPreserveDestinationAndBounds() throws IOException {
        assertEquals(-3, result("-7ms /? 2").getDurationMillis());
        assertEquals(-8, result("-? 8ms").getDurationMillis());
        assertEquals(7, result("now() +? 7ms").getTimestampMillis());
        assertEquals(-7, result("now() -? 7ms").getTimestampMillis());
        assertEquals(7, result("(now() +? 7ms) -? now()").getDurationMillis());
        assertTrue(result("0ms *? 18446744073709551616").hasDurationMillis());
        for (var source : List.of("9223372036854775807ms +? 1ms", "-9223372036854775808ms -? 1ms",
                "-? (-9223372036854775808ms)", "1ms *? 18446744073709551616",
                "-9223372036854775808ms /? -1", "1ms /? 0",
                "(now() +? 9223372036854775807ms) -? (now() -? 1ms)")) {
            assertTrue(result(source).getNoneValue(), source);
        }
        assertTrue(evaluate("now() +? 1ms", 8, 8, Long.MAX_VALUE).getState().getResult().getNoneValue());
        assertTrue(evaluate("now() -? 1ms", 8, 8, Long.MIN_VALUE).getState().getResult().getNoneValue());
    }
}
