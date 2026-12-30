package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class UnionAliasTypeTest {
    @Test
    void aUnionElementProvidesListContextInAnyPosition() {
        var declarations = "type A {} type B {} type S = A | B ";
        for (var expression : List.of("[s, A()]", "[A(), s]", "[A(), B(), s]", "[[A()], [s]]", "[[s], [A()]]")) {
            check(declarations + "fn items(s: S) = " + expression);
        }
        for (var expression : List.of("[s, A(), B()]", "[A(), s, B()]", "[A(), B(), s]")) {
            check(declarations + "fn items(s: S?) = " + expression);
        }
        for (var expression : List.of("[none, A(), B(), s]", "[A(), none, B(), s]", "[A(), B(), none, s]", "[A(), B(), s, none]")) {
            check(declarations + "fn items(s: S) = " + expression + " let xs: [S?] = items(A()); xs");
        }
        for (var expression : List.of("[none, A(), B()]", "[A(), none, B()]", "[A(), B(), none]")) {
            assertThrows(ReLangTypeCheckException.class, () -> check(declarations + "let xs = " + expression + "; xs"));
            check(declarations + "let xs: [S?] = " + expression + "; xs");
        }
        for (var expression : List.of("[[none], [A()], [B()]]", "[[A()], [none], [B()]]", "[[A()], [B()], [none]]")) {
            assertThrows(ReLangTypeCheckException.class, () -> check(declarations + "let xs = " + expression + "; xs"));
            check(declarations + "let xs: [[S?]] = " + expression + "; xs");
        }
        check(declarations + "fn items(s: S) = [[A()], [B()], [none], [s]]");
        check(declarations + "let xs: [S] = [A(), B()]; xs");
        assertThrows(ReLangTypeCheckException.class, () -> check(declarations + "let xs = [A(), B()]; xs"));
    }

    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "family.re").build());
    }

    @Test
    void reportsTheFirstIncompatibleElementEvenWhenLaterValuesFit() {
        var scalar = assertThrows(ReLangTypeCheckException.class,
                () -> check("fn f() = [1, 2, \"x\", 3, 4]")).getErrors().getFirst();
        assertEquals("\"x\"", scalar.sourceSnippet());
        assertEquals("Expected list element of type Int, got String", scalar.message());
        var union = assertThrows(ReLangTypeCheckException.class, () -> check(
                "type A {} type B {} type S = A | B fn f(s: S, a: A) = [s, 1, a]")).getErrors().getFirst();
        assertEquals("1", union.sourceSnippet());
        var prefix = assertThrows(ReLangTypeCheckException.class, () -> check(
                "type A {} type B {} type S = A | B fn f(s: S) = [A(), B(), s, 1]")).getErrors().getFirst();
        assertEquals("1", prefix.sourceSnippet());
        assertEquals(union.message(), prefix.message());
        var suffix = assertThrows(ReLangTypeCheckException.class, () -> check(
                "type A {} type B {} type S = A | B fn f(s: S) = [A(), B(), 1, s]")).getErrors().getFirst();
        assertEquals("1", suffix.sourceSnippet());
        assertEquals("Expected list element of type A, got Int", suffix.message());
        for (var first : List.of("1, 2.5", "[1], [none]")) {
            var error = assertThrows(ReLangTypeCheckException.class,
                    () -> check("fn f() = [" + first + ", \"x\"]")).getErrors().getFirst();
            assertEquals("\"x\"", error.sourceSnippet());
            assertEquals("Expected list element of type " + (first.startsWith("[") ? "[Int]" : "Int")
                    + ", got String", error.message());
        }
        var maps = assertThrows(ReLangTypeCheckException.class, () -> check(
                "fn f(m: Map<String, Int>, n: Map<String, Float>) = [m, n, 1]")).getErrors().getFirst();
        assertEquals("1", maps.sourceSnippet());
        assertEquals("Expected list element of type A | B, got Int", union.message());
    }

    @Test
    void comparesCollectionsInsideAnExistingUnion() {
        check("fn f(b: Bool, m: Map<String, Int>, n: Map<String, Float>, o: Map<String, Int?>) = [if b { m } else { n }, o]");
        check("fn f(x: [Int] | [Float], o: [Int?]) = [x, o]");
        for (var rows : List.of("[[], b, x]", "[b, [], x]", "[b, x, []]", "[[], x, b]", "[x, [], b]", "[x, b, []]")) {
            var error = assertThrows(ReLangTypeCheckException.class,
                    () -> check("type A {} type B {} fn f(b: [B], x: [A] | Int) = " + rows));
            assertEquals("RL2001", error.getErrors().getFirst().code());
        }
        for (var rows : List.of("[[], a, x]", "[a, [], x]", "[a, x, []]")) {
            assertThrows(ReLangTypeCheckException.class,
                    () -> check("type A {} fn f(a: [A], x: [Int] | [Float]) = " + rows));
        }
    }

    @Test
    void checksEveryPositionAcrossTheOriginalRows() {
        var declarations = "type A {} type B {} type S = A | B ";
        for (var rows : List.of("[m, n, o]", "[m, o, n]", "[n, o, m]", "[o, n, m]", "[n, m, o]", "[o, m, n]")) {
            check(declarations + "fn f(m: Map<String, S>, n: Map<String, A?>, o: Map<String, B?>) = " + rows);
            check("fn f(m: Map<String, Int>, n: Map<String, Int?>, o: Map<String, Float>) = " + rows);
            check("let m = ([1] & 1); let n = ([none] & 1); let o = ([2.5] & 1); " + rows);
            for (var value : List.of("2.5", "none")) {
                check(declarations + "fn f(s: S) { let m = (s & " + value
                        + "); let n = (A() & 1); let o = (B() & 1); " + rows + " }");
            }
        }
        for (var rows : List.of("[[A()], [B()], []]", "[[A()], [], [B()]]", "[[], [A()], [B()]]",
                "[(A() & []), (B() & [1])]")) {
            var error = assertThrows(ReLangTypeCheckException.class, () -> check(declarations + "fn f() = " + rows));
            assertEquals("RL2001", error.getErrors().getFirst().code());
        }
    }

    @Test
    void nestedAbsenceDoesNotAuthorizeUnrelatedElements() {
        var declarations = "type A {} type B {} type C {} type S = A | B ";
        for (var expression : List.of("[(A() & none), B(), C()]", "[B(), C(), (A() & none)]",
                "[[none], 1, true]", "[1, true, [none]]", "[(A() & none), (B() & none)]", "[[A(), none], [B()]]")) {
            assertThrows(ReLangTypeCheckException.class, () -> check(declarations + "fn f() = " + expression));
        }
        assertThrows(ReLangTypeCheckException.class, () -> check(declarations
                + "fn f(m: Map<String, A?>, n: Map<String, B>) = [m, n]"));
        check(declarations + "fn f(m: Map<String, A?>, n: Map<String, S>) = [m, n]");
        check(declarations + "let xs: [[S?]] = [[A(), none], [B()]]; xs");
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(declarations
                + "fn f() = [[A()], [B()]]")).getErrors().getFirst();
        assertEquals("[B()]", error.sourceSnippet());
        assertEquals("Expected list element of type [A], got [B]", error.message());
    }

    @Test
    void declarationsMayPrecedeOrFollowTheFamily() {
        var checked = check("""
                type A {}
                type S = A | B
                type Alias = S
                type B { n: Int }
                fn pick(first: Bool): S = if first { A() } else { B(2) }
                let s: Alias = pick(false); s
                """);
        var types = new ReLangTypeChecker().collectTypes(checked.tree());
        for (var name : List.of("A", "B")) {
            assertTrue(types.containsKey(name));
            assertTrue(checked.constructors().containsKey(name));
        }
        assertFalse(checked.constructors().containsKey("S"));
    }

    @Test
    void independentUnionsCanShareARecord() {
        check("type A {} type B {} type C {} type S = A | B type T = B | C "
                + "let s: S = B(); let t: T = B(); let sealed = 42; sealed");
        assertThrows(ReLangTypeCheckException.class, () -> check(
                "type A {} type B {} type C {} type S = A | B let s: S = C()"));
    }

    @Test
    void scriptCompletionRecognizesAliasesDespiteUnresolvedCalls() {
        var source = Source.newBuilder("relang", """
                type S = A
                type A {}
                type Alias = A
                type Other {}
                fn second(): S = incomplete()
                fn third(): S = second()
                """, "script.re").build();
        assertEquals(Map.of("A", "A", "Alias", "A", "Other", "Other", "S", "A"), ReLangTypeChecker.recordConstructors(source));
        assertThrows(ReLangTypeCheckException.class, () -> ReLangTypeChecker.parseAndCheck(source));
    }

    @Test
    void aRecordNamedLikeAFailureDetailCannotSatisfyFailure() {
        check("type A {} type B {} type Decision = A | B "
                + "let x: !Decision = Failure(\"declined\"); match x { is Decision -> 1 is Failure -> 2 }");
        assertThrows(ReLangTypeCheckException.class, () -> check(
                "type ActionFailed { message: String } let x: Failure = ActionFailed(\"forged\")"));
        assertThrows(ReLangTypeCheckException.class, () -> check("type Failure = Int | String"));
    }

    @Test
    void rejectsLegacyDeclarations() {
        for (var text : List.of("sealed type S = A | B", "type A: S {}", "signal A: S {}",
                "let sealed = 1; sealed type S = Int | String")) {
            assertThrows(ReLangSyntaxException.class, () -> check(text), text);
        }
    }
}
