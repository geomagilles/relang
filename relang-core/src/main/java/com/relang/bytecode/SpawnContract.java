package com.relang.bytecode;

import com.relang.module.EntryContract;
import com.relang.parser.CheckedSource;
import com.relang.parser.FunctionEffects;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Private entry points selected by checked spawn expressions in the original source. */
public record SpawnContract(EntryContract entry, ReLangType resultType, boolean deadlineSafe) {
    public static Map<String, SpawnContract> forSource(CheckedSource checked) {
        var targets = BytecodeLowering.spawnTargets(checked);
        if (targets.isEmpty()) return Map.of();
        var declarations = new ReLangTypeChecker().collectTypes(checked.tree());
        var effects = FunctionEffects.analyze(checked);
        var contracts = new HashMap<String, SpawnContract>();
        targets.forEach((name, signature) -> {
            var params = signature.params().stream()
                    .map(p -> new EntryContract.Parameter(p.type(), p.hasDefault(), declarations)).toList();
            contracts.put(name, new SpawnContract(new EntryContract("", name, name, params), signature.returnType(),
                    effects.deadlineSafe(name)));
        });
        return Map.copyOf(contracts);
    }

    /** The parent has already run every omitted default. Supply false for every omission flag. */
    public List<Object> bind(List<?> supplied) {
        if (supplied.size() != entry.parameters().size()) throw new IllegalArgumentException("Expected bound child arguments");
        return entry.bind(supplied);
    }
}
