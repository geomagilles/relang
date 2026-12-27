package com.relang.nodes;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;

import java.util.Map;

import static com.relang.parser.ReLangTypeChecker.DeclarationKind.SEALED;
import static com.relang.parser.ReLangTypeChecker.DeclarationKind.SIGNAL;

/** Validate incoming values against declarations from this execution's source. */
record SignalPayload(Map<String, ReLangTypeChecker.UserTypeInfo> declarations) {

    static void validate(String source, String name, Object value) {
        var tree = ReLangTruffleParser.parseAntlr(Source.newBuilder("relang", source, "signal.re").build());
        var declarations = new ReLangTypeChecker().collectTypes(tree);
        var signal = declarations.get(name);
        if (signal == null || signal.kind() != SIGNAL
                || !new SignalPayload(declarations).accepts(new ReLangType.UserType(name), value)) {
            throw new IllegalArgumentException("Invalid signal payload for " + name);
        }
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

    private boolean accepts(ReLangType type, Object value) {
        if (value == null) return false;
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
            case ReLangType.AwaitableType ignored -> false;
            case ReLangType.UserType user -> value instanceof ReLangRecord record && matchesRecord(user.name(), record);
            case ReLangType.ListType list -> value instanceof ReLangList input
                    && input.elements().stream().allMatch(item -> accepts(list.element(), item));
            case ReLangType.ProductType product -> value instanceof ReLangProduct p && acceptsProduct(product, p);
            case ReLangType.OptionalType optional -> value instanceof ReLangNone || accepts(optional.inner(), value);
            case ReLangType.UnionType union -> union.alternatives().stream().anyMatch(t -> accepts(t, value));
            case ReLangType.UnknownType ignored -> false;
        };
    }

    private boolean acceptsProduct(ReLangType.ProductType type, ReLangProduct value) {
        var components = type.components();
        if (value.size() != components.size()) return false;
        for (int i = 0; i < components.size(); i++) {
            if (!accepts(components.get(i), value.get(i))) return false;
        }
        return true;
    }
}
