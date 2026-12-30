package com.relang.parser;

import org.antlr.v4.runtime.ParserRuleContext;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

import static com.relang.parser.ReLangParser.*;

/** Subtract patterns from the subject domain without enumerating a product's Cartesian grid. */
final class MatchCoverage {
    private sealed interface Space permits Atom, Leaf, Pair, Choice {}
    private enum Atom implements Space { ALL, EMPTY, TRUE, FALSE }
    private record Leaf(ReLangType type) implements Space {}
    private record Pair(Space left, Space right) implements Space {}
    private record Choice(List<Space> options) implements Space {}

    private final Map<ParserRuleContext, ReLangType> types;
    private final BiPredicate<ReLangType, ReLangType> fits;
    private int budget = TypeExpansionLimit.MAX_NODES * TypeExpansionLimit.MAX_DEPTH;

    MatchCoverage(Map<ParserRuleContext, ReLangType> types,
                  BiPredicate<ReLangType, ReLangType> fits) {
        this.types = types;
        this.fits = fits;
    }

    /** Product domains expand into pairs here. The leaf predicate only recurses
     * into smaller payloads, with the same subtraction budget for nested tests. */
    boolean coversProduct(ReLangType.ProductType source, ReLangType target) {
        return subtract(domain(source), domain(target)) == Atom.EMPTY;
    }

    List<String> missing(ReLangType subject, List<MatchArmContext> arms) {
        Space remaining = domain(subject);
        for (var arm : arms) {
            remaining = subtract(remaining, pattern(arm.matchPattern(), false));
            if (remaining == Atom.EMPTY) return List.of();
        }
        var names = new LinkedHashSet<String>();
        if (remaining instanceof Choice choice) choice.options.forEach(option -> names.add(display(option)));
        else names.add(display(remaining));
        return List.copyOf(names);
    }

    /** Preserve correlations across product alternatives. Open-ended literals alone
     * cannot prove coverage, so conservatively keep all rows for those tests. */
    List<ReLangType> possibleRows(List<ReLangType> rows, PatternProductContext group) {
        var test = pattern(group, true);
        return rows.stream().filter(row -> ReLangTypeChecker.hasUnknownValue(row)
                || filter(domain(row), test, true) != Atom.EMPTY).toList();
    }

    private String display(Space space) {
        return switch (space) {
            case Leaf leaf -> leaf.type instanceof ReLangType.NoneType ? "none" : leaf.type.displayName();
            case Pair pair -> "(" + display(pair.left) + " & " + display(pair.right) + ")";
            case Choice choice -> "(" + String.join(" | ", choice.options.stream().map(this::display).toList()) + ")";
            case Atom atom -> atom == Atom.TRUE ? "true" : "false";
        };
    }

    private Space domain(ReLangType type) {
        return switch (type) {
            case ReLangType.BoolType ignored -> new Choice(List.of(Atom.TRUE, Atom.FALSE));
            case ReLangType.OptionalType optional -> choice(List.of(domain(optional.inner()), domain(ReLangType.NoneType.INSTANCE)));
            case ReLangType.UnionType union -> choice(union.alternatives().stream().map(this::domain).toList());
            case ReLangType.ProductType product ->
                    new Pair(domain(product.components().getFirst()), domain(product.components().getLast()));
            default -> new Leaf(type);
        };
    }

    private Space pattern(MatchPatternContext pattern, boolean possible) {
        return switch (pattern) {
            case PatternWildcardContext ignored -> Atom.ALL;
            case PatternBindingContext binding when binding.typeRefAtom() == null -> Atom.ALL;
            case PatternProductContext product -> {
                Space pair = null;
                for (var child : product.matchPattern()) {
                    var item = pattern(child, possible);
                    pair = pair == null ? item : pair(pair, item);
                }
                yield pair;
            }
            case PatternExprContext expression -> switch (expression.expr()) {
                case ExprTrueContext ignored -> Atom.TRUE;
                case ExprFalseContext ignored -> Atom.FALSE;
                case ExprUnitContext ignored -> domain(ReLangType.UnitType.INSTANCE);
                // No finite set of scalar examples covers all Int, String, etc. values.
                default -> possible ? Atom.ALL : Atom.EMPTY;
            };
            default -> domain(types.get(pattern));
        };
    }

    private static Space pair(Space left, Space right) {
        return left == Atom.EMPTY || right == Atom.EMPTY ? Atom.EMPTY : new Pair(left, right);
    }

    private static Space choice(List<? extends Space> options) {
        var result = new LinkedHashSet<Space>();
        for (var option : options) {
            if (option instanceof Choice choice) result.addAll(choice.options);
            else if (option != Atom.EMPTY) result.add(option);
        }
        if (result.isEmpty()) return Atom.EMPTY;
        return result.size() == 1 ? result.getFirst() : new Choice(List.copyOf(result));
    }

    private Space subtract(Space source, Space test) {
        return filter(source, test, false);
    }

    private Space filter(Space source, Space test, boolean keepMatches) {
        if (--budget < 0) throw new TypeExpansionLimit();
        if (source == Atom.EMPTY) return Atom.EMPTY;
        if (test == Atom.ALL || test == Atom.EMPTY) return (test == Atom.ALL) == keepMatches ? source : Atom.EMPTY;
        if (test instanceof Choice alternatives) {
            if (keepMatches) return choice(alternatives.options.stream().map(item -> filter(source, item, true)).toList());
            var remaining = source;
            for (var item : alternatives.options) remaining = subtract(remaining, item);
            return remaining;
        }
        if (source instanceof Choice alternatives) {
            return choice(alternatives.options.stream().map(item -> filter(item, test, keepMatches)).toList());
        }
        if (source instanceof Pair row && test instanceof Pair pattern) {
            var left = filter(row.left, pattern.left, true);
            if (left == Atom.EMPTY) return keepMatches ? Atom.EMPTY : source;
            var right = filter(row.right, pattern.right, keepMatches);
            if (keepMatches) return pair(left, right);
            // (A × B) minus (C × D) = (A minus C) × B, plus (A intersect C) × (B minus D).
            return choice(List.of(pair(subtract(row.left, pattern.left), row.right), pair(left, right)));
        }
        // Keep the compact Failure domain until a pattern actually distinguishes its tags.
        if (source instanceof Leaf(ReLangType.FailureType ignored)
                && test instanceof Leaf(ReLangType.UserType nominal) && FailureTypes.isVariant(nominal.name())) {
            return filter(choice(FailureTypes.variants().stream().map(Leaf::new).toList()), test, keepMatches);
        }
        boolean matches = source == test || source instanceof Leaf value && test instanceof Leaf target
                && !ReLangTypeChecker.hasUnknownValue(value.type) && fits.test(value.type, target.type);
        return matches == keepMatches ? source : Atom.EMPTY;
    }
}
