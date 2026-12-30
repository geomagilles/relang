package com.relang.primitives;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.Value;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for Float primitive type (spec section 2.2).
 * Float is an IEEE 754 64-bit double. Arithmetic requires operands of the same type.
 */
@DisplayName("Float primitive")
public class FloatPrimitiveTest {

    private Context context;

    @BeforeEach
    void setUp() {
        context = Context.newBuilder().option("engine.WarnInterpreterOnly", "false").build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    // --- 2.2 Literals ---

    @Nested
    @DisplayName("Literals")
    class Literals {

        @Test
        @DisplayName("basic float literal: 3.14")
        void testBasicLiteral() {
            assertEval("3.14;", 3.14);
        }

        @Test
        @DisplayName("zero float: 0.0")
        void testZero() {
            assertEval("0.0;", 0.0);
        }

        @Test
        @DisplayName("one point zero: 1.0")
        void testOne() {
            assertEval("1.0;", 1.0);
        }

        @Test
        @DisplayName("negation: -(0.5)")
        void testNegation() {
            assertEval("-(0.5);", -0.5);
        }

        @Test
        @DisplayName("scientific notation: 1.0e6")
        void testScientificNotation() {
            assertEval("1.0e6;", 1_000_000.0);
        }

        @Test
        @DisplayName("scientific notation with plus: 1.5e+3")
        void testScientificNotationPlus() {
            assertEval("1.5e+3;", 1500.0);
        }

        @Test
        @DisplayName("scientific notation with minus: 1.0e-2")
        void testScientificNotationMinus() {
            assertEval("1.0e-2;", 0.01);
        }

        @Test
        @DisplayName("underscore separator: 1_000.5")
        void testUnderscoreSeparator() {
            assertEval("1_000.5;", 1000.5);
        }

        @Test
        @DisplayName("underscore in decimal part: 3.141_592")
        void testUnderscoreDecimalPart() {
            assertEval("3.141_592;", 3.141592);
        }

        @Test
        @DisplayName("float in let binding")
        void testLetBinding() {
            assertEval("let x = 3.14; x;", 3.14);
        }

        @Test
        @DisplayName("negative float in let binding")
        void testLetNegative() {
            assertEval("let y = -(0.5); y;", -0.5);
        }

        @Test
        @DisplayName("double negation")
        void testDoubleNegation() {
            assertEval("-(-(3.14));", 3.14);
        }
    }

    // --- Arithmetic ---

    @Nested
    @DisplayName("Arithmetic")
    class Arithmetic {

        @Test
        @DisplayName("addition: 1.0 + 2.5 = 3.5")
        void testAddition() {
            assertEval("1.0 + 2.5;", 3.5);
        }

        @Test
        @DisplayName("subtraction: 10.0 - 3.5 = 6.5")
        void testSubtraction() {
            assertEval("10.0 - 3.5;", 6.5);
        }

        @Test
        @DisplayName("multiplication: 2.0 * 3.0 = 6.0")
        void testMultiplication() {
            assertEval("2.0 * 3.0;", 6.0);
        }

        @Test
        @DisplayName("division: 7.0 / 2.0 = 3.5")
        void testDivision() {
            assertEval("7.0 / 2.0;", 3.5);
        }

        @Test
        @DisplayName("addition with zero: 3.14 + 0.0")
        void testAddZero() {
            assertEval("3.14 + 0.0;", 3.14);
        }

        @Test
        @DisplayName("multiplication by zero: 3.14 * 0.0")
        void testMulZero() {
            assertEval("3.14 * 0.0;", 0.0);
        }

        @Test
        @DisplayName("multiplication by one: 3.14 * 1.0")
        void testMulOne() {
            assertEval("3.14 * 1.0;", 3.14);
        }

        @Test
        @DisplayName("chained float operations")
        void testChainedOperations() {
            assertEval("1.0 + 2.0 + 3.0;", 6.0);
        }

        @Test
        @DisplayName("mixed mul and add with precedence")
        void testPrecedence() {
            assertEval("1.0 + 2.0 * 3.0;", 7.0);
        }

        @Test
        @DisplayName("parentheses override precedence")
        void testParentheses() {
            assertEval("(1.0 + 2.0) * 3.0;", 9.0);
        }
    }

    // --- Comparisons ---

    @Nested
    @DisplayName("Comparisons")
    class Comparisons {

        @Test
        @DisplayName("less than: 1.0 < 2.0")
        void testLessThan() {
            assertEval("1.0 < 2.0;", true);
        }

        @Test
        @DisplayName("less than false: 2.0 < 1.0")
        void testLessThanFalse() {
            assertEval("2.0 < 1.0;", false);
        }

        @Test
        @DisplayName("less or equal: 1.0 <= 1.0")
        void testLessOrEqual() {
            assertEval("1.0 <= 1.0;", true);
        }

        @Test
        @DisplayName("greater than: 2.0 > 1.0")
        void testGreaterThan() {
            assertEval("2.0 > 1.0;", true);
        }

        @Test
        @DisplayName("greater or equal: 1.0 >= 1.0")
        void testGreaterOrEqual() {
            assertEval("1.0 >= 1.0;", true);
        }

        @Test
        @DisplayName("equals: 3.14 == 3.14")
        void testEquals() {
            assertEval("3.14 == 3.14;", true);
        }

        @Test
        @DisplayName("equals false: 3.14 == 2.0")
        void testEqualsFalse() {
            assertEval("3.14 == 2.0;", false);
        }

        @Test
        @DisplayName("not equals: 3.14 != 2.0")
        void testNotEquals() {
            assertEval("3.14 != 2.0;", true);
        }

        @Test
        @DisplayName("not equals false: 3.14 != 3.14")
        void testNotEqualsFalse() {
            assertEval("3.14 != 3.14;", false);
        }

        @Test
        @DisplayName("compare negative floats: -1.0 < 0.0")
        void testCompareNegative() {
            assertEval("-(1.0) < 0.0;", true);
        }
    }

    @Nested
    @DisplayName("Mixed numeric operands")
    class MixedOperands {

        @ParameterizedTest
        @ValueSource(strings = {
                "7 + 2.0", "7.0 + 2", "7 - 2.0", "7.0 - 2",
                "7 * 2.0", "7.0 * 2", "7 / 2.0", "7.0 / 2",
                "7 % 2.0", "7.0 % 2", "7.0 % 2.0",
                "let flag = true; let x = if flag { 1 } else { 2.0 }; x + 1"
        })
        void rejectsArithmeticBeforeAnyRequestCanRun(String expression) {
            var source = Source.create("relang", "await request(\"echo\", 1, 1, 5s);\n" + expression + ";");
            var error = assertThrows(PolyglotException.class, () -> context.parse(source));
            assertTrue(error.getMessage().contains("RL2006"), error::getMessage);
        }

        @Test
        void strictCastReportsTheOperatorWithoutRepeatingTheInput() {
            var source = Source.create("relang", "let value = 1234567.5;\nvalue as Int;");
            var error = assertThrows(PolyglotException.class, () -> context.eval(source));
            assertEquals("as", error.getSourceLocation().getCharacters().toString());
            assertEquals(2, error.getSourceLocation().getStartLine());
            assertTrue(error.getMessage().contains("RL3001"), error::getMessage);
            assertTrue(error.getMessage().contains("Cannot convert Float to Int"), error::getMessage);
            assertTrue(error.getMessage().contains("finite and integral"), error::getMessage);
            assertFalse(error.getMessage().contains("1234567.5"), error::getMessage);
        }

        @Test
        void explicitConversionBeforeDivisionPreservesTheFraction() {
            assertEval("let n = 7; (n as Float) / 2.0;", 3.5);
            assertEval("(7 / 2) as Float;", 3.0);
        }

        @ParameterizedTest
        @ValueSource(strings = {"==", "!=", "<", ">", "<=", ">="})
        void rejectsMixedComparisonsInBothOrders(String op) {
            for (var pair : new String[]{"42 %s 42.0", "42.0 %s 42"}) {
                var source = Source.create("relang", pair.formatted(op) + ";");
                var error = assertThrows(PolyglotException.class, () -> context.parse(source));
                assertTrue(error.getMessage().contains("RL2006"), error::getMessage);
            }
        }

        @Test
        void explicitCastsChooseWhichPrecisionToCompare() {
            assertEval("(42 as Float) == 42.0;", true);
            assertEval("(9007199254740993 as Float) > 9007199254740992.0;", false);
            assertEval("9007199254740993 > (9007199254740992.0 as Int);", true);
            assertEval("true == 1 < 2;", true);
        }

        @Test
        void activeNumericAlternativesAreDistinct() {
            assertEval("let i: Int | Float = 42; let f: Float | Int = 42.0; i != f and f != i;", true);
        }

        @Test
        void convertsTheIntParameterBeforeAddition() {
            assertEval("fn f(a: Int, b: Float): Float = (a as Float) + b; f(1, 2.5);", 3.5);
        }
    }

    // --- Float in functions ---

    @Nested
    @DisplayName("Functions")
    class Functions {

        @Test
        @DisplayName("function with Float params")
        void testFloatFunction() {
            assertEval("fn add(a: Float, b: Float): Float { return a + b; } add(1.5, 2.5);", 4.0);
        }

        @Test
        @DisplayName("expression body function with Float")
        void testExprBodyFunction() {
            assertEval("fn half(x: Float): Float = x / 2.0; half(10.0);", 5.0);
        }
    }

    // --- Helpers ---

    private void assertEval(String source, double expected) {
        Value result = context.eval("relang", source);
        assertEquals(expected, result.asDouble(), 0.0001);
    }

    private void assertEval(String source, boolean expected) {
        Value result = context.eval("relang", source);
        assertEquals(expected, result.asBoolean());
    }
}
