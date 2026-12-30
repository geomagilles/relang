package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FallibleDefaultTypeTest {
    private static CheckedSource check(String code) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", code, "defaults.re").build());
    }

    private static void rejects(String code, String diagnostic, String snippet) {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(code), code).getErrors().getFirst();
        assertEquals(diagnostic, error.code(), error::message);
        assertEquals(snippet, error.sourceSnippet(), error::message);
    }

    @Test
    void fallbackRemovesOnlyTopLevelFailuresAndPreservesAbsence() {
        var signatures = check("""
                type Maybe = !Int?
                fn read(x: Maybe): Int? | Failure = x
                fn recover(x: Maybe, default: Int) = read(x) catch default
                fn branch(x: !Int, y: !Float) = x catch y catch "missing"
                fn list(x: ![Int]) = x catch []
                fn pair(x: !(Int & Bool)) = x catch (0 & false)
                fn leaf(x: ActionFailed | Int) = x catch none
                fn all(x: Failure) = x catch 0
                """).functions();
        assertEquals("Int?", signatures.get("recover").returnType().displayName());
        assertEquals("Float | Int | String", signatures.get("branch").returnType().displayName());
        assertEquals("[Int]", signatures.get("list").returnType().displayName());
        assertEquals("Int & Bool", signatures.get("pair").returnType().displayName());
        assertEquals("Int?", signatures.get("leaf").returnType().displayName());
        assertEquals("Int", signatures.get("all").returnType().displayName());
    }

    @Test
    void fallbackRequiresATopLevelFailure() {
        for (var type : java.util.List.of("Int", "Int?", "[!Int]", "Int & Failure", "*!Int")) {
            rejects("fn f(x: " + type + ") = x catch 0", "RL2006", "catch");
        }
        rejects("fn f(x: !Int) = x catch 0 catch 1", "RL2006", "catch");
        rejects("fn f(x: !Int): Int = x", "RL2001", "x");
        rejects("fn f(x: !Int) = match x { n: Int -> n }", "RL2028", "match");
        check("fn f(x: !Int?) = match x { n: Int -> n, none -> 0, is Failure -> -1 }");
    }

    @Test
    void fallbackChecksHandlersAndOnlyJoiningPaths() {
        check("""
                fn inspect(x: !Int): Int = x catch (if x is ActionFailed { 1 } else { 0 })
                fn identity(x: !Int): Int = x catch (if true { return 1 } else { return 2 })
                fn forward(x: !Int, y: !Int): !Int = x catch y catch return
                fn result(x: !Int) { x catch (if true { return "failed" } else { 0 }); 1 }
                fn checkResult(x: !Int): String | Int = result(x)
                fn lookup(x: !Map<String, Int>): Map<String, Int> = x catch {}
                """);
        rejects("fn f(x: !Int) = x catch missing", "RL2002", "missing");
        rejects("fn f(x: !Int, y: !Int): Int = x catch y catch return", "RL2001", "return");
    }

    @Test
    void branchRefinementsApplyOnlyToContinuingPaths() {
        check("""
                fn source(x: !String): String = x catch x.meta.sourceId
                fn recover(x: !Int): Int {
                    x catch (if true { return 0 } else { return 1 })
                    x + 1
                }
                fn stop(x: Failure): Int {
                    x catch (if true { return 0 } else { return 1 })
                    "unreachable"
                }
                fn fallback(x: Int | ActionFailed): Int = x catch (if x.actionType == "host" { 1 } else { 2 })
                """);
        rejects("fn f(x: !Int): Int { x catch 0; x + 1 }", "RL2006", "x + 1");
        rejects("fn f(x: !Int): Int { x catch 0; x.meta.id }", "RL2010", "x.meta");
    }

    @Test
    void opaqueSuccessDefersOnlyCompatibleOperators() {
        var requests = """
                type R { a: Int }
                let a = request("first", true, 1, 1s)
                let b = request("second", false, 1, 1s)
                let h = request("number", 3, 1, 1s)
                """;
        check(requests + """
                let either: Bool = (await a catch false) or (await b catch false)
                let x = 1
                let y: Int = x + (await h catch 0)
                let value = await h catch 0
                let z: Int = value % 2
                for i in 0..value { i }
                let r = await h catch R(1)
                let field: Int = r.a
                var total: Int = 0
                total += (await h catch 0)
                var inferred = await h catch 0
                inferred += 1
                var derived = 1 + (await h catch 0)
                derived += 1
                derived = derived + 1
                var negated = -(await h catch 0)
                negated += 1
                negated = negated + 1
                """);
        for (var expr : java.util.List.of("1 + (await h catch false)", "(await h catch 0) + 1.0",
                "-(await h catch 0) + 1.0",
                "(await a catch false) or (await b catch 1)", "(await a catch 1) and false")) {
            rejects(requests + expr, "RL2006", expr);
        }
        rejects("fn f(t: Timestamp) { var x = t; x -= (await request(\"echo\", t, 1, 1s) catch t) }", "RL2001", "-=");
        rejects(requests + "var total: Int = 0; total += (await h catch false)", "RL2006", "+=");
        rejects(requests + "let n = await h catch false; for i in 0..n { i }", "RL2001", "n");
        rejects(requests + "let r = await h catch 0; r.a", "RL2010", "r.a");
        var code = "fn f(h: !Int) = 1 + (await request(\"a\", 1, 1, 1s) catch h)";
        rejects(code, "RL2006", code.substring(code.indexOf("1 +")));
        rejects(requests + "let invalid: Bool = -(await h catch 0)", "RL2001", "-(await h catch 0)");
        for (var operator : java.util.List.of("and", "or")) {
            var expr = "(await a catch false) " + operator + " false";
            rejects(requests + "let invalid: String = " + expr, "RL2001", expr);
        }
        rejects(requests + "let invalid: Bool = await h catch 0", "RL2001", "await h catch 0");
    }

    @Test
    void opaqueSuccessCannotBeCaughtAgainUnlessTheFallbackCanFail() {
        var reply = "await request(\"a\", 1, 1, 1s)";
        rejects("fn f() = " + reply + " catch 0 catch 1", "RL2006", "catch");
        rejects("let x = " + reply + " catch 0; let alias = x; alias catch 1", "RL2006", "catch");
        rejects("fn f() = " + reply + " catch 0; f() catch 1", "RL2006", "catch");
        check("fn f() = " + reply + " catch " + reply + " catch 1");
        check("fn f(backup: !Int) = " + reply + " catch backup catch 1");
    }

    @Test
    void opaqueSuccessStillChecksKnownAlternativesInConditionsAndUnaryOperators() {
        var prefix = "let a = request(\"first\", true, 1, 1s); ";
        check(prefix + "if (await a catch false) { 1 } else { 0 }");
        check(prefix + "not (await a catch false)");
        check(prefix + "match { (await a catch false) -> 1, _ -> 0 }");
        check("-(await request(\"n\", 1, 1, 1s) catch 0)");
        rejects(prefix + "if (await a catch 1) { 1 } else { 0 }", "RL2013", "(await a catch 1)");
        rejects(prefix + "not (await a catch 0)", "RL2006", "not (await a catch 0)");
        rejects(prefix + "-(await a catch false)", "RL2006", "-(await a catch false)");
    }

    @Test
    void inferredSuccessSlotsCannotAcquireAnUnhandledFailure() {
        var reply = "await request(\"a\", 1, 1, 1s)";
        for (var fallback : java.util.List.of("0", "none")) {
            var init = "var x = " + reply + " catch " + fallback + "; x = ";
            for (var type : java.util.List.of("Failure", "ActionFailed", "!Int", "Failure?")) {
                rejects("fn f(b: " + type + ") { " + init + "b }", "RL2001", "b");
            }
            rejects(init + reply, "RL2001", reply);
            var error = assertThrows(ReLangTypeCheckException.class, () -> check(init + reply)).getErrors().getFirst();
            assertTrue(error.message().contains("excluding Failure"), error::message);
            check(init + reply + " catch 2");
            check("fn f(b: Int?) { " + init + "b }");
        }
        rejects("fn f(b: Failure) { var x = " + reply
                + " catch (if true { return 1 } else { return 2 }); x = b }", "RL2001", "b");
        rejects("fn f(b: ActionFailed) { var x = " + reply + " catch b; x = " + reply + " }", "RL2001", reply);
        check("fn f(b: Failure) { var x = " + reply + " catch b; x = " + reply + "; x catch 0 }");
    }

    @Test
    void typedAwaitIncludesFailureExactlyOnce() {
        var signatures = check("""
                fn plain(h: *Int) = await h
                fn payload(h: *!Int) = await h
                fn acquisition(h: !*Int) = await h
                fn both(h: !*!Int) = await h
                fn viaAlias(h: *Int | ActionFailed) = await h
                fn plus(x: Int, h: *Int): Int = x + (await h catch 0)
                fn either(a: *Bool, b: *Bool): Bool = (await a catch false) or (await b catch false)
                fn raw(): Int = await request("echo", 1, 1, 1s) catch 0
                """).functions();
        for (var name : java.util.List.of("plain", "payload", "acquisition", "both", "viaAlias")) {
            assertEquals("Failure | Int", signatures.get(name).returnType().displayName());
        }
        rejects("fn f(h: *Int): Int = await h", "RL2001", "await h");
        rejects("fn f(h: !Int) = await h", "RL2008", "await h");
    }
}
