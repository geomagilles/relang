package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.FunctionEffects;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class ImmediatePredicateTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "predicates.re").build());
    }

    private static void rejects(String code, String snippet, String text) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var error = failure.getErrors().getFirst();
        assertEquals(code, error.code(), failure::getMessage);
        assertEquals(snippet, error.sourceSnippet(), failure::getMessage);
    }

    @Test
    void preservesTheInputElementTypeAndOptionality() {
        check("""
                fn widened(xs: [Int]): [Int] = xs.filter { n: Int | String -> true }
                fn empty(): [Int] = [].filter { n: Int -> n > 0 }
                fn optional(xs: [Int]?): [Int]? = xs?.filter { it > 0 }
                fn nested(xs: [[Int]]): [[Int]] = xs.filter { row -> row.any { it > 0 } }
                fn first(xs: [Int]?): Int? = xs?.find { it > 0 }
                fn exists(xs: [Int]?): Bool? = xs?.any { it > 0 }
                fn every(xs: [Int]?): Bool? = xs?.all { it > 0 }
                """);
        rejects("RL2001", "Bool", "[1].filter { n: Bool -> n }");
        rejects("RL2003", "y", "[1].filter { x, y -> true }");
        rejects("RL2001", "true", "true.filter { it }");
    }

    @Test
    void skipsUnreachableFilterExitsButRetainsDiagnostics() {
        var prefix = "fn f() { [true, (if true { return 1 } else { false })].filter { ";
        var suffix = " }; 1 } fn g(): Int = f()";
        check(prefix + "return false" + suffix);
        rejects("RL2002", "missing", prefix + "missing" + suffix);
        rejects("RL2013", "1", prefix + "1" + suffix);
    }

    @ParameterizedTest
    @ValueSource(strings = {"filter", "find", "any", "all"})
    void checksTheFinalValueAndRetainsLexicalBoundaries(String method) {
        var call = "[1, 2]." + method;
        rejects("RL2013", "n + 1", call + " { let n = it; n + 1 }");
        rejects("RL2017", "break", "for x in [1] { " + call + " { break } }");
        rejects("RL2012", "it", call + " { it += 1; true }");
        rejects("RL2006", "x + 1", "var x: Int? = 1; if x != none { " + call + " { x = none; true }; x + 1 }");
        var checked = check("fn f(): Int { var total = 0; " + call
                + " { total += it; if total > 2 { return total }; true }; total }");
        assertTrue(checked.warnings().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"filter", "find", "any", "all"})
    void recordsDirectWaitAndAwaitAndPropagatesSuspensionToCallers(String method) {
        var source = check("""
                fn test(xs: [Int]) = xs.%s { n ->
                    let h = timer(1ms)
                    let selected = wait h catch return
                    await selected catch return
                    n > 0
                }
                fn caller() = test([1, 2])
                """.formatted(method));
        var effects = FunctionEffects.analyze(source);
        assertTrue(effects.function("test").maySuspend());
        assertTrue(effects.function("caller").maySuspend());
        assertTrue(source.functions().get("caller").returnType().displayName().contains("Failure"));
    }
}
