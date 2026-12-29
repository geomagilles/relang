package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ExhaustiveMatchTypeTest {
    private static final String DECLARATIONS = """
            sealed type Decision = Approved | Declined
            type Approved: Decision { reviewer: String }
            type Declined: Decision { reason: String }
            type Alias = Declined
            type Choice = Alias | Decision
            """;

    private static CheckedSource check(String source) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", source, "match.re").build());
    }

    private static TypeError rejects(String code, String source) {
        var e = assertThrows(ReLangTypeCheckException.class, () -> check(source), source);
        var first = e.getErrors().getFirst();
        assertEquals(code, first.code(), e::getMessage);
        return first;
    }

    @Test
    void variantsAreCountedOnceAndArmsNarrowNamedSubjects() {
        check(DECLARATIONS + """
                fn identity(x: Decision): Decision = match x { a: Approved -> a is Declined -> x }
                fn review(x: Choice?): String = match x {
                    none -> "missing"
                    is Alias -> x.reason
                    is Decision -> "ok"
                }
                fn body(x: Decision): String = match identity(x) {
                    d: Declined -> { let Declined { reason } = d; reason }
                    a: Approved -> a.reviewer
                }
                """);
        var missing = rejects("RL2028", DECLARATIONS + "fn f(x: Choice?) = match x { is Approved -> 1 }");
        assertEquals("match", missing.sourceSnippet());
        assertEquals("Non-exhaustive match. Missing: Declined, none", missing.message());
        var failure = "fn f(x: !Choice): Int = match x { is Decision -> 1";
        assertEquals("Non-exhaustive match. Missing: Failure", rejects("RL2028", DECLARATIONS + failure + " }").message());
        check(DECLARATIONS + failure + " is Failure -> 2 }");
    }

    @Test
    void aTypeTestFollowsEqualityAndRequiresGroupingBeforeAnotherTest() {
        for (var input : List.of("1 is Int is Bool", "1 is Int == true", "1 is Int!", "1 is Int as Bool")) {
            var failure = assertThrows(ReLangSyntaxException.class, () -> check(input));
            assertEquals("RL1001", failure.getErrors().getFirst().code());
            assertEquals(input.endsWith("!") ? 8 : 9, failure.getErrors().getFirst().column());
        }
        check("(1 is Int) is Bool");
        check("(1 is Int) == true");
        check("1 == 1 is Bool");
        check("1 is Int and 1 is not String");
    }

    @Test
    void missingProductCasesKeepAlternativesGrouped() {
        var flag = rejects("RL2028", "fn f(x: Bool & Bool) = match x { (true & _) -> 1 }");
        assertEquals("Non-exhaustive match. Missing: (false & (true | false))", flag.message());
        var decision = rejects("RL2028", DECLARATIONS +
                "fn f(x: Bool & Decision) = match x { (true & _) -> 1 }");
        assertEquals("Non-exhaustive match. Missing: (false & (Approved | Declined))", decision.message());
    }

    @Test
    void typeTestsRefineBothBranchesAndDoNotLeak() {
        check(DECLARATIONS + """
                fn review(x: Decision): String = if x is not Alias { x.reviewer } else { x.reason }
                fn positive(x: Decision): Bool = x is Declined and x.reason == "ok"
                fn negative(x: Decision): Bool = x is not Declined or x.reason == "ok"
                fn guards(x: Decision): String = match { x is Declined -> x.reason _ -> "ok" }
                """);
        assertThrows(ReLangTypeCheckException.class, () -> check(DECLARATIONS +
                "fn f(x: Decision) { match x { is Declined -> x.reason, _ -> unit }; x.reason }"));
        assertThrows(ReLangTypeCheckException.class, () -> check(DECLARATIONS +
                "fn f(x: Decision) { var y = x; if y is Declined { y = Approved(\"a\"); y.reason } }"));
    }

    @Test
    void productRowsRetainGroupingAndCorrelations() {
        check(DECLARATIONS + """
                fn f(x: Decision & (Int & Bool)): Int = match x {
                    (is Approved & _) -> 0
                    (d: Declined & (n: Int & true)) -> n
                    (_ & (_ & false)) -> 2
                }
                fn g(x: (Bool & Int) | (Int & None)): Int = match x {
                    (true & n: Int) -> n
                    (false & n: Int) -> n
                    (n: Int & none) -> n
                }
                fn h(x: Int & Int & Int): Int = match x { (a & b & c) -> a + b + c }
                """);
        var e = rejects("RL2028", "fn f(x: Bool & Bool) = match x { (true & _) -> 1 (_ & false) -> 0 }");
        assertTrue(e.message().contains("(false & true)"), e::message);
        rejects("RL2028", "fn f(x: Int & (Bool & Int)) = match x { (a & b & c) -> 1 }");
        rejects("RL2020", "match (1 & (2 & 3)) { (x & (y & x)) -> y }");
    }

    @Test
    void successfulProductTestsNarrowCorrelatedBindingsOnlyInTheBody() {
        var source = "fn choose(x: (Int & String) | (String & Int)): Int = match x { ";
        check(source + "(is Int & t) -> 1 (is String & t) -> t }");
        check(source + "(t & is String) -> t (t & is Int) -> 1 }");
        rejects("RL2001", source + "(is Int & t) -> t (is String & t) -> 1 }");
        rejects("RL2001", source + "(t & _) -> t }");
        check(DECLARATIONS + """
                fn f(x: (Int & (Bool & Approved)) | (String & (Bool & Declined))): Int = match x {
                    (n & (_ & is Approved)) -> n
                    (_ & (_ & is Declined)) -> 0
                }
                """);
    }

    @Test
    void guardAndExpressionPatternsUseDifferentRules() {
        rejects("RL2028", "match { true -> 1 }");
        rejects("RL2015", "match { none -> 1 _ -> 2 }");
        rejects("RL2015", "match { _ -> 1 true -> 2 }");
        for (var pattern : List.of("Declined { reason }", "(Declined { reason } & _)", "f()", "1 + 1")) {
            rejects("RL2015", DECLARATIONS + "match 1 { " + pattern + " -> 1 _ -> 2 }");
        }
        check("match true { true -> {} false -> unit }");
        check("match unit { unit -> 1 }");
        rejects("RL2028", "match 1 { 1 -> 2 }");
        rejects("RL2026", "match 1 { n -> { n = 2; n } }");
        assertThrows(ReLangTypeCheckException.class, () -> check("match 1 { n -> n }; n"));
    }

    @Test
    void nestedPatternMetadataKeepsTheSourceAndTestDistinct() {
        var checked = check(DECLARATIONS + "fn f(x: Decision & Int) = match x { (d: Alias & n) -> n _ -> 0 }");
        var binding = checked.patternSources().keySet().stream()
                .filter(p -> p instanceof ReLangParser.PatternBindingContext && p.start.getText().equals("d"))
                .findFirst().orElseThrow();
        assertEquals("Decision", checked.patternSources().get(binding).displayName());
        assertEquals("Declined", checked.typeOf(binding).displayName());
        rejects("RL2015", "fn f(h: *Int | *String) = h is *Int");
        rejects("RL2015", "fn f(h: (*Int | *String) & Int) = match h { (a: *Int & _) -> 1 _ -> 0 }");
        check("fn f(h: *Int | None) = h is *Int");
    }

    @Test
    void dynamicElementsDoNotProveCoverageOfAList() {
        var subject = "match [await request(\"read\", 1, 1, 1h)] { is [Int] -> 1";
        rejects("RL2028", subject + " }");
        check(subject + " _ -> 0 }");
        rejects("RL2028", "match [[await request(\"read\", 1, 1, 1h)]] { is [[Int]] -> 1 }");
        check("fn f(xs: [Int]) = match xs { is [Int] -> 1 }");
    }

    @Test
    void narrowingCannotOutliveTheValueThatWasTested() {
        var state = "sealed type S = A | B type A:S { n:Int } type B:S {} var x:S = A(42); ";
        assertThrows(ReLangTypeCheckException.class, () -> check(state + """
                match x { "${if true { x = B(); 1 } else { 0 }}" -> 0, is A -> x.n, is B -> 1 }
                """));
        assertThrows(ReLangTypeCheckException.class, () -> check(state + """
                var sum = 0;
                if x is A { for i in [1,2] { sum = sum + x.n; x = B() } }
                """));
        check(state + "while x is A { let n = x.n; x = B() }");
        check(state + "if x is A { for i in [1,2] { let n = x.n } }");
        check(state + """
                match x { "${if true { x = B(); 1 } else { 0 }}" -> 0, a: A -> a.n, is B -> 1 }
                """);
    }

    @Test
    void alternativeBodiesDoNotInvalidateEachOthersRefinements() {
        var prefix = "sealed type S = A | B type A:S { n:Int } type B:S {} fn f(v:S, flag: Bool): Int { var x:S=v; ";
        check(prefix + "match x { is A -> if flag { x = B(); 0 } else { x.n }, is B -> 0 } }");
        check(prefix + "if x is A { match flag { true -> { x = B(); 0 } false -> x.n } } else { 0 } }");
        rejects("RL2010", prefix + "if x is A { if flag { x = B() }; x.n } else { 0 } }");
        rejects("RL2010", prefix + "if x is A { match flag { true -> { x = B() } false -> {} }; x.n } else { 0 } }");
    }

    @Test
    void aBreakInsideANestedPatternCanExitTheLoop() {
        rejects("RL2001", """
                fn bad(): Int {
                    while true {
                        match ("x" & 0) { ("${if true { break } else { 1 }}" & _) -> 0, _ -> 0 }
                    }
                    "wrong"
                }
                """);
    }

    @Test
    void emptyListsCannotIdentifyWhichOfTwoElementTypesWasDeclared() {
        rejects("RL2015", "fn f(xs: [Int] | [String]) = xs is [Int]");
        rejects("RL2015", "fn f(xs: [Int] | [String]) = match xs { is [String] -> 1 _ -> 0 }");
        check("fn f(xs: [Int] | [String]) = xs is ([Int] | [String])");
        check("fn f(xs: [Int] | None) = xs is [Int]");
        check("fn f(xs: [Int]) = xs is [String]");
        check("fn f(x: [[Int]] | [[String]]) = x is ([[Int]] | [[String]])");
        var pairs = "type T = ([Int] & Int) | ([String] & String)\n";
        check(pairs + "fn f(x: T) = x is T");
        check(pairs + "fn f(x: T) = match x { is T -> 1 }");
    }

    @Test
    void abruptBranchesDoNotAddUnitToTheResult() {
        check("""
                fn f(x: Bool): Int = match x { true -> return 1, false -> 2 }
                for n in [1,2,3] { match n { 1 -> continue 2 -> break _ -> {} } }
                """);
    }
}
