package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StatementBoundaryTypingTest {
    private static Source source(String program) {
        return Source.newBuilder("relang", program, "statement.re").build();
    }

    private static void commands(int count, String program) {
        assertEquals(count, ReLangTruffleParser.parseAntlr(source(program)).command().size(), program);
    }

    private static String inferred(String block) {
        return ReLangTypeChecker.parseAndCheck(source("fn f() { " + block + " }"))
                .functions().get("f").returnType().displayName();
    }

    private static void rejects(String code, String program) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> ReLangTypeChecker.parseAndCheck(source(program)));
        assertEquals(code, failure.getErrors().getFirst().code(), program);
    }

    @Test
    void separateConsecutiveStatementsInScriptsAndBlocks() {
        for (var first : List.of("let x = 1", "x = 2", "foo()", "await timer(0ms)", "return 3",
                "if true { 1 }", "if false { 1 } else { 2 }", "while false {}", "for n in [1] {}")) {
            for (var template : List.of("%s", "fn f() { %s }", "while true { %s }")) {
                var invalid = template.formatted(first + " next()");
                var failure = assertThrows(ReLangSyntaxException.class,
                        () -> ReLangTruffleParser.parseAntlr(source(invalid)), invalid);
                var error = failure.getErrors().getFirst();
                assertEquals("RL1002", error.code(), invalid);
                assertEquals(invalid.indexOf("next"), error.column(), invalid);
                for (var separator : List.of(";", "\n", " // comment\r\n")) {
                    ReLangTruffleParser.parseAntlr(source(template.formatted(first + separator + "next();")));
                }
            }
        }
        commands(2, "1 fn f() { 1 } f()");
        commands(2, "1; -2");
        commands(1, "1 -2");
    }

    @Test
    void parseLongestExpressionAcrossLines() {
        commands(2, "3\n-2");
        commands(2, "3 // comment\r\n- 2");
        commands(1, "3 -\n2");
        commands(1, "3\n+ 2");
        commands(1, "f (\n1)");
        commands(2, "f\n(1)");
        commands(2, "x.method\n(1)");
        commands(1, "x\n.method()");
        commands(1, "if true { 1 } else { 2 } - 3");
        commands(1, "if true { [1] } else { [2] }\n.any { it == 1 }");
        commands(1, "for i in [1,2] { i }");
        commands(1, "for i in xs { i }");
    }

    @Test
    void leadingMinusHintAppliesOnlyToInterruptedSubtraction() {
        var hint = "End the previous line with `-` to continue a subtraction.";
        for (var program : List.of(
                "let z = (1\n-2); z", "[1\n-2]", "g(5 // comment\r\n  -2)",
                "type P { n: Int } let p = P { n: 5\n -2 }; p.n",
                "[1].any { it\n -1 == 0 }", "g(f(5)\n-2)", "[(5.0)\n-2.0]")) {
            var failure = assertThrows(ReLangSyntaxException.class,
                    () -> ReLangTruffleParser.parseAntlr(source(program)));
            var first = failure.getErrors().getFirst();
            assertEquals("RL1001", first.code());
            assertEquals("-", first.sourceSnippet());
            assertEquals(2, first.line());
            assertEquals(hint, first.help(), program);
        }
        for (var program : List.of(
                "let\n-2", "fn f(n: Int\n-2) = n", "(1 -)", "[1\n, -]",
                "let a = 5; let z = a.\n -2; z", "let p = P { n: a.\n-2 }")) {
            var failure = assertThrows(ReLangSyntaxException.class,
                    () -> ReLangTruffleParser.parseAntlr(source(program)));
            assertTrue(failure.getErrors().stream().noneMatch(error -> hint.equals(error.help())), program);
        }
    }

    @Test
    void negativeMatchArmNeedsACommaAfterEitherBodyForm() {
        for (var body : List.of("{ 2 }", "2")) {
            var prefix = "match 1 { 1 -> " + body;
            var suffix = "\n-1 -> 3, _ -> 4 }";
            var failure = assertThrows(ReLangSyntaxException.class,
                    () -> ReLangTruffleParser.parseAntlr(source(prefix + suffix)));
            var first = failure.getErrors().getFirst();
            assertEquals("RL1001", first.code());
            assertTrue(first.help().contains("comma"), first::help);
            if (body.startsWith("{")) assertFalse(first.help().contains("subtraction"));
            commands(1, prefix + "," + suffix);
        }
        commands(1, "match 1 { 1 -> 2 -\n1, _ -> 4 }");
    }

    @Test
    void trailingMinusAndUnaryMinusStillParseInFieldsAndPredicates() {
        commands(1, "type P { n: Int } let p = P { n: 5 -\n2 }");
        commands(1, "[1].any { it -\n1 == 0 }");
        commands(1, "type P { n: Int } let p = P { n:\n-2 }");
        commands(1, "[1].any {\n-1 == it }");
    }

    @Test
    void bareReturnNeverConsumesTheNextLine() {
        assertEquals("Unit", inferred("return"));
        assertEquals("Unit", inferred("return; 42"));
        assertEquals("Unit", inferred("return // value on next line\n42"));
        assertEquals("Int", inferred("return 3 -\n2"));
        assertEquals("Int", inferred("return (\n2)"));
        rejects("RL2001", "fn f(): Int { return }");
        assertThrows(ReLangSyntaxException.class, () -> inferred("return if true { 1 }"));
        assertEquals("Unit", inferred("return\nif true { 1 }"));
        assertEquals("Int", inferred("return if true { 1 } else { 2 }"));
    }

    @Test
    void bareReturnsContributeUnitAlongsideValueExits() {
        for (var body : List.of("if b { return }; 1", "if b { return 1 }; return")) {
            var source = "fn f(b: Bool) { " + body + " } ";
            rejects("RL2001", source + "fn g(): Int = f(true)");
            rejects("RL2001", source + "fn g(): Unit = f(false)");
            assertDoesNotThrow(() -> ReLangTypeChecker.parseAndCheck(source(source + "fn g(): Int | Unit = f(true)")));
        }
    }

    @Test
    void onlyExpressionsSupplyABlockResult() {
        for (var body : List.of("let n = 7", "var n = 1; n = 7", "if true { 7 }", "if false { 7 }")) {
            assertEquals("Unit", inferred(body), body);
            var failure = assertThrows(ReLangTypeCheckException.class,
                    () -> ReLangTypeChecker.parseAndCheck(source("fn f(): Int { " + body + " }")));
            assertEquals("Unit", failure.getErrors().getFirst().actual(), body);
        }
        assertEquals("Int", inferred("let n = 7; n"));
        assertEquals("Int", inferred("if true { 7 } else { 9 }"));
        assertEquals("Int", inferred("if true { return 7 }"));
        assertThrows(ReLangSyntaxException.class,
                () -> ReLangTypeChecker.parseAndCheck(source("let n = if true { 7 }")));
    }

    @Test
    void listLoopBindsAnImmutableElementAndRestoresTheOuterScope() {
        assertEquals("Int", inferred("let n = 1; for n in [true] { if n { continue } }; n"));
        assertEquals("Unit", inferred("let xs: [Int] = []; for n in xs { n + 1 }"));
        rejects("RL2026", "for n in [1] { n = 2 }");
        rejects("RL2001", "for n in 3 { n }");
        rejects("RL2001", "for n in [] { n }");
        rejects("RL2018", "for n in [1] { n }; n");
    }

    @Test
    void emptyListLoopNeedsElementTypeEvenThroughAnAliasOrFunction() {
        rejects("RL2001", "let xs = []; for n in xs { n }");
        rejects("RL2001", "fn empty() = []; for n in empty() { n }");
        assertDoesNotThrow(() -> ReLangTypeChecker.parseAndCheck(
                source("fn empty(): [Int] = []; for n in empty() { n + 1 }")));
        assertEquals("Unit", inferred("for n in [await request(\"echo\", 1, 1, 1h)] { let x: Int = n }"));
        assertEquals("Int", inferred("for n in (if true { return 7 } else { [] }) { n }"));
    }

    @Test
    void untypedNestedListDiagnosticExplainsTheMissingElementType() {
        var failure = assertThrows(ReLangTypeCheckException.class,
                () -> ReLangTypeChecker.parseAndCheck(source("for r in [[1], []] { r }")));
        var error = failure.getErrors().getFirst();
        assertEquals("RL2001", error.code());
        assertEquals("Cannot infer the element type for this loop because an empty list has no known element type",
                error.message());
        assertEquals("Declare the list before the loop with an explicit type such as `[Int]` or `[[Int]]`.", error.help());
        assertEquals("Unit", inferred("let rows: [[Int]] = [[1], []]; for r in rows { r }"));
    }

    @Test
    void checkedListProjectionsCanBeConvertedThroughCallsAndBindings() {
        for (var program : List.of(
                "fn xs(): [Int] = [1]; for n in xs() { n as Float }",
                "for xs in [[1], [2]] { for n in xs { n as Float } }",
                "type B { n: Int } for b in [B { n: 1 }] { b.n as Float }",
                "fn xs(): [Int] = [await request(\"echo\", 1, 1, 1h)]; for n in xs() { n as Float }",
                "let rows: [[Int]] = [[await request(\"echo\", 1, 1, 1h)]]; for xs in rows { for n in xs { n as Float } }",
                "type B { n: Int } for b in [B { n: await request(\"echo\", 1, 1, 1h) }] { b.n as Float }")) {
            assertDoesNotThrow(() -> ReLangTypeChecker.parseAndCheck(source(program)));
        }
        rejects("RL2022", "for n in [await request(\"echo\", 1, 1, 1h)] { n as Float }");
    }

    @Test
    void checkedFieldAndListProjectionsCanBeConvertedInOrder() {
        for (var program : List.of(
                "type A { n: Int } type B { a: A } let b = B { a: A { n: 1 } }; b.a.n as Float",
                "type B { n: Int } [B { n: 1 }].any { b -> b.n as Float > 0.5 }",
                "type B { xs: [Int] } let b = B { xs: [1] }; for n in b.xs { n as Float }",
                "fn xs(): [[Int]] = []; for row in xs() { for n in row { n as Float } }",
                "type B { xs: [Int] } for b in [B { xs: [1] }] { for n in b.xs { n as Float } }",
                "type B { xs: [Int] } let b = B { xs: [await request(\"echo\", 1, 1, 1h)] }; for n in b.xs { n as Float }",
                "type B { xs: [Int] } for b in [B { xs: [await request(\"echo\", 1, 1, 1h)] }] { for n in b.xs { n as Float } }")) {
            assertDoesNotThrow(() -> ReLangTypeChecker.parseAndCheck(source(program)));
        }
    }

    @Test
    void collectionPredicateCannotEscapeIntoOuterLoop() {
        for (var exit : List.of("break", "continue")) {
            rejects("RL2017", "for n in [1] { [1].any { if true { " + exit + " } else { false } } }");
            assertEquals("Bool", inferred("[1].any { if true { for n in [1] { " + exit + " }; true } else { false } }"));
        }
    }
}
