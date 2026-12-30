package com.relang.module;

import com.relang.nodes.ReLangNone;
import com.relang.nodes.ValueTypeCheck;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.relang.parser.ReLangTypeChecker.DeclarationKind.SEALED;

/** Shared admission boundary for the interpreter, standalone launcher and step library. */
public record EntryContract(String module, String selector, String function, List<Parameter> parameters) {
    public record Parameter(ReLangType type, boolean hasDefault, Map<String, UserTypeInfo> declarations) {}

    public EntryContract {
        parameters = List.copyOf(parameters);
    }

    public static EntryContract select(ModuleLinker.Linked linked, String module, String entry) {
        if (entry == null || !entry.startsWith(module + ".")) {
            throw new IllegalArgumentException("Expected a qualified entry in module '" + module + "'");
        }
        var checked = linked.checked();
        var name = linked.entry(entry.substring(module.length() + 1));
        var signature = checked.functions().get(name);
        if (signature == null) throw new IllegalArgumentException("Unknown entry function '" + entry + "'");
        var declarations = Map.copyOf(new ReLangTypeChecker().collectTypes(checked.tree()));
        var params = new ArrayList<Parameter>();
        for (var param : signature.params()) {
            requireTransferable(param.type(), declarations);
            params.add(new Parameter(param.type(), param.hasDefault(), declarations));
        }
        requireTransferable(signature.returnType(), declarations);
        return new EntryContract(module, entry, signature.name(), params);
    }

    // Reject the whole signature, including alternatives not exercised by this particular value.
    private static void requireTransferable(ReLangType type, Map<String, UserTypeInfo> types) {
        if (!transferable(type, types, new HashSet<>())) {
            throw new IllegalArgumentException("Entry type is not transferable: " + type.displayName());
        }
    }

    private static boolean transferable(ReLangType type, Map<String, UserTypeInfo> types, Set<String> seen) {
        return switch (type) {
            case ReLangType.UnknownType ignored -> false;
            case ReLangType.AwaitableType ignored -> false;
            case ReLangType.OptionalType optional -> transferable(optional.inner(), types, seen);
            case ReLangType.ListType list -> transferable(list.element(), types, seen);
            case ReLangType.MapType map -> transferable(map.value(), types, seen);
            case ReLangType.ProductType product -> product.components().stream().allMatch(t -> transferable(t, types, seen));
            case ReLangType.UnionType union -> union.alternatives().stream().allMatch(t -> transferable(t, types, seen));
            case ReLangType.UserType user -> {
                var info = types.get(user.name());
                if (info == null) yield false;
                if (!seen.add(user.name())) yield true;
                if (info.kind() == SEALED) {
                    var variants = types.values().stream().filter(v -> user.name().equals(v.sealedParent())).toList();
                    yield !variants.isEmpty() && variants.stream().allMatch(v ->
                            transferable(new ReLangType.UserType(v.name()), types, seen));
                }
                yield info.fields().values().stream().allMatch(t -> transferable(t, types, seen));
            }
            default -> true;
        };
    }

    /** Arguments use the same slots and trailing omission flags as calls inside the program. */
    public List<Object> bind(List<?> supplied) {
        if (supplied.size() > parameters.size()) throw new IllegalArgumentException("Too many entry arguments");
        var values = new ArrayList<Object>();
        var flags = new ArrayList<Boolean>();
        for (int i = 0; i < parameters.size(); i++) {
            var parameter = parameters.get(i);
            boolean omitted = i >= supplied.size();
            if (parameter.hasDefault()) flags.add(omitted);
            else if (omitted) throw new IllegalArgumentException("Missing required argument " + (i + 1));
            if (!omitted && !new ValueTypeCheck(parameter.declarations(), false).accepts(parameter.type(), supplied.get(i))) {
                throw new IllegalArgumentException("Argument " + (i + 1) + " requires " + parameter.type().displayName());
            }
            values.add(omitted ? ReLangNone.SINGLETON : supplied.get(i));
        }
        values.addAll(flags);
        return List.copyOf(values);
    }
}
