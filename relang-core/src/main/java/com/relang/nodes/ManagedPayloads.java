package com.relang.nodes;

import com.relang.module.ModuleLaunch;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;
import org.graalvm.polyglot.Source;

import java.util.function.Supplier;

import static com.relang.parser.ReLangTypeChecker.DeclarationKind.SIGNAL;

/** External records use this execution's declarations. Local slots keep their own handle graph. */
final class ManagedPayloads {
    private final Source source;
    private final Supplier<ValueTypeCheck> declarations;
    private ValueTypeCheck types;

    ManagedPayloads(Source source) {
        this(source, () -> collect(source));
    }

    ManagedPayloads(Source source, Supplier<ValueTypeCheck> declarations) {
        this.source = source;
        this.declarations = declarations;
    }

    Source source() { return source; }

    static ValueTypeCheck collect(Source source) {
        var tree = "relang-entry".equals(source.getURI().getScheme())
                ? ModuleLaunch.decode(source.getCharacters().toString()).checked().tree()
                : ReLangTruffleParser.parseAntlr(com.oracle.truffle.api.source.Source
                        .newBuilder("relang", source.getCharacters(), source.getName()).build());
        return new ValueTypeCheck(new ReLangTypeChecker().collectTypes(tree), false);
    }

    // One immutable source per worker. Concurrent host calls can share its declaration index.
    private synchronized ValueTypeCheck types() {
        if (types == null) types = declarations.get();
        return types;
    }

    void signal(String name, Object value) {
        ReLangFailure.requireExternal(value);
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
