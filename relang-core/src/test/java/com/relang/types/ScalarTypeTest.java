package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class ScalarTypeTest {
    private static void check(String code) {
        ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", code, "scalar.re").build());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "let n: Int = none; n as Float",
            "var n = 1; n = none;",
            "let n: Int | String = none;",
            "let n: [[Int]] = [[1, none]];",
            "let a: [Int] = [none, await request(\"echo\", 1, 1, 1h)]; a",
            "let a: [Int] = [await request(\"echo\", 1, 1, 1h), none]; a",
            "let a: [Int] = if true { [none] } else { [1] }; a",
            "fn f(): [Int] { if true { [none] } else { [1] } } f()",
            "let n: Int = match 1 { 1 -> none, 2 -> true, _ -> 3 }; n + 1",
            "let n: Int = match 1 { 1 -> true, 2 -> 3, _ -> none }; n",
            "let n: Int = if true { none } else { await request(\"echo\", 1, 1, 1h) }; n",
            "let pair: Int & Bool = if true { (none & true) } else { (1 & false) }; pair",
            "let p: Int & Bool & Int = (1 & true & none); p",
            "let p: Int & Bool & Int = (none & true & 1); p",
            "let p: Int & (Bool & Int) = (1 & (none & 1)); p",
            "fn f(n: Int = none): Int = n;",
            "fn f(n: Int): Int = n; f(n: none)",
            "type Box { n: Int } Box { n: none }",
            "fn f(): Int = none;",
            "fn f(): Int { none }",
            "fn f(): Int { return none; }"
    })
    void rejectsAbsenceAtRequiredValue(String code) {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(code)).getErrors().getFirst();
        assertEquals("RL2001", error.code());
        int column = code.indexOf("none");
        assertEquals(new SourceRange(1, column, 1, column + 4), error.toDiagnostic().primaryRange());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "let n: Int | None = none;",
            "let n: Int? | String = none;",
            "var n: Int? = 1; n = none; match n { none -> 0, _ -> 1 }",
            "let values: [Int?] = [none, 1, none];",
            "let a: [Int?] = [none, await request(\"echo\", 1, 1, 1h), 2, none]; a",
            "let p: [Int & Int?] = [(1 & none), (2 & 3)]; p",
            "let x: Int = await request(\"echo\", 0, 1, 1h); x",
            "let a: [[Int?]] = [[1], [none]]; a",
            "let a: [[Int?]] = [[none], [1]]; a",
            "let a: [Int?] = if true { [none] } else { [1] }; a",
            "let pair: Int? & Bool = if true { (none & true) } else { (1 & false) }; pair",
            "let n: Int | Bool | None = match 1 { 1 -> none, 2 -> true, _ -> 3 }; n",
            "let n: Int? = if true { none } else { await request(\"echo\", 1, 1, 1h) }; n",
            "[1, 2].any { it as Float == 2.0 }",
            "let xs = [1, 2]; xs.any { it as Float == 2.0 }",
            "(match 1 { 1 -> 2, _ -> 3 }) as Float",
            "(match { true -> { 1 }, _ -> 2 }) as Float",
            "type Box { n: Int } Box { n: 1 }.n as Float",
            "type Box { n: Int } let b = Box { n: 1 }; b.n as Float",
            "fn f(n: Int? = none): Int? { return n; } f(none);",
            "type Box { n: Int? } Box { n: none }",
            "var n = 1; n = n + 1; n as Float",
            "fn f(n: Int = 3): Float = (n * 2) as Float; f(); f(4)",
            "let x = if true { 1 } else { 2 }; x as Float",
            "let x = 1; if true { let x = true; x; }; x as Float"
    })
    void acceptsOptionalValuesAndVerifiedInputs(String code) {
        check(code);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "42.0 as Float", "42 as Int",
            "type Box { n: Int } Box { n: await request(\"echo\", 0, 1, 1h) }.n as Float",
            "let n: Int = await request(\"echo\", 0, 1, 1h); n as Float",
            "var n = 1; n = await request(\"echo\", 0, 1, 1h); n as Float",
            "fn f(n: Int) = n as Float; f(await request(\"echo\", 0, 1, 1h))",
            "fn f(n: Int = await request(\"echo\", 0, 1, 1h)) = n as Float; f()",
            "fn f(n: Int) = n as Float; fn g(m: Int) = f(m); g(await request(\"echo\", 0, 1, 1h))"
    })
    void acceptsCastsAtRuntimeCheckedBoundaries(String code) {
        check(code);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "true as Float", "none as Float", "42 as Float?", "none as? Int",
            "let n: Int? = 2; n as Float",
            "let n = await request(\"echo\", 0, 1, 1h); n as Float",
            "let n = await request(\"echo\", 0, 1, 1h); n as? Int"
    })
    void rejectsUnsupportedOrUnknownConversions(String code) {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(code)).getErrors().getFirst();
        assertEquals("RL2022", error.code(), error::message);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "f() as Float",
            "[1, f()].any { it as Float == 2.0 }",
            "(match 1 { 1 -> 2, _ -> f() }) as Float",
            "let n = f(); (n + 1) as Float",
            "var n = 0; while false { n as Float; n = f(); }"
    })
    void rejectsFalseReturnTypeBeforeCheckingItsUseInAConversion(String use) {
        var source = "fn f(): Int { true } " + use;
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(source)).getErrors().getFirst();
        assertEquals("RL2001", error.code(), error::message);
        assertEquals(source.indexOf("true"), error.column());
    }

    @Test
    void carriesAbsenceThroughAnInferredLocalWithADynamicAlternative() {
        var code = "let n = if true {none} else {await request(\"echo\", 1, 1, 1h)}; let x: Int = n; x + 1";
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(code)).getErrors().getFirst();
        assertEquals("RL2001", error.code());
        assertEquals(code.indexOf("n; x + 1"), error.column());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "let p: [Int & Int?] = [(1 & none), (true & none)]; p",
            "let p: [Int & Int?] = [(true & none), (1 & none)]; p",
            "let a: [Int?] = [none, await request(\"echo\", 1, 1, 1h), true]; a",
            "let a: [Int?] = [await request(\"echo\", 1, 1, 1h), none, true]; a",
            "let a: [Int?] = [none, true, await request(\"echo\", 1, 1, 1h)]; a"
    })
    void preservesIncompatibleKnownComponentsWhenJoiningOptionalElements(String code) {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(code)).getErrors().getFirst();
        assertEquals("RL2001", error.code());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "fn f(): Unit { [1, 2].find { it == 1 }; } f()",
            "fn f(n: Int?): Unit { let c = n; c } f(3)"
    })
    void rejectsNonUnitFallthroughFromUnitFunction(String code) {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(code)).getErrors().getFirst();
        assertEquals("RL2001", error.code());
    }

    private static final String FAMILY = """
            sealed S
            type A: S { n: Int }
            type C: S { m: Int }
            type Box { s: S? }
            """;
    private static final String CHOICE = "match k { 0 -> none, 1 -> A { n: 1 }, _ -> C { m: 2 } }";

    @Test
    void acceptsFamilyListsInEitherOrder() {
        check(FAMILY + "let s: S = A { n: 1 }; let xs: [S] = [s, C { m: 2 }]");
        check(FAMILY + "let s: S = A { n: 1 }; let xs: [S] = [C { m: 2 }, s]");
        check(FAMILY + "let xs: [S] = [A { n: 1 }, C { m: 2 }]");
        check(FAMILY + "let s: S = A { n: 1 }; let xs: [[S]] = [[s], [C { m: 2 }]]");
        check(FAMILY + "let s: S = A { n: 1 }; let xs: [[S]] = [[C { m: 2 }], [s]]");
        check(FAMILY + "let xs: [[S]] = [[A { n: 1 }], [C { m: 2 }]]");
        check(FAMILY + "let xs: [S & Int] = [(A { n: 1 } & 1), (C { m: 2 } & 2)]");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "let s: S = none",
            "let xs: [S] = [A { n: 1 }, Other { n: 2 }]",
            "let xs: [[S]] = [[A { n: 1 }], [Other { n: 2 }]]",
            "let xs = [(A { n: 1 } & 1), (C { m: 2 } & true)]",
            "let s: S = Other { n: 1 }",
            "let s: S = A { n: 1 }; let a: A = s",
            "fn choose(b: Bool): S = if b { A { n: 1 } } else { Other { n: 2 } }"
    })
    void rejectsInvalidFamilyAssignments(String code) {
        var source = FAMILY + "type Other { n: Int }\n" + code;
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(source)).getErrors().getFirst();
        assertEquals("RL2001", error.code(), error::message);
    }

    @Test
    void acceptsOptionalSealedChoicesAcrossSlots() {
        check(FAMILY + "fn f(k: Int): S? = " + CHOICE + "; f(2)");
        check(FAMILY + "fn f(k: Int): S? { " + CHOICE + " } f(2)");
        check(FAMILY + "let k = 1; let s: S? = " + CHOICE + "; s");
        check(FAMILY + "let k = 1; let v: A | C | None = " + CHOICE + "; v");
        check(FAMILY + "let k = 1; let v: S | None = match k { "
                + "0 -> A { n: 1 }, 1 -> C { m: 2 }, _ -> none }; v");
        check(FAMILY + "let s: S? = if true { A { n: 1 } } else { none }; s");
        check(FAMILY + "let k = 2; Box { s: " + CHOICE + " }");
        check(FAMILY + "fn take(s: S?): S? = s; let k = 0; take(" + CHOICE + ")");
        assertThrows(ReLangTypeCheckException.class, () -> check(FAMILY + "let k = 0; let s: S = " + CHOICE));
        assertThrows(ReLangTypeCheckException.class, () -> check(FAMILY + "let k = 1; let s: S? = "
                + CHOICE.replace("C { m: 2 }", "true")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "match k { 0 -> A { n: 1 }, 1 -> true, _ -> none }",
            "match k { 0 -> A { n: 1 }, 1 -> none, _ -> true }",
            "match { k == 0 -> A { n: 1 }, k == 1 -> true, _ -> none }"
    })
    void rejectsUnrelatedVariantsRegardlessOfOrder(String choice) {
        var error = assertThrows(ReLangTypeCheckException.class,
                () -> check(FAMILY + "let k = 1; let s: S? = " + choice + "; s"));
        assertEquals("RL2001", error.getErrors().getFirst().code());
    }

    @Test
    void includesWhitespaceInOperandRange() {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check("(1.0 < 2.0) as Float"));
        assertEquals(new SourceRange(1, 0, 1, 11), error.getDiagnostics().getFirst().primaryRange());
    }
}
