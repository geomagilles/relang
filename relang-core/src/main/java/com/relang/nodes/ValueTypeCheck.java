package com.relang.nodes;

import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;

import java.util.Map;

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
                && fields.entrySet().stream().allMatch(f -> accepts(f.getValue(), record.getField(f.getKey())));
    }

    public boolean accepts(ReLangType type, Object value) {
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
                    && (restoring || !handle.isResolved() || accepts(awaitable.inner(), handle.getResult()));
            case ReLangType.UserType user -> value instanceof ReLangRecord record && matchesRecord(user.name(), record);
            case ReLangType.MapType map -> value instanceof ReLangMap input
                    && (map.key() instanceof ReLangType.StringType && input.keyKind() == ReLangMap.KeyKind.STRING
                        || map.key() instanceof ReLangType.IntType && input.keyKind() == ReLangMap.KeyKind.INT)
                    && input.entries().values().stream().allMatch(item -> accepts(map.value(), item));
            case ReLangType.ListType list -> value instanceof ReLangList input
                    && input.elements().stream().allMatch(item -> accepts(list.element(), item));
            case ReLangType.ProductType product -> value instanceof ReLangProduct p && acceptsProduct(product, p);
            case ReLangType.OptionalType optional -> value instanceof ReLangNone || accepts(optional.inner(), value);
            case ReLangType.UnionType union -> union.alternatives().stream().anyMatch(t -> accepts(t, value));
            case ReLangType.UnknownType(var candidates) -> allowHandles
                    && (candidates.isEmpty() || candidates.stream().anyMatch(t -> accepts(t, value)));
        };
    }

    private boolean acceptsProduct(ReLangType.ProductType type, ReLangProduct value) {
        var components = type.components();
        return components.size() == 2 && accepts(components.getFirst(), value.get(0))
                && accepts(components.getLast(), value.get(1));
    }
}
