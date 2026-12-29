package com.relang.primitives;

import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.StepRequest;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class TimeArithmeticTest {
    @Test
    void wideFactorsAreNeverNarrowedByTheInterpreter() {
        try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
            assertEquals("0h", context.eval("relang", "0ms * 18446744073709551616;").toString());
            assertEquals("0h", context.eval("relang", "1ms / 18446744073709551616;").toString());
        }
    }

    @ParameterizedTest
    @CsvSource({
            "1s + 1ms, 1001",
            "1ms - 1s, -999",
            "let d = 2ms; -d, -2",
            "-7ms / 3, -2",
            "0ms * 18446744073709551616, 0",
            "1ms / 18446744073709551616, 0",
            "now() - (now() + 42ms), -42",
            "(now() - 9223372036854775807ms) - now(), -9223372036854775807"
    })
    void exactTimeOperations(String expression, long expected) throws Exception {
        var program = StepProgram.load(StepProgram.compile(expression + ";"));
        var result = program.step(StepRequest.newBuilder().setStart("test").setNowMillis(0).build())
                .getState().getResult();
        assertTrue(result.hasDurationMillis());
        assertEquals(expected, result.getDurationMillis());
    }
}
