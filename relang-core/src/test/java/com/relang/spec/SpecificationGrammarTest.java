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

    // Core §10.2 excludes nested strings. Braces inside a trailing lambda still nest.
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
    void rejectParentDeclarationsAndAllowSealedAsAnIdentifier() {
        checkSyntax("sealed type S = A | B", "reject");
        checkSyntax("type A : S { x: Int }", "reject");
        checkSyntax("fn keep(sealed: Int) = sealed", "program");
    }

    @Test
    void parseConstructorsAsCallsAndSingleNameBracesAsLambdas() {
        assertEquals(List.of("(x)"), suffixes("Point(x)"));
        assertEquals(List.of(".Point", "(x,y:2)"), suffixes("geometry.Point(x, y: 2)"));
        assertEquals(List.of("()"), suffixes("Marker()"));
        for (var source : List.of("xs.map { it }", "(xs).map { it }", "Point { x }")) {
            var tree = statements(source);
            assertEquals(1, Trees.findAllRuleNodes(tree, ReLangV01Parser.RULE_lambda).size(), source);
        }
        var binding = statements("let { x } = Point(x: 1)").statement(0).binding();
        assertEquals("{x}", binding.getText());
        for (var old : List.of("let Point { x } = p", "var Point { x } = p",
                "for Point { x } in ps { x }", "let (Geo.Point { x } & n) = pair")) {
            checkSyntax("fn bad() { " + old + " }", "reject");
        }
        checkSyntax("fn bad() = Point { x: 1 }", "reject");
        checkSyntax("fn bad() = Point { x, y }", "reject");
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
        checkSyntax("let s = \"\\$x $name ${Point(x: 1).x} ${xs.map { it }} ${2 + 3}\"", "statements");
        for (var body : List.of("$", "${}", "${x", "${x y}", "${x} ${1+}")) {
            checkSyntax("fn bad() = \"" + body + "\"", "reject");
        }
    }

    @Test
    void parseFallibleTypesAndOptionalResults() {
        for (var type : List.of("!T?", "!*T", "*!T", "!(A & B)", "!A & B", "[!T]", "![T]", "T? | Failure")) {
            var binding = statements("let x: " + type + " = value").statement(0);
            assertEquals(type.replace(" ", ""), binding.typeRef().getText());
        }
        var product = statements("let x: !A & B = value").statement(0).typeRef().productType(0);
        assertEquals("!A", product.typeAtom(0).getText());
        checkSyntax("fn name(t: *(User?)): !String = (await t catch return)!.name", "program");
        checkSyntax("fn wrong(): User! = value", "reject");
    }

    @Test
    void keepCatchOutsideAwaitAndPostfixUnwrap() {
        var expr = statements("await a or b! catch return").statement(0).expr();
        assertEquals("aorb!", expr.prefixExpr().prefixExpr().coalesce().getText());
        assertEquals("return", expr.catchClause(0).RETURN().getText());
        assertEquals(List.of("!"), suffixes("await task!"));
        var forced = statements("(await task catch return)!");
        assertTrue(Trees.findAllRuleNodes(forced, ReLangV01Parser.RULE_postfix).stream()
                .anyMatch(node -> node.getText().equals("(awaittaskcatchreturn)!")));
        var coalesce = statements("a ?? b and c catch fallback").statement(0).expr().prefixExpr().coalesce();
        assertEquals("bandc", coalesce.coalesce().getText());
    }

    @Test
    void groupWaitWithCoordinationBeforePropagation() {
        var race = statements("wait a or b and c catch return").statement(0).expr();
        assertEquals("wait", race.prefixExpr().WAIT().getText());
        assertEquals("aorbandc", race.prefixExpr().prefixExpr().coalesce().getText());
        assertEquals("return", race.catchClause(0).RETURN().getText());

        var nested = statements("await wait tasks.earliest(2) { not it.isResolved() } catch return")
                .statement(0).expr();
        assertEquals("await", nested.prefixExpr().AWAIT().getText());
        assertEquals("wait", nested.prefixExpr().prefixExpr().WAIT().getText());
        assertEquals("tasks.earliest(2){notit.isResolved()}",
                nested.prefixExpr().prefixExpr().prefixExpr().coalesce().getText());
        assertEquals("catchreturn", nested.catchClause(0).getText());
        assertEquals(1, statements("await (wait race) catch return").statement().size());
        for (var body : List.of("task.wait()", "task?.wait()", "try wait task", "wait task catch return value")) {
            checkSyntax("fn bad() { " + body + " }", "reject");
        }
    }

    @Test
    void parseCatchAsOneExpressionWithOrderedAlternatives() {
        for (var fallback : List.of("return", "default", "none", "guest()", "{ f -> recover(f) }",
                "{ f -> return booking.compensate(f) }", "{ \"error\": true }")) {
            var tree = statements("let profile = await fetch() catch " + fallback);
            assertEquals(1, tree.statement().size(), fallback);
            assertEquals(1, tree.statement(0).expr().catchClause().size(), fallback);
        }
        var chain = statements("await a\n catch await b\n catch { f -> log(f) backup() } catch return");
        assertEquals(1, chain.statement().size());
        var clauses = chain.statement(0).expr().catchClause();
        assertEquals(3, clauses.size());
        assertEquals("awaitb", clauses.getFirst().prefixExpr().getText());
        assertEquals("f", clauses.get(1).handler().ID().getText());
        assertEquals(2, clauses.get(1).handler().statement().size());
        assertEquals("return", clauses.getLast().RETURN().getText());
        assertEquals(2, statements("let x = fetch() catch return\nuse(x)").statement().size());
        checkSyntax("fn try(default: Int) = default", "program");
        for (var body : List.of("let x = try await task", "let x = try load()", "let x = fetch() catch return default",
                "fetch() catch { a, b -> a }", "fetch() catch { f -> }", "fetch() catch")) {
            checkSyntax("fn bad() { " + body + " }", "reject");
        }
    }

    @Test
    void distinguishOptionalSuccessFromAFallbackWithinCatch() {
        var fallbackOnly = statements("findName() catch backupName() ?? guest()").statement(0).expr();
        assertEquals("backupName()??guest()", fallbackOnly.catchClause(0).prefixExpr().coalesce().getText());
        var either = statements("(findName() catch backupName()) ?? guest()").statement(0).expr();
        assertTrue(either.catchClause().isEmpty());
        assertEquals("guest()", either.prefixExpr().coalesce().coalesce().getText());
    }

    @Test
    void preserveCompositeBoundariesAndCompensationSequence() {
        var flat = statements("a or b or c").statement(0).expr().prefixExpr().coalesce().disjunction();
        var nested = statements("(a or b) or c").statement(0).expr().prefixExpr().coalesce().disjunction();
        assertEquals(3, flat.conjunction().size());
        assertEquals(2, nested.conjunction().size());
        assertEquals(2, Trees.findAllRuleNodes(nested, ReLangV01Parser.RULE_disjunction).size());
        var registration = statements("await book().compensateWith { undo(it.id) } catch return");
        assertEquals(1, registration.statement().size());
        assertEquals(1, Trees.findAllRuleNodes(registration.statement(0).expr().prefixExpr(),
                ReLangV01Parser.RULE_lambda).size());
        var sequence = statements("payment.compensate()\n(shipment and insurance).compensate()");
        assertEquals(2, sequence.statement().size());
        assertEquals("(shipmentandinsurance).compensate()", sequence.statement(1).getText());
        assertEquals(1, statements("[a, b and c].compensate(f)").statement().size());
    }

    @Test
    void groupSafeArithmeticLikeStrictArithmetic() {
        for (var operator : List.of("+?", "-?", "*?", "/?", "%?")) {
            assertEquals(1, statements("a " + operator + " b").statement().size(), operator);
        }
        var products = Trees.findAllRuleNodes(statements("a +? b *? c"), ReLangV01Parser.RULE_product);
        assertEquals(List.of("a", "b*?c"), products.stream().map(node -> node.getText()).toList());
        assertEquals(2, statements("let a = 1\n-? b").statement().size());
        assertEquals(3, statements("let due = price\n-? discount()\nreturn due").statement().size());
        assertEquals(2, statements("let due = price -?\ndiscount()\nreturn due").statement().size());
    }

    @Test
    void groupNavigationStepsInSourceOrder() {
        assertEquals(List.of("[i]", "?.name"), suffixes("items[i]?.name"));
        assertEquals(List.of("?[i]", "?.name"), suffixes("items?[i]?.name"));
        assertEquals(List.of("?[i]", "?[j]"), suffixes("matrix?[i]?[j]"));
        assertEquals(List.of("?[key]"), suffixes("prices?[key] ?? 0"));
        for (var slice : List.of("?[1..10]", "?[1..=10]", "?[..3]", "?[2..]")) {
            assertEquals(List.of(slice), suffixes("items" + slice));
        }
        assertEquals(List.of("[i]"), suffixes("items[i]??0"));
    }

    private static List<String> suffixes(String source) {
        return Trees.findAllRuleNodes(statements(source), ReLangV01Parser.RULE_suffix).stream()
                .map(suffix -> suffix.getText()).toList();
    }

    @Test
    void parseSelectionBeforeAwaitAndCatch() {
        for (var source : List.of("await tasks", "await tasks.earliest()", "tasks.earliest(2)",
                "tasks.earliest { it.hasSucceeded() }", "(wait race catch return) == deadline",
                "tasks.earliest(2) { it.hasSucceeded() } or timer(24h)")) {
            assertEquals(1, statements(source).statement().size(), source);
        }
        var tree = statements("await tasks.earliest(2) { it.hasSucceeded() } catch return");
        assertEquals(1, tree.statement().size());
        var expression = tree.statement(0).expr();
        assertEquals("awaittasks.earliest(2){it.hasSucceeded()}", expression.prefixExpr().getText());
        assertEquals("catchreturn", expression.catchClause(0).getText());
    }

    @Test
    void applyDispatchLimitBeforeSelectionAndAwait() {
        var chain = statements("""
                await customers.map { fetchInvoices(it.id) }
                    .concurrency(3)
                    .earliest(5) catch return
                """);
        assertEquals(1, chain.statement().size());
        var expression = chain.statement(0).expr();
        assertEquals("customers.map{fetchInvoices(it.id)}.concurrency(3).earliest(5)",
                expression.prefixExpr().prefixExpr().coalesce().getText());
        assertEquals("catchreturn", expression.catchClause(0).getText());
        assertEquals(List.of(".concurrency", "(3)"), suffixes("[a or b, c or d, e or f].concurrency(3)"));
    }

    @Test
    void parseResultAndSourceTypeArguments() {
        checkSyntax("""
                fn race(a: Awaitable<A, *A>, b: Awaitable<B, *B>,
                        c: Awaitable<C, *C>, d: Awaitable<D, *D>):
                        Awaitable<A | (B & (C | D)), *A | *(B & (C | D))> {
                    return a or (b and (c or d))
                }
                """, "program");
        checkSyntax("""
                fn inspect(tasks: [*Review]): ![!Review]? {
                    let selection: Awaitable<[!Review]?, [*Review]?> = tasks.earliest(2)
                    let handles: ![*Review]? = wait selection
                    return await handles
                }
                """, "program");
        for (var type : List.of("Awaitable", "Awaitable<T>", "Awaitable<T, S, U>")) {
            checkSyntax("fn bad(x: " + type + ") = x", "reject");
        }
    }

    @Test
    void rejectFormerCollectionAwait() {
        for (var source : List.of("tasks.await()", "tasks.await(2)", "tasks.await(2) { it.hasSucceeded() }",
                "tasks.await { it.hasSucceeded() }", "[a, b].await(1)[0]", "tasks?.await(1)")) {
            checkSyntax("fn bad() = " + source, "reject");
        }
    }

    @Test
    void rejectRemovedAndUnsupportedForms() {
        for (var body : List.of("data as! User", "compute()?", "a ?+ b", "items[0]?", "items? [0]",
                "items\n?[0]", "data ?as User")) {
            checkSyntax("fn bad() = " + body, "reject");
        }
        checkSyntax("var count = 0\ncount = count + 1", "statements");
    }
}
