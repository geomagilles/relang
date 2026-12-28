package com.relang.parser;

import com.relang.diagnostics.SourceRange;
import com.relang.parser.ReLangParser.*;
import org.antlr.v4.runtime.ParserRuleContext;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * An Int annotation alone is insufficient until implicit returns and dynamic inputs are checked.
 * Follow every write, including later loop iterations, defaults and callers of typed parameters.
 * Check each expression once per proof so recursive arguments and local updates terminate.
 */
final class IntCastProof {
    private final Map<ExprIdContext, SourceRange> reads = new IdentityHashMap<>();
    private final Map<SourceRange, Set<ExprContext>> writes = new HashMap<>();
    private final Map<SourceRange, ExprContext> collections = new HashMap<>();
    private final Map<String, List<ExprContext>> returns = new HashMap<>();

    void returns(String function, List<ExprContext> results) {
        returns.put(function, List.copyOf(results));
    }

    void elements(SourceRange item, ExprContext receiver) {
        collections.put(item, receiver);
    }

    void read(ExprIdContext use, SourceRange declaration) {
        reads.put(use, declaration);
    }

    void write(SourceRange declaration, ExprContext value) {
        if (declaration != null) writes.computeIfAbsent(declaration, ignored -> new HashSet<>()).add(value);
    }

    // A projected read asks about a field or each element, not the container itself.
    private record Input(ExprContext expr, ExprFieldAccessContext field, boolean elements) {
        Input(ExprContext expr) { this(expr, null, false); }
        Input from(ExprContext origin) { return new Input(origin, field, elements); }
    }

    boolean proven(ExprContext operand, Map<ParserRuleContext, ReLangType> types,
                   Function<ParserRuleContext, List<ExprContext>> branchResults) {
        var pending = new ArrayDeque<Input>();
        var seen = new HashSet<Input>();
        pending.push(new Input(operand));
        while (!pending.isEmpty()) {
            var input = pending.pop();
            if (!seen.add(input)) continue;
            var expr = input.expr();
            boolean scalar = input.field() == null && !input.elements();
            if (scalar && !(types.get(expr) instanceof ReLangType.IntType)) return false;
            switch (expr) {
                case ExprIntContext ignored when scalar -> {}
                case ExprIdContext id -> {
                    var declaration = reads.get(id);
                    if (declaration == null) return false;
                    var receiver = collections.get(declaration);
                    if (receiver != null) {
                        if (!scalar) return false;
                        pending.push(new Input(receiver, null, true));
                    }
                    for (var write : writes.getOrDefault(declaration, Set.of())) pending.push(input.from(write));
                }
                case ExprNegateContext negate when scalar -> pending.push(new Input(negate.expr()));
                case ExprCallContext call when scalar -> {
                    var results = returns.get(call.ID().getText());
                    if (results == null || results.isEmpty()) return false;
                    for (var result : results) pending.push(new Input(result));
                }
                case ExprBinaryContext binary when scalar -> {
                    pending.push(new Input(binary.left));
                    pending.push(new Input(binary.right));
                }
                case ExprFieldAccessContext field when scalar -> pending.push(new Input(field.expr(), field, false));
                case ExprConstructContext record when input.field() != null -> {
                    for (var field : record.fieldInit()) {
                        if (field.ID().getText().equals(input.field().ID().getText())) pending.push(new Input(field.expr()));
                    }
                }
                case ExprListContext list when input.elements() -> {
                    for (var item : list.expr()) pending.push(new Input(item));
                }
                default -> {
                    var branches = branchResults.apply(expr);
                    if (branches.isEmpty()) return false;
                    for (var branch : branches) pending.push(input.from(branch));
                }
            }
        }
        return true;
    }
}
