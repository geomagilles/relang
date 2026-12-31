package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HandleSourceTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "sources.re").build());
    }

    private static void rejects(String text, String code) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        assertEquals(code, failure.getErrors().getFirst().code(), failure::getMessage);
    }

    @Test
    void checksBothArgumentsAndPreservesSourceThroughAliasesAndLists() {
        var source = check("""
                type Clock = Awaitable<Timestamp, *Timestamp>
                type Item = Int | String
                type Group = Awaitable<Item | Int, *String | *Int | *String>
                fn start() = timer(1ms)
                fn explicit(t: Clock): Clock = t
                fn copy() { let t = explicit(start()); let alias = t; [alias, start()][0] }
                fn identity() = copy() as Clock
                fn erased(): *Timestamp = copy()
                fn hidden() = erased() as *Timestamp
                fn metadata(t: *Timestamp) = (t.id & t.createdAt)
                fn joined() { let pair = start() and start(); (pair.id & pair.createdAt) }
                fn union(t: Group) = t
                fn optional(t: *Timestamp?) = t?.createdAt
                """);
        for (var name : List.of("start", "explicit", "copy", "identity")) {
            assertEquals("Awaitable<Timestamp, *Timestamp>", source.functions().get(name).returnType().displayName());
        }
        for (var name : List.of("erased", "hidden")) {
            assertEquals("*Timestamp", source.functions().get(name).returnType().displayName());
        }
        assertEquals("Awaitable<Int | String, *Int | *String>", source.functions().get("union").returnType().displayName());
        assertEquals("Timestamp?", source.functions().get("optional").returnType().displayName());
        for (var type : List.of("Awaitable", "Awaitable<>", "Awaitable<Int>", "Awaitable<Int, *Int, *String>")) {
            var failure = assertThrows(ReLangTypeCheckException.class, () -> check("fn f(x: " + type + ") = x"));
            var error = failure.getErrors().getFirst();
            assertEquals("RL2020", error.code());
            assertEquals(type, error.sourceSnippet());
        }
    }

    @Test
    void widensSourcesSeparatelyAndHidesTheSourceIfAnyInputIsOpaque() {
        var checked = check("""
                type A = Awaitable<Int, *Int>
                type B = Awaitable<String, *String>
                fn visible(a: A, b: B) = [a, b][0]
                fn hidden(a: *Int, b: B) = [a, b][0]
                """);
        assertEquals("Awaitable<Int | String, *Int | *String>",
                checked.functions().get("visible").returnType().displayName());
        assertEquals("*(Int | String)", checked.functions().get("hidden").returnType().displayName());
    }

    @Test
    void declaredSourcesCannotBeRecoveredFromAnErasedHandle() {
        var prefix = """
                type Clock = Awaitable<Timestamp, *Timestamp>
                fn hide(t: *Timestamp): *Timestamp = t
                let visible = timer(0ms)
                let hidden = hide(visible)
                """;
        for (var value : List.of("hidden", "[visible, hidden][0]", "if visible.isResolved() { visible } else { hidden }")) {
            rejects(prefix + "let x: Clock = " + value, "RL2001");
            rejects(prefix + "(" + value + ") as Clock", "RL2022");
            rejects(prefix + "(" + value + ") as? Clock", "RL2022");
        }
        rejects(prefix + "hidden is Clock", "RL2015");
        rejects(prefix + "var x: *Timestamp = visible; x = hidden; let y: Clock = x", "RL2001");
        rejects(prefix + "if hidden == visible { let restored: Clock = hidden }", "RL2001");
        rejects("fn f(h: *Timestamp): Awaitable<Timestamp, *Timestamp> = h", "RL2001");
        rejects("fn f(h: Awaitable<Int, [*Int]>): Awaitable<Int, *Int> = h", "RL2001");
        check(prefix + "var x: *Timestamp = hidden; x = visible; x.id == visible.id");
    }

    @Test
    void comparesOnlyDirectHandlesAndCompatibleSourceAlternatives() {
        check("""
                type Source = *Int | (*Int & *Int) | [*Int]
                fn test(h: *Int, source: Source, opt: *Int?, other: *String): Bool =
                    h != other and source == h and h != source and h == opt and opt != h
                fn widened(a: Awaitable<Int, *Int>, b: Awaitable<String, *String>) {
                    let tasks = [a, b]
                    let saved: *Int? = a
                    saved == tasks[0] and tasks[1] != saved
                }
                fn overlapping(h: *Int) {
                    let a: *(Int | String)? = h
                    let b: *(Int | Bool) = h
                    a == b and b == a
                }
                fn reply(a: *Int?) = a == request("echo", 1, 1, 1h)
                fn opaque() { let a = request("echo", 1, 1, 1h); a == a }
                """);
        for (var type : List.of("*Int & *Int", "[*Int]", "Map<Int, *Int>", "*Int | [*Int]")) {
            rejects("fn f(a: " + type + ") = a == a", "RL2006");
        }
        rejects("fn f(a: *Int, b: *String?) = a != b", "RL2006");
        rejects("fn f(a: *Int, b: *Int) = a < b", "RL2006");
    }

    @Test
    void linksTypesInBothArgumentsAcrossModuleBoundaries() {
        var linked = ModuleLinker.link("main", Map.of(
                "main", "import Event, listen from events\nfn main(): Awaitable<Event, *Event> = listen()",
                "events", "signal Event { id: Int }\nfn listen() = receive<Event>()"), List.of());
        assertEquals("Awaitable<events.Event, *events.Event>",
                linked.checked().functions().get(linked.entry("main")).returnType().displayName());
    }

    @Test
    void dynamicStorageCannotRestoreDirectSources() {
        var prefix = "type Clock = Awaitable<Timestamp, *Timestamp> fn f(h: *Timestamp) { var xs = []; xs = [h]; ";
        for (var binding : List.of("let t: Clock = xs[0]", "let ts: [Clock] = xs",
                "let more: [Clock] = xs.append(timer(1ms))")) {
            rejects(prefix + binding + "; unit }", "RL2001");
        }
        rejects("""
                type Clock = Awaitable<Timestamp, *Timestamp>
                fn f(h: *Timestamp) {
                    var xs = []
                    xs = [(h & [])]
                    let restored: [Clock & [Int]] = xs
                    unit
                }
                """, "RL2001");
        check("type Clock = Awaitable<Timestamp, *Timestamp> let xs: [Clock] = []; xs");
        check("type Clock = Awaitable<Timestamp, *Timestamp> let pair: [Clock] & Int = ([] & 1); pair");
        rejects(prefix + "let pair: [Clock] & Clock = ([] & h); unit }", "RL2001");
        check("fn choose(a: *Int, b: *String, c: Bool): *Int | *String = if c { a } else { b }");
    }

    @Test
    void loopWritesCannotRestoreDirectSources() {
        var prefix = """
                type Clock = Awaitable<Timestamp, *Timestamp>
                let h: *Timestamp = timer(1s)
                var n = 0
                """;
        for (var loop : List.of("for i in [1, 2]", "while n < 2")) {
            rejects(prefix + "var xs = []; var out: [Clock] = []; " + loop
                    + " { out = xs; xs = [h]; n += 1 }; out[0] == h", "RL2001");
            rejects(prefix + "var p = ([] & 1); var out: [Clock] & Int = ([] & 1); " + loop
                    + " { out = p; p = ([h] & 1); n += 1 }; out", "RL2001");
        }
        check(prefix + "let xs = []; for i in [1, 2] { let ok: [Clock] = xs }");
    }

    @Test
    void repeatedWritesPreserveUntypedReceiverDiagnosticsAndLiteralResets() {
        for (var loop : List.of("for i in [1, 2]", "while true")) {
            for (var body : List.of("x = x.append(\"a\")", "x = []; x = x.append(\"a\")",
                    "let y = x; x = y; x = x.append(\"a\")",
                    "if flag { x = [] } else { x = x.append(\"a\") }",
                    "for v in x { let w: String = v }; x = [1]",
                    "x = []; for v in x { let w: String = v }; x = [1]")) {
                var code = "fn g(flag: Bool): [Int] { var x = []; " + loop + " { " + body + " }; x } g(true)";
                var error = assertThrows(ReLangTypeCheckException.class, () -> check(code)).getErrors().getFirst();
                assertEquals("RL2001", error.code());
                assertEquals("x", error.sourceSnippet());
            }
            check("type Clock = Awaitable<Timestamp, *Timestamp> var p = ([] & 1); var x = []; "
                    + loop + " { let q: [Clock] & Int = p; p = ([] & 2); let y: [Clock] = x; x = [] }");
        }
    }

    @Test
    void repeatedWritesKeepEmptyPartsThroughDestructuringAndBranches() {
        check("fn f() { var x = ([] & 1); for i in [1, 2] { x = ([] & i) }; x } let c: [Int] & Int = f()");
        rejects("var p = ([] & []); for i in [1, 2] { p = ([] & [1]); let (xs & ys) = p; "
                + "let bad: [Int] = xs.append(\"a\"); p = ([1] & [1]) }", "RL2001");
        rejects("var p = ([] & 1); for i in [1, 2] { p = ([] & 2); let (xs & n) = p; "
                + "let ys: [Int] = xs.append(\"a\"); p = ([1] & 3) }", "RL2001");
        var prefix = "type Clock = Awaitable<Timestamp, *Timestamp> let h: *Timestamp = timer(1s); ";
        check(prefix + """
                var p = (([] & []) & 1)
                for i in [1, 2] {
                    let (q & n) = p
                    let ok: [Clock] & [Int] = q
                    p = (([] & [1]) & 2)
                }
                """);
        rejects(prefix + """
                var p = ([] & 1)
                for i in [1, 2] {
                    let (xs & n) = p
                    let restored: [Clock] = if i == 2 { xs } else { [timer(1s)] }
                    p = ([h] & 2)
                }
                """, "RL2001");
    }

    @Test
    void inferredReturnsRequireEmptyResetsOnEveryBranch() {
        var prefix = "fn f() { var x = ([] & 1); for i in [1, 2] { ";
        var suffix = " }; x } let c: [Int] & Int = f()";
        check(prefix + "x = if i == 1 { ([] & i) } else { ([] & 0) }" + suffix);
        rejects(prefix + "let (a & n) = x; x = (a & i)" + suffix, "RL2001");
        check(prefix.replace("var x =", "var x: [Int] & Int =") + "let (a & n) = x; x = (a & i)" + suffix);
        rejects("""
                type Clock = Awaitable<Timestamp, *Timestamp>
                let hidden: *Timestamp = timer(1s)
                var x = ([] & 1)
                for i in [1, 2] {
                    let restored: [Clock] & Int = x
                    x = if i == 1 { ([hidden] & i) } else { ([] & 0) }
                }
                """, "RL2001");
    }

    @Test
    void invalidArityDoesNotCauseAnotherMismatchOnUse() {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(
                "let alarm: Awaitable<Timestamp> = timer(1ms); let hidden: *Timestamp = alarm"));
        assertEquals(1, failure.getErrors().size());
        assertEquals("RL2020", failure.getErrors().getFirst().code());
    }
}
