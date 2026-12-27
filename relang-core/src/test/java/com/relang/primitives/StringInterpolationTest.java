package com.relang.primitives;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Value;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for string interpolation (GitHub Issue #5).
 * Spec: relang-primitives-proposal.md section 3.2
 */
@DisplayName("String interpolation")
public class StringInterpolationTest {

    private Context context;

    @BeforeEach
    void setUp() {
        context = Context.newBuilder().option("engine.WarnInterpreterOnly", "false").build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Nested
    @DisplayName("Basic interpolation")
    class BasicInterpolation {

        @Test
        @DisplayName("interpolate a String variable")
        void testSimpleVariable() {
            var src = """
                let name = "Alice";
                "Hello ${name}";
            """;
            assertEval(src, "Hello Alice");
        }

        @Test
        @DisplayName("interpolate an Int variable")
        void testIntVariable() {
            var src = """
                let age = 30;
                "Age: ${age}";
            """;
            assertEval(src, "Age: 30");
        }

        @Test
        @DisplayName("interpolate multiple variables")
        void testMultipleVariables() {
            var src = """
                let name = "Alice";
                let age = 30;
                "${name} is ${age} years old";
            """;
            assertEval(src, "Alice is 30 years old");
        }

        @Test
        @DisplayName("interpolate expression")
        void testExpression() {
            var src = """
                let x = 10;
                "Result: ${x + 5}";
            """;
            assertEval(src, "Result: 15");
        }

        @Test
        @DisplayName("interpolate Bool value")
        void testBoolInterpolation() {
            var src = """
                let active = true;
                "Active: ${active}";
            """;
            assertEval(src, "Active: true");
        }
    }

    @Nested
    @DisplayName("Edge cases")
    class EdgeCases {

        @Test
        @DisplayName("escaped dollar sign is not interpolated")
        void testEscapedDollar() {
            assertEval("\"Price: \\$100\";", "Price: $100");
        }

        @Test
        @DisplayName("string with no interpolation still works")
        void testNoInterpolation() {
            assertEval("\"Hello world\";", "Hello world");
        }

        @Test
        @DisplayName("empty string still works")
        void testEmptyString() {
            assertEval("\"\";", "");
        }

        @Test
        @DisplayName("interpolation at start of string")
        void testInterpolationAtStart() {
            var src = """
                let x = 42;
                "${x} is the answer";
            """;
            assertEval(src, "42 is the answer");
        }

        @Test
        @DisplayName("interpolation at end of string")
        void testInterpolationAtEnd() {
            var src = """
                let x = 42;
                "The answer is ${x}";
            """;
            assertEval(src, "The answer is 42");
        }

        @Test
        @DisplayName("adjacent interpolations")
        void testAdjacentInterpolations() {
            var src = """
                let a = "Hello";
                let b = "World";
                "${a}${b}";
            """;
            assertEval(src, "HelloWorld");
        }

        @Test
        @DisplayName("interpolation with function call")
        void testFunctionCallInterpolation() {
            var src = """
                fn double(x: Int): Int = x * 2;
                "Double of 5 is ${double(5)}";
            """;
            assertEval(src, "Double of 5 is 10");
        }
    }

    @Test
    void shortNamesUseIdentifierBoundariesAndEscapesStayLiteral() {
        assertEval("let n = 2; let n_3 = 9; \"$n$n_3.$n/\\$n/\\\\$n\"", "29.2/$n/\\2");
        assertEval("let n = 2; \"$n = ${if true { 1 + 1 } else { 0 }}\"", "2 = 2");
    }

    @Test
    void reportsTheFirstOffendingTokenInTheOriginalFile() {
        for (var body : new String[]{"1@", "1+", "1 22", "1 22 @", "", "\\\"x\\\""}) {
            var code = "let n = 2;\r\n\"😀$n ${" + body + "}\"";
            var bad = switch (body) {
                case "1@" -> "@";
                case "1 22", "1 22 @" -> "22";
                case "", "1+" -> "}";
                default -> "\\";
            };
            var column = code.substring(code.indexOf('\n') + 1).indexOf(bad);
            var error = assertThrows(PolyglotException.class, () -> context.eval("relang", code));
            assertTrue(error.getMessage().contains("RL2014"), error.getMessage());
            assertTrue(error.getMessage().contains(":2:" + (column + 1) + "\n"), error.getMessage());
            assertTrue(error.getMessage().contains("  | " + " ".repeat(column) + "^".repeat(bad.length()) + "\n"),
                    error.getMessage());
        }
    }

    @Test
    void rejectsStrayDollarsAndReservedNames() {
        for (var text : new String[]{"$", "$9", "$ x", "$true", "$as"}) {
            var error = assertThrows(PolyglotException.class, () -> context.eval("relang", "\"" + text + "\""));
            assertTrue(error.getMessage().contains("RL2014"), error.getMessage());
        }
    }

    @Test
    void unicodeSeparatorsAreTextButPhysicalLineBreaksAreInvalid() {
        for (var separator : new String[]{"\u2028", "\u0085"}) {
            var code = "\"a" + separator + "😀${1@}\"";
            var error = assertThrows(PolyglotException.class, () -> context.eval("relang", code));
            assertTrue(error.getMessage().contains(":1:9\n"), error.getMessage());
        }
        for (var lineBreak : new String[]{"\r", "\n", "\r\n"}) {
            var code = "\"${1" + lineBreak + "+2}\"";
            assertUnclosed(code, 1);
            assertUnclosed("let t = \"a" + lineBreak + "b\";", 9);
        }
        assertUnclosed("let t = \"unfinished", 9);
    }

    private void assertUnclosed(String code, int column) {
        var failure = assertThrows(PolyglotException.class, () -> context.eval("relang", code));
        var message = failure.getMessage();
        assertTrue(message.contains("error[RL1000]: String is not closed on its line."), message);
        assertTrue(message.contains(":1:" + column + "\n"), message);
        assertTrue(message.contains("use \\n for a line break"), message);
        assertEquals(1, message.lines().filter(line -> line.startsWith("error[")).count());
    }

    @Test
    void lineCommentInsideExpressionDoesNotOpenAnotherBlock() {
        assertEval("\"${1 // { note }\"", "1");
    }

    // --- Helpers ---

    private void assertEval(String source, String expected) {
        Value result = context.eval("relang", source);
        assertEquals(expected, result.asString());
    }
}
