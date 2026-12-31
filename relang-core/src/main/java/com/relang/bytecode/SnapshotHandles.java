package com.relang.bytecode;

import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.FrameState;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangList;
import com.relang.nodes.ReLangMap;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.ReLangRecord;

import java.util.ArrayList;

/** Per step. The previous checkpoint's lookup table is never itself a root. */
final class SnapshotHandles {
    private final AwaitableTable reachable = new AwaitableTable();
    private final ArrayList<AwaitableHandle> pending = new ArrayList<>();

    void includeFrame(FrameState frame) {
        for (var value : frame.getLocals().values()) visit(value, 5, this);
    }

    void include(AwaitableHandle handle) {
        var existing = reachable.get(handle.getId());
        if (existing == handle) return;
        if (existing != null) throw new IllegalArgumentException("Conflicting handles for " + handle.getId());
        reachable.register(handle);
        pending.addLast(handle);
    }

    // Mirror StepProgram.checkValueDepth before recursive frame validation and encoding.
    // Only persisted roots need this budget. A deeply nested local may still be read in memory.
    static void checkDepth(Object value, int depth) {
        visit(value, depth, null);
    }

    private static void visit(Object value, int depth, SnapshotHandles graph) {
        // Even an empty composite needs a wrapper below its LocalValue. A detailed
        // failure reaches this check through its record at the same depth.
        if (depth > 100 || depth == 100 && (value instanceof ReLangList || value instanceof ReLangMap
                || value instanceof ReLangProduct || value instanceof ReLangRecord)) {
            throw new StepException(StepException.Kind.TOO_LARGE, "Value exceeds protobuf nesting limit");
        }
        switch (value) {
            case AwaitableHandle handle -> {
                if (graph != null) graph.include(handle);
            }
            case ReLangList list -> {
                for (var item : list.elements()) visit(item, depth + 2, graph);
            }
            case ReLangMap map -> {
                for (var item : map.entries().values()) visit(item, depth + 3, graph);
            }
            // The codec represents a shared cause graph by direct identity edges.
            case ReLangFailure failure -> visit(failure.encodedDetail(), depth, graph);
            case ReLangProduct product -> {
                for (var component : product.getComponents()) visit(component, depth + 2, graph);
            }
            case ReLangRecord record -> {
                for (var field : record.getFields().values()) visit(field, depth + 3, graph);
            }
            case null, default -> { } // Scalar values contain no handle references.
        }
    }

    AwaitableTable finish() {
        // Register each ID before following its result. Aliases and cycles terminate here.
        while (!pending.isEmpty()) {
            var handle = pending.removeLast();
            for (var child : handle.operation().children()) include(handle.owner().get(child));
            visit(handle.getResult(), 5, this);
        }
        return reachable;
    }
}
