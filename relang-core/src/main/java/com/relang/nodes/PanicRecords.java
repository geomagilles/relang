package com.relang.nodes;

import com.relang.parser.ModuleLinker;
import com.relang.proto.ResumableStateProtos.PanicRecord;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Validate a terminal outcome before treating its execution as closed. */
public final class PanicRecords {
    private static final Set<String> CODES = Set.of("INTEGER_ZERO_DIVISOR", "TIME_ZERO_DIVISOR",
            "TIME_OVERFLOW", "INVALID_REQUEST", "NONFINITE_JSON", "INVALID_NUMERIC_CAST", "INVALID_RECORD_CAST", "LIST_BOUNDS",
            "ABSENT_OPTIONAL", "INVALID_CONCURRENCY", "OVERLAPPING_LIMITS");
    public static final int MAX_RECORD_ERROR_BYTES = 512;
    private static final String ID = "[A-Za-z_][A-Za-z0-9_]*+";
    private static final Pattern PATH = Pattern.compile("\\$(?:\\." + ID + "|\\[(?:0|[1-9][0-9]*+)\\])*+");
    private static final Pattern NAME = Pattern.compile(ID + "(?:\\." + ID + ")*+");
    private static final Set<String> KINDS = Set.of("object", "array", "string", "number", "boolean",
            "null", "missing", "malformed");

    private PanicRecords() {}

    static String recordError(String path, String expected, String observed) {
        // The wire alphabet is ASCII. Replace whole components instead of cutting through a path or type.
        int budget = MAX_RECORD_ERROR_BYTES - " expected  observed ".length() - observed.length();
        if (path.length() > budget - expected.length()) path = "$...";
        if (expected.length() > budget - path.length()) expected = "...";
        String detail = path + " expected " + expected + " observed " + observed;
        validateRecordError(detail);
        return detail;
    }

    private static void validateRecordError(String detail) {
        if (detail.length() <= MAX_RECORD_ERROR_BYTES) {
            var parts = detail.split(" ", -1);
            if (parts.length == 5 && parts[1].equals("expected") && parts[3].equals("observed")
                    && KINDS.contains(parts[4]) && (parts[0].equals("$...") || PATH.matcher(parts[0]).matches())
                    && (parts[2].equals("...") || validType(parts[2]))) return;
        }
        throw new IllegalArgumentException("Invalid record cast diagnostic");
    }

    private static boolean validType(String type) {
        int depth = 0, end = type.length();
        while (depth < end && type.charAt(depth) == '[') depth++;
        if (end > depth && type.charAt(end - 1) == '?') end--;
        for (int i = 0; i < depth; i++) {
            if (end <= depth || type.charAt(--end) != ']') return false;
            if (end > depth && type.charAt(end - 1) == '?') end--;
        }
        return NAME.matcher(type).region(depth, end).matches();
    }

    public static String id(String executionId) {
        if (executionId.isBlank()) throw new IllegalArgumentException("Missing execution identity");
        return "p1." + Base64.getUrlEncoder().withoutPadding().encodeToString(executionId.getBytes(StandardCharsets.UTF_8));
    }

    public static void validate(PanicRecord record, String executionId) {
        var path = record.getModule();
        boolean recordCast = record.getCode().equals("INVALID_RECORD_CAST");
        if (recordCast) validateRecordError(record.getRecordError());
        if (!record.getPanicId().equals(id(executionId)) || !CODES.contains(record.getCode())
                || !record.hasStartUtf16() || !record.hasEndUtf16() || record.getStartUtf16() < 0
                || record.getEndUtf16() <= record.getStartUtf16() || !record.getUnknownFields().asMap().isEmpty()
                || (record.getCode().equals("LIST_BOUNDS") || record.getCode().equals("ABSENT_OPTIONAL"))
                && record.getEndUtf16() - record.getStartUtf16() != 1
                || (record.getCode().equals("INVALID_CONCURRENCY") || record.getCode().equals("OVERLAPPING_LIMITS"))
                && record.getEndUtf16() - record.getStartUtf16() != "concurrency".length()
                || recordCast != record.hasRecordError()
                || recordCast && record.getEndUtf16() - record.getStartUtf16() != 2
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
            case "INTEGER_ZERO_DIVISOR", "TIME_ZERO_DIVISOR" ->
                    (token.equals("/") || token.equals("/=")
                            || record.getCode().equals("INTEGER_ZERO_DIVISOR") && (token.equals("%") || token.equals("%=")))
                    && ModuleLinker.strictOperatorAt(sources, record.getModule(),
                            source.codePointCount(0, record.getStartUtf16()), token);
            case "INVALID_CONCURRENCY", "OVERLAPPING_LIMITS", "ABSENT_OPTIONAL", "LIST_BOUNDS", "INVALID_NUMERIC_CAST", "INVALID_RECORD_CAST" -> token.equals(switch (record.getCode()) {
                case "INVALID_CONCURRENCY", "OVERLAPPING_LIMITS" -> "concurrency";
                case "ABSENT_OPTIONAL" -> "!";
                case "LIST_BOUNDS" -> "[";
                default -> "as";
            })
                    && ModuleLinker.strictOperatorAt(sources, record.getModule(),
                            source.codePointCount(0, record.getStartUtf16()), token);
            default -> !token.isBlank();
        };
        if (!valid) throw new IllegalArgumentException("Invalid panic location");
    }
}
