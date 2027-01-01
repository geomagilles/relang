package com.relang.nodes;

import java.util.HashMap;
import java.util.Map;

/** Track identity across a whole value or snapshot. Equal repeated leaves are legal. */
final class FailureGraph {
    private final Map<String, ReLangFailure> identities = new HashMap<>();
    private final boolean external;

    FailureGraph(boolean external) {
        this.external = external;
    }

    void forEach(java.util.function.Consumer<ReLangFailure> visitor) {
        identities.values().forEach(visitor);
    }

    // Only the top-level result of the operation being settled can introduce a
    // new local failure. All other local evidence must already be on the table.
    void checkOrigins(AwaitableTable table, Object settling) {
        forEach(failure -> {
            if (!failure.executionId().equals(table.executionId())) return;
            failure.requireParent(table.parentId());
            if (failure == settling) return;
            var source = table.get(failure.sourceId());
            if (source == null || !source.isFailed() || !failure.equals(source.getResult())) {
                throw new IllegalArgumentException("Unconfirmed local failure origin");
            }
        });
    }

    static void ingress(ResumableState state, Object value, boolean completion) {
        var graph = new FailureGraph(true);
        graph.accept(value);
        if (graph.identities.isEmpty()) return;
        var table = state.getAwaitableTable();
        graph.checkOrigins(table, completion ? value : null);
        // Compare with all retained evidence before the journal admits the event.
        var retained = new FailureGraph(false);
        retained.identities.putAll(graph.identities);
        for (var argument : state.header().getChildArgumentsList()) retained.accept(ManagedTransition.decode(argument));
        retained.accept(state.terminalResult());
        for (var frame : state.framesInnermostFirst()) frame.getLocals().values().forEach(retained::accept);
        for (var handle : table.getAll().values()) {
            retained.accept(handle.getResult());
            retained.accept(handle.operation().argument());
        }
        for (var signal : table.signals()) retained.accept(signal.value());
    }

    void accept(Object value) {
        switch (value) {
            case ReLangFailure failure -> {
                var previous = identities.putIfAbsent(failure.id(), failure);
                if (previous == null) accept(failure.detail());
                else if (!previous.equals(failure)) throw new IllegalArgumentException("Conflicting failure identity");
            }
            case ReLangRecord record -> {
                if (external && record.getTypeName().equals("CancellationReason")
                        && !ReLangFailure.validMember(record)) {
                    throw new IllegalArgumentException("Invalid cancellation reason");
                }
                record.getFields().values().forEach(this::accept);
            }
            case ReLangList list -> list.elements().forEach(this::accept);
            case ReLangProduct pair -> {
                accept(pair.get(0));
                accept(pair.get(1));
            }
            case ReLangMap map -> map.entries().values().forEach(this::accept);
            case null, default -> { }
        }
    }
}
