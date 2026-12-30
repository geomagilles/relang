package com.relang.nodes;

import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.interop.UnsupportedMessageException;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;

import java.io.Serializable;
import java.math.BigInteger;

/** The non-compact representation of an Int. Small results always return to Long. */
@ExportLibrary(InteropLibrary.class)
public record WideInt(BigInteger value) implements TruffleObject, Serializable {
    public WideInt {
        if (value.bitLength() <= 63) throw new IllegalArgumentException("Expected a non-compact integer");
    }

    public static Object compact(BigInteger value) {
        if (value.bitLength() <= 63) return value.longValue();
        return new WideInt(value);
    }

    public static BigInteger exact(Object value) {
        return value instanceof WideInt wide ? wide.value : BigInteger.valueOf((long) value);
    }

    public static boolean isInt(Object value) {
        return value instanceof Long || value instanceof WideInt;
    }

    @Override public String toString() { return value.toString(); }
    @ExportMessage Object toDisplayString(boolean allowSideEffects) { return toString(); }
    @ExportMessage boolean hasMetaObject() { return true; }
    @ExportMessage Object getMetaObject() { return ReLangMetaType.INT; }
    @ExportMessage boolean isNumber() { return true; }
    @ExportMessage boolean fitsInBigInteger() { return true; }
    @ExportMessage BigInteger asBigInteger() { return value; }

    @ExportMessage boolean fitsInByte() { return false; }
    @ExportMessage boolean fitsInShort() { return false; }
    @ExportMessage boolean fitsInInt() { return false; }
    @ExportMessage boolean fitsInLong() { return false; }
    @ExportMessage byte asByte() throws UnsupportedMessageException { throw UnsupportedMessageException.create(); }
    @ExportMessage short asShort() throws UnsupportedMessageException { throw UnsupportedMessageException.create(); }
    @ExportMessage int asInt() throws UnsupportedMessageException { throw UnsupportedMessageException.create(); }
    @ExportMessage long asLong() throws UnsupportedMessageException { throw UnsupportedMessageException.create(); }

    private boolean fits(int precision, int maxExponent) {
        int bits = value.abs().bitLength();
        return bits <= maxExponent + 1 && bits - value.getLowestSetBit() <= precision;
    }

    @ExportMessage boolean fitsInDouble() { return fits(53, Double.MAX_EXPONENT); }
    @ExportMessage boolean fitsInFloat() { return fits(24, Float.MAX_EXPONENT); }
    @ExportMessage double asDouble() throws UnsupportedMessageException {
        if (!fitsInDouble()) throw UnsupportedMessageException.create();
        return value.doubleValue();
    }
    @ExportMessage float asFloat() throws UnsupportedMessageException {
        if (!fitsInFloat()) throw UnsupportedMessageException.create();
        return value.floatValue();
    }
}
