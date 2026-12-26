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
import org.antlr.v4.runtime.tree.Trees;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
                    assertFalse(source.isBlank(), name);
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

    private static ReLangV01Parser parser(String source, List<String> errors) {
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
        return parser;
    }

    private static void checkSyntax(String source, String kind) {
        var errors = new ArrayList<String>();
        var parser = parser(source, errors);
        var tree = kind.equals("statements") ? parser.statements() : parser.program();
        for (var token : Trees.findAllTokenNodes(tree, ReLangV01Parser.INTERPOLATED_STRING)) {
            checkInterpolations(token.getText(), errors);
        }
        assertEquals(!kind.equals("reject"), errors.isEmpty(), () -> source + "\n" + errors);
    }

    // Core §10.2 excludes nested strings. Braces inside a record expression still nest.
    private static final Pattern NAME = Pattern.compile("[a-zA-Z_][a-zA-Z_0-9]*");

    private static void checkInterpolations(String text, List<String> errors) {
        var end = text.length() - 1;
        for (var i = 1; i < end; i++) {
            if (text.charAt(i) == '\\') {
                i++;
            } else if (text.charAt(i) == '$') {
                var name = NAME.matcher(text).region(i + 1, end);
                if (name.lookingAt()) {
                    i = name.end() - 1;
                    continue;
                }
                if (text.charAt(i + 1) != '{') {
                    errors.add("Expected an identifier or expression after $ in " + text);
                    return;
                }
                var start = i + 2;
                var depth = 1;
                for (i = start; i < end; i++) {
                    if (text.charAt(i) == '{') {
                        depth++;
                    } else if (text.charAt(i) == '}' && --depth == 0) {
                        break;
                    }
                }
                if (depth != 0) {
                    errors.add("Unclosed interpolation in " + text);
                    return;
                }
                parser(text.substring(start, i), errors).interpolation();
            }
        }
    }

    private static ReLangV01Parser.StatementsContext statements(String source) {
        var errors = new ArrayList<String>();
        var tree = parser(source, errors).statements();
        assertTrue(errors.isEmpty(), errors::toString);
        return tree;
    }

    @Test
    void distinguishLineBreaksFromPostfixOperations() {
        assertEquals(2, statements("let t = http.get(url)\n(await t)!").statement().size());
        assertEquals(2, statements("let a = f()\n[1].map { it }").statement().size());
        assertEquals(2, statements("let a = 1\n-2").statement().size());
        assertEquals(2, statements("return\nf()").statement().size());
        assertEquals(1, statements("xs\n.map { it + 1 }[0] -\n2").statement().size());
    }

    @Test
    void leaveSingleNameBracesForNameResolution() {
        for (var source : List.of("xs.map { it }", "Point { x }")) {
            var tree = statements(source);
            assertEquals(1, Trees.findAllRuleNodes(tree, ReLangV01Parser.RULE_namedBraces).size());
        }
        var lambda = statements("(xs).map { it }");
        assertEquals(1, Trees.findAllRuleNodes(lambda, ReLangV01Parser.RULE_lambda).size());
    }

    @Test
    void distinguishEmptyBlockFromEmptyMap() {
        var block = statements("match x { _ -> {} }");
        var map = statements("let m: Map<String, Int> = match x { _ -> ({}) }");
        assertEquals(1, Trees.findAllRuleNodes(block, ReLangV01Parser.RULE_block).size());
        assertTrue(Trees.findAllRuleNodes(map, ReLangV01Parser.RULE_block).isEmpty());
    }

    @Test
    void parseEveryInterpolationIncludingNestedBraces() {
        checkSyntax("let s = \"\\$x $name ${Point { x: 1 }.x} ${2 + 3}\"", "statements");
        for (var body : List.of("$", "${}", "${x", "${x y}", "${x} ${1+}")) {
            checkSyntax("fn bad() = \"" + body + "\"", "reject");
        }
    }

    @Test
    void keepPostfixUnwrapInsideAwaitAndTry() {
        for (var source : List.of("try await task!", "await task!", "try await a or b!")) {
            var statement = statements(source).statement(0);
            assertEquals(1, statement.getChildCount(), source);
            var prefix = statement.expr();
            assertEquals(2, prefix.getChildCount(), source);
            assertTrue(prefix.getChild(1) instanceof ReLangV01Parser.ExprContext, source);
        }
        var forced = statements("(try await task)!");
        assertEquals(1, Trees.findAllRuleNodes(forced, ReLangV01Parser.RULE_postfix).stream()
                .filter(node -> node.getText().equals("(tryawaittask)!")).count());
    }

    @Test
    void groupSafeArithmeticLikeStrictArithmetic() {
        for (var operator : List.of("+?", "-?", "*?", "/?", "%?")) {
            assertEquals(1, statements("a " + operator + " b").statement().size(), operator);
        }
        var products = Trees.findAllRuleNodes(statements("a +? b *? c"), ReLangV01Parser.RULE_product);
        assertEquals(List.of("a", "b*?c"), products.stream().map(node -> node.getText()).toList());
        assertEquals(2, statements("let a = 1\n-? b").statement().size());
    }

    @Test
    void separateSafeIndexFromOptionalNavigation() {
        assertEquals(List.of("[i]", "?.name"), suffixes("items[i]?.name"));
        assertEquals(List.of("[i]?"), suffixes("items[i]?"));
        assertEquals(List.of("[1..10]?"), suffixes("items[1..10]?"));
        assertEquals(List.of("[i]?", "?.name"), suffixes("(items[i]?)?.name"));
        assertEquals(List.of("[i]"), suffixes("items[i]??0"));
    }

    private static List<String> suffixes(String source) {
        return Trees.findAllRuleNodes(statements(source), ReLangV01Parser.RULE_suffix).stream()
                .map(suffix -> suffix.getText()).toList();
    }

    @Test
    void parseCollectionAwaitAsMemberCall() {
        for (var source : List.of("tasks.await()", "tasks.await(2) { it.isSucceeded() }",
                "tasks.await { it.isSucceeded() }", "[a, b].await(1)[0]")) {
            var tree = statements(source);
            assertEquals(1, tree.statement().size(), source);
            assertEquals(1, Trees.findAllRuleNodes(tree, ReLangV01Parser.RULE_expr).stream()
                    .filter(node -> node.getText().equals(tree.statement(0).getText())).count(), source);
        }
    }

    @Test
    void rejectRemovedAndUnsupportedForms() {
        for (var body : List.of("data as! User", "compute()?", "a ?+ b", "items?[0]", "data ?as User")) {
            checkSyntax("fn bad() = " + body, "reject");
        }
        checkSyntax("var count = 0\ncount = count + 1", "statements");
    }
}
