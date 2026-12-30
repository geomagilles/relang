package com.relang.parser;

import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonToken;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.LexerNoViableAltException;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Shared literal decoding. Interpolations retain their checked expression trees. */
public final class Literals {
    private Literals() {}

    public sealed interface Part {}
    public record Text(String value) implements Part {}
    public record Embedded(ReLangParser.ExprContext expression) implements Part {}

    static final class InterpolationError extends RuntimeException {
        final TypeError problem;

        InterpolationError(TypeError problem) {
            super(problem.message());
            this.problem = problem;
        }
    }

    /** Advance through the raw token once, before escape decoding changes its length. */
    private static final class StringPosition {
        private final Token token;
        private final String raw;
        private int index;
        private int points;

        StringPosition(Token token) {
            this.token = token;
            raw = token.getText();
        }

        void advanceTo(int target) {
            points += raw.codePointCount(index, target);
            index = target;
        }

        InterpolationError error(int target, String snippet, TypeDiagnostics.Spec diagnostic) {
            advanceTo(target);
            return new InterpolationError(new TypeError(diagnostic.code(), token.getLine(),
                    token.getCharPositionInLine() + points, diagnostic.message(), snippet, diagnostic.help()));
        }
    }

    /** Literal keys never evaluate expressions. Equality is on decoded keys, not token spellings. */
    public static Object objectKey(ReLangParser.ObjectKeyContext key) {
        var text = canonicalKey(key);
        return key.INT() == null ? text : new BigInteger(text);
    }

    /** Duplicate checking precedes numeric admission. Normalize decimal spelling
     * without allocating a BigInteger before the input byte limit is checked. */
    static String canonicalKey(ReLangParser.ObjectKeyContext key) {
        if (key.INT() != null) {
            var digits = key.INT().getText().replace("_", "");
            int first = 0;
            while (first < digits.length() && digits.charAt(first) == '0') first++;
            if (first == digits.length()) return "0";
            return ("-".equals(key.start.getText()) ? "-" : "") + digits.substring(first);
        }
        var decoded = new StringBuilder();
        var position = new StringPosition(key.start);
        scan(position, part -> decoded.append(part.value()), (text, start, braced) -> {
            throw position.error(start, "$", TypeDiagnostics.collection("Object keys cannot contain interpolation",
                    "Escape the dollar sign or use put with a computed key."));
        });
        return decoded.toString();
    }

    public static Object integer(ReLangParser.ExprIntContext ctx) {
        return com.relang.nodes.WideInt.compact(new BigInteger(ctx.getText().replace("_", "")));
    }

    /** A guarded negation is an operation on the positive literal, never part of its spelling. */
    public static boolean hasStrictMinus(org.antlr.v4.runtime.ParserRuleContext literal) {
        return literal.getParent() instanceof ReLangParser.ExprNegateContext negate
                && "-".equals(negate.start.getText());
    }

    public static long durationMillis(ReLangParser.ExprDurationContext ctx) {
        var text = ctx.DURATION().getText().replace("_", "");
        var end = 0;
        while (Character.isDigit(text.charAt(end))) end++;
        // Every unit is at least one millisecond. Bound decimal parsing even for a
        // very long token with leading zeros before scaling the signed value.
        int first = 0;
        while (first < end - 1 && text.charAt(first) == '0') first++;
        if (end - first > 19) throw new ArithmeticException("Duration literal out of range");
        var magnitude = new BigInteger(text.substring(first, end));
        var signed = hasStrictMinus(ctx) ? magnitude.negate() : magnitude;
        var scale = switch (text.substring(end)) {
            case "ms" -> 1;
            case "s" -> 1_000;
            case "m", "min" -> 60_000;
            case "h" -> 3_600_000;
            default -> throw new IllegalArgumentException("Invalid duration literal: " + text);
        };
        return signed.multiply(BigInteger.valueOf(scale)).longValueExact();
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
        return string(ctx, null);
    }

    static List<Part> string(ReLangParser.ExprStringContext ctx, ModuleLinker.Unit unit) {
        var position = new StringPosition(ctx.start);
        var segments = new ArrayList<Part>();
        scan(position, segments::add, (text, start, braced) ->
                segments.add(new Embedded(interpolation(position, text, start, braced, unit))));
        return List.copyOf(segments);
    }

    /** Source offsets are in code points, as in the outer lexer. No module linking is needed. */
    public record Interpolation(String text, int start) {}

    public static List<Interpolation> bracedInterpolations(Token token) {
        var position = new StringPosition(token);
        var expressions = new ArrayList<Interpolation>();
        scan(position, ignored -> {}, (text, start, braced) -> {
            if (braced) {
                position.advanceTo(start);
                expressions.add(new Interpolation(text, token.getStartIndex() + position.points));
            }
        });
        return expressions;
    }

    private interface ExpressionSink {
        void accept(String text, int start, boolean braced);
    }

    private static void scan(StringPosition position, Consumer<Text> literal, ExpressionSink expression) {
        var raw = position.raw;
        var inner = raw.substring(1, raw.length() - 1);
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
            } else if (c == '$') {
                if (!sb.isEmpty()) {
                    literal.accept(new Text(sb.toString()));
                    sb.setLength(0);
                }
                var start = i + 1;
                var end = start;
                var braced = start < inner.length() && inner.charAt(start) == '{';
                if (braced) {
                    start++;
                    end = start;
                    var depth = 1;
                    boolean comment = false;
                    while (end < inner.length()) {
                        var ch = inner.charAt(end);
                        // The closing delimiter is outside the embedded lexer input.
                        if (inner.startsWith("//", end)) comment = true;
                        if (!comment && ch == '{') depth++;
                        if (ch == '}' && --depth == 0) break;
                        end++;
                    }
                    if (depth != 0) {
                        throw position.error(i + 1, "${", TypeDiagnostics.unclosedInterpolation());
                    }
                    i = end + 1;
                } else {
                    if (start == inner.length() || !identifierStart(inner.charAt(start))) {
                        throw position.error(i + 1, "$", TypeDiagnostics.strayDollar());
                    }
                    while (end < inner.length() && identifierPart(inner.charAt(end))) end++;
                    i = end;
                }
                expression.accept(inner.substring(start, end), start + 1, braced);
            } else {
                sb.append(c);
                i++;
            }
        }
        // Flush remaining text
        if (!sb.isEmpty()) {
            literal.accept(new Text(sb.toString()));
        }
    }

    private static boolean identifierStart(char c) {
        return c == '_' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    private static boolean identifierPart(char c) {
        return identifierStart(c) || c >= '0' && c <= '9';
    }

    private static ReLangParser.ExprContext interpolation(StringPosition position, String text,
                                                         int start, boolean braced, ModuleLinker.Unit unit) {
        position.advanceTo(start);
        var lexer = new ReLangLexer(CharStreams.fromString(text));
        var tokens = new CommonTokenStream(lexer);
        var parser = new ReLangParser(tokens);
        // A lookahead can discover a later lexer error before the parser rejects a token.
        var errors = new BaseErrorListener() {
            int first = Integer.MAX_VALUE;
            String snippet;

            @Override
            public void syntaxError(Recognizer<?, ?> recognizer, Object symbol, int line, int column,
                                    String message, RecognitionException cause) {
                var index = cause instanceof LexerNoViableAltException bad
                        ? bad.getStartIndex() : ((Token) symbol).getStartIndex();
                if (index >= first) return;
                first = index;
                var offset = text.offsetByCodePoints(0, index);
                snippet = symbol instanceof Token t && t.getType() != Token.EOF ? t.getText()
                        : offset == text.length() ? "}" : Character.toString(text.codePointAt(offset));
            }
        };
        lexer.removeErrorListeners();
        lexer.addErrorListener(errors);
        parser.removeErrorListeners();
        parser.addErrorListener(errors);
        if (unit != null) {
            lexer.module = true;
            tokens = unit.tokens(lexer, position.token.getStartIndex() + position.points);
            parser.setTokenStream(tokens);
        }
        if (!braced && tokens.LA(1) != ReLangLexer.ID) {
            throw position.error(start, text, TypeDiagnostics.invalidInterpolationExpression(text));
        }
        var expression = parser.interpolation().expr();
        if (errors.snippet != null) {
            throw position.error(start + text.offsetByCodePoints(0, errors.first), errors.snippet,
                    TypeDiagnostics.invalidInterpolationExpression(text));
        }

        // ANTLR token indices and columns count code points in the original file.
        var offset = position.token.getStartIndex() + position.points;
        var column = position.token.getCharPositionInLine() + position.points;
        for (var item : tokens.getTokens()) {
            var token = (CommonToken) item;
            token.setText(token.getText());
            token.setStartIndex(token.getStartIndex() + offset);
            token.setStopIndex(token.getStopIndex() + offset);
            token.setCharPositionInLine(token.getCharPositionInLine() + column);
            token.setLine(position.token.getLine());
        }
        if (unit != null) unit.visit(expression);
        return expression;
    }
}
