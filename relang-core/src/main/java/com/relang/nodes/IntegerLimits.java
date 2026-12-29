package com.relang.nodes;

import com.oracle.truffle.api.source.SourceSection;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import com.relang.proto.ResumableStateProtos.LocalValue;
import java.util.function.Supplier;
import com.relang.proto.StepProtos.ResourceDiagnostic;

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

    public static Object check(Object value, SourceSection location) {
        if (!WideInt.isInt(value)) return value;
        long bound = current().getMagnitudeBits();
        if (magnitude(value) > bound) {
            var path = location == null ? null : location.getSource().getName() + ":" + location.getCharIndex();
            throw new Breach(diagnostic("bits", bound, path, "suspend"));
        }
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
