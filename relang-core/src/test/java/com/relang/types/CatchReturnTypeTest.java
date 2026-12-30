package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CatchReturnTypeTest {
    private static CheckedSource check(String code) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", code, "handler.re").build());
    }

    private static void rejects(String code, String diagnostic, String snippet) {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(code), code).getErrors().getFirst();
        assertEquals(diagnostic, error.code(), error::message);
        assertEquals(snippet, error.sourceSnippet(), error::message);
    }

    @Test
    void bothFormsInferOnlyTheFailuresThatCanReachTheExit() {
        var functions = check("""
                fn shortForm(x: Int | ActionFailed) = (x catch return) + 1
                fn longForm(x: Int | ActionFailed) = (x catch { f -> return f }) + 1
                fn only(x: Failure) { x catch return; "unreachable" }
                fn recover(x: !Int?) = x catch { failure -> 0 }
                fn defaults(x: !Int, n: Int = x catch return) = n
                """).functions();
        assertEquals("ActionFailed | Int", functions.get("shortForm").returnType().displayName());
        assertEquals(functions.get("shortForm").returnType(), functions.get("longForm").returnType());
        assertEquals("Failure", functions.get("only").returnType().displayName());
        assertEquals("Int?", functions.get("recover").returnType().displayName());
        assertEquals("Failure | Int", functions.get("defaults").returnType().displayName());
    }

    @Test
    void handlersBindAnImmutableLocalAndOnlyContinuingArmsContribute() {
        check("""
                fn narrow(x: Int | ActionFailed): String | Int = x catch { f -> f.actionType }
                fn forward(x: !Int): !Int { x catch { f -> return f }; x + 1 }
                fn shortForm(x: !Int): !Int { x catch return; x + 1 }
                fn shadow(x: !Int, f: Int): Int { x catch { f -> f.meta.id }; f }
                fn recover(x: !Int, y: !Int): !Int = x catch { f -> y } catch return
                fn defaults(x: ![Int]): [Int] = x catch { f -> [] }
                fn lookup(x: !Map<String, Int>): Map<String, Int> = x catch { f -> {} }
                """);
        rejects("fn f(x: !Int) { x catch { err -> 0 }; err }", "RL2018", "err");
        rejects("fn f(x: !Int) = x catch { err -> err = err; 0 }", "RL2026", "err");
    }

    @Test
    void propagationRequiresAFallibleOperandAndCompatibleReturn() {
        check("fn f(x: !Int): Int = x catch 0");
        rejects("fn f(x: !Int): !Int = x catch return catch 0", "RL2006", "catch");
        rejects("fn f(x: !Int): Int = x catch return", "RL2001", "return");
        rejects("fn f(x: !Int): Int = x catch { err -> return err }", "RL2001", "err");
        rejects("type P { x: Int = load() catch return } fn load(): !Int = 7; P()", "RL2020", "return");
        rejects("fn f(x: Int?) = x catch return", "RL2006", "catch");
        rejects("fn f(x: Int) = x catch { err -> 0 }", "RL2006", "catch");
    }
}
