package com.relang.module;

import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangList;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.ValueTypeCheck;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;
import com.relang.parser.TransferRules;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Shared admission boundary for the interpreter, standalone launcher and step library. */
public record EntryContract(String module, String selector, String function, List<Parameter> parameters) {
    public record Parameter(ReLangType type, boolean hasDefault, Map<String, UserTypeInfo> declarations) {
        public Parameter {
            declarations = Map.copyOf(declarations);
            requireTransferable(type, declarations);
        }
    }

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
            params.add(new Parameter(param.type(), param.hasDefault(), declarations));
        }
        requireTransferable(signature.returnType(), declarations);
        return new EntryContract(module, entry, signature.name(), params);
    }

    // Reject the whole signature, including alternatives not exercised by this particular value.
    private static void requireTransferable(ReLangType type, Map<String, UserTypeInfo> types) {
        if (!TransferRules.transferable(type, types)) {
            throw new IllegalArgumentException("Entry type is not transferable: " + type.displayName());
        }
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
        var bound = List.copyOf(values);
        // Validate shared identities across all arguments as one transfer.
        ReLangFailure.requireExternal(new ReLangList(bound));
        return bound;
    }
}
