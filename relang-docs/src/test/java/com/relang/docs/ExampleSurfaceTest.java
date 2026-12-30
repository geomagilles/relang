package com.relang.docs;

import com.google.gson.JsonParser;
import com.relang.parser.ReLangLexer;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.Token;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** The published source inventory also includes partial editor snippets and non-executable examples. */
class ExampleSurfaceTest {
    private static final Pattern FENCE = Pattern.compile("(?ms)^\\h*```relang\\h*\\R(.*?)^\\h*```\\h*$");

    @Test
    void examplesAndEditorSnippetsUseOperationHandles() throws IOException {
        var files = System.getProperty("relang.examples").lines().map(Path::of).toList();
        assertTrue(files.stream().anyMatch(p -> p.endsWith("samples/checkpoint_basic.re")));
        assertTrue(files.stream().anyMatch(p -> p.endsWith("examples/quote.re")));
        assertTrue(files.stream().anyMatch(p -> p.endsWith("examples/tutorial-awaitables/price.re")));
        assertTrue(files.stream().anyMatch(p -> p.endsWith("test/identifiers.re")));
        var failures = new ArrayList<String>();
        for (var path : files) {
            var text = Files.readString(path);
            if (path.toString().endsWith(".md")) {
                var blocks = FENCE.matcher(text);
                while (blocks.find()) inspect(path + " block " + blocks.start(), blocks.group(1), failures);
            } else if (path.toString().endsWith(".json") || path.toString().endsWith(".code-snippets")) {
                JsonParser.parseString(text).getAsJsonObject().entrySet().forEach(entry -> {
                    var body = entry.getValue().getAsJsonObject().get("body");
                    var source = body.isJsonArray()
                            ? String.join("\n", body.getAsJsonArray().asList().stream().map(v -> v.getAsString()).toList())
                            : body.getAsString();
                    inspect(path + " " + entry.getKey(), source, failures);
                });
            } else {
                inspect(path.toString(), text, failures);
            }
        }
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }

    private static void inspect(String origin, String source, List<String> failures) {
        var lexer = new ReLangLexer(CharStreams.fromString(source));
        lexer.removeErrorListeners(); // Some examples intentionally demonstrate unrelated lexical errors.
        var tokens = lexer.getAllTokens();
        var functions = new HashSet<String>();
        for (int i = 1; i < tokens.size(); i++) {
            if (tokens.get(i - 1).getText().equals("fn")) functions.add(tokens.get(i).getText());
        }
        // Let the language checker resolve parameters and lexical bindings at each use.
        // Partial editor snippets may not parse, so retain the statement check for those.
        List<TypeError> errors = List.of();
        boolean checked = false;
        if (source.contains("checkpoint") || source.contains("${")) {
            lexer.reset();
            var parser = new ReLangParser(new CommonTokenStream(lexer));
            parser.removeErrorListeners();
            var tree = parser.source();
            if (parser.getNumberOfSyntaxErrors() == 0) {
                errors = new ReLangTypeChecker().check(tree);
                checked = true;
            }
        }
        for (int i = 0; i < tokens.size(); i++) {
            Token token = tokens.get(i);
            var name = token.getText();
            if (token.getType() == ReLangLexer.STRING) {
                // The checker parses embedded expressions and reports their original source columns.
                for (var error : errors) {
                    int offset = error.column() - token.getCharPositionInLine();
                    if (error.line() != token.getLine() || offset <= 0 || offset > token.getStopIndex() - token.getStartIndex()
                            || !error.code().equals("RL2004")) continue;
                    var call = error.sourceSnippet().split("\\(", 2)[0].strip();
                    if (call.equals("pending") || call.equals("resolved")) {
                        failures.add(origin + ":" + token.getLine() + " uses removed form " + call);
                    }
                }
                continue;
            }
            if (i > 0 && tokens.get(i - 1).getText().equals(".")) continue;
            boolean unboundCall = (name.equals("pending") || name.equals("resolved")) && !functions.contains(name)
                    && i + 1 < tokens.size() && tokens.get(i + 1).getText().equals("(");
            boolean manualStop = name.equals("checkpoint")
                    && (i == 0 || tokens.get(i - 1).getLine() < token.getLine()
                        || List.of("{", ";").contains(tokens.get(i - 1).getText()))
                    && (i + 1 == tokens.size() || tokens.get(i + 1).getLine() > token.getLine()
                        || List.of("}", ";").contains(tokens.get(i + 1).getText()))
                    && (!checked || errors.stream().anyMatch(error -> error.line() == token.getLine()
                        && error.column() == token.getCharPositionInLine()
                        && (error.code().equals("RL2002") || error.code().equals("RL2018"))));
            if (unboundCall || manualStop) {
                failures.add(origin + ":" + token.getLine() + " uses removed form " + name);
            }
        }
    }

    @Test
    void scanChecksCallsInsideInterpolationButIgnoresLiteralText() {
        var failures = new ArrayList<String>();
        inspect("valid", """
                fn pending(): Int = 1
                "pending() \\${resolved(2)} ${pending()}"
                """, failures);
        assertTrue(failures.isEmpty(), failures::toString);
        inspect("template", "\"${pending()}\"", failures);
        assertEquals(List.of("template:1 uses removed form pending"), failures);
    }

    @Test
    void checkpointBindingsAreLocalToTheirOwnScope() {
        var failures = new ArrayList<String>();
        inspect("parameter", "fn f(checkpoint: Int): Int = checkpoint", failures);
        inspect("block", "fn f(checkpoint: Int): Int { checkpoint }", failures);
        assertTrue(failures.isEmpty(), failures::toString);
        inspect("siblings", """
                fn a(): Int { let checkpoint = 1; checkpoint }
                fn b(): Int { checkpoint; 2 }
                """, failures);
        assertEquals(List.of("siblings:2 uses removed form checkpoint"), failures);
    }

    @Test
    void scanDistinguishesUserNamesCommentsAndStringsFromRemovedForms() {
        var failures = new ArrayList<String>();
        inspect("valid", """
                fn pending(): Int = 7
                fn resolved(n: Int): Int = n
                let checkpoint = resolved(pending());
                // checkpoint;
                "pending()"
                """, failures);
        assertTrue(failures.isEmpty());
        inspect("invalid", "checkpoint; await pending (); let resolved = 2; resolved (1); checkpoint", failures);
        assertEquals(4, failures.size());
    }
}
