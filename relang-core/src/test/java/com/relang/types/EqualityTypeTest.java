package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EqualityTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "equality.re").build());
    }

    private static void rejects(String text, String at) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var error = failure.getErrors().getFirst();
        assertEquals("RL2006", error.code(), failure::getMessage);
        assertEquals(at, error.sourceSnippet(), failure::getMessage);
        assertEquals(text.lastIndexOf(at), error.column(), failure::getMessage);
        assertFalse(error.help().isBlank());
        assertTrue(error.fixes().isEmpty());
    }

    @Test
    void allNumericComparisonsRequireOneNumericTypeEvenForConstants() {
        for (var op : List.of("==", "!=", "<", "<=", ">", ">=")) {
            for (var left : List.of("42", "42.0")) {
                var right = left.equals("42") ? "42.0" : "42";
                var comparison = left + " " + op + " " + right;
                rejects(comparison, comparison);
                var module = "const a = " + left + "\nconst b = " + right + "\nfn f(): Bool = a " + op + " b";
                var failure = assertThrows(ModuleLinker.LinkException.class,
                        () -> ModuleLinker.link("main", Map.of("main", module), List.of()));
                assertEquals("RL2006", failure.diagnostics().getFirst().code().value(), failure::getMessage);
            }
            check("fn f(n: Int, x: Float): Bool = (n as Float) " + op + " x");
            check("fn f(n: Int, x: Float): Bool = n " + op + " (x as Int)");
        }
        rejects("9007199254740993 > 9007199254740992.0", "9007199254740993 > 9007199254740992.0");
        rejects("42 == \"42\"", "42 == \"42\"");
        rejects("fn f(x: Int | Float) = x == 42", "x == 42");
        rejects("fn f(x: Int | Float) = x < x", "x < x");
    }

    @Test
    void orderBindsMoreTightlyThanEquality() {
        var source = check("true == 1 < 2");
        var statement = assertInstanceOf(ReLangParser.StatementExprContext.class, source.tree().command(0).statement());
        var comparison = assertInstanceOf(ReLangParser.ExprBinaryContext.class, statement.expr());
        assertEquals("==", comparison.op.getText());
        assertEquals("<", assertInstanceOf(ReLangParser.ExprBinaryContext.class, comparison.right).op.getText());
        check("1 <= 2 != 3 > 4");
        rejects("(true == 1) < 2", "true == 1");
    }

    @Test
    void aliasesAndRecursiveDataCompareByNormalizedType() {
        check("""
                sealed type Tree = Branch | Leaf
                type Branch: Tree { children: [Tree] }
                type Leaf: Tree { value: Int | Float, metadata: Failure? }
                type Scores = Map<String, (Float | Int)?>
                type Pair = Scores & Tree
                fn data(a: Pair, b: Map<String, Int | None | Float> & Tree): Bool = a == b
                fn sum(x: Float | Int, y: Int | Float): Bool = x != y
                fn tree(x: Tree): Bool = x == x
                fn failures(a: Failure, b: Failure): Bool = a == b
                fn objects(a: Json): Bool = a == { "x": 1 }
                fn scalar(a: Timestamp): Bool = a == a and 1s == 1000ms and b"a" != b"b" and unit == unit
                [1, 2] != [1] and none == none
                """);
        rejects("type A { x: Int } type B { x: Int } A(1) == B(1)", "A(1) == B(1)");
        rejects("(1 & 2) == (1 & 2.0)", "(1 & 2) == (1 & 2.0)");
        rejects("(1 & 2 & 3) == (1 & (2 & 3))", "(1 & 2 & 3) == (1 & (2 & 3))");
        rejects("[1] == [1.0]", "[1] == [1.0]");
        rejects("fn f(x: Map<Int, Int>, y: Map<String, Int>) = x == y", "x == y");
    }

    @Test
    void structuralChecksReachEveryAlternativeAndSurviveCycles() {
        var declarations = "sealed type Tree = Branch | Leaf type Branch: Tree { children: [Tree] } "
                + "type Leaf: Tree { ref: *Int } type Node { next: Node?, tree: Tree } ";
        for (var type : List.of("Tree", "Branch", "Leaf", "Node", "Node?", "Node | String", "[*Int]",
                "Map<Int, [Node]>", "Bool & (Int & *String)", "[Tree] & Int", "Map<String, *Int?>")) {
            rejects(declarations + "fn f(x: " + type + ") = x == x", "x == x");
        }
        check(declarations + "fn absent(x: Node?, h: *Int?): Bool = x == none or none != h");
        check("fn broken(x: !Int?, empty: None): Bool = x != empty and x != none");
        check("fn f(x: Int?, y: Int?) = x != none and x == y");
        check("fn f(b: Bool) = if b { request(\"a\", 1, 1, 1h) } else { none } f(true) == none");
        rejects("let x = await request(\"a\", 1, 1, 1h); x == none", "x == none");
        rejects("fn f(x: Int | String | None, y: Int | String | None) = x is Int and x == y", "x == y");
        rejects("fn f(x: Int?) = x == 1", "x == 1");
    }

    @Test
    void distinctAlternativesMustRemainDistinguishableAfterStorage() {
        for (var type : List.of("[Int] | [String]", "Map<Int, Int> | Map<Int, String>",
                "[Int] & Bool | [String] & Bool", "[[Int] | [String]]", "Map<String, [Int] | [Bool]>")) {
            rejects("fn f(x: " + type + ") = x == x", "x == x");
            check("fn f(x: (" + type + ")?) = x != none");
        }
        var families = "sealed type S = A | B type A: S {} type B: S {} ";
        check(families + "fn f(x: S | A) = x == x");
        check(families + "fn pick(b: Bool, s: S) = if b { s } else { A() } pick(true, B()) == pick(false, B())");
        check(families + "fn f(x: S & Int | A & Int) = x == x");
        rejects(families + "fn f(x: S & [Int] | A & [String]) = x == x", "x == x");
        rejects(families + "fn f(x: Map<Int, Int> & A | Map<Int, Bool> & S) = x == x", "x == x");
        check(families + "fn f(x: A & [Int] | B & [String]) = x == x");
        check(families + "fn f(x: A | B | A, y: B | A) = x == y");
        check("type Numbers = [Int] fn f(x: Numbers | [Int], y: Numbers) = x == y");
        check("fn f(x: Int | Int) = x == 1");
        check("fn f(x: Map<Int, Int> | Map<String, Int>) = x == x");
        check("fn f(x: [Int] & Bool | [String] & Int) = x == x");
    }

    @Test
    void failureInspectionProvidesEvidenceOnlyForKnownPaths() {
        check("""
                fn same(a: Failure, b: Failure): Bool {
                    let meta = a.meta;
                    a.message == "error" and b.variant != "Failure" and a.operation == "unwrap"
                        and a.operation != none and a.cause == b and none == a.cause
                        and a.meta == b.meta and meta.id == b.meta.id and a.meta.sourceId == none
                        and a.meta.failedAt == b.meta.failedAt and a.meta.execution == b.meta.execution
                        and a.meta.execution.executionId == b.meta.execution.executionId
                        and a.meta.execution.parentExecutionId != none and b.meta.execution.functionName == none
                        and a.cause.meta.id == b.meta.id
                }
                let f = Failure("error");
                f.message == "error"
                """);
        rejects("fn f(a: Failure) = a.operation == 1", "a.operation == 1");
        rejects("fn f(a: Failure) = a.meta == a.meta.execution", "a.meta == a.meta.execution");
        rejects("fn f(a: Failure) = a.cause == false", "a.cause == false");
        rejects("let x = await request(\"echo\", 1, 1, 1h); x.meta.id == \"a\"", "x.meta.id == \"a\"");
        rejects("let f = Failure(\"a\"); let x = await request(\"echo\", 1, 1, 1h); f.meta == x", "f.meta == x");
    }

    @Test
    void safeFailureInspectionKeepsTheOptionalResult() {
        check("fn f(x: Failure?) = x?.meta?.id == none and x?.cause?.message == none");
        check("fn f(x: Failure?, op: String?, cause: Failure?) = x?.operation == op and cause == x?.cause");
        for (String expr : List.of("x?.meta.id", "x?.cause.message")) {
            var failure = assertThrows(ReLangTypeCheckException.class, () -> check("fn f(x: Failure?) = " + expr));
            assertEquals(expr, failure.getErrors().getFirst().sourceSnippet());
        }
        rejects("fn f(x: Failure?) = x?.operation == \"unwrap\"", "x?.operation == \"unwrap\"");
        rejects("fn f(x: Failure?, y: Failure) = x?.cause == y", "x?.cause == y");
        rejects("fn f(x: Failure?) { let op = x?.operation; op == \"x\" }", "op == \"x\"");
    }

    @Test
    void failureMetadataIsKnownOnlyBeforeReassignment() {
        check("fn f(a: Failure, b: Failure): Bool { var m = a.meta; let ok = m.id == \"x\"; m = b.meta; ok }");
        rejects("fn f(a: Failure, b: Failure) { var m = a.meta; m = b.operation; m.id == \"x\" }", "m.id == \"x\"");
    }

    @Test
    void dynamicValuesNeedACheckedBoundary() {
        var read = "await request(\"echo\", 1, 1, 1h)";
        rejects("let x = " + read + "; x == 1", "x == 1");
        rejects("let x = " + read + "; [x] == [x]", "[x] == [x]");
        check("let x: Int = " + read + "; x == 1");
    }
}
