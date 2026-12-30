package com.relang.nodes;

import com.oracle.truffle.api.source.Source;
import com.relang.module.ModuleLaunch;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;

import static com.relang.parser.ReLangTypeChecker.DeclarationKind.SIGNAL;

/** External records use this execution's declarations. Local slots keep their own handle graph. */
final class ManagedPayloads {
    private final org.graalvm.polyglot.Source source;
    private ValueTypeCheck types;

    ManagedPayloads(org.graalvm.polyglot.Source source) {
        this.source = source;
    }

    ManagedPayloads(ValueTypeCheck types) {
        this.source = null;
        this.types = types;
    }

    private ValueTypeCheck types() {
        if (types == null) {
            var tree = "relang-entry".equals(source.getURI().getScheme())
                    ? ModuleLaunch.decode(source.getCharacters().toString()).checked().tree()
                    : ReLangTruffleParser.parseAntlr(Source.newBuilder("relang", source.getCharacters(), source.getName()).build());
            types = new ValueTypeCheck(new ReLangTypeChecker().collectTypes(tree), false);
        }
        return types;
    }

    void signal(String name, Object value) {
        var signal = types().declarations().get(name);
        if (signal == null || signal.kind() != SIGNAL || !types().accepts(new ReLangType.UserType(name), value)) {
            throw new IllegalArgumentException("Invalid signal payload for " + name);
        }
    }

    Object external(Object value) {
        if (!ValueTypeCheck.transferableValue(value, this::types, true)) {
            throw new IllegalArgumentException("Invalid external payload");
        }
        return value;
    }

    void validate(ResumableState state) {
        var table = state.getAwaitableTable();
        try {
            for (var handle : table.getAll().values()) {
                var op = handle.operation();
                if (op.kind() == Operation.Kind.REQUEST) {
                    external(op.argument());
                    if (!handle.isPending()) external(handle.getResult());
                } else if (op.kind() == Operation.Kind.RECEIVE && handle.isResolved()) {
                    signal(op.name(), handle.getResult());
                }
            }
            for (var delivery : table.signals()) signal(delivery.type(), delivery.value());
        } catch (IllegalArgumentException invalid) {
            throw new SnapshotException(state.header(), "Invalid external payload");
        }
    }
}
