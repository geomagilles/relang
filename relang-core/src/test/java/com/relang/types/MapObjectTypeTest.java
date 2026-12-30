package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MapObjectTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "objects.re").build());
    }

    private static void rejects(String text, String at) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var first = failure.getErrors().getFirst();
        assertEquals("RL2001", first.code(), failure::getMessage);
        assertEquals(at, first.sourceSnippet(), failure::getMessage);
        assertEquals(text.lastIndexOf(at), first.column(), failure::getMessage);
    }

    @Test
    void contextReachesAliasesFieldsArgumentsDefaultsAndReturns() {
        check("""
                type Id = Int
                type Scores = Map<Id, Float>
                type Box { scores: Scores? = { 1: 2.0 } }
                fn make(b: Bool): Scores {
                    if b { return { 2: 1.0 } }
                    { -1: 0.0 }
                }
                fn one(scores: Scores? = { 1: 0.0 }): Float? = scores?[1]
                fn choose(b: Bool): Scores? = if b { { 1: 1.0 } } else { {} }
                let box = Box(scores: { 1: 3.0 });
                var scores: Scores = box.scores ?? { 1: 0.0 };
                scores = { 3: 1.0 };
                let pair: Scores & Int = ({ 2: 1.0 } & 3);
                let nested: Map<String, [Scores?]> = { "xs": [{ 1: 1.0 }, none, {}] };
                let updated = nested.put("ys", [{ 2: 3.0 }]);
                let maps: [Scores] = [];
                maps.append({ 3: 1.0 });
                one(scores: { 1: 1.0 })
                """);
        var linked = ModuleLinker.link("main", Map.of(
                "main", "import * as D from data\nfn f(): D.Rows = { 1: D.P(42) }",
                "data", "type P { n: Int } type Rows = Map<Int, P>"), List.of());
        assertEquals("Map<Int, data.P>", linked.checked().functions().get("main.f").returnType().displayName());
    }

    @Test
    void nestedMapContextsFollowMatchingUnionAlternativesAndAppendReceivers() {
        check("""
                fn load(): ![Map<String, Int>] { return [{ "a": 1 }] }
                fn pair(): !(Map<Int, Int> & Int) { return ({ 1: 1 } & 2) }
                let m: Map<String, [Map<Int, Int>] | Int> = { "a": [{ 1: 2 }] };
                let x: [Map<String, Int>] = [{ "a": 1 }].append({ "b": 2 });
                let y: [Map<Int, Int>]? = [{ 1: 2 }].append({ 3: 4 })?.append({ 5: 6 });
                let z: Bool | Int & [Map<Int, Int>] = (1 & [{ 2: 3 }])
                """);
        rejects("let x: [Map<Int, Int>] | [Json] = [{}]", "{}");
        rejects("let y: Int & Map<Int, Int> | Int & Map<String, Int> = (1 & {})", "{}");
        rejects("let x: [Map<Int, Int>] = [{ 1: 2 }].append({ 3: false })", "false");
    }

    @Test
    void appendUsesListAlternativesForContextButChecksEachElementSlot() {
        var prefix = "type M = Map<Int, Int> ";
        for (var signature : List.of("fn f(xs: [M] | [M?]) = xs.append(",
                "fn f(xs: ([M] | [M?])?) = xs?.append(")) {
            var code = prefix + signature;
            var checked = check(code + "{ 1: 2 })");
            var arguments = checked.listOperandTypes().entrySet().stream()
                    .filter(entry -> entry.getKey() instanceof ReLangParser.ExprObjectContext).findFirst().orElseThrow();
            assertEquals(2, arguments.getValue().size());
            rejects(code + "none)", "none");
            rejects(code + "{ 1: false })", "false");
        }
        rejects(prefix + "fn f(xs: [M] | [Json]) = xs.append({})", "{}");
    }

    @Test
    void jsonIsTheDefaultAndMatchBracesPreferBlocks() {
        var checked = check("""
                fn empty() = {}
                fn arrays(flag: Bool) = { "values": if flag { [] } else { none } }
                fn value() = { "amount": 1.0, "inner": { "x": true }, "xs": [1, "two", none, []] }
                fn block() = match { _ -> {} }
                fn object() = match { _ -> ({}) }
                fn named() = match { _ -> { "ready": 1 } }
                fn counts(b: Bool): Map<String, Int> = match b { true -> { "ready": 1 } _ -> ({}) }
                """);
        for (var name : List.of("empty", "value", "object", "named")) {
            assertEquals("Json", checked.functions().get(name).returnType().displayName());
        }
        assertEquals("Unit", checked.functions().get("block").returnType().displayName());
        rejects("let m: Map<String, Int> = match { _ -> {} }", "match { _ -> {} }");
        rejects("let j = { 1: 2 }", "1");
        rejects("let j = { \"a\": timer(1ms) }", "timer(1ms)");
        rejects("let x: Map<String, Int> | Json = {}", "{}");
    }

    @Test
    void keysAreLiteralAndUniqueAfterDecoding() {
        check("let j = { \"a\": 1, \"a\": 2 }; j");
        rejects("let j = { \"$x\": 1 }", "\"$x\"");
        var ints = "let m: Map<Int, Int> = ";
        var strings = "let m: Map<String, Int> = ";
        check(ints + "{ -18446744073709551616: 2, 18446744073709551616: 3 }");
        check(strings + "{ \"\\$x\": 1 }");
        rejects(ints + "{ 1: 2, 01: 3 }", "01");
        rejects(ints + "{ 0: 2, -0: 3 }", "-0");
        rejects(ints + "{ 1_000: 2, 1000: 3 }", "1000");
        rejects(ints + "{ -1_000: 2, -01000: 3 }", "-01000");
        check(ints + "{ -1: 1, 01: 2 }");
        rejects(strings + "{ \"a\": 1, \"a\": 2 }", "\"a\"");
        rejects(strings + "{ \"$x\": 1 }", "\"$x\"");
        rejects("{ \"${1}\": 1 }", "\"${1}\"");
        rejects(ints + "{ \"1\": 1 }", "\"1\"");
        rejects(strings + "{ 1: 2 }", "1");
        rejects("let m: Map<Bool, Int> = {}", "Bool");
        rejects("let m: Map<Int?, String> = {}", "Int?");
        for (var invalid : List.of("{ x: 2 }", "{ 1+1: 2 }", "{ (1): 2 }", "{ 1: 2, }")) {
            assertThrows(ReLangSyntaxException.class, () -> check(ints + invalid));
        }
    }

    @Test
    void lookupNormalizesAbsenceAndPutKeepsExactSlots() {
        var checked = check("""
                type User { name: String }
                fn lookup(m: Map<Int, Int?>, k: Int) = m[k]
                fn optional(m: Map<Int, Int?>?, k: Int?) = m?[k]
                fn nested(m: Map<String, User>?, id: String?): String? = m?[id]?.name
                fn update(m: Map<String, Int>?, k: String) = m?.put(k, 2)
                let m: Map<Int, Int?> = { 1: 2, 3: none };
                let changed = m.put(2 - 1, 3);
                let n: Int = changed[1] ?? 0
                """);
        for (var name : List.of("lookup", "optional")) {
            assertEquals("Int?", checked.functions().get(name).returnType().displayName());
        }
        assertEquals("Map<String, Int>?", checked.functions().get("update").returnType().displayName());
        var missing = "let m: Map<String, Int>? = none; ";
        rejects(missing + "m?[1]", "1");
        rejects(missing + "m[\"k\"]", "m");
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(missing + "m[\"k\"]"));
        assertEquals(1, failure.getErrors().size(), failure::getMessage);
        rejects(missing + "m?.put(1, 2)", "1");
        rejects(missing + "m?.put(\"k\", 1.0)", "1.0");
        rejects("let m: Map<Int, Int> = { 1: 1.0 }", "1.0");
        rejects("let m: Map<Int, Float> = { 0: 1 }", "1");
        rejects("let m: Map<Int, Int> = {}; let k: Int? = none; m[k]", "k");
        rejects("let m: Map<Int, Int> = {}; m?[0..1]", "..");
        assertThrows(ReLangSyntaxException.class, () -> check("let m: Map<Int, Int> = {}; m[1]?"));
    }

    @Test
    void memberArityUsesTheReceiverAndAnchorsTheMethodName() {
        record Call(String receiver, String name, int expected, String arguments, int actual) {}
        for (var call : List.of(
                new Call("let m: Map<Int, Int> = {}; m.", "put", 2, "()", 0),
                new Call("let m: Map<Int, Int> = {}; m.", "put", 2, "(1)", 1),
                new Call("let m: Map<Int, Int>? = none; m?.", "put", 2, "(1)", 1),
                new Call("[1].", "append", 1, "()", 0),
                new Call("[1].", "append", 1, "(2, 3)", 2),
                new Call("timer(1ms).", "isResolved", 0, "(1, 2)", 2))) {
            var code = call.receiver() + call.name() + call.arguments();
            var failure = assertThrows(ReLangTypeCheckException.class, () -> check(code), code);
            var error = failure.getErrors().getFirst();
            assertEquals("RL2003", error.code(), failure::getMessage);
            assertEquals(call.name(), error.sourceSnippet());
            assertEquals(call.receiver().length(), error.column());
            assertTrue(error.message().contains("expects " + call.expected() + " argument"), error::message);
            assertTrue(error.message().contains("got " + call.actual()), error::message);
        }
        var unknown = assertThrows(ReLangTypeCheckException.class, () -> check("[1].put(1, 2)"));
        assertEquals("RL2010", unknown.getErrors().getFirst().code());
    }

    @Test
    void emptyMapsRevealKeyKindsButNotTheDeclaredValueType() {
        check("fn f(m: Map<String, Int> | Map<Int, Int>) = if m is Map<Int, Int> { m[1] } else { m[\"x\"] }");
        for (var body : List.of("m is Map<Int, Int>", "match m { is Map<Int, Int> -> 1 _ -> 0 }")) {
            var failure = assertThrows(ReLangTypeCheckException.class,
                    () -> check("fn f(m: Map<Int, Int> | Map<Int, String>) = " + body));
            assertEquals("RL2015", failure.getErrors().getFirst().code());
        }
    }

    @Test
    void skippedOperandsCannotWriteAndDynamicOperandsKeepRuntimeChecks() {
        var prefix = "var x: Int? = 1; let m: Map<Int, Int>? = none; ";
        var set = "(if true { x = none; 1 } else { 2 })";
        check(prefix + "if x != none and m == none { m?.put(1, " + set + "); x + 1 }");
        rejects(prefix + "if x != none { m?.put(1, " + set + "); let n: Int = x }", "x");
        var checked = check("""
                let m: Map<String, Int>? = none;
                m?[await request("read", 1, 1, 1h)];
                m?.put(await request("key", 1, 1, 1h), await request("value", 1, 1, 1h))
                """);
        for (var entry : checked.listOperandTypes().entrySet()) {
            assertInstanceOf(ReLangParser.ExprAwaitContext.class, entry.getKey());
            var text = entry.getKey().getText();
            var expected = text.contains("read") ? "String?" : text.contains("key") ? "String" : "Int";
            assertEquals(expected, entry.getValue().getFirst().displayName());
        }
        assertEquals(3, checked.listOperandTypes().size());
    }
}
