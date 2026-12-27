package com.relang.parser;

import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonToken;
import org.antlr.v4.runtime.CommonTokenStream;

import java.util.ArrayList;
import java.util.List;

/** Shared literal decoding. Interpolations retain their checked expression trees. */
public final class Literals {
    private Literals() {}

    public sealed interface Part {}
    public record Text(String value) implements Part {}
    public record Embedded(ReLangParser.ExprContext expression) implements Part {}
    static final class UnclosedInterpolation extends IllegalArgumentException {}

    public static long integer(ReLangParser.ExprIntContext ctx) {
        return Long.parseLong(ctx.getText().replace("_", ""));
    }

    // The grammar separates the sign. Only the minimum Int has an unrepresentable magnitude.
    public static boolean isMinimumInt(ReLangParser.ExprNegateContext ctx) {
        return ctx.expr() instanceof ReLangParser.ExprIntContext n
                && n.getText().replace("_", "").matches("0*9223372036854775808");
    }

    public static long durationMillis(ReLangParser.ExprDurationContext ctx) {
        var text = ctx.DURATION().getText();
        long millis;
        if (text.endsWith("ms")) {
            millis = Long.parseLong(text.substring(0, text.length() - 2));
        } else if (text.endsWith("min")) {
            millis = Math.multiplyExact(Long.parseLong(text.substring(0, text.length() - 3)), 60_000);
        } else if (text.endsWith("h")) {
            millis = Math.multiplyExact(Long.parseLong(text.substring(0, text.length() - 1)), 3_600_000);
        } else if (text.endsWith("s")) {
            millis = Math.multiplyExact(Long.parseLong(text.substring(0, text.length() - 1)), 1_000);
        } else {
            throw new RuntimeException("Invalid duration literal: " + text);
        }
        return millis;
    }

    public static byte[] bytes(ReLangParser.ExprBytesContext ctx) {
        var raw = ctx.BYTES_LITERAL().getText();
        // Strip b" prefix and " suffix
        var inner = raw.substring(2, raw.length() - 1);
        var bytes = new java.io.ByteArrayOutputStream();
        int i = 0;
        while (i < inner.length()) {
            if (inner.charAt(i) == '\\' && i + 1 < inner.length()) {
                if (inner.charAt(i + 1) == 'x' && i + 3 < inner.length()) {
                    var hex = inner.substring(i + 2, i + 4);
                    bytes.write(Integer.parseInt(hex, 16));
                    i += 4;
                } else if (inner.charAt(i + 1) == '\\') {
                    bytes.write('\\');
                    i += 2;
                } else if (inner.charAt(i + 1) == '"') {
                    bytes.write('"');
                    i += 2;
                } else {
                    bytes.write(inner.charAt(i));
                    i++;
                }
            } else {
                bytes.write(inner.charAt(i));
                i++;
            }
        }
        return bytes.toByteArray();
    }

    static List<Part> string(ReLangParser.ExprStringContext ctx) {
        var raw = ctx.STRING().getText();
        var inner = raw.substring(1, raw.length() - 1);
        // Parse interpolation segments
        var segments = new ArrayList<Part>();
        var sb = new StringBuilder();
        int i = 0;
        while (i < inner.length()) {
            char c = inner.charAt(i);
            if (c == '\\' && i + 1 < inner.length()) {
                char next = inner.charAt(i + 1);
                switch (next) {
                    case 'n' -> { sb.append('\n'); i += 2; }
                    case 't' -> { sb.append('\t'); i += 2; }
                    case 'r' -> { sb.append('\r'); i += 2; }
                    case '\\' -> { sb.append('\\'); i += 2; }
                    case '"' -> { sb.append('"'); i += 2; }
                    case '$' -> { sb.append('$'); i += 2; }
                    default -> { sb.append(c); i++; }
                }
            } else if (c == '$' && i + 1 < inner.length() && inner.charAt(i + 1) == '{') {
                // Flush text segment
                if (!sb.isEmpty()) {
                    segments.add(new Text(sb.toString()));
                    sb.setLength(0);
                }
                // Find matching closing brace
                int braceDepth = 1;
                int start = i + 2;
                int j = start;
                while (j < inner.length() && braceDepth > 0) {
                    if (inner.charAt(j) == '{') braceDepth++;
                    else if (inner.charAt(j) == '}') braceDepth--;
                    if (braceDepth > 0) j++;
                }
                if (braceDepth != 0) {
                    throw new UnclosedInterpolation();
                }
                segments.add(new Embedded(interpolation(ctx, inner, start, j)));
                i = j + 1; // skip closing brace
            } else {
                sb.append(c);
                i++;
            }
        }
        // Flush remaining text
        if (!sb.isEmpty()) {
            segments.add(new Text(sb.toString()));
        }

        return List.copyOf(segments);
    }

    private static ReLangParser.ExprContext interpolation(ReLangParser.ExprStringContext string,
                                                           String inner, int start, int end) {
        var text = inner.substring(start, end);
        var lexer = new ReLangLexer(CharStreams.fromString(text));
        lexer.removeErrorListeners();
        var tokens = new CommonTokenStream(lexer);
        var parser = new ReLangParser(tokens);
        parser.removeErrorListeners();
        var expression = parser.expr();
        if (parser.getNumberOfSyntaxErrors() != 0 || parser.getCurrentToken().getType() != ReLangParser.EOF) {
            throw new IllegalArgumentException(text);
        }

        // Embedded token positions are relative to the interpolation. Restore file positions
        // before type checking so diagnostics refer to the original source.
        int offset = string.start.getStartIndex() + 1 + inner.codePointCount(0, start);
        int line = string.start.getLine();
        int column = string.start.getCharPositionInLine() + 1;
        for (int i = 0; i < start; i++) {
            if (inner.charAt(i) == '\n') {
                line++;
                column = 0;
            } else if (!Character.isLowSurrogate(inner.charAt(i))) column++;
        }
        for (var item : tokens.getTokens()) {
            var token = (CommonToken) item;
            token.setText(token.getText());
            token.setStartIndex(token.getStartIndex() + offset);
            token.setStopIndex(token.getStopIndex() + offset);
            if (token.getLine() == 1) token.setCharPositionInLine(token.getCharPositionInLine() + column);
            token.setLine(token.getLine() + line - 1);
        }
        return expression;
    }
}
