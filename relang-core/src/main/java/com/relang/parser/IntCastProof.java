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

    record Path(Path parent, int index) {}
    private record Component(ExprContext source, boolean loop, Path path) {}
    private final Map<SourceRange, Component> components = new HashMap<>();

    void component(SourceRange name, ExprContext source, boolean loop, Path path) {
        components.put(name, new Component(source, loop, path));
    }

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

    // Trace projections back to their source, consuming them in order at constructors and lists.
    // A field access selects a record field and a loop or predicate binding selects each element.
    private record Projection(ExprContext site, int component, Projection next) {
        boolean contains(ExprContext expression) {
            for (var step = this; step != null; step = step.next) {
                if (step.site == expression) return true;
            }
            return false;
        }
    }

    private record Input(ExprContext expr, Projection projection) {
        Input(ExprContext expr) { this(expr, null); }
        Input from(ExprContext origin) { return new Input(origin, projection); }
        Input project(ExprContext origin) { return new Input(origin, new Projection(expr, -1, projection)); }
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
            var projection = input.projection();
            boolean scalar = projection == null;
            // A recursive call can keep adding the same projection without ever consuming it.
            if (!scalar && projection.contains(expr)) return false;
            if (scalar && !(types.get(expr) instanceof ReLangType.IntType)) return false;
            switch (expr) {
                case ExprIntContext ignored when scalar -> {}
                case ExprIdContext id -> {
                    var declaration = reads.get(id);
                    if (declaration == null) return false;
                    var component = components.get(declaration);
                    if (component != null) {
                        var steps = projection;
                        for (var path = component.path(); path != null; path = path.parent()) {
                            steps = new Projection(expr, path.index(), steps);
                        }
                        if (component.loop()) steps = new Projection(expr, -1, steps);
                        pending.push(new Input(component.source(), steps));
                    }
                    var receiver = collections.get(declaration);
                    if (receiver != null) {
                        pending.push(input.project(receiver));
                    }
                    for (var write : writes.getOrDefault(declaration, Set.of())) pending.push(input.from(write));
                }
                case ExprNegateContext negate when scalar -> pending.push(new Input(negate.expr()));
                case ExprCallContext call -> {
                    var results = returns.get(call.ID().getText());
                    if (results == null || results.isEmpty()) return false;
                    for (var result : results) pending.push(input.from(result));
                }
                case ExprBinaryContext binary when scalar -> {
                    pending.push(new Input(binary.left));
                    pending.push(new Input(binary.right));
                }
                case ExprFieldAccessContext field -> pending.push(input.project(field.expr()));
                case ExprConstructContext record when !scalar && projection.site() instanceof ExprFieldAccessContext access -> {
                    for (var field : record.fieldInit()) {
                        if (field.ID().getText().equals(access.ID().getText())) {
                            pending.push(new Input(field.expr(), projection.next()));
                        }
                    }
                }
                case ExprProductContext pair when !scalar && projection.component() >= 0 ->
                        pending.push(new Input(projection.component() == 0 ? pair.left : pair.right, projection.next()));
                case ExprListContext list when !scalar && projection.component() < 0 && projection.site() instanceof ExprIdContext -> {
                    for (var item : list.expr()) pending.push(new Input(item, projection.next()));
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
