package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.FunctionEffects;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DispatchLimitTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "limits.re").build());
    }

    private static void rejects(String code, String snippet, String text) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var error = failure.getErrors().getFirst();
        assertEquals(code, error.code(), failure::getMessage);
        assertEquals(snippet, error.sourceSnippet(), failure::getMessage);
    }

    @Test
    void preservesElementSourcesAndAcceptsOnlyTypedEmpties() {
        var checked = check("""
                type A = Awaitable<Int, *Int>
                type B = Awaitable<String, *String>
                fn visible(a: A, b: B) = [a, b, a].concurrency(2)[0]
                fn hidden(a: *Int, b: B) = [a, b].concurrency(1)[0]
                fn outcomes(xs: [*Int]): [!Int] = await xs.concurrency(1)
                fn optional(xs: [*Int]?): [*Int]? = xs?.concurrency(1)
                let empty: [*Int] = [].concurrency(1)
                empty.concurrency(0)
                """);
        assertEquals("Awaitable<Int | String, *Int | *String>",
                checked.functions().get("visible").returnType().displayName());
        assertEquals("*(Int | String)", checked.functions().get("hidden").returnType().displayName());
        rejects("RL2008", "wait [x].concurrency(2)[0]", "fn f(x: *Int) = wait [x].concurrency(2)[0]");
        rejects("RL2001", "[]", "[].concurrency(1)");
        rejects("RL2001", "xs", "fn f(xs: [*Int?]) = xs.concurrency(1)");
        rejects("RL2001", "xs", "fn f(xs: [*Int]?) = xs.concurrency(1)");
        rejects("RL2001", "[1]", "[1].concurrency(1)");
        rejects("RL2001", "timer(1s)", "timer(1s).concurrency(1)");
    }

    @Test
    void checksLimitAtTheArgumentAndArityAtTheMethod() {
        for (var value : List.of("true", "none", "2.0", "timer(1s)")) {
            rejects("RL2001", value, "[timer(1s)].concurrency(" + value + ")");
        }
        rejects("RL2003", "concurrency", "[timer(1s)].concurrency()");
        rejects("RL2003", "concurrency", "[timer(1s)].concurrency(1, 2)");
        rejects("RL2002", "missing", "[timer(1s)].concurrency(missing)");
    }

    @Test
    void distinguishesAnEarlierCommitFromSynchronousAndConditionalWaits() {
        var prefix = """
                let a = request("echo", 1, 1, 1h)
                let tasks = [a, a]
                let alias = tasks
                """;
        var warnings = check(prefix + "await timer(1s)\nalias.concurrency(1)").warnings();
        assertEquals(1, warnings.size());
        var warning = warnings.getFirst();
        assertEquals("RL2032", warning.code().value());
        assertEquals(5, warning.primaryRange().startLine());
        assertEquals(6, warning.primaryRange().startColumn());
        assertEquals(4, warning.notes().getFirst().range().startLine());
        assertTrue(warning.fixes().isEmpty());
        for (var wait : List.of("await tasks", "await a", "pause()")) {
            var code = "fn pause() = await timer(1ms)\n" + prefix + wait + "; alias.concurrency(1)";
            var issues = check(code).warnings();
            assertEquals(1, issues.size(), code);
            assertEquals("RL2032", issues.getFirst().code().value(), code);
        }
        for (var body : List.of(
                "if a.isResolved() { await timer(1s) }; tasks.concurrency(1)",
                "await timer(1s); [a, request(\"echo\", 2, 1, 1h)].concurrency(1)",
                "let empty: [*Int] = []; await empty; alias.concurrency(1)",
                "let t = timer(1s); t.cancel(); await t; alias.concurrency(1)",
                "let clocks = [timer(1s)]; await timer(1s); clocks.concurrency(1)")) {
            assertTrue(check(prefix + body).warnings().isEmpty(), body);
        }
    }

    @Test
    void synchronousAdapterValidationDoesNotProveACommit() {
        var source = """
                type HttpResponse { status: Int, statusText: String, headers: Json, body: Bytes }
                fn batch() {
                    let a = boundAction(name: "http.get", argument: "https://example.com/a")
                    let b = boundAction(name: "http.get", argument: "https://example.com/b")
                    let jobs = [a,b]
                    await boundAction(name: "http.get", argument: "bad")
                    jobs.concurrency(1)
                }
                """;
        var checked = ModuleLinker.link("http", Map.of("http", source), List.of()).checked();
        assertTrue(checked.warnings().isEmpty(), checked.warnings()::toString);
        var delayed = source.replace("await boundAction(name: \"http.get\", argument: \"bad\")", "await timer(1s)");
        assertEquals("RL2032", ModuleLinker.link("http", Map.of("http", delayed), List.of())
                .checked().warnings().getFirst().code().value());
    }

    @Test
    void onlyUnconditionalCancellationOfTheSameTimerRulesOutSuspension() {
        var body = """
                [1,2].map {
                    let x = request("echo",it,1,1h)
                    let t = timer(1s)
                    t.cancel()
                    await t
                    x
                }.concurrency(1)
                """;
        assertTrue(check(body).warnings().isEmpty());
        assertTrue(check(body.replace("t.cancel()", "let alias = t; alias.cancel()")).warnings().isEmpty());
        for (var other : List.of("if it == 1 { t.cancel() }", "timer(1s).cancel()")) {
            assertEquals("RL2033", check(body.replace("t.cancel()", other)).warnings().getFirst().code().value());
        }
    }

    @Test
    void followsLongChainsOfLocalBatchesWithoutRecursingOnTheJavaStack() {
        var source = new StringBuilder("let xs0 = [request(\"echo\",0,1,1s)]\n");
        for (int i = 1; i <= 8000; i++) {
            source.append("let xs").append(i).append(" = xs").append(i - 1).append(".append(timer(1s))\n");
        }
        source.append("await timer(1ms)\nxs8000.concurrency(1)");
        assertEquals("RL2032", check(source.toString()).warnings().getFirst().code().value());
    }

    @Test
    void allPrimitiveActionsCanBeObservedTogetherOrSeparately() {
        var mapped = "let jobs = [1,2].map { request(\"echo\",it,1,1s) }\n";
        var pair = "let a = request(\"echo\",1,1,1s); let b = request(\"echo\",2,1,1s)\n";
        for (var code : List.of(mapped + "await jobs; jobs.concurrency(1)",
                pair + "await a; await b; [a,b].concurrency(1)",
                pair + "await a; [a,timer(1s)].concurrency(1)")) {
            var issues = check(code).warnings();
            assertEquals(1, issues.size(), code);
            assertEquals("RL2032", issues.getFirst().code().value(), code);
        }
        assertTrue(check(pair + "a.cancel(); await a; [a,b].concurrency(1)").warnings().isEmpty());
        assertTrue(check(pair + "let race = a or b; await race; [race].concurrency(1)").warnings().isEmpty());
    }

    @Test
    void distinguishesProducingAListFromWaitingBeforeTheOnlyRequest() {
        var batch = """
                fn batch() = [1,2].map { let x = request("echo",it,1,1s); await timer(1ms); x }
                batch().concurrency(1)
                """;
        assertEquals("RL2033", check(batch).warnings().getFirst().code().value());
        var prefix = "fn start(n:Int) { await timer(1s); request(\"echo\",n,1,1s) }\n";
        assertTrue(check(prefix + "[1].map { start(it) }.concurrency(1)").warnings().isEmpty());
        var local = "[1].map { await timer(1ms); let h = request(\"echo\", it, 1, 1s); h }.concurrency(1)";
        assertTrue(check(local).warnings().isEmpty());
        assertEquals("RL2033", check(local.replace("; h }", "; await timer(1ms); h }"))
                .warnings().getFirst().code().value());
        assertEquals("RL2033", check(prefix + "[1,2].map { start(it) }.concurrency(1)")
                .warnings().getFirst().code().value());
        assertEquals("RL2033", check("""
                fn start(n:Int) { let h = request("echo",n,1,1s); await timer(1s); h }
                [1].map { start(it) }.concurrency(1)
                """).warnings().getFirst().code().value());
    }

    @Test
    void pointsToTheSuspensionInsideTheMappingHelper() {
        var source = """
                fn pause() = await timer(1s)
                fn start(x: Int) {
                    let h = request("echo", x, 1, 1h)
                    pause()
                    h
                }
                let tasks = [1, 2].map { start(it) }
                tasks.concurrency(1)
                """;
        var warnings = check(source).warnings();
        assertEquals(1, warnings.size());
        var warning = warnings.getFirst();
        assertEquals("RL2033", warning.code().value());
        assertEquals(1, warning.primaryRange().startLine());
        assertEquals(13, warning.primaryRange().startColumn());
        assertEquals(8, warning.notes().getFirst().range().startLine());
        assertTrue(warning.fixes().isEmpty());
        assertTrue(check(source.replace("    pause()", "    h.isResolved()")).warnings().isEmpty());
        assertTrue(check("[1,2].map { await timer(1ms); timer(2ms) }.concurrency(1)").warnings().isEmpty());
        var before = ".map { await timer(1ms); request(\"echo\", it, 1, 1h) }.concurrency(1)";
        assertTrue(check("let empty: [Int] = []; empty" + before).warnings().isEmpty());
        assertTrue(check("[1]" + before).warnings().isEmpty());
        assertEquals("RL2033", check("[1, 2]" + before).warnings().getFirst().code().value());
    }

    @Test
    void configuringDispatchIsImpureButDoesNotItselfSuspend() {
        var checked = check("""
                fn limit(xs: [*Int]) = xs.concurrency(1)
                fn relay(xs: [*Int]) { limit(xs); 42 }
                fn delay(xs: [*Int]) = xs.concurrency(await request("n", 1, 1, 1s) catch 1)
                """);
        var effects = FunctionEffects.analyze(checked);
        assertFalse(effects.function("relay").pure());
        assertFalse(effects.function("relay").maySuspend());
        assertFalse(effects.function("relay").readsSnapshot());
        assertTrue(effects.function("delay").maySuspend());
        var call = checked.callSignatures().keySet().stream().filter(c -> c.getText().equals("limit(xs)"))
                .findFirst().orElseThrow();
        var error = assertThrows(ReLangTypeCheckException.class, () -> effects.requirePure(call));
        assertEquals("Effect through concurrency", error.getErrors().getFirst().notes().getLast().message());
    }
}
