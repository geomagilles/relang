package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.NumericRequirements;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SafeArithmeticTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "safe.re").build());
    }

    private static String inferred(String args, String expr) {
        return check("fn f(" + args + ") = " + expr).functions().get("f").returnType().displayName();
    }

    private static TypeError rejects(String code, String text) {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(text), text).getErrors().getFirst();
        assertEquals(code, error.code(), text);
        return error;
    }

    @Test
    void invalidOperandsDoNotCascade() {
        for (var code : List.of("(-? missing) + 1", "let r = -? missing; r + 1",
                "if (-? missing) { 1 } else { 2 }", "(missing *? 3) + 1", "(3 *? missing) + 1")) {
            var errors = assertThrows(ReLangTypeCheckException.class, () -> check(code)).getErrors();
            assertEquals(List.of("RL2002"), errors.stream().map(TypeError::code).toList(), code);
        }
    }

    @Test
    void numericOperatorsRequireOneUnderlyingTypeEvenForAbsentValues() {
        var absent = "let i: Int? = none; let f: Float? = none; ";
        for (var op : List.of("+?", "-?", "*?", "/?", "%?")) {
            for (var left : List.of("i", "1")) {
                for (var right : List.of("f", "1.0")) {
                    for (var expr : List.of(left + op + right, right + op + left)) {
                        var error = rejects("RL2006", absent + expr);
                        assertEquals(expr, error.sourceSnippet());
                        assertEquals(absent.length(), error.column());
                    }
                }
            }
            assertEquals("Int?", inferred("x: Int | None", "x " + op + " 1"));
            if (!op.equals("%?")) assertEquals("Float?", inferred("x: Float?", "1.0 " + op + " x"));
        }
        for (var expr : List.of("f %? f", "1.0 %? 1.0", "i + 1", "-i", "-?true", "\"a\" +? \"b\"")) {
            rejects("RL2006", absent + expr);
        }
        rejects("RL2006", "fn f(x: Int | Float) = -?x");
        rejects("RL2006", "fn f(x: Int | Float) = x +? 1");
    }

    @Test
    void timeSignaturesAreDirectionalAndOnlyTheResultBecomesOptional() {
        var args = "t: Timestamp?, d: Duration?, i: Int?";
        assertEquals("Timestamp?", inferred(args, "t +? d"));
        assertEquals("Timestamp?", inferred(args, "t -? d"));
        assertEquals("Duration?", inferred(args, "t -? t"));
        for (var expr : List.of("d +? d", "d -? d", "d *? i", "d /? i", "-?d")) {
            assertEquals("Duration?", inferred(args, expr));
        }
        for (var expr : List.of("d +? t", "d -? t", "t +? t", "-?t", "i *? d", "d /? d", "d %? i")) {
            rejects("RL2006", "fn f(" + args + ") = " + expr);
        }
        assertEquals("Int?", inferred("", "none +? 1"));
        rejects("RL2006", "none -? none");
        rejects("RL2006", "none +? 1ms");
    }

    @Test
    void intParseIsContextualAndRequiresOneString() {
        assertEquals("Int?", inferred("s: String", "Int.parse(s)"));
        assertEquals("Int?", inferred("", "-?Int\n.parse(\"42\")"));
        check("fn parse(Int: Int): Int = Int; parse(1)");
        for (var value : List.of("1", "none", "true", "1.0")) {
            var error = rejects("RL2001", "Int.parse(" + value + ")");
            assertEquals(value, error.sourceSnippet());
            assertEquals("String", error.expected());
        }
        rejects("RL2001", "fn f(x: String?) = Int.parse(x)");
        rejects("RL2001", "let x: Int = Int.parse(\"1\")");
        rejects("RL2002", "Int.parse\n(\"1\")");
        rejects("RL2003", "Int.parse()");
        rejects("RL2003", "Int.parse(\"1\", \"2\")");
        for (var text : List.of("1?", "1 + ? 2")) {
            assertThrows(ReLangSyntaxException.class, () -> check(text), text);
        }
        var bundle = new ModuleBundle("app", Map.of(
                "app", "import * as Numbers from lib\nfn main(): Bool = Numbers.parse(true)",
                "lib", "fn parse(x: Bool): Bool = x"));
        ModuleLaunch.validate(bundle, "app.main");
    }

    @Test
    void guardedMinusDoesNotSignTheLiteral() {
        var profile = IntegerLimits.defaults().toBuilder().setNumericInputBytes(1).build();
        NumericRequirements.check(check("-?1"), profile);
        assertThrows(IntegerLimits.Breach.class, () -> NumericRequirements.check(check("-1"), profile));
        check("-9223372036854775808ms");
        assertEquals("9223372036854775808ms",
                rejects("RL2021", "-?9223372036854775808ms").sourceSnippet());
        assertEquals(2, check("1\n-?2").tree().command().size());
        assertEquals(1, check("1 -?\n2").tree().command().size());
        assertEquals("Int?", inferred("", "1 +? 2 * 3"));
        rejects("RL2006", "1 + 2 *? 3");
        rejects("RL2006", "1 +? 2 + 3");
    }

    @Test
    void parseUsesNormalArgumentBinding() {
        assertEquals("Int?", inferred("", "Int.parse(s: \"42\") +? 1"));
        assertEquals("value: \"42\"", rejects("RL2016", "Int.parse(value: \"42\")").sourceSnippet());
        assertEquals("1", rejects("RL2001", "Int.parse(s: 1)").sourceSnippet());
        var duplicate = assertThrows(ReLangTypeCheckException.class, () -> check("Int.parse(s: \"1\", s: \"2\")"));
        assertTrue(duplicate.getErrors().stream().anyMatch(e ->
                e.code().equals("RL2016") && e.message().contains("more than once") && e.sourceSnippet().equals("s: \"2\"")), duplicate::getMessage);
    }

    @Test
    void postfixAccessBindsBeforeUnaryMinus() {
        var box = "type Box { n: Int } ";
        for (var op : List.of("-", "-?")) {
            var checked = check(box + "fn f(b: Box) = " + op + "b.n *? 2");
            assertEquals("Int?", checked.functions().get("f").returnType().displayName());
        }
    }
}
