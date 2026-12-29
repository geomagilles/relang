package com.relang.primitives;

import com.relang.bytecode.StepProgram;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.proto.StepProtos.StepRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class DurationLiteralTest {
    @ParameterizedTest
    @CsvSource({
            "9223372036854775807ms, 9223372036854775807",
            "-9223372036854775808ms, -9223372036854775808",
            "- 09_223_372_036_854_775_808ms, -9223372036854775808",
            "-9223372036854775s, -9223372036854775000",
            "153722867280912m, 9223372036854720000",
            "-153_722_867_280_912min, -9223372036854720000",
            "-2562047788015h, -9223372036854000000",
            "-0ms, 0"
    })
    void scalesTheSignedLiteralBeforeNarrowing(String literal, long expected) throws IOException {
        var bytes = StepProgram.compile("let d: Duration = " + literal + "; d");
        var result = StepProgram.load(bytes).step(StepRequest.newBuilder().setStart("duration").build())
                .getState().getResult();
        assertTrue(result.hasDurationMillis());
        assertEquals(expected, result.getDurationMillis());
    }

    @ParameterizedTest
    @ValueSource(strings = {"9223372036854775808ms", "-9223372036854775809ms",
            "9223372036854776s", "-9223372036854776s", "153722867280913m", "-153_722_867_280_913min",
            "2562047788016h", "- 2562047788016h", "18446744073709551616h"})
    void rejectsTheWholeSignedLiteralEvenInASkippedBranch(String literal) {
        var prefix = "if false { let d = ";
        var source = prefix + literal + "; }; 42";
        var errors = assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(source)).getErrors();
        assertEquals(1, errors.size(), errors::toString);
        var diagnostic = errors.getFirst().toDiagnostic();
        assertEquals("RL2021", diagnostic.code().value());
        assertEquals(new SourceRange(1, prefix.length(), 1, prefix.length() + literal.length()), diagnostic.primaryRange());
    }

    @Test
    void negatingAParenthesizedValueDoesNotExtendThePositiveLiteralRange() {
        var source = "-(9223372036854775808ms)";
        var errors = assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(source)).getErrors();
        assertEquals("RL2021", errors.getFirst().code());
        assertEquals("9223372036854775808ms", errors.getFirst().sourceSnippet());
    }
}
