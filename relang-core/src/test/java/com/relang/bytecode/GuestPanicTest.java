package com.relang.bytecode;

import com.oracle.truffle.api.source.Source;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.GuestPanic;
import com.relang.nodes.ReLangDuration;
import com.relang.nodes.ResumableState;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class GuestPanicTest {
    private static BytecodeProgram program(String source, AwaitableTable table) {
        var checked = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", source, "module.re").build());
        var compiled = BytecodeCompiler.compile(null, BytecodeLowering.lower(checked));
        return new BytecodeProgram(source, compiled, table);
    }

    @ParameterizedTest
    @CsvSource({
            "18446744073709551616 / 0, /, INTEGER_ZERO_DIVISOR",
            "1 % 0, %, INTEGER_ZERO_DIVISOR",
            "1ms / 0, /, TIME_ZERO_DIVISOR",
            "-(-9223372036854775808ms), -, TIME_OVERFLOW",
            "-9223372036854775808ms / -1, /, TIME_OVERFLOW",
            "1ms * 18446744073709551616, *, TIME_OVERFLOW",
            "9223372036854775807ms + 1ms, +, TIME_OVERFLOW",
            "-9223372036854775808ms - 1ms, ' - ', TIME_OVERFLOW",
            "let x: Int? = none; x!, !, ABSENT_OPTIONAL",
            "now() + 1ms, +, TIME_OVERFLOW"
    })
    void locatesTheFailingToken(String source, String token, String code) {
        var table = new AwaitableTable();
        table.beginManaged("run", Long.MAX_VALUE);
        var run = program(source, table);
        var failure = assertThrows(GuestPanic.class, run::start);
        var record = failure.panic("run");
        assertEquals(record, failure.panic("run"));
        assertEquals("p1.cnVu", record.getPanicId());
        assertEquals("module.re", record.getModule());
        assertEquals(code, record.getCode());
        assertTrue(record.hasStartUtf16() && record.hasEndUtf16());
        assertEquals(source.indexOf(token) + token.indexOf(token.strip()), record.getStartUtf16());
        assertEquals(record.getStartUtf16() + 1, record.getEndUtf16());
    }

    @ParameterizedTest
    @ValueSource(strings = {"request(\" \", 7, 1, 1ms)", "request(\"echo\", 7, 0, 1ms)",
            "request(\"echo\", 7, 2147483648, 1ms)", "request(\"echo\", 7, 18446744073709551617, 1ms)",
            "request(\"echo\", 7, 1, 0ms)", "request(\"echo\", 7, 1, -1ms)"})
    void invalidRequestPrecedesDeadlineEvaluation(String expression) {
        assertCreationPanic(expression, "INVALID_REQUEST");
    }

    @ParameterizedTest
    @ValueSource(strings = {"request(\"echo\", 7, 1, 1ms)", "timer(1ms)"})
    void deadlineOverflowDoesNotRegisterAHandle(String expression) {
        assertCreationPanic(expression, "TIME_OVERFLOW");
    }

    private void assertCreationPanic(String expression, String code) {
        var table = new AwaitableTable();
        table.beginManaged("run", Long.MAX_VALUE);
        var source = "let h = " + expression + "; await h;";
        var run = program(source, table);
        var record = assertThrows(GuestPanic.class, run::start).panic("run");
        assertEquals(code, record.getCode());
        assertEquals(expression, source.substring(record.getStartUtf16(), record.getEndUtf16()));
        assertTrue(table.isEmpty());
    }

    @Test
    void skipsUnreachedOperationsAndDividesBeforeNarrowing() {
        var source = "if false { let bad = 1 / 0; }; 1ms / 18446744073709551616";
        assertEquals(new ReLangDuration(0), program(source, new AwaitableTable()).start());
    }

    @Test
    void reportsTheOperatorAfterSuspensionInUtf16() {
        var source = "let text = \"🌍\"; await timer(0ms); 7 / 0";
        var table = new AwaitableTable();
        table.beginManaged("run", 30);
        var run = program(source, table);
        var suspended = run.capture(run.start(), new ResumableState());
        assertTrue(table.fireDue());
        var resumed = program(source, table);
        var record = assertThrows(GuestPanic.class, () -> resumed.resume(suspended)).panic("run");
        assertEquals(source.indexOf('/'), record.getStartUtf16());
        assertEquals("INTEGER_ZERO_DIVISOR", record.getCode());
    }
}
