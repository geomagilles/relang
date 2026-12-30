package com.relang.nodes;

import com.relang.module.ModuleBundle;
import com.relang.parser.CheckedSource;
import com.relang.parser.Literals;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangParser;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Compile-time charges include every checked numeric literal, including skipped expressions. */
public record NumericRequirements(List<Literal> literals) {
    public record Literal(String file, int offset, int bytes, int bits) {
        public Literal {
            if (offset < 0 || bytes <= 0 || bits < 0 || bits > 4L * bytes) {
                throw new IllegalArgumentException("Invalid numeric literal metadata");
            }
        }

        String location() {
            return file.isEmpty() ? "literal@" + offset : file + ":" + offset;
        }
    }

    public NumericRequirements {
        literals = List.copyOf(literals);
    }

    public static void check(CheckedSource checked, IntegerProfile profile) {
        check(checked, null, profile);
    }

    public static NumericRequirements check(CheckedSource checked, ModuleBundle bundle, IntegerProfile profile) {
        var requirements = collect(checked, bundle, profile.getNumericInputBytes());
        requirements.validate(profile);
        return requirements;
    }

    public static NumericRequirements of(CheckedSource checked, ModuleBundle bundle) {
        return collect(checked, bundle, Long.MAX_VALUE);
    }

    private static Token first(ParserRuleContext node) {
        return Literals.hasStrictMinus(node) ? node.getParent().start : node.start;
    }

    private static NumericRequirements collect(CheckedSource checked, ModuleBundle bundle, long inputLimit) {
        // Sort in linked source order before converting to file-local coordinates.
        var nodes = checked.types().keySet().stream()
                .filter(node -> node instanceof ReLangParser.ExprIntContext
                        || node instanceof ReLangParser.ObjectKeyContext key && key.INT() != null
                        || node instanceof ReLangParser.ExprDurationContext
                        || node instanceof ReLangParser.ExprFloatContext)
                .sorted(Comparator.comparingInt(node -> first(node).getStartIndex())).toList();
        var locations = bundle == null ? null : ModuleLinker.locations(bundle.module(), bundle.sources());
        var literals = new ArrayList<Literal>(nodes.size());
        int points = 0;
        int utf16 = 0;
        for (var node : nodes) {
            var token = first(node);
            // ANTLR counts code points, Truffle source sections count UTF-16 code units.
            utf16 = Character.offsetByCodePoints(checked.source().getCharacters(), utf16, token.getStartIndex() - points);
            points = token.getStartIndex();
            var module = locations == null ? null : locations.module(token.getLine());
            var file = module == null ? "" : ModuleBundle.path(module);
            int offset = module == null ? utf16 : utf16 - locations.firstOffset(module);
            // Charge the sign and ASCII spelling, including separators, but no intervening whitespace.
            int bytes = node instanceof ReLangParser.ObjectKeyContext ? node.getText().length()
                    : node.stop.getStopIndex() - node.start.getStartIndex() + (token == node.start ? 1 : 2);
            var literal = new Literal(file, offset, bytes, 0);
            if (bytes > inputLimit) {
                throw new IntegerLimits.Breach(IntegerLimits.diagnostic("input", inputLimit, literal.location(), "reject"));
            }
            literals.add(literal);
        }
        // Check every spelling before allocating any decimal BigInteger.
        for (int i = 0; i < nodes.size(); i++) {
            int bits = switch (nodes.get(i)) {
                case ReLangParser.ExprIntContext integer -> IntegerLimits.magnitude(Literals.integer(integer));
                case ReLangParser.ObjectKeyContext key -> ((BigInteger) Literals.objectKey(key)).abs().bitLength();
                default -> 0;
            };
            var literal = literals.get(i);
            if (bits > 0) literals.set(i, new Literal(literal.file(), literal.offset(), literal.bytes(), bits));
        }
        return new NumericRequirements(literals);
    }

    public void validate(IntegerProfile profile) {
        for (var literal : literals) {
            if (literal.bytes() > profile.getNumericInputBytes()) {
                throw new IntegerLimits.Breach(IntegerLimits.diagnostic("input", profile.getNumericInputBytes(),
                        literal.location(), "reject"));
            }
        }
        // Match source admission, which preflights every token before parsing integer magnitudes.
        for (var literal : literals) {
            if (literal.bits() > profile.getMagnitudeBits()) {
                throw new IntegerLimits.Breach(IntegerLimits.diagnostic("bits", profile.getMagnitudeBits(),
                        literal.location(), "reject"));
            }
        }
    }
}
