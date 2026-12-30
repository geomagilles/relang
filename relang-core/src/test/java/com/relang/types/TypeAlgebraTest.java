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

class TypeAlgebraTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "algebra.re").build());
    }

    private static TypeError rejects(String code, String text) {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(text), text).getErrors().getFirst();
        assertEquals(code, error.code(), text);
        return error;
    }

    @Test
    void aliasesResolveForwardAndReportCyclesEvenWhenUnused() {
        check("type Pair = A & A type A = B type B = Int let (a & b): Pair = (2 & 2); a + b");
        for (var code : List.of("type A = A", "type A = B type B = [A]", "type A = (Int & A)?",
                "type A = B | String type B = *(A?)", "type A = Int type A = Bool")) {
            rejects("RL2020", code);
        }
        for (var text : List.of("type None { x: Int }", "type None = String", "type None = A type A {}",
                "signal None {}", "type None {} type S = None")) {
            var error = rejects("RL2020", text);
            assertEquals("None", error.sourceSnippet());
            assertEquals(text.indexOf("None"), error.column());
        }
    }

    @Test
    void normalizeSetsWithoutChangingProductShapeOrNumericAlternatives() {
        var source = check("""
                type A = None? type I = Int | Int type Pair = I & I
                type Choice = ((I | Float) | Int) | None
                fn a(x: A) = x
                fn b(x: (I?)?) = x
                fn c(x: Int | None) = x
                fn d(x: Pair | Bool) = x
                fn e(x: Bool | Int & Int) = x
                fn f(x: Choice) = x
                fn g(x: (Float | Int)?) = x
                fn h(x: *I?) = x
                fn i(x: *(I?)) = x
                fn j(x: (Int & Int) & Int) = x
                fn k(x: Int & Int & Int) = x
                fn l(x: Int & (Int & Int)) = x
                """).functions();
        assertEquals("None", source.get("a").returnType().displayName());
        assertEquals("Int?", source.get("b").returnType().displayName());
        assertEquals(source.get("b").returnType(), source.get("c").returnType());
        assertEquals(source.get("d").returnType(), source.get("e").returnType());
        assertEquals(source.get("f").returnType(), source.get("g").returnType());
        assertEquals("Float | Int | None", source.get("g").returnType().displayName());
        assertEquals("Awaitable<Int>?", source.get("h").returnType().displayName());
        assertEquals("Awaitable<Int?>", source.get("i").returnType().displayName());
        assertEquals(source.get("j").returnType(), source.get("k").returnType());
        assertNotEquals(source.get("j").returnType(), source.get("l").returnType());
        assertThrows(ReLangSyntaxException.class, () -> check("fn f(x: Int??) = x"));
    }

    @Test
    void productGroupingAndBindingShapeAreChecked() {
        check("let (a & b & c) = (1 & true & 3); if b { (a + c) as Float }");
        check("let ((a & b) & (c & d)) = ((1 & 2) & (3 & 4)); a + b + c + d");
        check("for (a & (b & c)) in [(1 & (2 & 3))] { (a + b + c) as Float }");
        check("var (a & b) = (1 & true); a = 2; b = false");
        for (var code : List.of("let (a & b) = 1", "let (a & b & c) = (1 & (2 & 3))",
                "let (a & (b & c)) = (1 & 2 & 3)", "for (a & b) in [1] { a }",
                "let v: Int & (Int & Int) = (1 & 2 & 3)", "let v: Int & String = (\"s\" & 1)")) {
            rejects("RL2001", code);
        }
        rejects("RL2020", "let (a & a) = (1 & 2)");
        rejects("RL2018", "for (a & b) in [(1 & 2)] { a }; b");
        for (var code : List.of("let p = 2 & 3", "fn pair(x: Int & Int) = x; pair(1 & 2)")) {
            var error = assertThrows(ReLangSyntaxException.class, () -> check(code)).getErrors().getFirst();
            assertEquals("RL1002", error.code());
            assertEquals("&", error.sourceSnippet());
        }
    }

    @Test
    void aliasesRetainRequiredSlotsAndUnwrapOnlyAbsence() {
        var prefix = "type I = Int type A = I type Box { n: A } ";
        for (var text : List.of("let n: A = none", "var n: A = 1; n = none",
                "fn f(n: A) = n; f(none)", "Box(n: none)", "fn f(): A = none",
                "let x: A & (A & A) = (1 & (none & 3))", "let x: [A | Float] = [none]")) {
            assertEquals("none", rejects("RL2001", prefix + text).sourceSnippet());
        }
        var checked = check(prefix + "fn f(x: A? | Failure) = x!; fn g(x: A | None) = x!;");
        assertEquals("Failure | Int", checked.functions().get("f").returnType().displayName());
        assertEquals("Int", checked.functions().get("g").returnType().displayName());
    }

    @Test
    void unwrapRequiresNoneAndAtLeastOneOtherTopLevelAlternative() {
        for (var type : List.of("None?", "None | None", "Missing", "Missing | None")) {
            var error = rejects("RL2006", "type Missing = None; fn f(x: " + type + ") = x!");
            assertEquals("x!", error.sourceSnippet());
            assertTrue(error.help().contains("present alternative"));
        }
        for (var type : List.of("Int", "Int | String", "[Int?]", "Int? & String", "Failure", "!Int", "*Int")) {
            var source = "fn f(result: " + type + ") = result!";
            var error = rejects("RL2006", source);
            assertEquals("!", error.sourceSnippet());
            assertEquals(source.lastIndexOf('!'), error.column());
        }
        rejects("RL2006", "fn twice(x: Int?) = x!!");
        rejects("RL2006", "fn bad(x: !Int) = (x catch return)!");
        rejects("RL2006", "fn bad() = (await request(\"echo\", 1, 1, 1h))!");
        var failure = rejects("RL2006", "fn bad(result: !Int) = result!");
        assertTrue(failure.help().contains("result catch return"));
        assertTrue(failure.help().contains("result catch fallback"));
        var handle = rejects("RL2006", "fn bad(task: *Int) = await task!");
        assertTrue(handle.help().contains("before `await`"));
        assertFalse(handle.help().contains("(await task catch return)!"));
        var optional = rejects("RL2006", "fn bad(task: *(Int?)) = await task!");
        assertTrue(optional.help().contains("(await task catch return)!"));
        for (var type : List.of("None", "Failure?", "[Int?]")) {
            var plain = rejects("RL2006", "fn bad(task: *(" + type + ")) = await task!");
            assertFalse(plain.help().contains("(await task catch return)!"));
        }
        for (var suffix : List.of("", " catch return")) {
            var opaque = rejects("RL2006", "fn bad() = (await request(\"echo\", 1, 1, 1h)" + suffix + ")!");
            assertTrue(opaque.help().contains("explicit optional type"));
        }
    }

    @Test
    void unwrapKeepsFailureAndRemovesOnlyTheImmediateAbsence() {
        var checked = check("""
                type Box { next: Item? } type Item { count: Int? }
                fn chain(value: Box?) = value!.next!.count!
                fn keep(value: Failure?) = value!
                fn variant(value: ActionFailed | None | Int) = value!
                fn handle(task: *Int?) = await task!
                fn data(task: *(Int?)): !Int = (await task catch return)!
                fn keepFailure(task: *(Int?)) = (await task)!
                fn discard(value: !Int?): String { value!; "ok" }
                """).functions();
        assertEquals("Int", checked.get("chain").returnType().displayName());
        assertEquals("Failure", checked.get("keep").returnType().displayName());
        assertEquals("ActionFailed | Int", checked.get("variant").returnType().displayName());
        assertEquals("Failure | Int", checked.get("handle").returnType().displayName());
        assertEquals("Failure | Int", checked.get("keepFailure").returnType().displayName());
    }

    @Test
    void onlyContiguousJoinsExpandIntoTheParentProduct() {
        var checked = check("""
                fn pair() = timer(1ms) and timer(2ms)
                let direct = timer(1ms) and timer(2ms)
                var changed = direct
                changed = pair()
                let a = timer(0ms) and direct
                let b = timer(0ms) and changed
                let c = timer(0ms) and pair()
                let d = timer(0ms) and timer(1ms) and timer(2ms)
                let e = timer(0ms) and (timer(1ms) and timer(2ms))
                """);
        var joins = checked.tree().command().stream().map(command -> command.statement())
                .filter(ReLangParser.StatementLetContext.class::isInstance)
                .map(ReLangParser.StatementLetContext.class::cast)
                .filter(statement -> statement.expr() instanceof ReLangParser.ExprAndContext)
                .map(statement -> (ReLangParser.ExprAndContext) statement.expr()).toList();
        assertFalse(checked.flattenJoin(joins.get(1).right, "and"));
        assertFalse(checked.flattenJoin(joins.get(1).right, "or"));
        assertFalse(checked.flattenJoin(joins.get(2).right, "and"));
        assertFalse(checked.flattenJoin(joins.get(3).right, "and"));
        assertEquals(checked.typeOf(joins.get(2)), checked.typeOf(joins.get(3)));
        assertEquals(checked.typeOf(joins.get(1)), checked.typeOf(joins.get(2)));
        assertTrue(checked.flattenJoin(joins.get(4).left, "and"));
        assertFalse(checked.flattenJoin(joins.get(5).right, "and"));
        assertNotEquals(checked.typeOf(joins.get(4)), checked.typeOf(joins.get(5)));
        assertEquals(checked.typeOf(joins.get(1)), checked.typeOf(joins.get(5)));
    }

    @Test
    void onlyContiguousRacesExpandIntoTheParentOperation() {
        var checked = check("""
                let a = timer(1ms)
                let b = timer(2ms)
                let pair = a or b
                let direct = a or b or a
                let grouped = (a or b) or a
                let previous = pair or a
                let repeated = pair or pair
                """);
        var races = checked.tree().command().stream()
                .map(command -> ((ReLangParser.StatementLetContext) command.statement()).expr())
                .filter(ReLangParser.ExprOrContext.class::isInstance)
                .map(ReLangParser.ExprOrContext.class::cast).toList();
        assertTrue(checked.flattenJoin(races.get(1).left, "or"));
        for (var race : races.subList(2, races.size())) {
            assertFalse(checked.flattenJoin(race.left, "or"));
            assertFalse(checked.flattenJoin(race.right, "or"));
        }
    }

    @Test
    void emptyListContextSurvivesProductAndLoopBindings() {
        check("let (xs & n) = ([] & 1); let ys: [Int] = xs; n + 1");
        check("let pair = (1 & ([] & [])); let (n & (xs & ys)) = pair; let a: [Int] = xs; let b: [Bool] = ys");
        check("for (xs & n) in [([] & 1)] { let ys: [Int] = xs; n + 1 }");
        check("let pairs = [(([] & 1) & true)]; for ((xs & n) & ok) in pairs { let ys: [String] = xs }");
        rejects("RL2001", "let (xs & n) = ([] & 1); let invalid: Int = xs");
        rejects("RL2001", "for (xs & n) in [([] & 1)] { for item in xs { item } }");
        rejects("RL2001", "for (xs & n) in [] { n }");
    }

    @Test
    void dynamicSiblingsDoNotChangeTheProvenanceOfEmptyLists() {
        var reply = "await request(\"echo\", 1, 1, 1h)";
        var pair = "([] & " + reply + ")";
        var loop = "for item in xs { item }";
        for (var code : List.of(
                "let (xs & n) = " + pair + "; " + loop,
                "for (xs & n) in [" + pair + "] { " + loop + " }",
                "let p = " + pair + "; let (xs & n) = p; " + loop,
                "let rows = [(" + reply + " & ([] & 1))]; for (n & (xs & i)) in rows { " + loop + " }",
                "let (n & p) = (true & " + pair + "); let (xs & i) = p; " + loop)) {
            assertEquals("xs", rejects("RL2001", code).sourceSnippet());
            check(code.replace(loop, "let typed: [Int] = xs;"));
        }
        check("let (xs & n) = ([" + reply + "] & []); let other: [Int] = n; for item in xs { let typed: Int = item }");
        check("var p = " + pair + "; p = ([" + reply + "] & 2); let (xs & n) = p; "
                + "for item in xs { let typed: Int = item }");
    }

    @Test
    void preservesListPositionsAcrossUnionsOnEitherSideOfAssignment() {
        for (var initial : List.of("([] & [] & 1), ([] & [] & true)", "([] & [] & true), ([] & [] & 1)")) {
            for (var rows : List.of("([] & [1] & 1)", "([] & [1] & 1), ([] & [2] & true)",
                    "([] & [2] & true), ([] & [1] & 1)", "([] & [await request(\"echo\", 1, 1, 1h)] & true)")) {
                var code = "var ps = [" + initial + "]; ps = [" + rows + "]; for (xs & ys & n) in ps { ";
                check(code + "let xType: [Int] = xs; let yType: [Int] = ys; for item in ys { item } }");
                assertEquals("xs", rejects("RL2001", code + "for item in xs { item } }").sourceSnippet());
            }
        }
    }

    @Test
    void inferEmptyListPositionsFromCompatibleProductRowsOnly() {
        var loop = "for (xs & ys) in ps { for x in xs { x + 1 }; for y in ys { y + 1 } }";
        for (var rows : List.of("[([] & [1]), ([2] & [])]", "[([2] & []), ([] & [1])]")) {
            check("for (xs & ys) in " + rows + " { for x in xs { x + 1 }; for y in ys { y + 1 } }");
            check("var ps = " + rows + "; ps = [([3] & [4])]; " + loop);
            rejects("RL2001", "var ps = " + rows + "; ps = [([false] & [4])]; " + loop);
        }
        check("let b = true; let rows = if b { [([] & 1)] } else { [([1] & 2)] }; "
                + "for (xs & n) in rows { for item in xs { item + 1 } }");
        check("let b = true; let (xs & n) = if b { ([] & true) } else { ([1] & 1) }; for x in xs { x + 1 }");
        check("for ((xs & n) & ok) in [(([] & 1) & true), (([1] & 2) & false)] { for x in xs { x + 1 } }");
        check("for (xs & n) in [([] & 1), ([1] & await request(\"echo\", 1, 1, 1h))] { for x in xs { x + 1 } }");
        rejects("RL2001", "for (xs & n) in [([] & 1), ([1] & 2), ([true] & 3)] { let wrong: [Int] = xs }");
        rejects("RL2001", "var ps = [([] & 1 & none), ([2] & none & 1)]; ps = [([3] & 1 & 1)]");
    }

    @Test
    void nestedChoicesSupplyContextOnlyToTheProjectedList() {
        var prefix = "fn row(b: Bool) = if b { ([] & 1) } else { ([1] & 2) } let b = true; ";
        var use = "for x in xs { x + n + m }";
        for (var expr : List.of("row(b)", "(if b { ([] & 1) } else { ([1] & 2) })")) {
            check(prefix + "let ((xs & n) & m) = (" + expr + " & 3); " + use);
            check(prefix + "let (m & (xs & n)) = (3 & " + expr + "); " + use);
            check(prefix + "for ((xs & n) & m) in [(" + expr + " & 3)] { " + use + " }");
            check(prefix + "var (p & m) = (" + expr + " & 3); p = ([2] & 4); let (xs & n) = p; " + use);
            rejects("RL2001", prefix + "var (p & m) = (" + expr + " & 3); p = ([true] & 4)");
        }
        var reply = "await request(\"echo\", 1, 1, 1h)";
        check(prefix + "let ((xs & n) & other) = (row(b) & " + reply + "); for x in xs { x + n }");
        rejects("RL2001", prefix + "let ((xs & n) & m) = ((if b { ([" + reply
                + "] & 1) } else { ([1] & 2) }) & 3); " + use);
    }

    @Test
    void laterWritesDoNotSpecializeEarlierEmptyRowReads() {
        for (var choice : List.of("if true { ([] & 1) } else { (\"s\" & true) }",
                "if false { (\"s\" & true) } else { ([] & 1) }",
                "match { true -> ([] & 1), _ -> (\"s\" & true) }")) {
            var init = "var r = " + choice + "; ";
            var write = "r = (\"a\" & false); ";
            var read = "let q: [Int] & Int = r; ";
            check(init + read + write);
            check(init + "let (xs & n) = r; let q: [Int] = xs; n + 1; " + write);
            check("var (r & n) = ((" + choice + ") & 1); " + read + write);
            rejects("RL2001", init + write + read);
            rejects("RL2001", init + "let q: [Int] & Bool = r; " + write);
        }
        var prefix = "type Row = [Int] & Int | [String] & Bool fn take(r: Row): Int = 1 let b = true; ";
        var expr = "(if b { ([] & 1) } else { ([\"s\"] & true) })";
        for (var init : List.of("var r = " + expr, "var (r & n) = (" + expr + " & 2)",
                "var (n & (r & m)) = (1 & (" + expr + " & 2))")) {
            check(prefix + init + "; take(r); r = ([\"a\"] & false)");
            rejects("RL2001", prefix + init + "; r = ([\"a\"] & 2); take(r)");
        }
        var rows = "[([] & 1), ([\"s\"] & true)]";
        check(prefix + "for r in " + rows + " { take(r) }");
        rejects("RL2001", prefix + "for r in " + rows + " { let wrong: [Int] & Int = r }");
        check(prefix + "var rs = " + rows + "; let saved: [Row] = rs; rs = [([\"a\"] & false)]");
        check(prefix + "var p = (1 & (" + rows + " & 2)); let saved: Int & ([Row] & Int) = p; "
                + "p = (2 & ([([\"a\"] & false)] & 3))");
        rejects("RL2001", prefix + "var rs = " + rows + "; rs = [([\"a\"] & 2)]; let saved: [Row] = rs");
    }

    @Test
    void declaredProductUnionsSupplyTheirOwnEmptyListContext() {
        var row = "type Row = [Int] & Int | [String] & Bool ";
        for (var expr : List.of("if b { ([] & 1) } else { ([\"s\"] & true) }",
                "match b { true -> ([\"s\"] & true), _ -> ([] & 1) }")) {
            for (var code : List.of("fn f(b: Bool): Row = " + expr,
                    "fn f(b: Bool): Row { let value = " + expr + "; value }",
                    "fn accept(r: Row): Row = r; let b = true; accept(" + expr + ")",
                    "let b = true; let r: Row = " + expr,
                    "let b = true; let value = " + expr + "; let r: Row = value")) {
                check(row + code);
                rejects("RL2001", row + code.replace("[]", "[false]"));
            }
        }
        for (var rows : List.of("[([] & 1), ([\"s\"] & true)]", "[([\"s\"] & true), ([] & 1)]")) {
            check(row + "let rs: [Row] = " + rows);
            check(row + "let xs = " + rows + "; let rs: [Row] = xs");
            rejects("RL2001", row + "let xs = " + rows.replace("[]", "[\"s\"]") + "; let rs: [Row] = xs");
        }
    }

    @Test
    void skippedUnknownSiblingsNeitherEraseKnownChoicesNorWidenTheirOwnSlots() {
        for (var pair : List.of("if true { (1 & []) } else { (\"s\" & []) }",
                "if false { (\"s\" & []) } else { (1 & [1]) }",
                "match { true -> (1 & [1]), _ -> (\"s\" & []) }",
                "if true { (1 & [1]) } else { (\"s\" & await request(\"echo\", 1, 1, 1h)) }")) {
            var init = "var (x & y) = " + pair + "; ";
            check(init + "let checked: [Int] = y; let n = x + 1; x = \"s\"; x");
            rejects("RL2001", init + "x = false");
        }
        var rows = "if true { (1 & [1]) } else { (\"s\" & []) }";
        rejects("RL2001", "var (x & y) = " + rows + "; x = \"s\"; y = [false]");
        rejects("RL2001", "var p = " + rows + "; p = (\"s\" & [false])");
        check("var (a & (x & y)) = (1 & (" + rows + ")); x = \"s\"; x");
    }

    @Test
    void writtenLeavesRetainSkippedAlternativesAndNarrowInitialReads() {
        for (var rows : List.of("if true { ([] & 2) } else { ([1] & 3) }",
                "if false { ([1] & 3) } else { ([] & 2) }")) {
            var init = "var (x & y) = " + rows + "; ";
            check(init + "x = [2]; for i in x { let n: Int = i; n + y }");
            rejects("RL2001", init + "x = 2");
            rejects("RL2001", init + "x = [2]; for i in x { let n: Bool = i }");
        }
        var pair = "if true { (1 & 2) } else { (\"s\" & true) }";
        var declaration = "var (x & y) = " + pair + "; ";
        check(declaration + "let original = x + y; x = \"s\"; y + 1");
        check("var (a & (x & y)) = (1 & (" + pair + ")); x = \"s\"; a + y");
        check("var (x & y) = ((if true { 1 } else { \"s\" }) & 2); x = \"s\"");
        rejects("RL2001", declaration + "x = false");
        rejects("RL2001", declaration + "x = \"s\"; let n: Int = x");
        rejects("RL2001", "var (x & y): Int & Int = " + pair + "; x = \"s\"");
    }

    @Test
    void reassignedRowsCombineEvidenceForEachListAcrossAlternatives() {
        for (var rows : List.of("([] & [1]), ([2] & [1])", "([2] & [1]), ([] & [1])",
                "([1] & []), ([] & [2])", "([] & [2]), ([1] & [])",
                "([] & [await request(\"echo\", 1, 1, 1h)]), ([2] & [])",
                "([2] & []), ([] & [await request(\"echo\", 1, 1, 1h)])")) {
            var code = "var ps = [([] & [])]; ps = [" + rows + "]; for (xs & ys) in ps { ";
            check(code + "let xType: [Int] = xs; let yType: [Int] = ys; for item in ys { item } }");
            check(code + "let xType: [Int] = xs; let yType: [Int] = ys; for item in xs { item } }");
        }
        for (var rows : List.of("([] & [1]), ([] & [])", "([] & []), ([] & [2])")) {
            var code = "var ps = [([] & [])]; ps = [" + rows + "]; for (xs & ys) in ps { ";
            check(code + "let xType: [Int] = xs; let yType: [Int] = ys; for item in ys { item } }");
            assertEquals("xs", rejects("RL2001", code + "for item in xs { item } }").sourceSnippet());
        }
    }

    @Test
    void reassignmentPreservesEachUnfilledListInAnInitiallyEmptyProduct() {
        for (var item : List.of("await request(\"echo\", 1, 1, 1h)", "1")) {
            var rows = "var ps = [([] & [])]; ps = [([] & [" + item + "])]; for (xs & ys) in ps { ";
            check(rows + "let xType: [Int] = xs; let yType: [Int] = ys; for item in ys { let typed: Int = item } }");
            assertEquals("xs", rejects("RL2001", rows + "for item in xs { item } }").sourceSnippet());
            var prefix = "var p = ([] & []); p = ([] & [" + item + "]); ";
            var bind = "let (xs & ys) = p; ";
            for (var extra : List.of("", "p = ([] & []); ")) {
                var code = prefix + extra + bind;
                assertEquals("xs", rejects("RL2001", code + "for item in xs { item }").sourceSnippet());
                check(code + "let xType: [Int] = xs; let yType: [Int] = ys; for item in ys { let typed: Int = item }");
            }
            check(prefix + "p = ([" + item + "] & []); " + bind
                    + "let xType: [Int] = xs; let yType: [Int] = ys; for item in xs { item }; for item in ys { item }");
        }
    }

    @Test
    void unknownProductDiagnosticsSuggestWhereToDeclareTheType() {
        var reply = "(await request(\"echo\", (1 & 2), 1, 1h) catch return)";
        for (var code : List.of("let (a & b) = " + reply,
                "let r = (" + reply + " & 3); let ((a & b) & c) = r")) {
            var error = rejects("RL2001", code);
            assertEquals("(a & b)", error.sourceSnippet());
            assertEquals("The product type of this value is unknown", error.message());
            assertTrue(error.help().contains("let (a & b): Int & Int"));
        }
        var loop = rejects("RL2001", "for (a & b) in [" + reply + "] { a }");
        assertTrue(loop.help().contains("let pairs: [Int & Int]"));
        check("let (a & b): Int & Int = " + reply);
        check("let pairs: [Int & Int] = [" + reply + "]; for (a & b) in pairs { a + b }");

        for (var source : List.of("1", "[" + reply + "]", "(1 & 2)")) {
            var failure = assertThrows(ReLangTypeCheckException.class,
                    () -> check("let ((a & b) & c) = " + source));
            assertEquals(1, failure.getErrors().size());
            assertTrue(failure.getErrors().getFirst().help().contains("order and nesting"));
        }
    }

    @Test
    void aliasesResolveToConcreteRecords() {
        var declarations = "type Status = Paid type S = Status type Paid { id: Int } type Alias = S | Status ";
        var checked = check(declarations + "let value: Status = Paid(id: 1); let viaAlias: S = value");
        var types = new ReLangTypeChecker().collectTypes(checked.tree());
        assertEquals(java.util.Set.of("Paid"), types.keySet());
        rejects("RL2001", declarations + "type Other = Pending type Pending {} let wrong: Other = Paid(id: 1)");
    }

    @Test
    void nominalAliasesResolveToTheDeclaredRecordOrSignal() {
        var checked = check("""
                type Box { n: Int }
                type B = Box
                signal Ready { n: Int }
                type R = Ready
                type Real = Float
                fn record() = B(n: 1)
                fn listen() = receive<R>()
                fn cast() = 1 as (Real)
                """);
        assertEquals("Box", checked.functions().get("record").returnType().displayName());
        assertEquals("Awaitable<Ready>", checked.functions().get("listen").returnType().displayName());
        assertEquals("Float", checked.functions().get("cast").returnType().displayName());
    }

    @Test
    void aliasesParticipateInRepeatedArgumentWarningsWhileNominalRecordsRemainDistinct() {
        var code = "type A = Int type B = A fn f(a: A, b: B) = a; f(1, 2)";
        assertEquals("RL2023", check(code).warnings().getFirst().code().value());
        assertTrue(check("type A { x: Int } type B { x: Int } fn f(a: A, b: B) = a; "
                + "f(A(x: 1), B(x: 2))").warnings().isEmpty());
    }

    @Test
    void keepsWholeProductsWhenJoiningCorrelatedChoices() {
        var prefix = "type Choice = Int & None | None & Int ";
        var choice = "if b { (1 & none) } else { (none & 2) }";
        check(prefix + "fn choose(b: Bool): Choice = " + choice);
        check(prefix + "fn choose(b: Bool): Choice { let pair = " + choice + "; pair }");
        check(prefix + "let xs: [Choice] = [(1 & none), (none & 2)]");
        check(prefix + "for (x & y) in [(1 & none), (none & 2)] { let sum: Int? = x +? y }");
        rejects("RL2001", prefix + "let wrong: Choice = (none & none)");
        rejects("RL2001", prefix + "let wrong: Choice = (1 & 2)");
        rejects("RL2001", prefix + "fn wrong(b: Bool): Int & None = " + choice);
    }

    @Test
    void warnsForEachUnwrittenLeafAndOffersOnlySafeSharedEdits() {
        var warnings = check("var (a & b) = (1 & 2); a + b").warnings();
        assertEquals(2, warnings.size());
        for (var warning : warnings) {
            assertEquals("RL2027", warning.code().value());
            assertEquals("let", warning.fixes().getFirst().edits().getFirst().newText());
        }
        assertEquals(5, warnings.getFirst().primaryRange().startColumn());
        assertEquals(9, warnings.getLast().primaryRange().startColumn());
        var partial = check("var (a & (b & c)) = (1 & (2 & 3)); a = 4; c = 5; a + b + c").warnings();
        assertEquals(1, partial.size());
        assertTrue(partial.getFirst().message().contains("'b'"));
        assertTrue(partial.getFirst().fixes().isEmpty());
        assertTrue(check("var (a & b) = (1 & 2); a = 4; b = 5").warnings().isEmpty());
    }

    @Test
    void expansionBudgetCountsRepeatedSubtreesBeforeHashingOrRendering() {
        var declarations = new StringBuilder("type A0 = Int\n");
        for (int i = 1; i <= 35; i++) {
            var previous = "A" + (i - 1);
            declarations.append("type A").append(i).append(" = ").append(previous)
                    .append(" & ").append(previous).append("\n");
            if (i == 11) {
                check(declarations + "fn ok(x: A11) = x");
                var inferred = rejects("RL2020", declarations + "fn tooBig(x: A11) = (x & x)");
                assertEquals("x & x", inferred.sourceSnippet());
            }
        }
        var error = rejects("RL2020", declarations + "fn oversized(x: A35) = x");
        assertEquals("A12", error.sourceSnippet());
        assertTrue(error.message().contains("4096"), error::message);
        assertTrue(error.message().length() < 200);
        check(declarations.toString().replace(" & ", " | "));
    }

    @Test
    void inferredProductsAndJoinMetadataCannotBypassTheExpansionBudget() {
        var products = new StringBuilder("let p0 = 1;\n");
        for (int i = 1; i <= 35; i++) {
            var previous = "p" + (i - 1);
            products.append("let p").append(i).append(" = (").append(previous)
                    .append(" & ").append(previous).append(");\n");
            if (i == 11) check(products + "unit");
        }
        var error = rejects("RL2020", products + "unit");
        assertEquals("p11 & p11", error.sourceSnippet());
        assertEquals(13, error.line());
        var joins = products.toString().replace("p0 = 1", "p0 = timer(1ms)");
        var limit = rejects("RL2020", joins.replace(" & ", " and ") + "unit");
        assertTrue(limit.sourceSnippet().contains(" and "), limit::sourceSnippet);
        // A named race has one identity. Its two direct edges need no transitive expansion.
        check(joins.replace(" & ", " or ") + "unit");
        // A contiguous race counts every direct handle even when all payload types normalize to one.
        var large = new StringBuilder("type A0 = Int\n");
        for (int i = 1; i <= 9; i++) {
            large.append("type A").append(i).append(" = A").append(i - 1).append(" & A").append(i - 1).append("\n");
        }
        large.append("fn race(a: *A9) = a or a or a");
        check(large.toString());
        assertEquals("a or a or a or a", rejects("RL2020", large + " or a").sourceSnippet());
    }

    @Test
    void deepAliasReferencesFailWithALocatedDiagnostic() {
        var chain = new StringBuilder();
        for (int i = 0; i < 200; i++) chain.append("type A").append(i).append(" = A").append(i + 1).append("\n");
        rejects("RL2020", chain + "type A200 = Int");
        rejects("RL2020", "type Deep = " + "*".repeat(150) + "Int");
    }
}
