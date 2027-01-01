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
        detail = variant;
        message = variant.getTypeName();
        require(validMember(record(variant, "meta", "FailureMeta")));
        var fields = variant.getFields();
        if (message.startsWith("Action")) {
            require(text(fields.get("actionType")) && optionalText(fields.get("actionName")));
        }
        if (message.startsWith("Function")) require(text(fields.get("functionName")));
        switch (message) {
            case "ActionFailed" -> {
                require(fields.size() == 4 && fields.get("actionError") instanceof ReLangRecord);
                var error = (ReLangRecord) fields.get("actionError");
                require(validMember(error) && switch ((String) fields.get("actionType")) {
                    case "payments" -> fields.get("actionName") instanceof String name
                            && PaymentBinding.supports(name)
                            && Set.of("InvalidRequest", "ProviderUnavailable").contains(error.getTypeName());
                    case "http" -> "http.get".equals(fields.get("actionName"))
                            && Set.of("InvalidRequest", "HttpStatus", "InvalidResponse").contains(error.getTypeName());
                    case "host" -> error.getTypeName().equals("HostError");
                    case "dispatch" -> error.getTypeName().equals("DispatchError");
                    default -> false;
                });
            }
            case "ActionTimedOut", "FunctionTimedOut" -> require(fields.size() == (message.equals("ActionTimedOut") ? 4 : 3)
                    && fields.get("timeout") instanceof ReLangDuration duration && duration.toMillis() > 0);
            case "FunctionCanceled" -> require(fields.size() == 3 && fields.get("canceledAt") instanceof ReLangTimestamp);
            case "ActionCanceled" -> require(fields.size() == 5 && fields.get("canceledAt") instanceof ReLangTimestamp
                    && validMember(record(variant, "reason", "CancellationReason")));
            // A child can return a failure it received from another execution unchanged.
            case "FunctionFailed" -> require(fields.size() == 4 && text(fields.get("childExecutionId"))
                    && fields.get("cause") instanceof ReLangFailure);
            case "FunctionPanicked" -> require(fields.size() == 4 && text(fields.get("childExecutionId"))
                    && PanicRecords.id((String) fields.get("childExecutionId")).equals(fields.get("panicId")));
            case "AndFailed" -> require(fields.size() == 2 && fields.get("cause") instanceof ReLangFailure cause
                    && executionId().equals(cause.executionId()));
            case "OrFailed" -> require(fields.size() == 2 && fields.get("causes") instanceof ReLangList list
                    && list.elements().size() >= 2 && list.elements().stream().allMatch(item ->
                    item instanceof ReLangFailure cause && executionId().equals(cause.executionId())));
            case "CompensationFailed" -> {
                require(fields.size() == 3 && (fields.get("original") instanceof ReLangNone
                        || fields.get("original") instanceof ReLangFailure));
                require(fields.get("failures") instanceof ReLangList list && !list.elements().isEmpty());
                var corrections = new java.util.HashSet<String>();
                for (var item : ((ReLangList) fields.get("failures")).elements()) {
                    require(item instanceof ReLangRecord entry && entry.getTypeName().equals("CompensationError")
                            && validMember(entry) && entry.getField("cause") instanceof ReLangFailure cause
                            && corrections.add(cause.id()));
                }
            }
            default -> throw new IllegalArgumentException("Invalid failure variant " + message);
        }
        new FailureGraph(false).accept(this);
    }

    private ReLangRecord meta() { return (ReLangRecord) detail.getField("meta"); }
    public String id() { return (String) meta().getField("id"); }
    public String sourceId() { return (String) meta().getField("sourceId"); }
    public String executionId() {
        return (String) ((ReLangRecord) meta().getField("execution")).getField("executionId");
    }

    public void requireOrigin(String execution, String operation) {
        if (!executionId().equals(execution) || !sourceId().equals(operation)) {
            throw new IllegalArgumentException("Failure does not belong to this operation");
        }
    }

    public static void forEach(Object value, java.util.function.Consumer<ReLangFailure> visitor) {
        var graph = new FailureGraph(false);
        graph.accept(value);
        graph.forEach(visitor);
    }

    public static void requireExternal(Object value) {
        new FailureGraph(true).accept(value);
    }

    static boolean validMember(ReLangRecord member) {
        var fields = member.getFields();
        return switch (member.getTypeName()) {
            case "FailureMeta" -> fields.size() == 4 && text(fields.get("id")) && text(fields.get("sourceId"))
                    && fields.get("failedAt") instanceof ReLangTimestamp && fields.get("execution") instanceof ReLangRecord ref
                    && ref.getTypeName().equals("ExecutionRef") && validMember(ref);
            case "ExecutionRef" -> fields.size() == 3 && text(fields.get("executionId"))
                    && optionalText(fields.get("functionName")) && optionalText(fields.get("parentExecutionId"));
            case "CancellationReason" -> fields.size() == 1 && fields.get("code") instanceof String code
                    && Set.of("requested", "parent", "owner", "compensation").contains(code);
            case "HttpStatus", "InvalidResponse" -> HttpBinding.validError(member);
            case "HostError", "DispatchError", "InvalidRequest", "ProviderUnavailable" -> fields.size() == 1 && fields.get("reason") instanceof String;
            case "CompensationError" -> fields.size() == 2 && text(fields.get("operationId"))
                    && fields.get("cause") instanceof ReLangFailure;
            default -> false;
        };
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
        return create(variant, execution, null, source, time, fields);
    }

    static ReLangFailure create(String variant, String execution, String parent, String source, long time,
                                Map<String, Object> fields) {
        // Each operation can settle only once. Keep its failure identity across replay,
        // even when a cancellation or composite failure propagates recursively.
        require(text(execution) && text(source) && !fields.containsKey("meta"));
        var key = execution.length() + ":" + execution + source + "/" + variant + "/operation-failure";
        var id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
        // Protobuf preserves field order, while Map.of iteration varies between JVMs.
        var ref = new ReLangRecord("ExecutionRef", new TreeMap<>(Map.of("executionId", execution,
                "parentExecutionId", parent == null ? ReLangNone.SINGLETON : parent, "functionName", ReLangNone.SINGLETON)));
        var meta = new ReLangRecord("FailureMeta", new TreeMap<>(Map.of("id", id,
                "sourceId", source,
                "execution", ref, "failedAt", new ReLangTimestamp(time))));
        var values = new java.util.LinkedHashMap<>(new TreeMap<>(fields));
        values.put("meta", meta);
        return new ReLangFailure(new ReLangRecord(variant, values));
    }

    /** Bind a newly constructed host verdict before publication. Leave embedded causes untouched. */
    public ReLangFailure withParent(String parent) {
        if (parent == null) return this;
        var fields = new TreeMap<>(detail.getFields());
        fields.remove("meta");
        return create(message, executionId(), parent, sourceId(),
                ((ReLangTimestamp) meta().getField("failedAt")).toEpochMillis(), fields);
    }

    public void requireParent(String parent) {
        var ref = (ReLangRecord) meta().getField("execution");
        if (!ref.getField("parentExecutionId").equals(parent == null ? ReLangNone.SINGLETON : parent)) {
            throw new IllegalArgumentException("Failure does not belong to this execution family");
        }
    }

    public static ReLangFailure host(String execution, String operation, long time, String name, String reason) {
        return action(execution, operation, time, name, reason, "host", "HostError");
    }

    public static ReLangFailure dispatch(String execution, String operation, long time, String name, String reason) {
        return action(execution, operation, time, name, reason, "dispatch", "DispatchError");
    }

    private static ReLangFailure action(String execution, String operation, long time, String name,
                                        String reason, String family, String error) {
        return create("ActionFailed", execution, operation, time, Map.of("actionType", family,
                "actionName", name, "actionError", new ReLangRecord(error, Map.of("reason", reason))));
    }

    public ReLangRecord encodedDetail() { return CompositeCauses.encode(this); }
    public ReLangRecord detail() { return detail; }
    public Object member(String name) {
        return member(name, null);
    }

    public Object member(String name, SourceSection location) {
        return detail.getField(name, location);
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
        return ValueEquality.equal(this, other, null);
    }

    @Override
    public int hashCode() { return id().hashCode(); }

    @Override
    public String toString() {
        // Keep the wire node table private and avoid expanding every path of a shared race.
        return message + " { meta: " + meta() + " }";
    }
}
