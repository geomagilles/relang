package com.relang.nodes;

import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;

import java.util.Map;

import static com.relang.parser.ReLangTypeChecker.DeclarationKind.SEALED;

/** Checkpoint values belong to a handle table. External signals must match their declared schema. */
public final class RuntimeValueTypes {
    private final AwaitableTable handles;
    private final Map<String, UserTypeInfo> declarations;

    private RuntimeValueTypes(AwaitableTable handles, Map<String, UserTypeInfo> declarations) {
        this.handles = handles;
        this.declarations = declarations;
    }

    public static RuntimeValueTypes checkpoint(AwaitableTable handles) {
        return new RuntimeValueTypes(handles, Map.of());
    }

    static RuntimeValueTypes signal(Map<String, UserTypeInfo> declarations) {
        return new RuntimeValueTypes(null, declarations);
    }

    private boolean matchesRecord(String name, ReLangRecord record) {
        if (handles != null) return true;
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
        // ReLang permits none in any binding, and Int values widen to Float without conversion.
        if (handles != null && value instanceof ReLangNone) return true;
        return switch (type) {
            case ReLangType.IntType ignored -> value instanceof Long;
            case ReLangType.FloatType ignored -> value instanceof Double || value instanceof Long;
            case ReLangType.BoolType ignored -> value instanceof Boolean;
            case ReLangType.StringType ignored -> value instanceof String;
            case ReLangType.UnitType ignored -> value instanceof ReLangUnit;
            case ReLangType.NoneType ignored -> value instanceof ReLangNone;
            case ReLangType.BytesType ignored -> value instanceof ReLangBytes;
            case ReLangType.DurationType ignored -> value instanceof ReLangDuration;
            case ReLangType.TimestampType ignored -> value instanceof ReLangTimestamp;
            case ReLangType.JsonType ignored -> value instanceof ReLangJson;
            case ReLangType.FailureType ignored -> value instanceof ReLangFailure;
            case ReLangType.AwaitableType ignored -> handles != null && value instanceof AwaitableHandle handle
                    && handles.get(handle.getId()) == handle;
            case ReLangType.UserType user -> value instanceof ReLangRecord record && matchesRecord(user.name(), record);
            case ReLangType.ListType list -> value instanceof ReLangList input
                    && input.elements().stream().allMatch(item -> accepts(list.element(), item));
            case ReLangType.ProductType product -> value instanceof ReLangProduct p && acceptsProduct(product, p);
            case ReLangType.OptionalType optional -> value instanceof ReLangNone || accepts(optional.inner(), value);
            case ReLangType.UnionType union -> union.alternatives().stream().anyMatch(t -> accepts(t, value));
            case ReLangType.UnknownType ignored -> handles != null;
        };
    }

    private boolean acceptsProduct(ReLangType.ProductType type, ReLangProduct value) {
        var components = type.components();
        if (value.size() < components.size()) return false;
        // An await of unknown type may yield a product. The & operator flattens it at runtime.
        if (value.size() > components.size()) {
            return handles != null && components.stream().anyMatch(ReLangType.UnknownType.class::isInstance);
        }
        for (int i = 0; i < components.size(); i++) {
            if (!accepts(components.get(i), value.get(i))) return false;
        }
        return true;
    }
}
