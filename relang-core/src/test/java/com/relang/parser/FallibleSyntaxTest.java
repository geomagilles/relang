package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.relang.parser.ReLangParser.*;
import static org.junit.jupiter.api.Assertions.*;

class FallibleSyntaxTest {
    private static ExprContext expression(String code) {
        var tree = ReLangTruffleParser.parseAntlr(Source.newBuilder("relang", code, "test.re").build());
        assertEquals(1, tree.command().size());
        return assertInstanceOf(StatementExprContext.class, tree.command(0).statement()).expr();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0..await h", "0..=read() catch 2", "await h..3", "read() catch 1..=3", "0..n ?? 1"})
    void rangesRequireGroupedBounds(String range) {
        var code = "for i in " + range + " { i }";
        var error = assertThrows(ReLangSyntaxException.class, () -> expression(code)).getErrors().getFirst();
        assertTrue(error.message().contains("range or slice"), error::message);
    }

    @Test
    void boundAndReturningHandlersChainAfterAValueFallback() {
        expression("await a catch await b\n catch { f -> let saved = f; return saved } catch return");
        expression("x catch {}");
        expression("x catch { f -> f } catch 0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"x catch return value", "x catch { f -> }", "x catch { f -> 1 2 }"})
    void rejectsMalformedHandlers(String code) {
        assertThrows(ReLangSyntaxException.class, () -> expression(code));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "[0]", ".name", "!", "+ 1"})
    void operatorsOnAHandlerResultRequireGrouping(String suffix) {
        for (var base : java.util.List.of("x catch return", "x catch { f -> 0 }")) {
            var error = assertThrows(ReLangSyntaxException.class, () -> expression(base + " " + suffix));
            assertEquals(base.length() + 1, error.getErrors().getFirst().column());
            expression("(" + base + ") " + suffix);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"let b = 2", "var b = 2", "while true {}", "for n in [1] {}",
            "return 3", "break", "continue", "b = 2", "b += 2"})
    void statementAfterPropagationNeedsASeparator(String statement) {
        var prefix = "fn f() { x catch return ";
        var error = assertThrows(ReLangSyntaxException.class, () -> expression(prefix + statement + " }"))
                .getErrors().getFirst();
        assertEquals(prefix.length(), error.column());
        assertEquals("RL1002", error.code());
        assertTrue(error.help().contains("new line"), error::help);
    }

    @ParameterizedTest
    @ValueSource(strings = {"(x catch return 0) + 1", "[x catch return 0]", "f(x catch return 0)",
            "x catch return 0", "fn f() = x catch return 0",
            "f(1, x catch return 0)", "add(x: a catch return 0, y: 2)",
            "add(1, (a catch return 0))", "add(1, [a catch return 0])",
            "if a catch return 0 > 1 { 1 } else { 2 }", "match 1 { _ -> a catch return 0 }",
            "fn r() { f(g(a catch return 0)) }"})
    void misplacedReplacementGetsTheSameHelpInsideDelimiters(String code) {
        var error = assertThrows(ReLangSyntaxException.class, () -> expression(code)).getErrors().getFirst();
        assertEquals(code.indexOf('0'), error.column());
        assertEquals("RL1002", error.code());
        assertTrue(error.help().contains("catch default"), error::help);
    }

    @Test
    void propagationCanEndAConditionOrAnArmWithoutEatingTheNextToken() {
        expression("if ok catch return { 1 } else { 2 }");
        expression("match x { 1 -> a catch return 0 -> b, _ -> c }");
        expression("match x { 1 -> a catch return n: Int -> n }");
        expression("match x { 1 -> a catch return 0 + 1 -> b, _ -> c }");
        var source = "let result = x catch return\nuse(result)";
        assertEquals(2, ReLangTruffleParser.parseAntlr(Source.newBuilder("relang", source, "ok.re").build())
                .command().size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"[a() catch return\n b() catch return]", "(a catch return\n b)", "f(a catch return\n b)"})
    void missingDelimiterAfterPropagationBelongsToTheEnclosingRule(String code) {
        var error = assertThrows(ReLangSyntaxException.class, () -> expression(code)).getErrors().getFirst();
        assertEquals("RL1001", error.code());
        assertEquals("b", error.sourceSnippet());
        assertTrue(error.message().contains(code.startsWith("[") ? "','" : "')'"), error::message);
    }

    @Test
    void catchGroupsFromTheLeftBelowAwaitAndCoalescing() {
        var outer = assertInstanceOf(ExprCatchContext.class, expression("await a or b catch await c\n catch d ?? e"));
        var first = assertInstanceOf(ExprCatchContext.class, outer.left);
        assertInstanceOf(ExprOrContext.class, assertInstanceOf(ExprAwaitContext.class, first.left).expr());
        assertInstanceOf(ExprAwaitContext.class, first.right);
        assertInstanceOf(ExprCoalesceContext.class, outer.right);
        assertInstanceOf(ExprPropagateContext.class, assertInstanceOf(ExprAwaitContext.class, expression("await h!")).expr());
        assertInstanceOf(ExprPropagateContext.class, expression("(await h)!"));
        assertInstanceOf(ExprBinaryContext.class, expression("x + (await h)"));
        assertInstanceOf(ExprOrContext.class, expression("(await a) or (await b)"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"x + await h", "x or await h", "not await h", "x ?? await h"})
    void tighterOperatorsRequireAGroupedWait(String code) {
        var error = assertThrows(ReLangSyntaxException.class, () -> expression(code)).getErrors().getFirst();
        assertEquals("await", error.sourceSnippet());
        assertEquals(code.indexOf("await"), error.column());
    }

    @ParameterizedTest
    @ValueSource(strings = {"let catch = 1", "fn catch() = 1", "fn f(catch: Int) = 1", "item.catch"})
    void reservedNameExplainsHowToMigrate(String code) {
        var error = assertThrows(ReLangSyntaxException.class, () -> expression(code)).getErrors().getFirst();
        assertEquals("RL1001", error.code());
        assertEquals("catch", error.sourceSnippet());
        assertEquals(code.indexOf("catch"), error.column());
        assertTrue(error.help().contains("Rename"));
    }
}
