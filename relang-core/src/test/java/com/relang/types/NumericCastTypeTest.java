package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NumericCastTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "cast.re").build());
    }

    private static void rejects(String text, String at) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var error = failure.getErrors().getFirst();
        assertEquals("RL2022", error.code(), text);
        assertEquals(at, error.sourceSnippet(), text);
    }

    @Test
    void infersCastResultsFromNormalizedOperandAndTargetTypes() {
        var checked = check("""
                type Whole = Int
                type Real = Float
                type Maybe = Whole?
                fn strict(x: Real) = x as Whole
                fn rounded(x: Whole) = x as Real
                fn same(x: Maybe) = x as Int?
                fn optional(x: Maybe) = x as? Real
                fn parse(s: String) = Int.parse(s) as? Float as? Int
                fn repeated(x: Float) = x as Int as Float as Int
                """);
        var functions = checked.functions();
        assertEquals("Int", functions.get("strict").returnType().displayName());
        assertEquals("Float", functions.get("rounded").returnType().displayName());
        assertEquals("Int?", functions.get("same").returnType().displayName());
        assertEquals("Float?", functions.get("optional").returnType().displayName());
        assertEquals("Int?", functions.get("parse").returnType().displayName());
        assertEquals("Int", functions.get("repeated").returnType().displayName());
        check("let n: Float? = none; let i: Int? = n as? Int");
        check("let n: Int? = 42; let f: Float? = n as? Float");
        check("let v: Int? = 1.5 as? Int; let n: Int? = v as? Int");
    }

    @Test
    void nonNumericCastsRequireIdenticalNormalizedTypes() {
        check("""
                type Box { n: Int }
                type Alias = Box
                type Choice = String | Bool
                fn one(box: Box): Alias = box as Alias
                fn two(xs: [Int]): [Int]? = xs as? [Int]
                fn three(pair: Int & Bool): Int & Bool = pair as (Int & Bool)
                fn four(v: Choice): Choice = v as (Bool | String)
                fn five(v: Choice?): Choice? = v as? Choice
                fn six(t: *Timestamp): *Timestamp = t as *Timestamp
                fn seven(s: String?): String? = s as? String
                let enabled: Bool = true as Bool
                let text: String? = "abc" as? String
                """);
        for (var op : List.of(" as ", " as? ")) {
            rejects("type A { n: Int } type B { n: Int } A(n: 1)" + op + "B", "B");
            rejects("true" + op + "Float", "true");
            rejects("1" + op + "String", "String");
            rejects("1" + op + "Float?", "Float?");
            rejects("let n: Int | Float = 1; n" + op + "Int", "n");
            rejects("(await request(\"echo\", 1, 1, 1h))" + op + "Float", "(await request(\"echo\", 1, 1, 1h))");
        }
        rejects("let n: Float? = 1.0; n as Int", "n");
        rejects("let n: Bool? = none; n as? Int", "n");
    }

    @Test
    void distinguishesInvalidPairsFromMissingTypesAndMalformedTokens() {
        var strict = assertThrows(ReLangTypeCheckException.class, () -> check("let n: Int? = none; n as Float"));
        assertTrue(strict.getErrors().getFirst().help().contains("as?"));
        var unknown = assertThrows(ReLangTypeCheckException.class, () -> check("1 as? Missing"));
        assertEquals(1, unknown.getErrors().size());
        assertEquals("RL2009", unknown.getErrors().getFirst().code());
        assertEquals("Missing", unknown.getErrors().getFirst().sourceSnippet());
        var removed = assertThrows(ReLangSyntaxException.class, () -> check("42 as! Int"));
        var error = removed.getDiagnostics().getFirst();
        assertEquals("RL1001", error.code().value());
        assertEquals(3, error.primaryRange().startColumn());
        assertEquals(6, error.primaryRange().endColumn());
        for (var invalid : List.of("42 as ? Int", "42 as?? Int")) {
            assertThrows(ReLangSyntaxException.class, () -> check(invalid), invalid);
        }
    }

    @Test
    void postfixOperationsRequireGroupingWhenAppliedToACast() {
        for (var code : List.of("42.0 as? Int!", "42 as Float as? Int !", "type Box { n: Int } Box(n: 1) as Box.n",
                "timer(1ms) as *Timestamp.value()", "[1] as [Int].any { true }")) {
            var error = assertThrows(ReLangSyntaxException.class, () -> check(code), code).getDiagnostics().getFirst();
            assertEquals("RL1001", error.code().value(), code);
            assertEquals(Math.max(code.lastIndexOf('!'), code.lastIndexOf('.')), error.primaryRange().startColumn(), code);
            assertTrue(error.help().contains("Group the cast"), code);
        }
        check("(42.0 as? Int)!");
        check("Int.parse(\"2\")! as Float");
        check("type Box { n: Int } (Box(n: 1) as Box).n");
        check("(timer(1ms) as Awaitable<Timestamp, *Timestamp>).value()");
        check("([1] as [Int]).any { true }");
        check("for i in 1.0 as Int .. 3.0 as Int { i }");
    }

    @Test
    void castsFollowUnaryBindBeforeMultiplicationAndAssociateLeft() {
        var checked = check("-42.0 as Int as? Float *? 2.0");
        var statement = (ReLangParser.StatementExprContext) checked.tree().command(0).statement();
        var multiply = assertInstanceOf(ReLangParser.ExprBinaryContext.class, statement.expr());
        var outer = assertInstanceOf(ReLangParser.ExprCastContext.class, multiply.left);
        assertEquals("as?", outer.op.getText());
        var inner = assertInstanceOf(ReLangParser.ExprCastContext.class, outer.expr());
        assertEquals("as", inner.op.getText());
        assertInstanceOf(ReLangParser.ExprNegateContext.class, inner.expr());
        check("-?1.5 as? Int");
        check("1 as Float * 2.0");
        check("type Box { ok: Bool } fn test(b: Box): Bool? = not b.ok as? Bool");
    }
}
