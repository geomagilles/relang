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
    private final ArrayList<AwaitableHandle> results = new ArrayList<>();

    void includeFrame(FrameState frame) {
        for (var value : frame.getLocals().values()) visit(value);
    }

    void include(AwaitableHandle handle) {
        var existing = reachable.get(handle.getId());
        if (existing == handle) return;
        if (existing != null) throw new IllegalArgumentException("Conflicting handles for " + handle.getId());
        reachable.register(handle);
        if (handle.getResult() != null) results.addLast(handle);
    }

    // These are the composite values supported by StateValueCodec in saved execution state.
    private void visit(Object value) {
        switch (value) {
            case AwaitableHandle handle -> include(handle);
            case ReLangList list -> list.elements().forEach(this::visit);
            case ReLangMap map -> map.entries().values().forEach(this::visit);
            case ReLangFailure failure -> visit(failure.detail());
            case ReLangProduct product -> {
                for (var component : product.getComponents()) visit(component);
            }
            case ReLangRecord record -> {
                for (var field : record.getFields().values()) visit(field);
            }
            case null, default -> { } // Scalar values contain no handle references.
        }
    }

    AwaitableTable finish() {
        // Register each ID before following its result. Aliases and cycles terminate here.
        while (!results.isEmpty()) visit(results.removeLast().getResult());
        return reachable;
    }
}
