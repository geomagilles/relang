package com.relang.nodes;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static java.lang.Long.MAX_VALUE;
import static java.lang.Long.MIN_VALUE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExactTimeTest {
    private static final BigInteger TWO_TO_63 = BigInteger.ONE.shiftLeft(63);
    private static final BigInteger TWO_TO_64 = BigInteger.ONE.shiftLeft(64);

    @Test
    void checksAdditionAndSubtractionAtBothMillisecondEndpoints() {
        assertEquals(MAX_VALUE, ExactTime.add(MAX_VALUE - 1, 1));
        assertEquals(MIN_VALUE, ExactTime.add(MIN_VALUE + 1, -1));
        assertThrows(ArithmeticException.class, () -> ExactTime.add(MAX_VALUE, 1));
        assertThrows(ArithmeticException.class, () -> ExactTime.add(MIN_VALUE, -1));

        assertEquals(MAX_VALUE, ExactTime.subtract(MAX_VALUE - 1, -1));
        assertEquals(MIN_VALUE, ExactTime.subtract(MIN_VALUE + 1, 1));
        assertThrows(ArithmeticException.class, () -> ExactTime.subtract(MAX_VALUE, -1));
        assertThrows(ArithmeticException.class, () -> ExactTime.subtract(MIN_VALUE, 1));
    }

    @Test
    void checksTheTimestampDifferenceWithoutNegatingTheSubtrahend() {
        assertEquals(0, ExactTime.subtract(MIN_VALUE, MIN_VALUE));
        assertEquals(MAX_VALUE, ExactTime.subtract(-1, MIN_VALUE));
        assertThrows(ArithmeticException.class, () -> ExactTime.subtract(MAX_VALUE, MIN_VALUE));
        assertThrows(ArithmeticException.class, () -> ExactTime.subtract(MIN_VALUE, MAX_VALUE));
    }

    @Test
    void rejectsUnrepresentableDurations() {
        assertEquals(MAX_VALUE, ExactTime.negate(MIN_VALUE + 1));
        assertThrows(ArithmeticException.class, () -> ExactTime.negate(MIN_VALUE));
        assertThrows(ArithmeticException.class, () -> ExactTime.multiply(MIN_VALUE, -1L));
        assertThrows(ArithmeticException.class, () -> ExactTime.divide(MIN_VALUE, -1L));
        assertThrows(ArithmeticException.class, () -> ExactTime.divide(0, 0L));
        assertThrows(ArithmeticException.class, () -> ExactTime.divide(1, BigInteger.ZERO));
    }

    @Test
    void checksOnlyTheResultOfScalingByAnArbitraryInteger() {
        assertEquals(0, ExactTime.multiply(0, TWO_TO_64));
        assertEquals(MIN_VALUE, ExactTime.multiply(-1, TWO_TO_63));
        assertThrows(ArithmeticException.class, () -> ExactTime.multiply(1, TWO_TO_64));
        assertThrows(ArithmeticException.class, () -> ExactTime.multiply(1, TWO_TO_63));
        assertEquals(0, ExactTime.divide(1, TWO_TO_64));
        assertEquals(-1, ExactTime.divide(MIN_VALUE, TWO_TO_63));
        assertEquals(0, ExactTime.divide(MIN_VALUE, TWO_TO_63.add(BigInteger.ONE)));
    }

    @Test
    void durationDivisionTruncatesTowardZero() {
        assertEquals(-2, ExactTime.divide(-7, 3L));
        assertEquals(-2, ExactTime.divide(7, -3L));
        assertEquals(2, ExactTime.divide(-7, -3L));
        assertEquals(0, ExactTime.divide(-1, 2L));
    }

    @Test
    void refusesToNarrowNonIntegerFactors() {
        assertThrows(IllegalArgumentException.class, () -> ExactTime.multiply(3, 1.5));
        assertThrows(IllegalArgumentException.class, () -> ExactTime.divide(3, 1.5));
    }

    @Test
    void storedTimesAreSignedMillisecondsWithoutCoercion() {
        for (var type : java.util.List.of("duration", "timestamp")) {
            for (var invalid : java.util.List.of("9223372036854775808", "-9223372036854775809", "1.5", "1e2", "\"1\"")) {
                var json = com.google.gson.JsonParser.parseString(
                        "{\"__type\":\"" + type + "\",\"value\":" + invalid + "}");
                assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromJson(json, null), invalid);
            }
            for (long endpoint : new long[]{MIN_VALUE, MAX_VALUE}) {
                Object value = type.equals("duration") ? new ReLangDuration(endpoint) : new ReLangTimestamp(endpoint);
                assertEquals(value, StateValueCodec.fromJson(StateValueCodec.toJson(value), null));
                assertEquals(value, StateValueCodec.fromProto(StateValueCodec.toProto(value), null));
            }
        }
    }
}
