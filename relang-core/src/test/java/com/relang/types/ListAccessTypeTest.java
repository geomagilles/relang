package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ListAccessTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "lists.re").build());
    }

    private static TypeError rejects(String text, String at) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var first = failure.getErrors().getFirst();
        assertEquals("RL2001", first.code(), failure::getMessage);
        assertEquals(at, first.sourceSnippet(), failure::getMessage);
        return first;
    }

    @Test
    void optionalityAppliesToOneStepAndPreservesTheElementContract() {
        check("""
                type Person { name: String }
                type Rows = [[Int]?]?
                fn person(xs: [Person?], i: Int): String? = xs[i]?.name
                fn optional(xs: [Person?]?, i: Int?): String? = xs?[i]?.name
                fn cell(xs: Rows, row: Int?, col: Int?): Int = xs?[row]?[col] ?? 0
                fn slice(xs: [Int]?, a: Int?, b: Int?): [Int]? = xs?[a..=b]
                fn guarded(xs: [Int]?, i: Int?): Int = if xs != none and i != none { xs[i] } else { 0 }
                fn append(xs: [Int]?, n: Int): [Int]? = xs?.append(n)
                fn nested(xs: [Int]?): Int? = xs?[xs[0]]
                fn bounds(xs: [Int]?): [Int]? = xs?[xs[0]..xs[1]]
                fn literal(): Int? = [1]?[none]
                """);
        rejects("fn f(xs: [Int]?) = xs[0]", "xs");
        rejects("fn f(xs: [Int]?) = xs.append(1)", "xs");
        rejects("fn f(xs: [Int]?, i: Int?) = xs?[i][0]", "xs?[i]");
        rejects("fn f(xs: [Int], i: Int?) = xs[i]", "i");
        rejects("fn f(xs: [Int], i: Int?) = xs[..i]", "i");
        rejects("fn f(xs: [Int], i: Int?) = xs[i..=]", "i");
        rejects("fn f(): Int = [1]?[0]", "[1]?[0]");
        rejects("fn f(): [Int] = [1]?[0..]", "[1]?[0..]");
        rejects("none?[1]", "none");
        rejects("42[0]", "42");
    }

    @Test
    void reportsEveryInvalidSelectorEvenWhenSkippedOrAfterAnExit() {
        var prefix = "let xs: [Int]? = none; if xs == none { ";
        var source = prefix + "xs?[\"bad\"] }";
        assertEquals(source.indexOf("\"bad\""), rejects(source, "\"bad\"").column());
        rejects(prefix + "xs?.append(false) }", "false");
        rejects(prefix + "xs?[none..1.0] }", "1.0");
        rejects("[1]?[if true { return 1 } else { 0 }..\"bad\"]", "\"bad\"");
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check("[1]?[true..false]"));
        assertEquals(List.of("true", "false"), failure.getErrors().stream().map(TypeError::sourceSnippet).toList());
    }

    @Test
    void selectorWritesInvalidateFactsOnTheContinuingPathsOnly() {
        var setup = "var xs: [Int]? = [1]; var n: Int? = 0; ";
        var write = "(if true { n = none; 0 } else { 1 })";
        check(setup + "if xs == none and n != none { xs?[" + write + "]; n + 1 }");
        check(setup + "if xs == none and n != none { xs?.append(" + write + "); n + 1 }");
        rejects(setup + "if n != none { xs?[" + write + "]; [1][n] }", "n");
        rejects(setup + "if n != none { xs?[none.." + write + "]; [1][n] }", "n");
        rejects(setup + "xs?[(if true { xs = none; 0 } else { 1 })..xs[0]]", "xs");
        check("fn f(xs: [Int]?): Int { xs?[if true { return 1 } else { 0 }]; let n: None = xs; 42 }");
        rejects("fn f(xs: [Int]?): Int { xs?[if true { return 1 } else { 0 }]; \"bad\" }", "\"bad\"");
        check("fn f(xs: [Int]): Int { xs?[none..if true { return 1 } else { 0 }]; \"skipped\" }");
    }

    @Test
    void unionsDoNotConvertNumericValuesOrWidenAppendSlots() {
        check("""
                let mixed: [Int | String] = [1, "two"];
                let numeric: [Int | Float] = [1.0, 2];
                let copied: [Int | Float] = numeric.append(3);
                let value: Int | Float = copied[-1];
                fn one(xs: [Int] | [String]): Int | String = xs[0]
                fn rows(xs: [Int] | [Float]): [Int] | [Float] = xs[0..]
                fn handles(a: *Int, b: *Bool): [*(Int | Bool)] = [a, b]
                """);
        rejects("let xs: [Float] = [1]", "1");
        rejects("let xs: [Int] = [1.0]", "1.0");
        rejects("[1].append(2.0)", "2.0");
        rejects("[1.0].append(2)", "2");
        rejects("fn f(xs: [Int] | [Float]) = xs.append(1)", "1");
        rejects("let xs: [Int | Float] = [1, 2.0]; let n: Int = xs[1]", "xs[1]");
    }

    @Test
    void siblingListsSupplyTheElementTypeInEitherOrder() {
        check("""
                fn values(xs: [Int]?) = xs ?? []
                fn choose(flag: Bool) { if flag { return [1] }; return [] }
                fn reverse(flag: Bool) { if flag { return [] }; [1] }
                fn select(flag: Bool) = match { flag -> [2], _ -> [] }
                fn branch(flag: Bool) = if flag { [] } else { [3] }
                let xs: [Int]? = [1];
                let ys = xs ?? [];
                let zs = if true { [1] } else { [] };
                let rs = if false { [1] } else { [] };
                let ns: [Int] = [ys[0], zs[0], rs[0], (xs ?? []).append(2)[0],
                    values(none)[0], choose(false)[0], reverse(true)[0], select(false)[0], branch(true)[0]]
                """);
        check("let xs: [Int]? = [1]; let ys = xs ?? []; ys");
        check("let ys = if true { [1] } else { [] }; ys");
        check("let ys = match { true -> [], _ -> [1] }; ys");
        check("fn g(xs: [Int]?) = xs ?? []; g(none)");
        rejects("fn f(c: Bool) = (if c { [] } else { [1] }).append(false)", "false");
        rejects("let p = ([1] & []); p", "[]");
        rejects("fn f(c: Bool) = if c { [] } else { [await request(\"echo\", 1, 1, 1h)] }", "[]");
    }

    @Test
    void optionalReturnsAndDeclaredTargetsSupplyListContextBeforeDeadArms() {
        check("""
                fn f(a: Bool, b: Bool) { if a { return [1] }; if b { return [] }; return none }
                let xs: [Int] = if true { [] } else { ["dead"] };
                let ys: [Int] = match { true -> [], _ -> ["dead"] };
                f(false, true)?.append(1)
                """);
        for (var values : List.of(List.of("none", "[]", "[1]"), List.of("[]", "none", "[1]"))) {
            check("""
                    fn f(a: Bool, b: Bool) { if a { return %s }; if b { return %s }; return %s }
                    f(false, true)?.append(2)
                    """.formatted(values.toArray()));
        }
        check("fn f(c: Bool, xs: [Int]?) = if c { xs } else { [] } f(false, none)");
        check("fn f(): [Int] = if true { [] } else { [false] }");
        check("fn f() = if true { [] } else { [1] } f().append(2)");
        rejects("let xs: [Int] = if false { [] } else { [false] }", "false");
    }

    @Test
    void listContextSurvivesIndependentReturnsAndFailurePropagation() {
        var fallible = "fn f(a: Bool, r: Int | Failure) { let v = r catch return; if a { return [v] }; return [] } ";
        check(fallible + "f(false, 1)");
        check(fallible + "let result: [Int] | Failure = f(false, 1)");
        rejects(fallible + "let result: [Int] = f(false, 1)", "f(false, 1)");
        check("fn f(a: Bool, xs: [Int] | Failure) { if a { return [] }; return xs } f(true, [1])");
        check("fn f(a: Bool, b: Bool) { if a { return [1] }; if b { return [] }; return \"x\" } f(false, true)");
        check("fn f(a: Bool) { if a { return ([1] & 1) }; return ([] & 2) } f(false)");
        check("fn f(a: Bool, o: [Int]?) { if a { return (o & 1) }; return ([] & 2) } f(false, none)");
        check("fn f(a: Bool, b: Bool) { if a { return ([1] & 1) }; if b { return ([\"s\"] & 1) }; "
                + "return ([] & 2) } f(false, false)");
        check("fn f(a: Bool, b: Bool) { if a { return await request(\"echo\", 1, 1, 1h) }; "
                + "if b { return [] }; return [1] } f(false, true)");
        check("fn f(a: Bool, o: [Int]?) { let x = []; if a { return (o & 1) }; (x & 2) } f(false, none)");
        check("fn f(a: Bool, b: Bool) { if a { return [await request(\"echo\", 1, 1, 1h)] }; "
                + "if b { return [] }; return [1] } f(false, true)");
        rejects("fn f(a: Bool, o: [Int]?) { if a { return (o & 1) }; return (2 & []) } f(true, none)", "[]");
        check("fn f(a: Bool) { if a { return ([[1]] & []) }; return ([[]] & [false]) } f(false)");
        rejects("fn f(a: Bool) { if a { return 1 }; return [] } f(true)", "[]");
        rejects("fn f(a: Bool) { if a { return ([1] & 1) }; return (1 & []) } f(true)", "[]");
    }

    @Test
    void nestedListsBorrowOnlyFromTheirCorrespondingSiblingPosition() {
        check("fn f(a: Bool) = if a { [[1]] } else { [[]] } f(false)[0].append(2)");
        check("fn f(a: Bool) = match a { true -> [[[]]], false -> [[[1]]] } f(false)[0][0].append(2)");
        check("let xs: [[Int]]? = none; (xs ?? [[]])[0].append(1)");
        check("let r = if true { [[]] } else { [[1]] }; r[0].append(1)");
        check("let r: [[Bool]] = if true { [[]] } else { [[1]] }; r[0].append(true)");
        check("let r = [[1], []]; r[1].append(2)");
        check("let r = [[[]], [[1]]]; r[0][0].append(2)");
        check("let r = [([] & [1]), ([false] & [])]; r");
        rejects("let r = [[1], []]; r[1].append(false)", "false");
        rejects("let r = [([] & [1]), ([] & [2])]; r", "[]");
        rejects("let r = [[await request(\"echo\", 1, 1, 1h)], []]; r", "[]");
        rejects("fn f(c: Bool) = if c { [[1]] } else { [[[]]] } f(false)", "[]");
    }

    @Test
    void indexingResolvesEmptyProductPositionsWithoutMergingRows() {
        var rows = "let r = [([] & [1]), ([false] & [])]; ";
        check(rows + "r[0]");
        for (var index : List.of("r[0]", "r[0..][1]", "r?[1]!")) {
            var split = rows + "let (xs & ys) = " + index + "; ";
            check(split + "xs.append(true); ys.append(1)");
            rejects(split + "xs.append(1)", "1");
            rejects(split + "ys.append(false)", "false");
        }
        check("let rows = [[([] & [1]), ([false] & [])]]; let (xs & ys) = rows[0][0]; xs.append(true)");
        var choices = "let rows = [([] & 1 & none), ([false] & none & 2)]; ";
        check(choices + "let row: [Bool] & Int & None | [Bool] & None & Int = rows[0]");
        rejects(choices + "let row: [Bool] & Int & Int = rows[0]", "rows[0]");
    }

    @Test
    void inferredContextsCannotAuthorizeAMixedLiteral() {
        for (var code : List.of(
                "fn f() = [1, \"x\"] f()",
                "fn f() { let r = [1, \"x\"]; r } f()",
                "fn f() { let r = [1, \"x\"]; let alias = r; return alias } f()",
                "fn f(a: Bool, r: Int | Failure) { let v = r catch return; if a { return [v, \"x\"] }; return [] } f(true, 1)",
                "var r = []; r = [1, \"x\"]; r",
                "var r = []; r = [1, \"x\"]; let s: [Int] = r",
                "let r: [Int] = [1] ?? [1, \"x\"]; r",
                "let bad = [1, \"x\"]; let unrelated: [Int] = [1] ?? bad; bad",
                "fn f() = [1, \"x\"] let unrelated: [Int] = if true { [1] } else { f() }; f()",
                "var r = if true { [1] } else { [\"s\"] }; r = [1, \"x\"]; r",
                "let (xs & n) = ([1, \"x\"] & 1); xs",
                "let r = [1] ?? [1, \"x\"]; r",
                "fn f(a: Bool) = if a { [[1, \"x\"]] } else { [[]] } f(true)")) {
            rejects(code, "\"x\"");
        }
        rejects("fn f() = [[1], [\"x\"]] f()", "[\"x\"]");
        check("fn f(): [Int | String] = [1, \"x\"] f()");
        check("fn f(): [Int | String] { let r = [1, \"x\"]; r } f()");
        check("fn f(xs: [Int | String]) = xs f([1, \"x\"])");
        check("type Box { xs: [Int | String] } Box([1, \"x\"])");
        check("var r: [Int | String] = []; r = [1, \"x\"]; r");
        check("var r = []; r = [1]; r");
        check("var r = []; r = [1, \"x\"]; let s: [Int | String] = r");
        check("let r: [[Int | String]] = []; r.append([1, \"x\"])");
    }

    @Test
    void appendNeedsElementEvidenceIndependentOfTheArgument() {
        var prefix = "let bad = [1, \"x\"]; ";
        rejects(prefix + "let rows = [bad]; rows.append(bad)", "\"x\"");
        rejects(prefix + "let rows = [[bad]]; rows.append([bad])", "\"x\"");
        rejects(prefix + "let a = bad; let rows = [a]; rows.append((a))", "\"x\"");
        rejects("fn bad() = [1, \"x\"] let rows = [bad()]; rows.append(bad())", "\"x\"");
        check(prefix + "let rows: [[Int | String]] = []; rows.append(bad)");
        check("let empty = []; let rows = [[1]]; rows.append(empty)");
        check("fn f(b: Bool) { let rows = if b { [[1]] } else { [[\"x\"]] }; rows.append([1, \"x\"]) } f(true)");
    }

    @Test
    void oneArgumentCallsReportTheMemberAndKeepTheOptionalListHint() {
        var setup = "type Person { name: String } let p = Person(\"a\"); ";
        for (var name : List.of("rename", "append", "isResolved")) {
            var text = (name.equals("isResolved") ? "let h = timer(1ms); h." : setup + "p.") + name + "(1)";
            var error = assertThrows(ReLangTypeCheckException.class, () -> check(text)).getErrors().getFirst();
            assertEquals(name.equals("isResolved") ? "RL2003" : "RL2010", error.code(), error::message);
            assertEquals(name, error.sourceSnippet());
            assertEquals(text.indexOf(name), error.column());
        }
        assertTrue(rejects("let xs: [Int]? = none; xs.append(1)", "xs").help().contains("optional navigation"));
    }

    @Test
    void emptyLiteralsNeedContextAtTheirOwnPosition() {
        for (var code : List.of("[]", "let xs = []", "fn empty() = []", "let xs = [[]]", "[].append(1)",
                "[][0]", "[]?[1..]", "let (xs & n) = ([] & 1); n", "for (xs & n) in [([] & 1)] { n }",
                "let (xs & ys) = ([] & []); let a: [Int] = xs; unit",
                "let n: Int = 1 ?? []; n", "let n: Int = if true { 1 } else { [] }; n")) {
            rejects(code, "[]");
        }
        check("let xs: [Int] = []; xs.append(1)");
        check("var (x & y) = ([] & 1); x = []; let a: [Int] = x");
        rejects("var (x & y) = ([] & []); x = []; let a: [Int] = x", "[]");
        check("fn empty() = []; let xs = empty(); let ys: [Int] = xs");
        check("let (xs & n) = ([] & 1); let ys: [Int] = xs; n");
        check("for (xs & n) in [([] & 1)] { let ys: [Int] = xs; n }");
        check("let p = (1 & ([] & [])); let (n & (xs & ys)) = p; let a: [Int] = xs; let b: [String] = ys");
        check("let nested: [[Int]] = [[]]; nested.append([])");
    }

    @Test
    void dynamicOperandsKeepRuntimeChecksAndTheReceiverIsPresentInsideSelectors() {
        var checked = check("""
                let xs: [Int]? = none;
                xs?[await request("lo", 0, 1, 1h)];
                [1][await request("index", 0, 1, 1h)];
                [1].append(await request("value", 1, 1, 1h))
                """);
        assertEquals(3, checked.listOperandTypes().size());
        for (var entry : checked.listOperandTypes().entrySet()) {
            var optional = entry.getKey().getText().contains("lo");
            assertEquals(optional ? "Int?" : "Int", entry.getValue().getFirst().displayName());
            var facts = checked.resumeTypes().get(entry.getKey());
            if (optional) assertEquals("[Int]", facts.values().iterator().next().displayName());
            else assertTrue(facts.isEmpty());
        }
    }
}
