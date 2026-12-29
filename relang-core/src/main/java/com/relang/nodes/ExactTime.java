package com.relang.nodes;

import java.math.BigInteger;

/** Checked signed milliseconds for Duration and Timestamp operations. */
public final class ExactTime {
    private ExactTime() {}

    public static long add(long left, long right) {
        return Math.addExact(left, right);
    }

    public static long subtract(long left, long right) {
        return Math.subtractExact(left, right);
    }

    public static long negate(long millis) {
        return Math.negateExact(millis);
    }

    public static long multiply(long millis, Number factor) {
        return switch (factor) {
            case Long small -> Math.multiplyExact(millis, small);
            case BigInteger large -> BigInteger.valueOf(millis).multiply(large).longValueExact();
            default -> throw new IllegalArgumentException("Expected an Int factor");
        };
    }

    /** Divide toward zero before testing whether the result fits in milliseconds. */
    public static long divide(long millis, Number divisor) {
        return switch (divisor) {
            case Long small -> Math.divideExact(millis, small);
            case BigInteger large -> BigInteger.valueOf(millis).divide(large).longValueExact();
            default -> throw new IllegalArgumentException("Expected an Int divisor");
        };
    }
}
