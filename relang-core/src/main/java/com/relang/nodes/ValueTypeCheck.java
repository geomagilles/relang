package com.relang.nodes;

import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;
import com.relang.parser.TransferRules;

import java.util.Map;
import java.util.function.Supplier;

import static com.relang.parser.ReLangTypeChecker.DeclarationKind.SEALED;

/** Exact runtime value checks shared by signal admission and dynamic typed boundaries. */
public record ValueTypeCheck(Map<String, UserTypeInfo> declarations, boolean allowHandles, boolean restoring) {
    public ValueTypeCheck(Map<String, UserTypeInfo> declarations, boolean allowHandles) {
        this(declarations, allowHandles, false);
    }

    private boolean matchesRecord(String name, ReLangRecord record) {
        var actual = record.getTypeName();
        var declaration = declarations.get(actual);
        if (declaration == null || declaration.kind() == SEALED) return false;
        var expected = declarations.get(name);
        if (expected == null) return false;
        if (expected.kind() == SEALED ? !name.equals(declaration.sealedParent()) : !actual.equals(name)) return false;
        var fields = declaration.fields();
        return fields.keySet().equals(record.getFields().keySet())
                && fields.entrySet().stream().allMatch(f -> matches(f.getValue(), record.getField(f.getKey())));
    }

    /** Local slot checks may retain references. An external signature must be safe in every branch. */
    public boolean accepts(ReLangType type, Object value) {
        if (!allowHandles && (!TransferRules.transferable(type, declarations) || !transferableValue(value))) return false;
        return matches(type, value);
    }

    /** A script may return a dynamic result. Permit unknown slots only after checking the actual data. */
    public boolean acceptsPayload(ReLangType type, Object value) {
        return TransferRules.transferablePayload(type, declarations) && transferableValue(value)
                && new ValueTypeCheck(declarations, true).matches(type, value);
    }

    /** Legacy dynamic bindings lack an expected type. Check each concrete record against its declaration. */
    public boolean transferableValue(Object value) {
        return transferableValue(value, () -> this, true);
    }

    // Worker scripts need declarations only if the message contains a record. The managed ABI
    // passes failures separately and forbids them anywhere inside a successful reply.
    static boolean transferableValue(Object value, Supplier<ValueTypeCheck> types, boolean allowFailure) {
        return switch (value) {
            case null -> false;
            case AwaitableHandle ignored -> false;
            case ReLangFailure failure -> allowFailure && transferableFailure(failure.detail(), types);
            case ReLangRecord record -> {
                var check = types.get();
                if (!check.declarations().containsKey(record.getTypeName())) yield ReLangFailure.validMember(record);
                var type = new ReLangType.UserType(record.getTypeName());
                if (!TransferRules.transferable(type, check.declarations()) || !check.matches(type, record)) yield false;
                yield record.getFields().values().stream().allMatch(item -> transferableValue(item, types, allowFailure));
            }
            case ReLangMap map -> map.entries().values().stream().allMatch(item -> transferableValue(item, types, allowFailure));
            case ReLangList list -> list.elements().stream().allMatch(item -> transferableValue(item, types, allowFailure));
            case ReLangProduct pair -> transferableValue(pair.get(0), types, allowFailure)
                    && transferableValue(pair.get(1), types, allowFailure);
            default -> StateValueCodec.findUnsupported(value) == null;
        };
    }

    private static boolean transferableFailure(ReLangRecord detail, Supplier<ValueTypeCheck> types) {
        if (detail == null) return true;
        // ReLangFailure validates the required metadata and scalar fields. Exempt only
        // its built-in record positions, never guest records nested in extra fields.
        for (var field : detail.getFields().entrySet()) {
            var name = field.getKey();
            var value = field.getValue();
            if (name.equals("meta") || detail.getTypeName().equals("ActionCanceled") && name.equals("reason")
                    || detail.getTypeName().equals("ActionFailed") && name.equals("actionError")
                    && value instanceof ReLangRecord error && error.getTypeName().equals("HostError")) {
                if (!(value instanceof ReLangRecord member) || !ReLangFailure.validMember(member)) return false;
            } else if (!transferableValue(value, types, true)) {
                return false;
            }
        }
        return true;
    }

    private boolean matches(ReLangType type, Object value) {
        if (value == null) return false;
        return switch (type) {
            case ReLangType.IntType ignored -> WideInt.isInt(value);
            case ReLangType.FloatType ignored -> value instanceof Double;
            case ReLangType.BoolType ignored -> value instanceof Boolean;
            case ReLangType.StringType ignored -> value instanceof String;
            case ReLangType.UnitType ignored -> value instanceof ReLangUnit;
            case ReLangType.NoneType ignored -> value instanceof ReLangNone;
            case ReLangType.BytesType ignored -> value instanceof ReLangBytes;
            case ReLangType.DurationType ignored -> value instanceof ReLangDuration;
            case ReLangType.TimestampType ignored -> value instanceof ReLangTimestamp;
            case ReLangType.JsonType ignored -> value instanceof ReLangJson;
            case ReLangType.FailureType ignored -> value instanceof ReLangFailure;
            case ReLangType.AwaitableType awaitable -> allowHandles && value instanceof AwaitableHandle handle
                    // On restore the saved slot holds the handle, not a read of its latest reply.
                    && (restoring || !handle.isResolved() || matches(awaitable.inner(), handle.getResult()));
            case ReLangType.UserType user -> value instanceof ReLangRecord record && matchesRecord(user.name(), record);
            case ReLangType.MapType map -> value instanceof ReLangMap input
                    && (map.key() instanceof ReLangType.StringType && input.keyKind() == ReLangMap.KeyKind.STRING
                        || map.key() instanceof ReLangType.IntType && input.keyKind() == ReLangMap.KeyKind.INT)
                    && input.entries().values().stream().allMatch(item -> matches(map.value(), item));
            case ReLangType.ListType list -> value instanceof ReLangList input
                    && input.elements().stream().allMatch(item -> matches(list.element(), item));
            case ReLangType.ProductType product -> value instanceof ReLangProduct p && acceptsProduct(product, p);
            case ReLangType.OptionalType optional -> value instanceof ReLangNone || matches(optional.inner(), value);
            case ReLangType.UnionType union -> union.alternatives().stream().anyMatch(t -> matches(t, value));
            case ReLangType.UnknownType(var candidates) -> allowHandles
                    && (candidates.isEmpty() ? !restoring || dynamicLocal(value)
                            : candidates.stream().anyMatch(t -> matches(t, value)));
        };
    }

    // A dynamic local can hold handles. The owning table checks their identity separately.
    // Concrete record tags still pin a declaration even when the slot itself has no type.
    private boolean dynamicLocal(Object value) {
        return switch (value) {
            case ReLangRecord record -> matchesRecord(record.getTypeName(), record) || ReLangFailure.validMember(record);
            case ReLangList list -> list.elements().stream().allMatch(this::dynamicLocal);
            case ReLangMap map -> map.entries().values().stream().allMatch(this::dynamicLocal);
            case ReLangProduct pair -> dynamicLocal(pair.get(0)) && dynamicLocal(pair.get(1));
            case ReLangFailure failure -> transferableFailure(failure.detail(), () -> this);
            default -> true;
        };
    }

    private boolean acceptsProduct(ReLangType.ProductType type, ReLangProduct value) {
        var components = type.components();
        return components.size() == 2 && matches(components.getFirst(), value.get(0))
                && matches(components.getLast(), value.get(1));
    }
}
