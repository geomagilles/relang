package com.relang.parser;

import com.relang.parser.ReLangTypeChecker.UserTypeInfo;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;

import static com.relang.parser.ReLangTypeChecker.DeclarationKind.SEALED;

/** Static external boundaries inspect the entire declared type, even for empty or inactive values. */
public final class TransferRules {
    private TransferRules() {}

    public static boolean transferable(ReLangType type, Map<String, UserTypeInfo> declarations) {
        return check(type, declarations, false);
    }

    /** Legacy request and dispatch results have no declared type. Check their actual values at runtime. */
    public static boolean transferablePayload(ReLangType type, Map<String, UserTypeInfo> declarations) {
        return check(type, declarations, true);
    }

    private static boolean check(ReLangType type, Map<String, UserTypeInfo> declarations, boolean dynamic) {
        var pending = new ArrayDeque<ReLangType>();
        var seen = new HashSet<String>();
        pending.push(type);
        while (!pending.isEmpty()) {
            switch (pending.pop()) {
                case ReLangType.AwaitableType ignored -> { return false; }
                case ReLangType.UnknownType unknown -> {
                    if (!dynamic) return false;
                    pending.addAll(unknown.candidates());
                }
                case ReLangType.OptionalType optional -> pending.push(optional.inner());
                case ReLangType.ListType list -> pending.push(list.element());
                case ReLangType.MapType map -> {
                    if (!(map.key() instanceof ReLangType.IntType || map.key() instanceof ReLangType.StringType)) return false;
                    pending.push(map.value());
                }
                case ReLangType.ProductType product -> pending.addAll(product.components());
                case ReLangType.UnionType union -> pending.addAll(union.alternatives());
                case ReLangType.UserType nominal -> {
                    if (!seen.add(nominal.name())) continue;
                    var declaration = declarations.get(nominal.name());
                    if (declaration == null) return false;
                    pending.addAll(declaration.fields().values());
                    if (declaration.kind() == SEALED) {
                        boolean found = false;
                        for (var variant : declarations.values()) {
                            if (nominal.name().equals(variant.sealedParent())) {
                                pending.push(new ReLangType.UserType(variant.name()));
                                found = true;
                            }
                        }
                        if (!found) return false;
                    }
                }
                default -> {} // All scalar data types can cross the boundary.
            }
        }
        return true;
    }
}
