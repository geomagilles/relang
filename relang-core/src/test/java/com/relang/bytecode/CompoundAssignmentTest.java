package com.relang.bytecode;

import com.oracle.truffle.api.source.Source;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.GuestPanic;
import com.relang.nodes.ResumableState;
import com.relang.parser.ReLangTypeChecker;
import com.relang.proto.StepProtos.StepRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class CompoundAssignmentTest {
    private static BytecodeProgram program(String source, AwaitableTable table) {
        var checked = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", source, "updates.re").build());
        var compiled = BytecodeCompiler.compile(null, BytecodeLowering.lower(checked));
        return new BytecodeProgram(source, compiled, table);
    }

    @ParameterizedTest
    @CsvSource({"-7, /, 3, -2", "-7, %, 3, -1", "7, %, -3, 1", "3, +, 2 * 4, 11",
            "9, -, 5 - 2, 6", "5, *, 2 + 1, 15", "7ms, *, 3, 21ms", "5ms, /, 2, 2ms",
            "9223372036854775808, *, 3, 27670116110564327424", "1.5, /, 2.0, 0.75"})
    void matchesExplicitArithmetic(String initial, String op, String operand, String expected) {
        var code = """
                var actual = %s
                var expanded = actual
                actual %s= %s
                expanded = expanded %s (%s)
                actual == expanded and actual == %s
                """.formatted(initial, op, operand, op, operand, expected);
        assertEquals(true, program(code, new AwaitableTable()).start());
    }

    @Test
    void rightOperandRunsOnceAndCanExitBeforeTheOuterStore() {
        var code = """
                fn update(stop: Bool): Int {
                    var total = 10
                    total += if true {
                        total = 40
                        if stop { return total }
                        3
                    } else { 0 }
                    total
                }
                update(false) == 13 and update(true) == 40
                """;
        assertEquals(true, program(code, new AwaitableTable()).start());
    }

    @ParameterizedTest
    @CsvSource({"/= 0, /=", "%= 0, %=", "+= 7 / 0, /", "*= 7 % 0, %"})
    void panicPointsAtTheFailingOperation(String update, String token) {
        var source = "let label = \"🌍\"; var n = 7; n " + update;
        var run = program(source, new AwaitableTable());
        var panic = assertThrows(GuestPanic.class, run::start).panic("run");
        assertEquals("INTEGER_ZERO_DIVISOR", panic.getCode());
        assertEquals(source.indexOf(token), panic.getStartUtf16());
        assertEquals(source.indexOf(token) + token.length(), panic.getEndUtf16());
    }

    @ParameterizedTest
    @CsvSource({"7, /=, INTEGER_ZERO_DIVISOR", "7, %=, INTEGER_ZERO_DIVISOR", "7ms, /=, TIME_ZERO_DIVISOR"})
    void compiledStepRequiresTheWholePanicToken(String initial, String op, String code) throws IOException {
        var source = "let label = \"🌍\"; var n = " + initial + "; n " + op + " 0";
        var module = StepProgram.compile(source);
        var saved = StepProgram.load(module).step(StepRequest.newBuilder().setStart("run").build()).getState();
        var panic = saved.getPanic();
        assertEquals(code, panic.getCode());
        assertEquals(op, source.substring(panic.getStartUtf16(), panic.getEndUtf16()));
        var reopened = StepProgram.load(module);
        reopened.validate(saved.toByteArray());
        var truncated = saved.toBuilder().setPanic(panic.toBuilder().setEndUtf16(panic.getEndUtf16() - 1));
        assertThrows(StepException.class, () -> reopened.validate(truncated.build()));
    }

    @Test
    void suspendedDivisorKeepsTheCompoundTokenLocation() {
        var source = "var n = 7; n /= if true { await timer(0ms); 0 } else { 1 }";
        var table = new AwaitableTable();
        table.beginManaged("run", 30);
        var run = program(source, table);
        var saved = run.capture(run.start(), new ResumableState());
        assertTrue(table.fireDue());
        var resumed = program(source, table);
        var panic = assertThrows(GuestPanic.class, () -> resumed.resume(saved)).panic("run");
        assertEquals("/=", source.substring(panic.getStartUtf16(), panic.getEndUtf16()));
    }
}
