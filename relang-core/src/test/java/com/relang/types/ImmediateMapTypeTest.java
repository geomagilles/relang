package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ImmediateMapTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "map.re").build());
    }

    private static void rejects(String code, String snippet, String text) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var error = failure.getErrors().getFirst();
        assertEquals(code, error.code(), failure::getMessage);
        assertEquals(snippet, error.sourceSnippet(), failure::getMessage);
    }

    @Test
    void infersEachResultAndContextualizesBothSidesOfMap() {
        check("""
                fn nested(xs: [Int]): [[Bool]] = xs.map { row -> [1, 2].map { row == it } }
                fn optional(xs: [Int]?): [Bool]? = xs?.map { n: Int -> n > 1 }
                fn typed(): [Int] = [].map { n: Int -> n + 1 }
                fn emptyResults(): [[Int]] = [1].map { [] }
                fn units(): [Unit] = [1].map { let x = it }
                fn local(): [Int] = [1].map { let n = it; n + 1 }
                """);
        rejects("RL2001", "Bool", "[1].map { v: Bool -> v }");
        rejects("RL2003", "y", "[1].map { x, y -> x }");
        rejects("RL2001", "true", "true.map { it }");
        rejects("RL2012", "it", "[1].map { it += 1 }");
        rejects("RL2002", "it", "[1].map { n -> it }");
        assertThrows(ReLangSyntaxException.class, () -> check("[1].map { let n = it n + 1 }"));
        assertThrows(ReLangSyntaxException.class, () -> check("let f = { n -> n + 1 }"));
    }

    @Test
    void joinsHandleResultsAndSourcesIndependently() {
        var functions = check("""
                type A = Awaitable<Int, *Int>
                type B = Awaitable<String, *String>
                fn visible(a: A, b: B) = [true, false].map { if it { a } else { b } }
                fn hidden(a: A, b: *String) = [true, false].map { if it { a } else { b } }
                """).functions();
        assertEquals("[Awaitable<Int | String, *Int | *String>]", functions.get("visible").returnType().displayName());
        assertEquals("[*(Int | String)]", functions.get("hidden").returnType().displayName());
    }

    @Test
    void recognizesLambdaTargetsWithoutLookingUpConstructors() {
        var prefix = "type Point { x: Int } let x = 1; ";
        check(prefix + "\"${Point(x: x).x} ${[x].map { it }}\"");
        rejects("RL2019", "{ x }", prefix + "Point { x }");
        rejects("RL2019", "{ x }", prefix + "\"${Point { x }}\"");
        rejects("RL2019", "{ x }", "fn f() = 0\nf { x }");
    }

    @Test
    void tracksWritesAcrossIterationsAndShadowing() {
        var guarded = "var x: Int? = 1; if x != none { ";
        rejects("RL2006", "x + 1", guarded + "[1].map { x = none }; x + 1 }");
        rejects("RL2006", "x + 1", guarded + "[1, 2].map { let n = x + 1; x = none; n } }");
        check(guarded + "[1].map { var x = 2; x += it }; x + 1 }");
        var fallback = check("var n = 0; [none].map { it ?? if true { n += 1; n } else { 0 } }");
        assertTrue(fallback.warnings().isEmpty());
        var shadow = check("var n = 0; [1].map { var n = it; n += 1; n }");
        assertEquals(List.of("RL2027"), shadow.warnings().stream().map(w -> w.code().value()).toList());
    }

    @Test
    void limitsControlTransfersToLexicallyVisibleTargets() {
        for (var exit : List.of("break", "continue")) {
            rejects("RL2017", exit, "for n in [1] { [2].map { " + exit + " } }");
            check("[1].map { for n in [2] { " + exit + " }; it }");
        }
        check("fn f(): Int { [1].map { [2].map { return it } }; 0 }");
        rejects("RL2001", "true", "fn f(): Int { [1].map { return true }; 0 }");
    }

    @Test
    void localListsAndLambdaParametersShadowImportedNamespaces() {
        ModuleLinker.link("main", Map.of(
                "data", "const other = 1",
                "main", """
                        import * as xs from data
                        import * as it from data
                        type Point { x: Int }
                        fn f(xs: [Point]): [Int] = xs.map { it.x }
                        """), List.of());
    }
}
