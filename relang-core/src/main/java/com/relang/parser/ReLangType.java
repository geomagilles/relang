package com.relang.parser;

import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Sealed type hierarchy for the ReLang static type checker.
 * Each concrete type is a record with a singleton INSTANCE for parameterless types.
 */
public sealed interface ReLangType
        permits ReLangType.IntType, ReLangType.FloatType, ReLangType.BoolType,
                ReLangType.StringType, ReLangType.UnitType, ReLangType.NoneType,
                ReLangType.ListType, ReLangType.MapType, ReLangType.BytesType, ReLangType.DurationType, ReLangType.TimestampType,
                ReLangType.JsonType, ReLangType.FailureType,
                ReLangType.OptionalType, ReLangType.AwaitableType, ReLangType.UserType,
                ReLangType.ProductType, ReLangType.UnionType,
                ReLangType.UnknownType {

    /** Human-readable name: "Int", "Float?", "Awaitable<Int, *Int>", etc. */
    String displayName();

    /** True for IntType or FloatType. */
    default boolean isNumeric() {
        return this instanceof IntType || this instanceof FloatType;
    }

    /**
     * Can a value of {@code this} type be assigned where {@code target} is expected?
     * <ul>
     *   <li>Same concrete type -> true</li>
     *   <li>NoneType -> OptionalType(T) -> true</li>
     *   <li>T -> OptionalType(T) -> true</li>
     *   <li>Unknown values cannot establish a direct handle source.</li>
     *   <li>Otherwise -> false</li>
     * </ul>
     */
    default boolean isAssignableTo(ReLangType target) {
        if (this.equals(target)) return true;
        if (target instanceof FailureType && this instanceof UserType nominal && FailureTypes.isVariant(nominal.name())) {
            return true;
        }
        if (this instanceof AwaitableType a && target instanceof AwaitableType b) {
            // A handle exposes read-only data. Widening must never certify an
            // unchecked host reply or recover a hidden direct source.
            return (a.inner().equals(b.inner()) || !ReLangTypeChecker.hasUnknownValue(a.inner())
                    && a.inner().isAssignableTo(b.inner()))
                    && (b.source() == null || a.source() != null && a.source().isAssignableTo(b.source()));
        }
        if (this instanceof ListType a && target instanceof ListType b) return a.element().isAssignableTo(b.element());
        if (this instanceof MapType a && target instanceof MapType b) {
            return a.key().equals(b.key()) && a.value().isAssignableTo(b.value());
        }
        if (target instanceof UnknownType(var candidates, var excludesFailure)) {
            if (excludesFailure && mayFail()) return false;
            return candidates.isEmpty() || isAssignableTo(new UnionType(candidates));
        }
        if (this instanceof UnknownType(var candidates, var excludesFailure)) {
            // Runtime validation sees handle identity and payload, never the
            // source contract. An opaque slot cannot prove that contract.
            if (target.exposesSource()) return false;
            // An unrestricted reply may carry any failure. A concrete fallback
            // alongside an opaque success cannot make that reply safe to store.
            if (!excludesFailure && candidates.isEmpty() && target.containsOpaqueSuccess()) {
                return FailureType.INSTANCE.isAssignableTo(target);
            }
            if (excludesFailure && (target instanceof FailureType
                    || target instanceof UserType nominal && FailureTypes.isVariant(nominal.name()))) return false;
            return candidates.isEmpty() || candidates.stream().anyMatch(t -> t.isAssignableTo(target));
        }
        if (this instanceof UnionType union) {
            return union.alternatives().stream().allMatch(t -> t.isAssignableTo(target));
        }
        if (target instanceof OptionalType opt) {
            return this instanceof NoneType || unwrapOptional().isAssignableTo(opt.inner());
        }
        // T is assignable to T | U (union contains T)
        if (target instanceof UnionType union) {
            if (this instanceof OptionalType opt) {
                return opt.inner().isAssignableTo(target) && NoneType.INSTANCE.isAssignableTo(target);
            }
            return union.alternatives().stream().anyMatch(t -> this.isAssignableTo(t));
        }
        // Product A & B is assignable to Product A & B if components match pairwise
        if (this instanceof ProductType thisProd && target instanceof ProductType targetProd) {
            if (thisProd.components().size() != targetProd.components().size()) return false;
            for (int i = 0; i < thisProd.components().size(); i++) {
                if (!thisProd.components().get(i).isAssignableTo(targetProd.components().get(i))) return false;
            }
            return true;
        }
        return false;
    }

    private boolean exposesSource() {
        return switch (this) {
            case AwaitableType handle -> handle.source() != null || handle.inner().exposesSource();
            case ListType list -> list.element().exposesSource();
            case MapType map -> map.value().exposesSource();
            case ProductType pair -> pair.components().stream().anyMatch(ReLangType::exposesSource);
            case UnionType union -> union.alternatives().stream().anyMatch(ReLangType::exposesSource);
            case OptionalType optional -> optional.inner().exposesSource();
            default -> false;
        };
    }

    private boolean mayFail() {
        return switch (this) {
            case FailureType ignored -> true;
            case UserType nominal -> FailureTypes.isVariant(nominal.name());
            case OptionalType optional -> optional.inner().mayFail();
            case UnionType union -> union.alternatives().stream().anyMatch(ReLangType::mayFail);
            case UnknownType(var candidates, var excludesFailure) -> !excludesFailure
                    && (candidates.isEmpty() || candidates.stream().anyMatch(ReLangType::mayFail));
            default -> false;
        };
    }

    private boolean containsOpaqueSuccess() {
        return switch (this) {
            case UnknownType unknown -> unknown.excludesFailure();
            case OptionalType optional -> optional.inner().containsOpaqueSuccess();
            case UnionType union -> union.alternatives().stream().anyMatch(ReLangType::containsOpaqueSuccess);
            default -> false;
        };
    }

    default boolean containsAbsence() {
        return switch (this) {
            case NoneType ignored -> true;
            case OptionalType ignored -> true;
            case ListType list -> list.element().containsAbsence();
            case MapType map -> map.value().containsAbsence();
            case ProductType product -> product.components().stream().anyMatch(ReLangType::containsAbsence);
            case UnionType union -> union.alternatives().stream().anyMatch(ReLangType::containsAbsence);
            default -> false;
        };
    }

    /** Unwrap OptionalType to its inner type; otherwise return self. */
    default ReLangType unwrapOptional() {
        if (this instanceof OptionalType opt) return opt.inner();
        return this;
    }

    /** Preserve each binary product node, including an explicit group on the right. */
    static ReLangType product(List<? extends ReLangType> components) {
        ReLangType result = components.getFirst();
        for (int i = 1; i < components.size(); i++) {
            result = new ProductType(List.of(result, components.get(i)));
        }
        return result;
    }

    /** Optionals use a compact representation for exactly one present alternative plus None. */
    static ReLangType union(List<? extends ReLangType> alternatives) {
        var unique = new LinkedHashSet<ReLangType>();
        for (var type : alternatives) collectAlternatives(type, unique);
        if (unique.contains(UnknownType.INSTANCE)) unique.remove(UnknownType.SUCCESS);
        if (unique.contains(FailureType.INSTANCE)) {
            unique.removeIf(t -> t instanceof UserType nominal && FailureTypes.isVariant(nominal.name()));
        }
        if (unique.size() == 1) return unique.getFirst();
        if (unique.size() == 2 && unique.remove(NoneType.INSTANCE)) return new OptionalType(unique.getFirst());
        return new UnionType(unique.stream().sorted(Comparator.comparing(ReLangType::displayName)).toList());
    }

    static void collectAlternatives(ReLangType type, Set<ReLangType> result) {
        switch (type) {
            case OptionalType optional -> {
                collectAlternatives(optional.inner(), result);
                result.add(NoneType.INSTANCE);
            }
            case UnionType union -> union.alternatives().forEach(t -> collectAlternatives(t, result));
            default -> result.add(type);
        }
    }

    static ReLangType fromTypeRef(ReLangParser.TypeRefContext ctx) {
        return resolve(ctx, atom -> {
            if (atom.awaitableType() != null) {
                var args = atom.awaitableType().typeRef();
                return args.size() == 2 ? new AwaitableType(fromTypeRef(args.getFirst()), fromTypeRef(args.getLast()))
                        : UnknownType.INSTANCE;
            }
            return atom.mapType() == null ? intrinsic(atom.ID().getText())
                    : new MapType(fromTypeRef(atom.mapType().typeRef(0)), fromTypeRef(atom.mapType().typeRef(1)));
        });
    }

    static ReLangType resolve(ReLangParser.TypeRefContext ctx,
                              Function<ReLangParser.TypeRefAtomContext, ReLangType> lookup) {
        if (ctx == null) return UnknownType.INSTANCE;
        var choices = new java.util.ArrayList<ReLangType>();
        for (var group : ctx.productType()) {
            var components = new java.util.ArrayList<ReLangType>();
            for (var atom : group.typeRefAtom()) components.add(resolveAtom(atom, lookup));
            choices.add(product(components));
        }
        // Check before normalization hashes or renders any expanded alternative.
        TypeExpansionLimit.check(choices);
        return choices.size() == 1 ? choices.getFirst() : union(choices);
    }

    static ReLangType resolveAtom(ReLangParser.TypeRefAtomContext atom,
                                          Function<ReLangParser.TypeRefAtomContext, ReLangType> lookup) {
        int prefixes = 0;
        while (atom.getChild(prefixes).getText().equals("*") || atom.getChild(prefixes).getText().equals("!")) prefixes++;
        var base = atom.typeRef() == null ? lookup.apply(atom) : resolve(atom.typeRef(), lookup);
        if (atom.getChild(prefixes).getText().equals("[")) base = new ListType(base);
        for (int i = prefixes - 1; i >= 0; i--) {
            if (atom.getChild(i).getText().equals("*")) base = new AwaitableType(base);
            else {
                var fallible = List.of(base, FailureType.INSTANCE);
                TypeExpansionLimit.check(fallible);
                base = union(fallible);
            }
        }
        if (!atom.stop.getText().equals("?")) return base;
        var choices = List.of(base, NoneType.INSTANCE);
        TypeExpansionLimit.check(choices);
        return union(choices);
    }

    static ReLangType intrinsic(String name) {
        return switch (name) {
            case "Int" -> IntType.INSTANCE;
            case "Float" -> FloatType.INSTANCE;
            case "Bool" -> BoolType.INSTANCE;
            case "String" -> StringType.INSTANCE;
            case "Unit" -> UnitType.INSTANCE;
            case "None" -> NoneType.INSTANCE;
            case "Bytes" -> BytesType.INSTANCE;
            case "Duration" -> DurationType.INSTANCE;
            case "Timestamp" -> TimestampType.INSTANCE;
            case "Json" -> JsonType.INSTANCE;
            case "Failure" -> FailureType.INSTANCE;
            default -> FailureTypes.reserved(name) ? new UserType(name) : UnknownType.INSTANCE;
        };
    }

    // --- Concrete types ---

    record IntType() implements ReLangType {
        public static final IntType INSTANCE = new IntType();
        @Override public String displayName() { return "Int"; }
    }

    record FloatType() implements ReLangType {
        static final FloatType INSTANCE = new FloatType();
        @Override public String displayName() { return "Float"; }
    }

    record BoolType() implements ReLangType {
        public static final BoolType INSTANCE = new BoolType();
        @Override public String displayName() { return "Bool"; }
    }

    record StringType() implements ReLangType {
        static final StringType INSTANCE = new StringType();
        @Override public String displayName() { return "String"; }
    }

    record UnitType() implements ReLangType {
        static final UnitType INSTANCE = new UnitType();
        @Override public String displayName() { return "Unit"; }
    }

    record NoneType() implements ReLangType {
        static final NoneType INSTANCE = new NoneType();
        @Override public String displayName() { return "None"; }
    }

    record BytesType() implements ReLangType {
        static final BytesType INSTANCE = new BytesType();
        @Override public String displayName() { return "Bytes"; }
    }

    record DurationType() implements ReLangType {
        static final DurationType INSTANCE = new DurationType();
        @Override public String displayName() { return "Duration"; }
    }

    record TimestampType() implements ReLangType {
        static final TimestampType INSTANCE = new TimestampType();
        @Override public String displayName() { return "Timestamp"; }
    }

    record JsonType() implements ReLangType {
        static final JsonType INSTANCE = new JsonType();
        @Override public String displayName() { return "Json"; }
    }

    record FailureType() implements ReLangType {
        static final FailureType INSTANCE = new FailureType();
        @Override public String displayName() { return "Failure"; }
    }

    record OptionalType(ReLangType inner) implements ReLangType {
        @Override public String displayName() { return (inner instanceof ProductType ? "(" + inner.displayName() + ")" : inner.displayName()) + "?"; }
    }

    /** Null source denotes the explicit result-only contract *T. */
    record AwaitableType(ReLangType inner, ReLangType source) implements ReLangType {
        public AwaitableType(ReLangType inner) { this(inner, null); }

        public static AwaitableType primitive(ReLangType result) {
            return new AwaitableType(result, new AwaitableType(result));
        }

        @Override public String displayName() {
            if (source != null) return "Awaitable<" + inner.displayName() + ", " + source.displayName() + ">";
            return inner instanceof ProductType || inner instanceof UnionType || inner instanceof OptionalType
                    ? "*(" + inner.displayName() + ")" : "*" + inner.displayName();
        }
    }

    record ListType(ReLangType element) implements ReLangType {
        @Override public String displayName() { return "[" + element.displayName() + "]"; }
    }

    record MapType(ReLangType key, ReLangType value) implements ReLangType {
        @Override public String displayName() { return "Map<" + key.displayName() + ", " + value.displayName() + ">"; }
    }

    record UserType(String name) implements ReLangType {
        @Override public String displayName() { return name; }
    }

    record ProductType(java.util.List<ReLangType> components) implements ReLangType {
        @Override public String displayName() {
            var result = new java.util.StringJoiner(" & ");
            for (int i = 0; i < components.size(); i++) {
                var part = components.get(i);
                boolean grouped = part instanceof UnionType || i > 0 && part instanceof ProductType;
                result.add(grouped ? "(" + part.displayName() + ")" : part.displayName());
            }
            return result.toString();
        }
    }

    record UnionType(java.util.List<ReLangType> alternatives) implements ReLangType {
        @Override public String displayName() {
            return alternatives.stream().map(ReLangType::displayName).collect(java.util.stream.Collectors.joining(" | "));
        }
    }

    /** Candidate types constrain deferred arithmetic during checking. The emitted guards
     * enforce bounded choices as a union and leave unrestricted replies unknown.
     * A successful catch path excludes top-level failure. The SuccessfulUnknown
     * descriptor preserves that restriction in emitted guards. */
    record UnknownType(List<ReLangType> candidates, boolean excludesFailure) implements ReLangType {
        public UnknownType() { this(List.of()); }
        public UnknownType(List<ReLangType> candidates) { this(candidates, false); }
        public UnknownType { candidates = List.copyOf(candidates); }
        static final UnknownType INSTANCE = new UnknownType();
        static final UnknownType SUCCESS = new UnknownType(List.of(), true);
        @Override public String displayName() {
            if (excludesFailure) return "Unknown (excluding Failure)";
            return candidates.isEmpty() ? "Unknown" : "(" + new UnionType(candidates).displayName() + ")";
        }
    }
}
