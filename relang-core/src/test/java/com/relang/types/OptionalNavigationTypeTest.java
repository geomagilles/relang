package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OptionalNavigationTypeTest {
    @Test
    void breakDiscardsHeaderProofForWrittenBindingsOnly() {
        var prefix = """
                fn f(stop: Bool): Int {
                    var x: Int? = 1
                    let y: Int? = 2
                    if y == none { return 0 }
                    while (x ?? if true { return 0 } else { return 0 }) > 0 {
                        if stop { x = none; break }
                    }
                """;
        rejects("RL2006", prefix + "x + 1 }");
        rejects("RL2001", prefix + "x }");
        check(prefix + "y + 1 }");
    }

    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "optionals.re").build());
    }

    private static TypeError rejects(String code, String text) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var first = failure.getErrors().getFirst();
        assertEquals(code, first.code(), failure::getMessage);
        return first;
    }

    @Test
    void defaultsAssociateRightAndBindMoreLooselyThanBooleanOperators() {
        var source = check("fn f(x: (Bool?)?, y: Bool) = x ?? y or false ?? true");
        var function = assertInstanceOf(ReLangParser.FunctionExprContext.class, source.tree().function(0));
        var outer = assertInstanceOf(ReLangParser.ExprCoalesceContext.class, function.expr());
        assertEquals("x", outer.left.getText());
        var inner = assertInstanceOf(ReLangParser.ExprCoalesceContext.class, outer.right);
        assertInstanceOf(ReLangParser.ExprOrContext.class, inner.left);
        assertEquals("Bool", source.typeOf(outer).displayName());
        check("if 1 is Int ?? false { unit }");
        for (var code : List.of("fn f(x: Int??) = x", "1 ? ? 2", "none ? .field", "1 as Int?.n")) {
            assertThrows(ReLangSyntaxException.class, () -> check(code), code);
        }
    }

    @Test
    void eachStepChecksItsMemberAndFlattensAbsence() {
        var definitions = """
                type Person { address: Address? }
                type Address { city: String? }
                type Maybe = Person | None
                """;
        var functions = check(definitions + """
                fn city(p: Maybe) = p
                    ?.address?.city
                fn name(p: Maybe): String = p?.address?.city ?? "Unknown"
                fn absent(p: Maybe): String = if p == none { p?.address?.city ?? "Unknown" } else { "Here" }
                fn present(p: Person) = p?.address
                """).functions();
        assertEquals("String?", functions.get("city").returnType().displayName());
        assertEquals("Address?", functions.get("present").returnType().displayName());
        rejects("RL2010", definitions + "fn f(p: Maybe) = p?.address.city");
        rejects("RL2001", definitions + "fn f(p: Maybe): String = p?.address?.city");
        var bad = "fn f(p: Maybe) = p?.address?.missing ?? 0";
        var error = rejects("RL2010", definitions + bad);
        assertEquals("missing", error.sourceSnippet());
        assertEquals(bad.indexOf("missing"), error.column());
        for (var operator : List.of(".", "?.")) {
            var code = "p" + operator + "wait()";
            var syntax = assertThrows(ReLangSyntaxException.class, () -> check(code));
            assertEquals(code.indexOf("wait"), syntax.getErrors().getFirst().column());
            assertThrows(ReLangSyntaxException.class, () -> check("p" + operator + "await()"));
        }
    }

    @Test
    void statusMethodsReportTheDecisionWithOptionalNavigation() {
        check("fn ok(h: *Int): Bool = h.hasSucceeded() fn failed(h: *Int?): Bool? = h?.hasFailed()");
        for (var old : List.of("isSucceeded", "isFailed")) {
            rejects("RL2010", "fn read(h: *Int) = h." + old + "()");
            rejects("RL2010", "fn read(h: *Int?) = h?." + old + "()");
        }
    }

    @Test
    void onlyValueReadsTheOptionalSuccessPayload() {
        check("fn read(h: *Int): Int? = h.value()");
        assertEquals("h.data()", rejects("RL2010", "fn read(h: *Int) = h.data()").sourceSnippet());
        assertEquals("data", rejects("RL2010", "fn read(h: *Int?) = h?.data()").sourceSnippet());
        check("type Box { data: Int } fn read(b: Box): Int = b.data");
    }

    @Test
    void navigationChecksTraversalAndHandleContracts() {
        check("""
                fn any(xs: [Int]?): Bool = xs?.any { n -> n > 0 } ?? false
                fn all(xs: [Int]?): Bool? = xs?.all { it > 0 }
                fn first(xs: [Int]?): Int = xs?.find { it > 0 } ?? 42
                fn resolved(h: *Int?): Bool = h?.isResolved() ?? false
                fn value(h: *Int?): Int = h?.value() ?? 42
                """);
        rejects("RL2006", "let xs: [Int]? = none; xs?.any { it + true }");
        rejects("RL2001", "fn f(xs: [Int]?): Bool = xs?.any { true }");
        assertEquals("bogus", rejects("RL2010", "fn f(h: *Int?) = h?.bogus()").sourceSnippet());
    }

    @Test
    void failureFieldsMustExistOnEveryPresentAlternative() {
        check("fn f(x: Failure?) = x?.meta?.id ?? \"missing\"");
        check("type P { meta: FailureMeta } fn f(x: P | Failure | None) = x?.meta?.id ?? \"missing\"");
        for (var type : List.of("!Int?", "P | Failure | None", "Int | Failure")) {
            var code = "type P {} fn f(x: " + type + ") = x?.meta?.id ?? \"missing\"";
            assertEquals("meta", rejects("RL2010", code).sourceSnippet());
        }
    }

    @Test
    void resumeFactsUseDeclarationsEvenWhenTheNameIsShadowed() {
        var checked = check("""
                var x: Int? = 1;
                if x != none {
                    let x: String? = none;
                    if x == none { await timer(1ms) }
                }
                """);
        assertEquals(2, checked.resumeTypes().size());
        for (var facts : checked.resumeTypes().values()) {
            assertEquals(2, facts.size());
            assertEquals("Int", facts.get(SourceRange.point(1, 4)).displayName());
            assertEquals("None", facts.get(SourceRange.point(3, 8)).displayName());
        }
    }

    @Test
    void sameBlockRedeclarationDoesNotReplaceTheEarlierGuardedSlot() {
        var checked = check("""
                fn run() {
                    let x: Int? = 1;
                    if x == none { return 0 };
                    let x: String? = none;
                    await timer(1ms);
                    42
                }
                """);
        assertEquals(2, checked.resumeTypes().size());
        for (var facts : checked.resumeTypes().values()) {
            assertEquals(1, facts.size());
            assertEquals("Int", facts.get(SourceRange.point(2, 8)).displayName());
        }
    }

    @Test
    void resumeFactsReflectWritesDuringArgumentAndOperandEvaluation() {
        var checked = check("""
                fn g(v: Int) = v
                var x: Int? = 1;
                if x != none {
                    g(if true { x = none; 0 } else { 1 })
                }
                if x != none {
                    await (if true { x = none; timer(2ms) } else { timer(1ms) })
                }
                x ?? g(1)
                """);
        var facts = checked.resumeTypes();
        assertEquals(5, facts.size());
        for (var entry : facts.entrySet()) {
            var node = entry.getKey();
            var active = entry.getValue();
            if (node.getText().equals("g(1)")) {
                assertEquals("None", active.get(SourceRange.point(2, 4)).displayName());
            } else if (node.getText().equals("timer(1ms)")) {
                assertEquals("Int", active.get(SourceRange.point(2, 4)).displayName());
            } else {
                assertTrue(active.isEmpty(), node.getText());
            }
        }
        // A caller can supply y and skip its default entirely.
        rejects("RL2006", "fn f(x:Int?, y:Int=x ?? if true {return 0} else {return 1}):Int = x + 1");
    }

    @Test
    void aSkippedFallbackDoesNotWriteAcrossLoopIterations() {
        var loop = "var x: Int? = 1; let y: Int? = none; if x != none { for i in [1,2] { ";
        var body = " ?? (if true { x = none; 0 } else { 1 }); x + 1 } }";
        check(loop + "1" + body);
        check(loop + "(false)" + body);
        rejects("RL2006", loop + "y" + body);
        rejects("RL2006", loop + "none" + body);
    }

    @Test
    void defaultsRetainAllReachableTypesAndCheckSkippedExpressions() {
        check("""
                type A { n: Int }
                type B { n: String }
                type Choice = None | A | B
                fn f(x: Choice): Int | String = x?.n ?? 1
                fn g(x: Int?, y: Int?): Int = x ?? y ?? 42
                fn h(x: Int?, y: Int?): Int? = x ?? y
                fn absent(x: None): Int = x ?? 1
                fn present(): Int = 1 ?? "skipped"
                """);
        rejects("RL2001", "fn f(x: Int?): Int = x ?? \"bad\"");
        rejects("RL2001", "fn f(x: Int?, y: Int?): Int = x ?? y");
        rejects("RL2004", "1 ?? missing()");
        rejects("RL2006", "1 ?? (true + 1)");
        rejects("RL2001", "fn f(): Int = 1 ?? (if true { return \"bad\" } else { 2 })");
    }

    @Test
    void onlyReachableFallbackExitsAffectInferenceAndLoopCompletion() {
        var functions = check("""
                fn f() = 1 ?? (if true { return "bad" } else { 2 })
                fn g() = none ?? (if true { return "yes" } else { 2 })
                fn guard(x: Int?): Int { x ?? if true { return 0 } else { return 1 }; x + 1 }
                """).functions();
        assertEquals("Int", functions.get("f").returnType().displayName());
        assertEquals("String", functions.get("g").returnType().displayName());
        var tail = " ?? (if true { break } else { 1 }) }; \"wrong\" }";
        check("fn f(): Int { while true { 1" + tail);
        rejects("RL2001", "fn f(): Int { while true { none" + tail);
    }

    @Test
    void absenceGuardsNarrowEitherOperandAndSurviveRepeatedChecks() {
        check("""
                type Maybe = Int | None
                fn left(x: Maybe): Int = if x != none and x != none and x > 0 { x + 1 } else { 0 }
                fn right(x: Maybe): Int = if none == x or x < 0 { 0 } else { x + 1 }
                fn typed(x: Maybe, n: None): Int { if x == n { return 0 }; x + 1 }
                fn reverse(x: Maybe, n: None): Int = if n != x { x + 1 } else { 0 }
                fn both(x: Maybe): None = if x == none { x } else { none }
                fn absent(n: None): Bool = n == none
                fn parent(x: String?): Bool = x != none and x != self.parentId
                fn nested(x: Maybe): Int = match { not (none == x) -> x + 1, _ -> 0 }
                """);
        for (var code : List.of("1 != none", "none == unit", "[none] == none", "(1 & none) != none")) {
            rejects("RL2006", code);
        }
    }

    @Test
    void eagerOperandsRetainFactsProvedOnEveryContinuingPath() {
        var start = "fn f(x: Int?, absent: None): Int { let n = 1; ";
        var guard = " (if x is None { return 0 } else { 1 }); x + 1 }";
        for (var operator : List.of("n ==", "(n) !=", "1 ==", "none ??", "absent ??")) {
            check(start + operator + guard);
        }
        for (var operator : List.of("true and", "false or")) {
            check(start + operator + guard.replace("{ 1 }", "{ true }"));
        }
        check("fn f(x: Int?, y: Int?): Int { if y != none { return 0 }; y ??" + guard);
    }

    @Test
    void potentiallySkippedOperandsCannotEstablishAPresenceGuard() {
        var start = "fn f(x: Int?, y: Int?, b: Bool): Int { ";
        var guard = " (if x == none { return 0 } else { 1 }); x + 1 }";
        for (var operator : List.of("1 ??", "y ??", "b and", "b or", "false and", "true or")) {
            var tail = operator.endsWith("??") ? guard : guard.replace("{ 1 }", "{ true }");
            assertEquals("x + 1", rejects("RL2006", start + operator + tail).sourceSnippet());
        }
    }

    @Test
    void anEagerWriteInvalidatesAnOldFactBeforeApplyingTheNewGuard() {
        var start = "fn f(value: Int?): Int { var x: Int? = 1; let n = 1; if x == none { return 0 }; ";
        var write = "n == (if true { x = value; ";
        var tail = " } else { 0 }); x + 1 }";
        rejects("RL2006", start + write + "1" + tail);
        check(start + write + "if x == none { return 0 }; 1" + tail);
    }

    @Test
    void onlyWritesOnContinuingPathsInvalidateAPresenceGuard() {
        var start = "var x: Int? = 1; let y: Int? = none; ";
        var write = "(if true { x = none; 0 } else { 1 })";
        check(start + "if x != none { 1 ?? " + write + "; x + 1 }");
        check(start + "while x != none { let next = x + 1; x = none }");
        for (var code : List.of(
                "if x != none { x = none; x + 1 }",
                "if x != none { y ?? " + write + "; x + 1 }",
                "if x != none and (y ?? " + write + ") == 1 { x + 1 }",
                "if x != (if true { x = none; none } else { none }) { x + 1 }",
                "if x != none { if true { x = none }; x + 1 }",
                "if x != none { x + 1 }; x + 1")) {
            assertEquals("x + 1", rejects("RL2006", start + code).sourceSnippet());
        }
    }
}
