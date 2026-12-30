package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.diagnostics.DiagnosticCodes;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.LexerNoViableAltException;
import org.antlr.v4.runtime.NoViableAltException;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.misc.Interval;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;

import java.util.ArrayList;

/** Parses ReLang source and maps ANTLR spans to Truffle source sections. */
public final class ReLangTruffleParser {
    private ReLangTruffleParser() {}

    /** ANTLR indexes Unicode code points. Truffle uses UTF-16 offsets. */
    public static SourceSection section(Source source, ParserRuleContext ctx) {
        if (source == null || ctx == null || ctx.start == null) return null;
        return section(source, ctx.start, ctx.stop == null ? ctx.start : ctx.stop);
    }

    public static SourceSection section(Source source, Token first, Token last) {
        if (source == null) return null;
        int start = first.getStartIndex();
        int end = last.getStopIndex() + 1;
        if (start < 0 || end <= start || end > source.getLength()) return null;
        if (first.getInputStream().size() != source.getLength()) {
            var text = source.getCharacters();
            int length = end - start;
            start = Character.offsetByCodePoints(text, 0, start);
            end = Character.offsetByCodePoints(text, start, length);
        }
        return source.createSection(start, end - start);
    }

    public static ReLangParser.SourceContext parseAntlr(Source source) {
        return parseAntlr(source, null);
    }

    static ReLangParser.SourceContext parseAntlr(Source source, ModuleLinker.Unit unit) {
        var lexer = new ReLangLexer(CharStreams.fromString(source.getCharacters().toString()));
        lexer.module = source.getName().endsWith(".relang");
        var parser = new ReLangParser(new CommonTokenStream(lexer));
        var errors = new ArrayList<SyntaxError>();
        var errorListener = new BaseErrorListener() {
            @Override
            public void syntaxError(
                    Recognizer<?, ?> recognizer,
                    Object offendingSymbol,
                    int line,
                    int charPositionInLine,
                    String msg,
                    RecognitionException e
            ) {
                var sourceSnippet = offendingSymbol instanceof Token token
                        && token.getText() != null
                        && !"<EOF>".equals(token.getText())
                        ? token.getText()
                        : null;
                if (recognizer == parser && offendingSymbol instanceof Token token
                        && parser.unexpectedCatchValue(token)) {
                    // Prediction can split a malformed call into a name and a
                    // parenthesized statement. Keep the error inside that argument.
                    if (parser.getContext() instanceof ReLangParser.ExprParenContext group && !errors.isEmpty()) {
                        var prior = errors.getLast();
                        if (prior.message().equals(ReLangParser.MISSING_SEPARATOR)
                                && prior.line() == group.start.getLine()
                                && prior.column() == group.start.getCharPositionInLine()
                                && group.start.getTokenIndex() > 0
                                && parser.getTokenStream().get(group.start.getTokenIndex() - 1).getType() == ReLangParser.ID) {
                            errors.removeLast();
                        }
                    }
                    msg = ReLangParser.CATCH_RETURN_VALUE;
                }
                if ("catch".equals(sourceSnippet)) {
                    errors.add(new SyntaxError(DiagnosticCodes.SYNTAX_UNEXPECTED_TOKEN, line, charPositionInLine,
                            "'catch' is reserved for failure recovery.", sourceSnippet,
                            "Rename the identifier or use catch after a fallible expression."));
                    return;
                }
                // Recovery can reinterpret a malformed declaration as an expression. Only hint
                // on the first failure, after the parser has consumed a left operand.
                if (errors.isEmpty() && "-".equals(sourceSnippet) && offendingSymbol instanceof Token minus) {
                    var diagnostic = leadingMinusError(parser, minus, e);
                    if (diagnostic != null) {
                        errors.add(diagnostic);
                        return;
                    }
                }
                // The shared source rule includes declarations and statements from both file kinds.
                if (recognizer == parser && sourceSnippet != null && !ReLangParser.CATCH_RETURN_VALUE.equals(msg)
                        && parser.getContext() instanceof ReLangParser.SourceContext tree
                        && parser.isExpectedToken(Token.EOF)) {
                    var expected = "'fn', a statement or end of file";
                    if (lexer.module) {
                        expected = "'import', 'export', 'private', 'const', 'type', 'signal', 'fn' or end of file";
                    } else if (tree.function(0) == null && tree.command(0) == null) {
                        expected = "'type', 'signal', 'fn', a statement or end of file";
                    }
                    errors.add(new SyntaxError(DiagnosticCodes.SYNTAX_UNEXPECTED_TOKEN, line, charPositionInLine,
                            "Unexpected token '" + sourceSnippet + "'; expected " + expected + ".", sourceSnippet,
                            "Check the previous token and delimiters near this position."));
                    return;
                }
                var translated = SyntaxDiagnosticTranslator.translate(msg, sourceSnippet);
                if (e instanceof LexerNoViableAltException failure) {
                    int start = failure.getStartIndex();
                    var input = lexer.getInputStream();
                    sourceSnippet = input.getText(Interval.of(start, start));
                    int next = input.LA(1);
                    if ("\"".equals(sourceSnippet)) {
                        // Recovery would treat the next closing quote as a new opener.
                        if (next == '\r' || next == '\n' || next == Token.EOF) {
                            errors.add(new SyntaxError(DiagnosticCodes.SYNTAX_GENERIC, line, charPositionInLine,
                                    "String is not closed on its line.", sourceSnippet,
                                    "Close the string on this line or use \\n for a line break."));
                        } else {
                            int slash = input.index() - 1;
                            errors.add(new SyntaxError(DiagnosticCodes.SYNTAX_GENERIC, line,
                                    charPositionInLine + slash - start, "Invalid escape in string.",
                                    input.getText(Interval.of(slash, input.index())),
                                    "Use \\\\ for a literal backslash."));
                        }
                        throw new ReLangSyntaxException(errors, source.getName(), source.getCharacters().toString());
                    }
                }
                errors.add(new SyntaxError(
                        translated.code(),
                        line,
                        charPositionInLine,
                        translated.message(),
                        sourceSnippet,
                        translated.help()
                ));
            }
        };

        lexer.removeErrorListeners();
        parser.removeErrorListeners();
        lexer.addErrorListener(errorListener);
        parser.addErrorListener(errorListener);

        if (unit != null) {
            lexer.setLine(unit.firstLine);
            parser.setTokenStream(unit.tokens(lexer, -1));
        }
        var tree = parser.source();
        tree.module = lexer.module;
        if (errors.isEmpty() && unit == null && !tree.directive().isEmpty()) {
            var token = tree.directive(0).start;
            errors.add(new SyntaxError(DiagnosticCodes.SYNTAX_UNEXPECTED_TOKEN, token.getLine(),
                    token.getCharPositionInLine(), "Imports and exports require a linked module.", token.getText()));
        }
        if (errors.isEmpty() && tree.module && !tree.command().isEmpty()) {
            var token = tree.command(0).start;
            errors.add(new SyntaxError(DiagnosticCodes.SYNTAX_UNEXPECTED_TOKEN,
                    token.getLine(), token.getCharPositionInLine(),
                    "A module cannot execute statements at the top level.", token.getText(),
                    "Move executable code into a function and select it as the entry point."));
        }
        if (errors.isEmpty() && !tree.module) {
            // Only modules allow type declarations interleaved with functions.
            int index = 0;
            for (var declaration : tree.typeDecl()) {
                if (tree.getChild(index++) != declaration) {
                    var token = declaration.start;
                    errors.add(new SyntaxError(DiagnosticCodes.SYNTAX_UNEXPECTED_TOKEN,
                            token.getLine(), token.getCharPositionInLine(),
                            "Script type declarations must precede functions and statements.", token.getText()));
                    break;
                }
            }
        }
        if (!errors.isEmpty()) {
            throw new ReLangSyntaxException(
                    errors,
                    source.getName(),
                    source.getCharacters().toString()
            );
        }
        return tree;
    }

    private static SyntaxError leadingMinusError(ReLangParser parser, Token minus, RecognitionException error) {
        var context = error instanceof NoViableAltException failure ? failure.getCtx() : parser.getContext();
        if (!(context instanceof ReLangParser.ExprContext expression)
                || minus.getTokenIndex() <= expression.start.getTokenIndex()) return null;
        var previous = parser.getTokenStream().get(minus.getTokenIndex() - 1);
        if (previous.getLine() >= minus.getLine()) return null;
        var endsOperand = switch (previous.getType()) {
            case ReLangParser.ID, ReLangParser.INT, ReLangParser.FLOAT, ReLangParser.STRING,
                 ReLangParser.BYTES_LITERAL, ReLangParser.DURATION -> true;
            default -> switch (previous.getText()) {
                case "true", "false", "none", "unit", ")", "]", "}", "!" -> true;
                default -> false;
            };
        };
        if (!endsOperand) return null;

        var last = expression.getChild(expression.getChildCount() - 1);
        var code = DiagnosticCodes.SYNTAX_UNEXPECTED_TOKEN;
        var line = minus.getLine();
        var column = minus.getCharPositionInLine();
        if (last instanceof ReLangParser.MatchArmContext arm && arm.matchBody().block() != null) {
            return new SyntaxError(code, line, column, "Expected a comma or closing brace after the match arm.",
                    "-", "Add a comma before the next match arm.");
        }
        var help = "End the previous line with `-` to continue a subtraction.";
        if (last instanceof ReLangParser.MatchArmContext || expression.getParent() instanceof ReLangParser.MatchBodyContext) {
            help += " To start another match arm, add a comma instead.";
        }
        return new SyntaxError(code, line, column, "A minus at the start of a line cannot continue a subtraction.",
                "-", help);
    }
}
