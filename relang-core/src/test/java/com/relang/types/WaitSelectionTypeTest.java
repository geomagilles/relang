package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.FunctionEffects;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WaitSelectionTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "wait.re").build());
    }

    @Test
    void selectsSourcesAndCollectsExactlyOneLayer() {
        var checked = check("""
                type Clock = Awaitable<Timestamp, *Timestamp>
                fn select(h: Clock) = wait h
                fn acquire(h: !Clock) = wait h
                fn stored(h: Clock) { let selected = wait h; await selected }
                fn nested(h: Clock) = await wait h
                fn payload(h: *!Int) = await h
                fn acquisition(h: !*Int) = await h
                fn optionalHandle(h: *Int?) = await h
                fn optionalReply(h: *(Int?)) = await h
                fn data(h: **Int) = await h
                fn direct(h: Clock) = await h
                """);
        for (var name : List.of("select", "acquire")) {
            assertEquals("*Timestamp | Failure", checked.functions().get(name).returnType().displayName());
        }
        for (var name : List.of("stored", "nested", "direct")) {
            assertEquals("Failure | Timestamp", checked.functions().get(name).returnType().displayName());
        }
        for (var name : List.of("payload", "acquisition")) {
            assertEquals("Failure | Int", checked.functions().get(name).returnType().displayName());
        }
        for (var name : List.of("optionalHandle", "optionalReply")) {
            assertEquals("Failure | Int | None", checked.functions().get(name).returnType().displayName());
        }
        assertEquals("*Int | Failure", checked.functions().get("data").returnType().displayName());
        assertTrue(FunctionEffects.analyze(checked).function("select").maySuspend());
    }

    @Test
    void raceSelectionKeepsDirectHiddenHandlesAndGroups() {
        var checked = check("""
                fn choose(a: *Int, b: *String) = wait (a or b)
                fn nested(a: *Int, b: *String, c: *Bool) = wait (a or (b and c))
                fn repeat(a: *Int) = wait (a or a)
                fn collect(a: *Int, b: *String) = await a or b catch return
                """);
        assertEquals("*Int | *String | Failure", checked.functions().get("choose").returnType().displayName());
        assertEquals("*(String & Bool) | *Int | Failure", checked.functions().get("nested").returnType().displayName());
        assertEquals("*Int | Failure", checked.functions().get("repeat").returnType().displayName());
        assertEquals("Failure | Int | String", checked.functions().get("collect").returnType().displayName());
    }

    @Test
    void rejectsHiddenSourcesIncludingThroughAliasesAndSelections() {
        for (var expression : List.of("hidden", "wait timer(1ms)", "[timer(1ms), hidden][0]",
                "if flag { hidden } else { timer(1ms) }", "wait (timer(1ms) or timer(2ms))")) {
            var code = "fn choose(hidden: *Timestamp, flag: Bool) = wait " + expression;
            var failure = assertThrows(ReLangTypeCheckException.class, () -> check(code), code);
            var error = failure.getErrors().getFirst();
            assertEquals("RL2008", error.code());
            assertEquals("wait " + expression, error.sourceSnippet());
            assertTrue(error.message().contains("hidden source"));
        }
    }

    @Test
    void opaqueRepliesDoNotEraseKnownResultsOrAbsence() {
        for (var prefix : List.of("await ", "await wait ")) {
            for (var known : List.of("timer(1ms)", "none")) {
                var value = prefix + "(if b { " + known + " } else { request(\"echo\", 1, 1, 1h) })";
                var error = assertThrows(ReLangTypeCheckException.class,
                        () -> check("fn f(b: Bool): !Int = " + value)).getErrors().getFirst();
                assertEquals("RL2001", error.code());
                assertEquals(value, error.sourceSnippet());
                check("fn f(b: Bool): !Timestamp? = " + value);
            }
        }
    }

    @Test
    void diagnosesTheSelectionAtTheOffendingOperator() {
        var predicate = assertThrows(ReLangTypeCheckException.class,
                () -> check("[timer(1ms)].any { (wait it) == it }")).getErrors().getFirst();
        assertEquals("RL2020", predicate.code());
        assertEquals("wait it", predicate.sourceSnippet());
        assertEquals("Direct wait in a collection predicate", predicate.message());
        var unwrap = assertThrows(ReLangTypeCheckException.class,
                () -> check("let alarm = timer(1ms); wait alarm!")).getErrors().getFirst();
        assertEquals("!", unwrap.sourceSnippet());
        assertTrue(unwrap.help().contains("`wait task catch return`"));
    }

    @Test
    void absenceAndFailureOnlyPassThroughAlongsideAHandle() {
        for (var prefix : List.of("wait ", "await ")) {
            for (var type : List.of("None", "Failure", "ActionFailed", "Failure | None")) {
                var code = "fn f(value: " + type + ") = " + prefix + "value";
                var error = assertThrows(ReLangTypeCheckException.class, () -> check(code)).getErrors().getFirst();
                assertEquals("RL2008", error.code());
                assertEquals(prefix + "value", error.sourceSnippet());
            }
            var literal = assertThrows(ReLangTypeCheckException.class, () -> check(prefix + "none"));
            assertEquals("RL2008", literal.getErrors().getFirst().code());
            check("type Clock = Awaitable<Timestamp, *Timestamp> fn f(h: !Clock?) = " + prefix + "h");
        }
    }

    @Test
    void distinguishesAnOpaqueReplyFromAHiddenHandle() {
        var failure = assertThrows(ReLangTypeCheckException.class,
                () -> check("let x = await request(\"echo\", 1, 1, 1h) catch return; wait x"));
        var error = failure.getErrors().getFirst();
        assertEquals("RL2008", error.code());
        assertEquals("wait x", error.sourceSnippet());
        assertEquals("Cannot wait on a value of unknown type", error.message());
        assertEquals("Apply `wait` to the original operation handle.", error.help());
    }

    @Test
    void distinguishesInvalidOperandsAndAllowsTryCalls() {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check("wait 42")).getErrors().getFirst();
        assertEquals("RL2008", error.code());
        assertEquals("wait 42", error.sourceSnippet());
        check("fn try(x: Int): Int = x; try(3)");
        check("let try = 3; try\nwait timer(1s)");
        check("fn run(h: *Int) = await h catch return");
    }
}
