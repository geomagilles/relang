package com.relang.nodes;

import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;
import com.oracle.truffle.api.source.SourceSection;

import java.io.Serial;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

@ExportLibrary(InteropLibrary.class)
public final class ReLangFailure implements TruffleObject, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String message;
    private final ReLangRecord detail;

    public ReLangFailure(ReLangRecord variant) {
        this.detail = variant;
        this.message = variant.getTypeName();
        var meta = record(variant, "meta", "FailureMeta");
        var execution = record(meta, "execution", "ExecutionRef");
        var ref = execution.getFields();
        require(text(meta.getFields().get("id")) && text(ref.get("executionId")));
        require(optionalText(ref.get("functionName")) && optionalText(ref.get("parentExecutionId")));
        require(meta.getFields().get("failedAt") instanceof ReLangTimestamp);
        var source = meta.getFields().get("sourceId");
        require(optionalText(source));
        var fields = variant.getFields();
        if (message.startsWith("Action")) {
            require(text(fields.get("actionType")) && optionalText(fields.get("actionName")));
        }
        if (message.startsWith("Function")) require(text(fields.get("functionName")));
        switch (message) {
            case "ValueFailed" -> require(source instanceof ReLangNone && fields.get("operation") instanceof String op
                    && Set.of("unwrap", "convert", "arithmetic").contains(op));
            case "AndFailed", "OrFailed" -> require(text(source));
            case "FunctionFailed" -> {
                require(text(fields.get("childExecutionId")) && fields.get("cause") instanceof ReLangFailure);
                var cause = (ReLangFailure) fields.get("cause");
                var ids = new java.util.HashSet<>(Set.of(meta.getField("id")));
                while (cause.detail != null) {
                    require(ids.add(((ReLangRecord) cause.detail.getField("meta")).getField("id")));
                    if (!(cause.detail.getFields().get("cause") instanceof ReLangFailure next)) break;
                    cause = next;
                }
            }
            case "ActionFailed" -> require(fields.get("actionError") instanceof ReLangRecord error
                    && error.getTypeName().equalsIgnoreCase(fields.get("actionType") + "Error"));
            case "ActionTimedOut", "FunctionTimedOut" -> require(fields.get("timeout") instanceof ReLangDuration);
            case "FunctionCanceled" -> require(fields.get("canceledAt") instanceof ReLangTimestamp);
            case "ActionCanceled" -> {
                var reason = record(variant, "reason", "CancellationReason");
                require(fields.get("canceledAt") instanceof ReLangTimestamp && reason.getFields().get("code") instanceof String code
                        && Set.of("requested", "parent", "sibling", "owner").contains(code));
            }
            default -> throw new IllegalArgumentException("Invalid failure variant " + message);
        }
        if (!message.equals("FunctionFailed")) require(!variant.hasField("cause"));
    }

    private static ReLangRecord record(ReLangRecord parent, String key, String type) {
        if (parent.getFields().get(key) instanceof ReLangRecord value && value.getTypeName().equals(type)) return value;
        throw new IllegalArgumentException("Expected " + type + " in " + key);
    }

    private static boolean optionalText(Object value) { return value instanceof ReLangNone || text(value); }
    private static boolean text(Object value) { return value instanceof String s && !s.isBlank(); }
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid Failure metadata or fields");
    }

    public static ReLangFailure create(String variant, String execution, String source, long time, Map<String, Object> fields) {
        // Each operation can settle only once. Keep its failure identity across replay,
        // even when a sibling cancellation or composite failure propagates recursively.
        if (source == null) return create(variant, execution, null, time, fields, UUID.randomUUID().toString());
        var key = execution.length() + ":" + execution + source + "/" + variant + "/operation-failure";
        var id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
        return create(variant, execution, source, time, fields, id);
    }

    static ReLangFailure create(String variant, String execution, String source, long time,
                                Map<String, Object> fields, String id) {
        // Protobuf preserves field order, while Map.of iteration varies between JVMs.
        var ref = new ReLangRecord("ExecutionRef", new TreeMap<>(Map.of("executionId", execution,
                "parentExecutionId", ReLangNone.SINGLETON, "functionName", ReLangNone.SINGLETON)));
        var meta = new ReLangRecord("FailureMeta", new TreeMap<>(Map.of("id", id,
                "sourceId", source == null ? ReLangNone.SINGLETON : source,
                "execution", ref, "failedAt", new ReLangTimestamp(time))));
        var values = new java.util.LinkedHashMap<>(new TreeMap<>(fields));
        values.put("meta", meta);
        return new ReLangFailure(new ReLangRecord(variant, values));
    }

    static ReLangFailure aggregate(String variant, String execution, String source, long time) {
        return create(variant, execution, source, time, Map.of());
    }

    public ReLangRecord detail() { return detail; }
    public Object member(String name) {
        return member(name, null);
    }

    public Object member(String name, SourceSection location) {
        if (name.equals("message")) return message;
        if (name.equals("variant")) return detail == null ? "Failure" : message;
        return detail == null ? ReLangNone.SINGLETON : detail.getField(name, location);
    }

    public ReLangFailure(String message) {
        this.message = message;
        this.detail = null;
    }

    public String getMessage() { return message; }

    @ExportMessage
    boolean hasMetaObject() {
        return true;
    }

    @ExportMessage
    Object getMetaObject() {
        return ReLangMetaType.FAILURE;
    }

    @ExportMessage
    Object toDisplayString(@SuppressWarnings("unused") boolean allowSideEffects) {
        return toString();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ReLangFailure other)) return false;
        return message.equals(other.message) && java.util.Objects.equals(detail, other.detail);
    }

    @Override
    public int hashCode() { return java.util.Objects.hash(message, detail); }

    @Override
    public String toString() { return detail != null ? detail.toString() : "Failure(\"" + message + "\")"; }
}
