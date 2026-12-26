package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.ParserRuleContext;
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
        int start = ctx.start.getStartIndex();
        int end = (ctx.stop == null ? ctx.start : ctx.stop).getStopIndex() + 1;
        if (start < 0 || end <= start || end > source.getLength()) return null;
        if (ctx.start.getInputStream().size() != source.getLength()) {
            var text = source.getCharacters();
            int length = end - start;
            start = Character.offsetByCodePoints(text, 0, start);
            end = Character.offsetByCodePoints(text, start, length);
        }
        return source.createSection(start, end - start);
    }

    public static ReLangParser.SourceContext parseAntlr(Source source) {
        var lexer = new ReLangLexer(CharStreams.fromString(source.getCharacters().toString()));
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
                var translated = SyntaxDiagnosticTranslator.translate(msg, sourceSnippet);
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

        var tree = parser.source();
        if (!errors.isEmpty()) {
            throw new ReLangSyntaxException(
                    errors,
                    source.getName(),
                    source.getCharacters().toString()
            );
        }
        return tree;
    }
}
