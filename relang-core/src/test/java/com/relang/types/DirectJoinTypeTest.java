package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DirectJoinTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "join.re").build());
    }

    @Test
    void exposesTheDirectProductEvenWhenOperandsHideTheirSources() {
        var functions = check("""
                fn pair(a: *Int, b: *String) = a and b
                fn chain(a: *Int, b: *String, c: *Bool) = wait (a and b and c)
                fn nested(a: *Int, b: *String, c: *Bool) = wait (a and (b and c))
                fn grouped(a: *Int, b: *String, c: *Bool) = wait ((a and b) and c)
                fn named(a: *Int, bc: *(String & Bool)) = wait (a and bc)
                fn plain(a: Bool, b: Bool) = a and b
                """).functions();
        assertEquals("Awaitable<Int & String, *Int & *String>", functions.get("pair").returnType().displayName());
        assertEquals("*Int & *String & *Bool | Failure", functions.get("chain").returnType().displayName());
        assertEquals("*Int & *(String & Bool) | Failure", functions.get("nested").returnType().displayName());
        assertEquals("*(Int & String) & *Bool | Failure", functions.get("grouped").returnType().displayName());
        assertEquals(functions.get("nested").returnType(), functions.get("named").returnType());
        assertEquals("Bool", functions.get("plain").returnType().displayName());
    }

    @Test
    void selectionDoesNotExposeAHiddenOperandSource() {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check("""
                fn invalid(a: *Int, b: *Int) {
                    let (left & right) = wait (a and b) catch return
                    wait left
                }
                """)).getErrors().getFirst();
        assertEquals("RL2008", failure.code());
        assertEquals("wait left", failure.sourceSnippet());
    }
}
