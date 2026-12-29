package com.relang.bytecode;

import com.relang.nodes.IntegerLimits;
import com.relang.proto.StepProtos.StepRequest;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class IntegerAccountingTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("tiny")
            .setIntegerProfile(IntegerLimits.defaults().toBuilder().setMagnitudeBits(1)).build();

    @Test
    void reportsTheFirstOversizedLiteralInSourceOrder() {
        var profile = IntegerLimits.defaults().toBuilder().setNumericInputBytes(1).build();
        var script = com.oracle.truffle.api.source.Source.newBuilder("relang", "12; 34;", "module.re").build();
        var checked = com.relang.parser.ReLangTypeChecker.parseAndCheck(script);
        var failure = assertThrows(IntegerLimits.Breach.class,
                () -> com.relang.nodes.NumericRequirements.check(checked, profile));
        assertEquals("literal@0", failure.diagnostic().getLocation());
    }

    @Test
    void sourceAndCompiledAdmissionCheckTokenSizeBeforeMagnitude() throws IOException {
        var request = START.toBuilder().setIntegerProfile(START.getIntegerProfile().toBuilder()
                .setNumericInputBytes(1)).build();
        var script = com.oracle.truffle.api.source.Source.newBuilder("relang", "2; 12;", "module.re").build();
        var checked = com.relang.parser.ReLangTypeChecker.parseAndCheck(script);
        var failure = assertThrows(IntegerLimits.Breach.class,
                () -> com.relang.nodes.NumericRequirements.check(checked, request.getIntegerProfile()));
        var program = StepProgram.load(StepProgram.compile("2; 12;"));
        assertEquals("literal@3", failure.diagnostic().getLocation());
        assertEquals(failure.diagnostic(), program.step(request).getResourceLimit());
    }

    @Test
    void checksBuiltinBeforeArithmeticCanHideTheBreach() throws IOException {
        var program = StepProgram.load(StepProgram.compile("bodySize(b\"ab\") - 1;"));
        assertEquals("bits", program.step(START).getResourceLimit().getKind());
    }

    @Test
    void traversalMetadataDoesNotCountAsAnIntegerExpression() throws IOException {
        var program = StepProgram.load(StepProgram.compile("for n in [true, false] { n }; true;"));
        assertTrue(program.step(START).getState().getResult().getBoolValue());
    }
}
