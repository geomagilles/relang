package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PositionalAwaitTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "positions.re").build());
    }

    @Test
    void collectsOneLayerWithFailuresInsideTheList() {
        var functions = check("""
                fn mixed(a: *Int, b: *String) = await [a, a, b]
                fn nested(a: **Int) = await [a]
                fn optional(a: *(Int?)) = await [a]
                fn maybe(tasks: [*Int]?) = await tasks
                fn either(a: *Int, b: [*Int], c: Bool) = await (if c { a } else { b })
                fn empty() { let tasks: [*Int] = []; await tasks }
                """).functions();
        assertEquals("[Failure | Int | String]", functions.get("mixed").returnType().displayName());
        assertEquals("[*Int | Failure]", functions.get("nested").returnType().displayName());
        assertEquals("[Failure | Int | None]", functions.get("optional").returnType().displayName());
        assertEquals("[Failure | Int]?", functions.get("maybe").returnType().displayName());
        assertEquals("Failure | Int | [Failure | Int]", functions.get("either").returnType().displayName());
        assertEquals("[Failure | Int]", functions.get("empty").returnType().displayName());
    }

    @Test
    void rejectsInvalidInputsAndOuterRecovery() {
        reject("await []", "RL2001", "[]");
        reject("fn f(a: *Int?) = await [a]", "RL2008", "await [a]");
        reject("fn f(a: *Int) = wait [a]", "RL2008", "wait [a]");
        reject("fn f(a: *Int) = await [a] catch return", "RL2006", "catch");
        reject("fn f(a: *Int) = await [[a]]", "RL2008", "await [[a]]");
    }

    private static void reject(String source, String code, String snippet) {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(source)).getErrors().getFirst();
        assertEquals(code, error.code());
        assertEquals(snippet, error.sourceSnippet());
    }
}
