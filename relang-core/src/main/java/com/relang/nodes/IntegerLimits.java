package com.relang.nodes;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.ResourceDiagnostic;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

/** Accounting version 1. Host counts are independent of guest integer width. */
public final class IntegerLimits {
    private static final IntegerProfile DEFAULT = IntegerProfile.newBuilder().setAccountingVersion(1)
            .setMagnitudeBits(1 << 20).setNumericInputBytes(1 << 20).setSnapshotBytes(1 << 24).build();

    private IntegerLimits() {}

    private static final ThreadLocal<IntegerProfile> ACTIVE = new ThreadLocal<>();

    public static IntegerProfile current() {
        var active = ACTIVE.get();
        return active == null ? DEFAULT : active;
    }

    public static final class Breach extends RuntimeException {
        private final ResourceDiagnostic diagnostic;

        public Breach(ResourceDiagnostic diagnostic) {
            super("ResourceLimit: " + diagnostic.getKind() + " at " + diagnostic.getLocation());
            this.diagnostic = diagnostic;
        }

        public ResourceDiagnostic diagnostic() { return diagnostic; }
    }

    /** Evaluation stays on the owning thread. Never leak a nested profile to the next transition. */
    public static <T> T evaluate(IntegerProfile profile, Supplier<T> run) {
        var prior = ACTIVE.get();
        ACTIVE.set(validate(profile));
        try {
            return run.get();
        } finally {
            if (prior == null) ACTIVE.remove();
            else ACTIVE.set(prior);
        }
    }

    /** Parse decimal text under the active profile, charging the supplied spelling before validation. */
    @TruffleBoundary
    public static Object parse(String text, SourceSection location) {
        var profile = current();
        long bytes = profile.getNumericInputBytes();
        if (text.length() > bytes || text.getBytes(StandardCharsets.UTF_8).length > bytes) {
            throw breach("input", bytes, location);
        }
        boolean negative = text.startsWith("-");
        int start = negative || text.startsWith("+") ? 1 : 0;
        int first = -1;
        int digits = 0;
        boolean afterDigit = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                if (first < 0 && c != '0') first = i;
                if (first >= 0) digits++;
                afterDigit = true;
            } else if (c == '_' && afterDigit) {
                afterDigit = false;
            } else {
                return ReLangNone.SINGLETON;
            }
        }
        if (!afterDigit) return ReLangNone.SINGLETON;
        if (first < 0) return 0L;
        // A d-digit magnitude is at least 10^(d-1). Bound conversion workspace before
        // allocating decimal buffers, then check the exact magnitude near the boundary.
        long bits = profile.getMagnitudeBits();
        if (3L * (digits - 1) >= bits) throw breach("bits", bits, location);
        var magnitude = new BigInteger(text.substring(first).replace("_", ""));
        if (magnitude.bitLength() > bits) throw breach("bits", bits, location);
        return WideInt.compact(negative ? magnitude.negate() : magnitude);
    }

    private static Breach breach(String kind, long bound, SourceSection location) {
        var path = location == null ? null : location.getSource().getName() + ":" + location.getCharIndex();
        return new Breach(diagnostic(kind, bound, path, "suspend"));
    }

    public static Object check(Object value, SourceSection location) {
        if (!WideInt.isInt(value)) return value;
        long bound = current().getMagnitudeBits();
        if (magnitude(value) > bound) throw breach("bits", bound, location);
        return value;
    }

    public static void checkValue(LocalValue value, IntegerProfile profile, String path, String disposition) {
        long bound = profile.getMagnitudeBits();
        switch (value.getValueCase()) {
            case LONG_VALUE, BIG_INTEGER_VALUE -> {
                if (value.getBigIntegerValue().size() > bound / 8 + 1
                        || magnitude(StateValueCodec.fromProto(value, null)) > bound) {
                    throw new Breach(diagnostic("bits", bound, path, disposition));
                }
            }
            case LIST_VALUE, PRODUCT_VALUE -> {
                var items = value.hasListValue() ? value.getListValue().getElementsList()
                        : value.getProductValue().getComponentsList();
                for (int i = 0; i < items.size(); i++) checkValue(items.get(i), profile, path + "[" + i + "]", disposition);
            }
            case MAP_VALUE -> {
                int i = 0;
                for (var entry : value.getMapValue().getEntriesList()) {
                    String prefix = path + "[" + i++ + "]";
                    checkValue(entry.getKey(), profile, prefix + ".key", disposition);
                    checkValue(entry.getValue(), profile, prefix + ".value", disposition);
                }
            }
            case RECORD_VALUE, FAILURE -> {
                var record = value.hasFailure() ? value.getFailure() : value.getRecordValue();
                for (var field : record.getFieldsList()) {
                    checkValue(field.getValue(), profile, path + "." + field.getName(), disposition);
                }
            }
            default -> { }
        }
    }

    public static IntegerProfile defaults() { return DEFAULT; }

    public static IntegerProfile validate(IntegerProfile profile) {
        if (profile.getAccountingVersion() != 1 || !profile.getUnknownFields().asMap().isEmpty()
                || profile.getMagnitudeBits() <= 0 || profile.getMagnitudeBits() > Integer.MAX_VALUE
                || profile.getNumericInputBytes() <= 0 || profile.getNumericInputBytes() > Integer.MAX_VALUE
                || profile.getSnapshotBytes() <= 0 || profile.getSnapshotBytes() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Unsupported integer profile");
        }
        return profile;
    }

    public static int magnitude(Object value) {
        if (value instanceof Long n) return Long.SIZE - Long.numberOfLeadingZeros(Math.abs(n));
        return ((WideInt) value).value().abs().bitLength();
    }

    public static ResourceDiagnostic diagnostic(String kind, long bound, String path, String disposition) {
        var result = ResourceDiagnostic.newBuilder().setKind(kind).setBound(bound).setDisposition(disposition);
        if (path != null) result.setLocation(path);
        return result.build();
    }
}
