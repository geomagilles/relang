package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.*;
import com.relang.module.ModuleLaunch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CliEventTest {
    private static String json(String fields) {
        return "{\"executionId\":\"order-1\",\"eventId\":\"e1\",\"timestamp\":2500," + fields + "}";
    }

    private static Envelope read(String json, boolean start) throws IOException {
        return CliEvent.read(json, start).bind(null);
    }

    private static Event event(String fields) throws IOException {
        return read(json(fields), false).event();
    }

    @Test
    void startAndTimerHaveTheSameMeaningInAFileAndInline(@TempDir Path temp) throws IOException {
        var path = temp.resolve("{request.json");
        var start = json("\"type\":\"Start\"");
        var startInput = new Envelope("order-1", "e1", 2500, new Start("order-1", List.of(), List.of(), false));
        assertEquals(startInput, read(" \n\t" + start, true));
        assertEquals(startInput, read(Files.writeString(path, start).toString(), true));

        var timer = json("\"firedAt\":2000,\"type\":\"TimerFired\",\"operationId\":\"t\"");
        var timerInput = new Envelope("order-1", "e1", 2500, new TimerFired("t", 2000));
        assertEquals(timerInput, read(timer, false));
        assertEquals(timerInput, read(Files.writeString(path, timer).toString(), false));
        assertThrows(IOException.class, () -> read(timer, true));
        assertThrows(IOException.class, () -> read(start, false));
    }

    @Test
    void preservesLifecycleAndBlockerInputs() throws IOException {
        assertEquals(new Start("order-1", List.of(), List.of("InvalidPolicy"), true),
                read(json("\"type\":\"Start\",\"deferred\":true,\"blockers\":[\"InvalidPolicy\"]"), true).event());
        assertEquals(new Resume(), event("\"type\":\"Resume\""));
        assertEquals(new Cancel(), event("\"type\":\"Cancel\""));
        assertEquals(new SetBlockers(List.of("ResourceLimit")),
                event("\"type\":\"SetBlockers\",\"blockers\":[\"ResourceLimit\"]"));
        assertEquals(new SetBlockers(List.of()), event("\"type\":\"SetBlockers\",\"blockers\":[]"));
    }

    @Test
    void decodesTypedSignalsAndExactValues() throws IOException {
        var body = "{\"$type\":\"Order\",\"items\":[null,true,1.5,\"📦\"]}";
        var value = StateValueCodec.toProto(ModuleLaunch.arguments("[" + body + "]").getFirst());
        assertEquals(new SignalAccepted("s", "Order", value),
                event("\"type\":\"SignalAccepted\",\"signalId\":\"s\",\"signalType\":\"Order\",\"value\":" + body));
        assertEquals(new SignalMatched("r", "s"),
                event("\"type\":\"SignalMatched\",\"signalId\":\"s\",\"operationId\":\"r\""));
        var wide = "1" + "0".repeat(1200);
        assertEquals(new Completion("local", StateValueCodec.toProto(ModuleLaunch.arguments("[" + wide + "]").getFirst())),
                event("\"type\":\"Completion\",\"operationId\":\"local\",\"value\":" + wide));
    }

    @Test
    void requiresAttemptEvidence() throws IOException {
        var target = "\"operationId\":\"op\",\"attemptId\":\"attempt\",";
        assertEquals(new Confirmed("op", "attempt", StateValueCodec.toProto(42L), "receipt"),
                event(target + "\"type\":\"Confirmed\",\"value\":42,\"receipt\":\"receipt\""));
        assertEquals(new Invalidated("op", "attempt", "proof", true, true),
                event(target + "\"type\":\"Invalidated\",\"evidence\":\"proof\",\"noEffect\":true,\"fenced\":true"));
        assertThrows(IOException.class, () -> event(target + "\"type\":\"Confirmed\",\"value\":42"));
        assertThrows(IOException.class, () -> event(target +
                "\"type\":\"Invalidated\",\"evidence\":\"proof\",\"noEffect\":true,\"fenced\":false"));
    }

    @Test
    void replyMagnitudeIsChargedAfterAdmission() throws IOException {
        var prefix = "\"type\":\"Completion\",\"operationId\":\"op\",\"value\":";
        var large = java.math.BigInteger.ONE.shiftLeft((int) IntegerLimits.defaults().getMagnitudeBits());
        var allowed = (Completion) event(prefix + large.subtract(java.math.BigInteger.ONE));
        IntegerLimits.checkValue(allowed.value(), IntegerLimits.defaults(), "reply", "retain");
        var completion = (Completion) event(prefix + large);
        var breach = assertThrows(IntegerLimits.Breach.class, () ->
                IntegerLimits.checkValue(completion.value(), IntegerLimits.defaults(), "reply", "retain"));
        assertEquals("bits", breach.diagnostic().getKind());
        var tooLong = assertThrows(IOException.class, () -> event(prefix + "1" + "0".repeat(1 << 20)));
        assertEquals("ResourceLimit: input at --event value", tooLong.getMessage());
    }

    @Test
    void confirmationCannotReportBothSuccessAndFailure() {
        var invalid = "\"type\":\"Confirmed\",\"operationId\":\"op\",\"attemptId\":\"a\",\"receipt\":\"r\",\"reason\":\"hidden\",\"value\":1";
        assertThrows(IOException.class, () -> event(invalid));
    }

    @Test
    void requiresExactSignedMillisecondIntegers() throws IOException {
        var source = json("\"type\":\"TimerFired\",\"operationId\":\"t\",\"firedAt\":-9223372036854775808");
        assertEquals(new Envelope("order-1", "e1", Long.MAX_VALUE, new TimerFired("t", Long.MIN_VALUE)),
                read(source.replace("2500", Long.toString(Long.MAX_VALUE)), false));
        for (var bad : List.of("01", "1.0", "1e2", "null", "\"1000\"", "9223372036854775808", "-9223372036854775809")) {
            assertThrows(IOException.class, () -> read(source.replace("2500", bad), false));
            assertThrows(IOException.class, () -> read(source.replace("-9223372036854775808", bad), false));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"type\":\"Tick\"", "\"type\":\"NoEffect\"", "\"type\":\"Withdrawn\"",
            "\"type\":\"Cancel\",\"eventId\":\"e1\"",
            "\"type\":\"Resume\",\"ty\\u0070e\":\"Resume\"",
            "\"type\":\"Resume\",\"secret\":true",
            "\"type\":\"SetBlockers\",\"blockers\":[\"Wait\"]",
            "\"type\":\"SetBlockers\",\"blockers\":[\"InvalidPolicy\",\"InvalidPolicy\"]",
            "\"type\":\"TimerFired\",\"operationId\":\" \",\"firedAt\":123",
            "\"type\":\"Completion\",\"operationId\":\"secret\",\"value\":\"\\ud800\"",
            "\"type\":\"Completion\",\"operationId\":\"op\",\"value\":{\"$type\":\"X\",\"secret\":1,\"secret\":2}"
    })
    void rejectsUnsupportedOrMalformedEventsWithoutDisclosingFields(String fields) {
        var error = assertThrows(IOException.class, () -> event(fields));
        assertTrue(error.getMessage().contains("--event"));
        assertFalse(error.getMessage().contains("secret"));
    }

    @Test
    void rejectsBadStartAndNeverRetriesInlineTextAsAPath(@TempDir Path temp) throws IOException {
        for (var bad : List.of("{", "{}", "{secret}", "{\"type\":\"Start\"}",
                json("\"type\":\"Start\",\"arguments\":[]"), json("\"type\":\"Start\",\"deferred\":\"true\""),
                json("\"type\":\"Start\",\"blockers\":[\"InvalidPolicy\"]"), json("\"type\":\"Start\"") + "{}")) {
            var failure = assertThrows(IOException.class, () -> read(bad, true));
            assertTrue(failure.getMessage().contains("--input"));
            assertFalse(failure.getMessage().contains("secret"));
            assertFalse(failure.getMessage().contains("file"));
        }
        var path = temp.resolve("private.json");
        var missing = assertThrows(IOException.class, () -> read(path.toString(), false));
        assertFalse(missing.getMessage().contains("private"));
        Files.write(path, new byte[]{(byte) 0xff});
        assertThrows(IOException.class, () -> read(path.toString(), false));
    }
}
