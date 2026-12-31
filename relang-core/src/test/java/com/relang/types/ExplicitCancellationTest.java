package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.FunctionEffects;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ExplicitCancellationTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "cancel.re").build());
    }

    @Test
    void acceptsHandlesAndListsRegardlessOfSourceVisibility() {
        var checked = check("""
                fn stop(h: *Int): Unit = h.cancel()
                fn forward(h: *Int) = stop(h)
                fn possible(h: *Int?): Unit? = h?.cancel()
                fn many(h: [*Int]): Unit = h.cancel()
                fn either(h: *Int | *String): Unit = h.cancel()
                fn mixed(a: *Int, b: *String): Unit = [a, b, a].cancel()
                fn graph(a: *Int, b: *String): Unit = (a or b).cancel()
                let empty: [*Int] = []
                empty.cancel()
                """);
        var effects = FunctionEffects.analyze(checked);
        for (var name : List.of("stop", "forward", "possible", "many", "either", "mixed")) {
            var summary = effects.function(name);
            assertFalse(summary.maySuspend(), name);
            assertFalse(summary.pure(), name);
            assertFalse(summary.readsSnapshot(), name);
        }
        var site = checked.callSignatures().keySet().stream().filter(c -> c.getText().equals("stop(h)"))
                .findFirst().orElseThrow();
        var error = assertThrows(ReLangTypeCheckException.class, () -> effects.requirePure(site));
        assertEquals("Effect through cancel", error.getErrors().getFirst().notes().getLast().message());
    }

    @Test
    void asksForAnElementTypeOnUntypedEmptyLists() {
        for (var code : List.of("[].cancel()", "let e = []; e.cancel()")) {
            var failure = assertThrows(ReLangTypeCheckException.class, () -> check(code));
            var error = failure.getErrors().getFirst();
            assertEquals("RL2001", error.code());
            assertTrue(error.help().contains("[*Int]"));
        }
    }

    @Test
    void rejectsNonHandlesOptionalElementsAndArguments() {
        for (var type : List.of("Int", "[Int]", "*Int?", "[*Int?]", "*Int & *Int", "[[*Int]]", "!*Int")) {
            var source = "fn stop(h: " + type + ") = h.cancel()";
            var error = assertThrows(ReLangTypeCheckException.class, () -> check(source), source).getErrors().getFirst();
            assertEquals("RL2010", error.code());
            assertEquals("h.cancel()", error.sourceSnippet());
        }
        for (var type : List.of("*Int", "[*Int]")) {
            var source = "fn stop(h: " + type + ") = h.cancel(1)";
            var error = assertThrows(ReLangTypeCheckException.class, () -> check(source)).getErrors().getFirst();
            assertEquals("RL2003", error.code());
            assertEquals("cancel", error.sourceSnippet());
        }
    }
}
