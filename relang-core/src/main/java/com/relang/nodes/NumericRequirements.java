package com.relang.nodes;

import com.relang.parser.CheckedSource;
import com.relang.parser.Literals;
import com.relang.parser.ReLangParser;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import org.antlr.v4.runtime.ParserRuleContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Compile-time charges include every checked numeric literal, including skipped expressions. */
public record NumericRequirements(List<Literal> literals) {
    public record Literal(int offset, int bytes, int bits) {
        public Literal {
            if (offset < 0 || bytes <= 0 || bits < 0 || bits > 4L * bytes) {
                throw new IllegalArgumentException("Invalid numeric literal metadata");
            }
        }
    }

    public NumericRequirements {
        literals = List.copyOf(literals);
    }

    /** Admission checks the token before allocating a decimal BigInteger, even in a skipped branch. */
    public static void check(CheckedSource checked, IntegerProfile profile) {
        int earliest = Integer.MAX_VALUE;
        for (ParserRuleContext node : checked.types().keySet()) {
            if (!(node instanceof ReLangParser.ExprIntContext || node instanceof ReLangParser.ExprDurationContext
                    || node instanceof ReLangParser.ExprFloatContext)) continue;
            boolean signed = node.getParent() instanceof ReLangParser.ExprNegateContext;
            var token = signed ? node.getParent().start : node.start;
            long length = node.stop.getStopIndex() - (long) node.start.getStartIndex() + (signed ? 2 : 1);
            if (length > profile.getNumericInputBytes()) earliest = Math.min(earliest, token.getStartIndex());
        }
        if (earliest != Integer.MAX_VALUE) {
            throw new IntegerLimits.Breach(IntegerLimits.diagnostic("input", profile.getNumericInputBytes(),
                    "literal@" + earliest, "reject"));
        }
        of(checked).validate(profile);
    }

    public static NumericRequirements of(CheckedSource checked) {
        var literals = new ArrayList<Literal>();
        for (ParserRuleContext node : checked.types().keySet()) {
            int bits = switch (node) {
                case ReLangParser.ExprIntContext integer -> IntegerLimits.magnitude(Literals.integer(integer));
                case ReLangParser.ExprDurationContext ignored -> 0;
                case ReLangParser.ExprFloatContext ignored -> 0;
                default -> -1;
            };
            if (bits < 0) continue;
            // Numeric spellings are ASCII. Separators, zeros and exponent spelling are chargeable.
            boolean signed = node.getParent() instanceof ReLangParser.ExprNegateContext;
            var token = signed ? node.getParent().start : node.start;
            literals.add(new Literal(token.getStartIndex(), node.getText().length() + (signed ? 1 : 0), bits));
        }
        literals.sort(Comparator.comparingInt(Literal::offset).thenComparingInt(Literal::bytes).thenComparingInt(Literal::bits));
        return new NumericRequirements(literals);
    }

    public void validate(IntegerProfile profile) {
        for (var literal : literals) {
            if (literal.bytes() > profile.getNumericInputBytes()) {
                throw new IntegerLimits.Breach(IntegerLimits.diagnostic("input", profile.getNumericInputBytes(),
                        "literal@" + literal.offset(), "reject"));
            }
        }
        // Match source admission, which preflights every token before parsing integer magnitudes.
        for (var literal : literals) {
            if (literal.bits() > profile.getMagnitudeBits()) {
                throw new IntegerLimits.Breach(IntegerLimits.diagnostic("bits", profile.getMagnitudeBits(),
                        "literal@" + literal.offset(), "reject"));
            }
        }
    }
}
