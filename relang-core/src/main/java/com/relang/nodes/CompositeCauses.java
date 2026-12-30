package com.relang.nodes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/** Store direct edges once per composite, even when both branches are the same race. */
final class CompositeCauses {
    private CompositeCauses() {}

    private static boolean composite(ReLangRecord record) {
        return record.getTypeName().equals("OrFailed") || record.getTypeName().equals("AndFailed");
    }

    static ReLangRecord encode(ReLangFailure root) {
        if (!composite(root.detail())) return root.detail();
        var nodes = new LinkedHashMap<String, ReLangRecord>();
        visit(root, nodes);
        var fields = new LinkedHashMap<>(nodes.remove(root.id()).getFields());
        fields.put("$nodes", new ReLangList(new ArrayList<>(nodes.values())));
        return new ReLangRecord(root.getMessage(), fields);
    }

    private static String visit(ReLangFailure failure, Map<String, ReLangRecord> nodes) {
        if (!nodes.containsKey(failure.id())) {
            var node = edges(failure.detail(), child -> visit((ReLangFailure) child, nodes));
            nodes.put(failure.id(), node);
        }
        return failure.id();
    }

    static ReLangFailure decode(ReLangRecord root) {
        if (!composite(root)) return new ReLangFailure(root);
        var fields = new LinkedHashMap<>(root.getFields());
        if (!(fields.remove("$nodes") instanceof ReLangList list)) throw invalid();
        var nodes = new HashMap<String, ReLangFailure>();
        Function<Object, Object> resolve = id -> {
            if (!(id instanceof String key) || !nodes.containsKey(key)) throw invalid();
            return nodes.get(key);
        };
        for (var item : list.elements()) {
            if (!(item instanceof ReLangRecord record)) throw invalid();
            var node = new ReLangFailure(edges(record, resolve));
            if (nodes.putIfAbsent(node.id(), node) != null) throw invalid();
        }
        var result = new ReLangFailure(edges(new ReLangRecord(root.getTypeName(), fields), resolve));
        // Require the canonical postorder, with no trailing or unreachable evidence.
        if (!encode(result).equals(root)) throw invalid();
        return result;
    }

    private static ReLangRecord edges(ReLangRecord record, Function<Object, Object> map) {
        if (!composite(record)) return record;
        var fields = new LinkedHashMap<>(record.getFields());
        if (record.getTypeName().equals("AndFailed")) {
            fields.put("cause", map.apply(fields.get("cause")));
        } else {
            if (!(fields.get("causes") instanceof ReLangList causes)) throw invalid();
            fields.put("causes", new ReLangList(causes.elements().stream().map(map).toList()));
        }
        return new ReLangRecord(record.getTypeName(), fields);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid composite failure graph");
    }
}
