package com.relang.nodes;

import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static com.relang.parser.ReLangTypeChecker.DeclarationKind.SEALED;

/** Exact runtime value checks shared by signal admission and dynamic typed boundaries. */
public record ValueTypeCheck(Map<String, UserTypeInfo> declarations, boolean allowHandles) {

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
                    && (!handle.isResolved() || accepts(awaitable.inner(), handle.getResult()));
            case ReLangType.UserType user -> value instanceof ReLangRecord record && matchesRecord(user.name(), record);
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
        if (allowHandles && value.size() > components.size()) {
            return joinOffsets(type, value, Set.of(0)).contains(value.size());
        }
        if (value.size() != components.size()) return false;
        for (int i = 0; i < components.size(); i++) {
            if (!accepts(components.get(i), value.get(i))) return false;
        }
        return true;
    }

    // A join returned through a call or branch can lose its operation kind.
    // Adjacent joins flatten, while a race winner keeps its product intact.
    // Track possible end offsets so both layouts check every leaf in order.
    private static boolean canFlattenReply(ReLangType type) {
        return switch (type) {
            case ReLangType.UnknownType(var candidates) -> candidates.isEmpty();
            case ReLangType.OptionalType optional -> canFlattenReply(optional.inner());
            case ReLangType.UnionType union -> union.alternatives().stream().anyMatch(ValueTypeCheck::canFlattenReply);
            default -> false;
        };
    }

    private Set<Integer> joinOffsets(ReLangType.ProductType product, ReLangProduct value, Set<Integer> starts) {
        var offsets = starts;
        for (var component : product.components()) {
            var next = new HashSet<Integer>();
            // An unrestricted reply may be a product flattened by &. It contributes
            // at least one leaf. Keep every possible end so later typed fields still match.
            if (canFlattenReply(component)) {
                int firstEnd = java.util.Collections.min(offsets) + 1;
                for (int end = firstEnd; end <= value.size(); end++) next.add(end);
                if (next.isEmpty()) return next;
                offsets = next;
                continue;
            }
            for (var offset : offsets) {
                if (offset < value.size() && accepts(component, value.get(offset))) next.add(offset + 1);
            }
            if (component instanceof ReLangType.ProductType nested) {
                next.addAll(joinOffsets(nested, value, offsets));
            } else if (component instanceof ReLangType.UnionType union) {
                for (var alternative : union.alternatives()) {
                    if (alternative instanceof ReLangType.ProductType nested) {
                        next.addAll(joinOffsets(nested, value, offsets));
                    }
                }
            }
            if (next.isEmpty()) return next;
            offsets = next;
        }
        return offsets;
    }
}
