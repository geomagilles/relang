package com.relang.spec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.regex.Pattern;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

/** Syntax checks for the v0.1 draft, independent of the production parser. */
class SpecificationGrammarTest {
    private static final Pattern EXAMPLE = Pattern.compile(
            "(?ms)^```relang (program|statements|reject)\\R(.*?)^```\\h*$");

    @TestFactory
    List<DynamicTest> specificationExamples() throws IOException {
        var tests = new ArrayList<DynamicTest>();
        var required = new HashSet<>(List.of("relang-spec-v0.1-canonique.md", "relang-failures-proposal.md"));
        try (var files = Files.newDirectoryStream(Path.of("../specs/v0.1"), "*.md")) {
            for (var file : files) {
                var document = Files.readString(file);
                var examples = EXAMPLE.matcher(document);
                while (examples.find()) {
                    var kind = examples.group(1);
                    var source = examples.group(2);
                    var line = document.substring(0, examples.start(2)).lines().count() + 1;
                    var name = file.getFileName() + ":" + line + " " + kind;
                    assertTrue(!source.isBlank(), name);
                    tests.add(dynamicTest(name, () -> checkSyntax(source, kind)));
                    if (kind.equals("program")) {
                        required.remove(file.getFileName().toString());
                    }
                }
            }
        }
        assertTrue(required.isEmpty(), () -> "Missing normative program examples in " + required);
        return tests;
    }

    private static void checkSyntax(String source, String kind) {
        var errors = new ArrayList<String>();
        var diagnostics = new BaseErrorListener() {
            @Override
            public void syntaxError(Recognizer<?, ?> recognizer, Object symbol, int line, int column,
                                    String message, RecognitionException cause) {
                errors.add(line + ":" + column + " " + message);
            }
        };
        var lexer = new ReLangV01Lexer(CharStreams.fromString(source));
        lexer.removeErrorListeners();
        lexer.addErrorListener(diagnostics);
        var parser = new ReLangV01Parser(new CommonTokenStream(lexer));
        parser.removeErrorListeners();
        parser.addErrorListener(diagnostics);
        if (kind.equals("statements")) {
            parser.statements();
        } else {
            parser.program();
        }
        assertEquals(!kind.equals("reject"), errors.isEmpty(), () -> source + "\n" + errors);
    }
}
