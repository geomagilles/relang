package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MatchPatternExitTest {
    private static final String EXIT = "\"${if true { return 42 } else { 0 }}\"";

    private static final String STATE = "sealed type S = A | B type A:S { n:Int } type B:S {} var x:S=A(1); ";
    private static final String WRITE = "\"${if true { x = B(); 0 } else { 0 }}\"";

    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "patterns.re").build());
    }

    private static void mismatch(String text, String at) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var first = failure.getErrors().getFirst();
        assertEquals("RL2001", first.code(), failure::getMessage);
        assertEquals(at, first.sourceSnippet(), failure::getMessage);
    }

    @Test
    void skippedPatternWritesPreserveRefinements() {
        var before = STATE + "if x is A { ";
        check(STATE + "if x is A and (match 1 { n -> true, " + WRITE + " -> false, _ -> false }) { x.n }");
        check(STATE + "if x is not A or (match 1 { n -> false, " + WRITE + " -> true, _ -> true }) {} else { x.n }");
        assertThrows(ReLangTypeCheckException.class, () -> check(STATE +
                "if x is A and (match 1 { " + WRITE + " -> true, _ -> true }) { x.n }"));
        check(before + "match 1 { n -> 0, " + WRITE + " -> 0, _ -> 0 }; x.n }");
        check(before + "match (1 & \"s\") { (is Bool & " + WRITE + ") -> 0, _ -> 0 }; x.n }");
        check(before + "match (1 & (\"s\" & false)) { (is Bool & (" + WRITE + " & _)) -> 0, _ -> 0 }; x.n }");
        check(before + "match { true -> 0, (if true { x=B(); true } else { false }) -> 0, _ -> 0 }; x.n }");
        check(STATE + "match x { (" + WRITE + " & _) -> 0, is A -> x.n, is B -> 0 }");
    }

    @Test
    void reachablePatternWritesInvalidateRefinementsInFallbacksAndAfterTheMatch() {
        for (var body : new String[] {
                "match \"s\" { " + WRITE + " -> 0, _ -> 0 }; x.n",
                "match (1 & \"s\") { (is Int & " + WRITE + ") -> 0, _ -> 0 }; x.n",
                "match (1 & \"s\") { (_ & " + WRITE + ") -> 0, _ -> x.n }"
        }) {
            var failure = assertThrows(ReLangTypeCheckException.class,
                    () -> check(STATE + "if x is A { " + body + " }"), body);
            assertEquals("RL2010", failure.getErrors().getFirst().code(), failure::getMessage);
        }
    }

    @Test
    void unconditionalPatternExitSkipsTheBodyAndLaterArms() {
        var match = "match \"x\" { " + EXIT + " -> false, _ -> false }";
        check("fn f(): Int { " + match + " }");
        assertEquals("Int", check("fn f() = " + match).functions().get("f").returnType().displayName());
        check("fn f(): Int = match \"x\" { \"a\" -> 1, " + EXIT + " -> false, _ -> false }");
        check("fn f(v: Int & (String & Int)): Int = match v { (_ & (" + EXIT + " & _)) -> false, _ -> false }");
        check("fn f(v: Int & String): Int = match v { (n: Int & " + EXIT + ") -> false, _ -> false }");
    }

    @Test
    void failingAnEarlierComponentStillReachesTheFallback() {
        var before = "fn f(v: Int & String): Int = match v { (1 & " + EXIT + ") -> false, _ -> ";
        check(before + "7 }");
        mismatch(before + "true }", "true");
        var nested = "fn f(v: Bool & (Int? & String)): Int = match v { (_ & (is Int & "
                + EXIT + ")) -> false, _ -> ";
        check(nested + "7 }");
        mismatch(nested + "true }", "true");
        var shape = "fn f(v: Bool | (String & Int)): Int = match v { (" + EXIT + " & _) -> false, _ -> ";
        check(shape + "7 }");
        mismatch(shape + "true }", "true");
    }

    @Test
    void skippedInterpolationsDoNotContributeInferredReturns() {
        var noMatch = "fn f(v: Int & String) = match v { (is Bool & " + EXIT + ") -> 0, _ -> true }";
        assertEquals("Bool", check(noMatch).functions().get("f").returnType().displayName());
        var first = "fn f(v: String & String) = match v { (" + EXIT
                + " & \"${if true { return false } else { 0 }}\") -> false, _ -> false }";
        assertEquals("Int", check(first).functions().get("f").returnType().displayName());
    }

    @Test
    void equivalentHandleSpellingsKeepTheSelectedArmReachable() {
        var family = "sealed type S = A | B type A:S {} type B:S {} ";
        mismatch(family + "fn f(x: *S | Int): Int = match x { is *(A | B) -> false, _ -> 0 }", "false");
        mismatch(family + "fn f(x: *(A | B) | Int): Int = match x { h: *S -> false, _ -> 0 }", "false");
        mismatch(family + "fn f(x: (*S & Int) | Int): Int = match x { is (*(A | B) & Int) -> false, _ -> 0 }",
                "false");
        check(family + "fn f(x: *S | Int): Int = match x { is *(A | B) -> 1, _ -> 0 }");
    }

    @Test
    void earlierTypeArmsCanLeaveOnlyAProductForAnExitingPattern() {
        var tail = "(_ & " + EXIT + ") -> false, _ -> false }";
        check("fn f(x: Int | (Int & String)): Int = match x { is Int -> 0, " + tail);
        var family = "sealed type S = A | B type A:S {} type B:S {} "
                + "fn f(x: S | (Int & String)): Int = match x { is A -> 0, ";
        check(family + "is B -> 1, " + tail);
        mismatch(family + tail, "false");
        check("fn f(x: Int | (Int & String) | None): Int = match x { none -> 0, n: Int -> n, " + tail);
        mismatch("fn f(x: Bool | Int | (Int & String)): Int = match x { is Int -> 0, " + tail, "false");
        mismatch("fn f(x: Int | (Int & String)): Int = match x { 1 -> 0, " + tail, "false");
    }

    @Test
    void onlyReachableBreaksMakeTheLoopFallThrough() {
        var prefix = "fn f(v: Int & String): Int { while true { match v { (";
        var suffix = " & " + EXIT + ") -> break, _ -> break } }; \"wrong\" }";
        check(prefix + "_" + suffix);
        mismatch(prefix + "1" + suffix, "\"wrong\"");
        var skipped = "fn f(v: Int & String): Int { while true { match v { (is Bool & "
                + "\"${if true { break } else { 0 }}\") -> 0, _ -> 0 } }; \"wrong\" }";
        check(skipped);
    }
}
