package com.relang.nodes;

import com.relang.proto.ResumableStateProtos.PanicRecord;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

/** Validate a terminal outcome before treating its execution as closed. */
public final class PanicRecords {
    private static final Set<String> CODES = Set.of("INTEGER_ZERO_DIVISOR", "TIME_ZERO_DIVISOR",
            "TIME_OVERFLOW", "INVALID_REQUEST", "NONFINITE_JSON");

    private PanicRecords() {}

    public static String id(String executionId) {
        if (executionId.isBlank()) throw new IllegalArgumentException("Missing execution identity");
        return "p1." + Base64.getUrlEncoder().withoutPadding().encodeToString(executionId.getBytes(StandardCharsets.UTF_8));
    }

    public static void validate(PanicRecord record, String executionId) {
        var path = record.getModule();
        if (!record.getPanicId().equals(id(executionId)) || !CODES.contains(record.getCode())
                || !record.hasStartUtf16() || !record.hasEndUtf16() || record.getStartUtf16() < 0
                || record.getEndUtf16() <= record.getStartUtf16() || !record.getUnknownFields().asMap().isEmpty()
                || path.contains("\\") || path.contains(":") || path.indexOf(0) >= 0) {
            throw new IllegalArgumentException("Invalid panic record");
        }
        for (var part : path.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..")) {
                throw new IllegalArgumentException("Invalid panic source");
            }
        }
    }

    public static void validate(PanicRecord record, String executionId, Map<String, String> sources) {
        validate(record, executionId);
        var source = sources.get(record.getModule());
        if (source == null || record.getEndUtf16() > source.length()) {
            throw new IllegalArgumentException("Panic outside checked source");
        }
        var token = source.substring(record.getStartUtf16(), record.getEndUtf16());
        boolean valid = switch (record.getCode()) {
            case "INTEGER_ZERO_DIVISOR" -> token.equals("/") || token.equals("%");
            case "TIME_ZERO_DIVISOR" -> token.equals("/");
            default -> !token.isBlank();
        };
        if (!valid) throw new IllegalArgumentException("Invalid panic location");
    }
}
