package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConditionalRequestTest {
    private static void warnings(int expected, String code) {
        var source = """
                fn check(n: Int): !Int = n
                fn start(n: Int) = request("echo", n, 1, 10s)
                """ + code;
        var checked = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", source, "conditional.re").build());
        assertEquals(expected, checked.warnings().stream().filter(w -> w.code().value().equals("RL2031")).count(), code);
    }

    @Test
    void returningHandlerLeavesSuccessPathReachable() {
        warnings(1, """
                fn fetch(n: Int): !Int {
                    let id = check(n) catch { f -> return f }
                    return await start(id)
                }
                [1, 2].map { fetch(it) }
                """);
        warnings(1, "[1, 2].map { let id = check(it) catch { f -> return f }; await start(id) }");
        warnings(1, "[1, 2].map { let id = check(it) catch return; await start(id) }");
    }

    @Test
    void skippedOperandsPreserveTheOriginalRequest() {
        for (var guarded : new String[] {
                "check(it) catch { f -> h = prior; 0 }",
                "check(it) catch if true { h = prior; 0 } else { 1 }",
                "maybe ?? if true { h = prior; 0 } else { 1 }",
                "false and if true { h = prior; true } else { false }",
                "true or if true { h = prior; true } else { false }"
        }) {
            warnings(1, "let prior = start(0); let maybe: Int? = 1; [1, 2].map { var h = start(it); "
                    + guarded + "; await h }");
        }
    }

    @Test
    void childCreationIsSeparateFromActionRequests() {
        warnings(0, "fn child(n: Int): Int = n * 2\n[1, 2].map { await spawn child(it) }");
    }
}
