package com.relang.nodes;

import com.relang.module.ModuleLaunch;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;
import org.graalvm.polyglot.Source;

import java.util.ArrayDeque;
import java.util.HashMap;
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
            throw new IllegalArgumentException("Invalid signal type or payload");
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
            // Withdrawals skip the FIFO. Every other successful receive has exactly one retained message.
            var receivers = new HashMap<String, ArrayDeque<AwaitableHandle>>();
            for (var handle : table.getAll().values()) {
                var op = handle.operation();
                if (op.kind() == Operation.Kind.REQUEST) {
                    external(op.argument());
                    if (!handle.isPending()) external(handle.getResult());
                } else if (op.kind() == Operation.Kind.RECEIVE) {
                    var declaration = types().declarations().get(op.name());
                    if (declaration == null || declaration.kind() != SIGNAL) throw new IllegalArgumentException();
                    if (!handle.isFailed()) receivers.computeIfAbsent(op.name(), ignored -> new ArrayDeque<>()).add(handle);
                }
            }
            for (var delivery : table.signals()) {
                if (delivery.id().isBlank()) throw new IllegalArgumentException();
                IntegerLimits.checkValue(StateValueCodec.toProto(delivery.value()),
                        state.header().getIntegerProfile(), "signal", "reject");
                signal(delivery.type(), delivery.value());
                var channel = receivers.get(delivery.type());
                var next = channel == null ? null : channel.peek();
                if (delivery.consumedBy().isEmpty()) {
                    if (next != null && next.isResolved()) throw new IllegalArgumentException();
                    continue;
                }
                if (next == null || !next.getId().equals(delivery.consumedBy())
                        || !delivery.value().equals(next.getResult())) throw new IllegalArgumentException();
                channel.remove();
            }
            for (var channel : receivers.values()) {
                if (channel.stream().anyMatch(AwaitableHandle::isResolved)) throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException | IntegerLimits.Breach invalid) {
            throw new SnapshotException(state.header(), "Invalid external payload");
        }
    }
}
