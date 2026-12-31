package com.relang.parser;

import org.antlr.v4.runtime.ParserRuleContext;

import java.util.List;

/** Count occurrences, not unique objects. A shared alias subtree is repeated on the wire. */
final class TypeExpansionLimit extends IllegalArgumentException {
    static final int MAX_NODES = 4096;
    static final int MAX_DEPTH = 128;

    private ParserRuleContext site;

    TypeExpansionLimit at(ParserRuleContext node) {
        if (site == null) site = node;
        return this;
    }

    ParserRuleContext site() {
        return site;
    }

    static ReLangType inferred(ReLangType type) {
        if (type != null) count(type, 1, MAX_NODES);
        return type;
    }

    static void check(List<? extends ReLangType> choices) {
        // An explicit choice also has a union root before duplicate elimination.
        int root = choices.size() > 1 ? 1 : 0;
        int remaining = MAX_NODES - root;
        for (var type : choices) remaining = count(type, 1 + root, remaining);
    }

    private static int count(ReLangType type, int depth, int remaining) {
        if (depth > MAX_DEPTH || remaining == 0) throw new TypeExpansionLimit();
        remaining--;
        return switch (type) {
            case ReLangType.OptionalType optional -> count(optional.inner(), depth + 1, remaining);
            case ReLangType.ListType list -> count(list.element(), depth + 1, remaining);
            case ReLangType.MapType map -> count(map.value(), depth + 1, count(map.key(), depth + 1, remaining));
            case ReLangType.AwaitableType handle -> {
                remaining = count(handle.inner(), depth + 1, remaining);
                yield handle.source() == null ? remaining : count(handle.source(), depth + 1, remaining);
            }
            case ReLangType.ProductType product -> {
                for (var part : product.components()) remaining = count(part, depth + 1, remaining);
                yield remaining;
            }
            case ReLangType.UnionType union -> {
                for (var alternative : union.alternatives()) remaining = count(alternative, depth + 1, remaining);
                yield remaining;
            }
            default -> remaining;
        };
    }
}
