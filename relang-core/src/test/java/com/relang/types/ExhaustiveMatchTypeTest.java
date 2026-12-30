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

    @Test
    void partialPayloadTestsCannotDistinguishEmptyOrPendingValues() {
        rejects("RL2015", "fn f(xs: [Int | String]) = match xs { is [Int] -> 1, _ -> 0 }");
        rejects("RL2015", DECLARATIONS + "fn f(xs: [Decision]) = xs is [Approved]");
        rejects("RL2015", "fn f(h: *(Int | String)) = h is *Int");
        rejects("RL2015", "fn f(h: *[Int | String]) = h is *[Int | Bool]");
        rejects("RL2015", "fn f(xs: [Int | String]) = xs is [Int | Bool]");
        check("fn f(xs: [Int]) = xs is [Int | String]");
        check("fn f(xs: [String]) = xs is [Int]");
    }

    @Test
    void earlyCatchAllIsLegalButWarnsWhenItHidesArms() {
        var warnings = check(DECLARATIONS +
                "fn f(d: Decision) = match d { Approved -> 1, Declined -> 0 }").warnings();
        assertEquals(1, warnings.size());
        var warning = warnings.getFirst();
        assertEquals("RL2029", warning.code().value());
        assertTrue(warning.help().contains("is Approved"));
        assertTrue(warning.fixes().isEmpty());
        assertTrue(check("match 2 { 1 -> 0, n -> n }").warnings().isEmpty());
        var product = check(DECLARATIONS + "fn f(a: Decision, b: Decision) = "
                + "match (a & b) { (Approved & Declined) -> 1, _ -> 0 }").warnings();
        assertEquals(1, product.size());
        assertEquals("RL2029", product.getFirst().code().value());
        assertTrue(product.getFirst().help().contains("is Approved"));
        assertTrue(product.getFirst().help().contains("is Declined"));
        var primitives = check("type Flag = Bool\nmatch (1 & true) { (Int & Flag) -> 1, _ -> 0 }");
        assertTrue(primitives.warnings().getFirst().help().contains("is Int"));
        assertTrue(primitives.warnings().getFirst().help().contains("is Flag"));
        assertEquals(1, check("match (1 & (2 & 3)) { (_ & (x & _)) -> x, _ -> 0 }").warnings().size());
        assertTrue(check("match (1 & 2) { (n & 2) -> n, _ -> 0 }").warnings().isEmpty());
        assertTrue(check("fn f(x: (Int & Int) | Int) = match x { (a & b) -> a, _ -> 0 }").warnings().isEmpty());
        assertTrue(check("match { true -> 1, _ -> 0 }").warnings().isEmpty());
    }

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
                    d: Declined -> { let { reason } = d; reason }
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
    void theOnlyContinuingBranchDeterminesTheRestOfTheBlock() {
        check(DECLARATIONS + """
                fn value(r: !Int): Int { if (r is Failure) { return 0 }
                    r + 1 }
                fn review(x: Decision): String {
                    if x is Declined { return x.reason }
                    x.reviewer
                }
                fn negated(x: Decision): String {
                    if x is not Alias { return x.reviewer }
                    x.reason
                }
                fn left(x: Decision): String {
                    if x is Declined {} else { return "other" }
                    x.reason
                }
                fn right(x: Decision): String {
                    if x is Declined { return x.reason } else {}
                    x.reviewer
                }
                fn exitingWrite(v: Decision): String {
                    var x: Decision = v
                    if x is Declined { x = Approved("new"); return "stop" }
                    x.reviewer
                }
                value(4)
                """);
        var prefix = DECLARATIONS + "fn f(v: Decision): String { var x: Decision = v; ";
        rejects("RL2010", prefix + "if x is Declined { return x.reason } else { x = Declined(\"x\") }; x.reviewer }");
        rejects("RL2010", prefix + "if x is not Declined { return x.reviewer }; x = Approved(\"x\"); x.reason }");
        rejects("RL2010", prefix + "if x is Declined {} else {}; x.reason }");
    }

    @Test
    void nestedGuardsOnlyRefineOuterBindingsThatSurviveTheJoin() {
        check("""
                fn f(r: Int | Failure, flag: Bool): Int {
                    if flag { if r is Failure { return 0 } } else { return 0 }
                    r + 1
                }
                """);
        rejects("RL2006", """
                fn f(r: !Int, flag: Bool): Int {
                    if flag {
                        let r: !Int = 4
                        if r is Failure { return 0 }
                    } else { return 0 }
                    r + 1
                }
                """);
        rejects("RL2010", DECLARATIONS + """
                fn f(v: Decision, flag: Bool): String {
                    var x: Decision = v
                    if flag {
                        if x is Approved { return "" }
                        x = Approved("new")
                    } else { return "" }
                    x.reason
                }
                """);
        check(DECLARATIONS + """
                fn f(v: Decision, flag: Bool): String {
                    var x: Decision = v
                    if flag {
                        x = v
                        if x is Approved { return "" }
                    } else { return "" }
                    x.reason
                }
                """);
    }

    @Test
    void booleanPathsCarryOnlyFactsThatAreStillTrue() {
        check(DECLARATIONS + """
                fn both(x: Decision, flag: Bool): String = if x is Alias and flag { x.reason } else { "" }
                fn opposite(x: Decision): String = if not (x is Declined) { x.reviewer } else { x.reason }
                fn chained(x: Decision, flag: Bool): Bool = x is Declined and flag and x.reason == "r"
                fn either(x: Decision, flag: Bool): String {
                    if x is Approved or flag { return "" }
                    x.reason
                }
                fn guard(x: Decision, flag: Bool): String {
                    if not (x is Declined and flag) { return "" }
                    x.reason
                }
                """);
        var prefix = DECLARATIONS + "fn f(v: Decision, flag: Bool): String { var x: Decision = v; ";
        rejects("RL2010", prefix + "if x is Declined or flag { x.reason } else { \"\" } }");
        rejects("RL2010", prefix + "if x is Approved and flag { return \"\" }; x.reason }");
        rejects("RL2010", prefix + "if x is Declined and (if flag { x = Approved(\"a\"); true } else { true }) "
                + "{ x.reason } else { \"\" } }");
        rejects("RL2010", prefix + "if x is Approved or (if flag { x = Approved(\"a\"); false } else { false }) "
                + "{ return \"\" }; x.reason }");
    }

    @Test
    void completeFamilyTestsEliminateTheWholeAlternativeOnTheNegativePath() {
        check(DECLARATIONS + """
                fn listCase(x: [Decision] | Int): Int = if x is [Approved | Declined] { 0 } else { x + 1 }
                fn handleCase(x: *Decision | Int): Int = if x is *(Approved | Declined) { 0 } else { x + 1 }
                fn pairCase(x: (Decision & Int) | Int): Int =
                    if x is ((Approved | Declined) & Int) { 0 } else { x + 1 }
                fn negated(x: [Decision] | Int): Int = if x is not [Approved | Declined] { x + 1 } else { 0 }
                fn shortCircuit(x: [Decision] | Int): Bool = x is [Approved | Declined] or x > 0
                fn early(x: [Decision] | Int): Int {
                    if x is [Approved | Declined] { return 0 }
                    x + 1
                }
                """);
        rejects("RL2006", DECLARATIONS +
                "fn f(x: Decision | Int): Int = if x is Approved { 0 } else { x + 1 }");
    }

    @Test
    void testsIntersectRatherThanReplaceTheInputAlternatives() {
        check(DECLARATIONS + """
                type Other { n: Int }
                fn g(x: Approved | Other): Int = 1
                fn viaCall(x: Approved | Other): Int = match x { is Decision -> g(x), is Other -> 2 }
                fn viaField(x: Approved | Other): String = match x { is Choice -> x.reviewer, is Other -> "" }
                fn wider(x: Int?): Int = if x is (Int | String) { x + 1 } else { 0 }
                fn narrower(x: Decision): String = if x is (Approved | Other) { x.reviewer } else { x.reason }
                fn row(x: (Int | String) & Bool): Int {
                    if x is (Int & (Bool | String)) { let (n & flag) = x; n + 1 } else { 0 }
                }
                viaCall(Approved("a"))
                """);
        rejects("RL2010", DECLARATIONS + "type Other {} fn f(x: Approved | Other): String = "
                + "if x is Decision { x.reason } else { \"\" }");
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
        for (var pattern : List.of("{ reason }", "({ reason } & _)")) {
            assertThrows(ReLangSyntaxException.class,
                    () -> check(DECLARATIONS + "match 1 { " + pattern + " -> 1 _ -> 2 }"));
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
