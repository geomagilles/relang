package com.relang.lsp;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.relang.diagnostics.CliDiagnosticRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class ReLangLspSessionTest {
    private static final String URI = "file:///example.re";
    private static final Gson GSON = new Gson();
    private Socket socket;

    @Test
    void fullSyncDiagnosticsAndQuickFixesOverTcp() throws Exception {
        try (var tasks = Executors.newSingleThreadExecutor();
             var listener = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
             var client = new Socket(listener.getInetAddress(), listener.getLocalPort())) {
            socket = client;
            client.setSoTimeout(10000);
            var server = tasks.submit(() -> {
                try (var session = new ReLangLspSession(listener.accept())) {
                    session.run();
                }
                return null;
            });
            send("initialize", 1, Map.of("capabilities", Map.of(), "rootUri", "file:///"));
            var caps = receive().getAsJsonObject("result").getAsJsonObject("capabilities");
            assertEquals(1, caps.getAsJsonObject("textDocumentSync").get("change").getAsInt());
            assertTrue(caps.get("codeActionProvider").getAsBoolean());
            assertTrue(caps.get("hoverProvider").getAsBoolean());
            assertTrue(caps.has("completionProvider"));
            send("initialized", null, Map.of());
            send("textDocument/didOpen", null, Map.of("textDocument",
                    Map.of("uri", URI, "version", 1, "languageId", "relang", "text", "let n = 1")));
            assertTrue(diagnostics(1).isEmpty());

            change(2, "let n = ");
            assertTrue(diagnostics(2).getFirst().get("code").getAsString().startsWith("RL1"));
            change(3, Files.readString(Path.of("../conformance/diagnostics/type/program.re")));
            assertMismatch(diagnostics(3).getFirst(), 0, 13, "String", 6);

            var source = "let smile = \"😄\"; missing";
            change(4, source);
            var diagnostic = diagnostics(4).getFirst();
            assertEquals("RL2002", diagnostic.get("code").getAsString());
            var range = diagnostic.getAsJsonObject("range");
            assertEquals(source.indexOf("missing"), range.getAsJsonObject("start").get("character").getAsInt());
            assertEquals(source.length(), range.getAsJsonObject("end").get("character").getAsInt());
            assertTrue(diagnostic.get("message").getAsString().contains("let missing = ..."));
            assertTrue(actions(diagnostic).isEmpty());
            change(5, source.substring(0, source.indexOf("missing")) + "let missing = 42; missing");
            assertTrue(diagnostics(5).isEmpty());

            change(6, Files.readString(Path.of("../conformance/diagnostics/overflow/program.re")));
            var overflow = diagnostics(6).getFirst();
            assertEquals("RL2021", overflow.get("code").getAsString());
            var start = overflow.getAsJsonObject("range").getAsJsonObject("start");
            assertEquals(0, start.get("line").getAsInt());
            assertEquals(0, start.get("character").getAsInt());
            change(7, Files.readString(Path.of("../conformance/primitives/minimum/program.re")));
            assertTrue(diagnostics(7).isEmpty());

            var minutes = Files.readString(Path.of("../conformance/diagnostics/minute-overflow/program.re")).strip();
            change(8, minutes);
            assertError(8, "RL2021", 0, 16);
            var prefix = "let smile = \"😄\"; ";
            change(9, prefix + minutes);
            assertError(9, "RL2021", prefix.length(), 16);
            change(10, Files.readString(Path.of("../relang-textmate/test/durations.re")));
            assertTrue(diagnostics(10).isEmpty());

            change(11, "42 as");
            assertTrue(diagnostics(11).getFirst().get("code").getAsString().startsWith("RL1"));
            change(12, prefix + Files.readString(Path.of("../conformance/diagnostics/required-int/program.re")));
            assertError(12, "RL2001", prefix.length() + 13, 4);
            change(13, Files.readString(Path.of("../conformance/diagnostics/byte-escape/program.re")));
            assertError(13, "RL1001", 0, 7);
            change(14, Files.readString(Path.of("../conformance/diagnostics/cast-target/program.re")));
            assertError(14, "RL2022", 6, 4);
            change(15, Files.readString(Path.of("../relang-textmate/test/scalars.re")));
            assertTrue(diagnostics(15).isEmpty());

            change(16, Files.readString(Path.of("../conformance/diagnostics/interpolation-expression/program.re")));
            assertError(16, "RL2014", 5, 1);
            change(17, Files.readString(Path.of("../conformance/diagnostics/interpolation-lexer/program.re")));
            assertError(17, "RL2014", 6, 1);
            change(18, Files.readString(Path.of("../relang-textmate/test/interpolation.re")));
            assertTrue(diagnostics(18).isEmpty());

            var unicode = Files.readString(Path.of("../conformance/diagnostics/type-unicode/program.re"));
            assertTrue(unicode.contains("\r\n"));
            change(19, unicode);
            var mismatch = diagnostics(19).getFirst();
            assertMismatch(mismatch, 1, 27, "String", 6);
            var cli = CliDiagnosticRenderer.render(ReLangDiagnosticsEngine.analyze(URI, unicode), URI, unicode);
            assertTrue(cli.contains("error[RL2001]: " + mismatch.get("message").getAsString().split("\n")[0]), cli);
            assertTrue(cli.contains(URI + ":2:28"), cli);
            assertTrue(cli.contains("note: Declared type Int at 2:22"), cli);
            assertTrue(cli.contains("help: " + mismatch.getAsJsonObject("data").get("relangHelp").getAsString()), cli);

            change(20, Files.readString(Path.of("../conformance/diagnostics/type-float/program.re")));
            var numeric = diagnostics(20).getFirst();
            assertMismatch(numeric, 0, 13, "Float", 3);
            assertTrue(numeric.get("message").getAsString().contains("finite, integral value"));
            assertTrue(actions(numeric).isEmpty());
            change(21, Files.readString(Path.of("../conformance/diagnostics/interpolation-effect/program.re")));
            var nested = diagnostics(21).getFirst();
            assertEquals("RL2014", nested.get("code").getAsString());
            assertEquals(range(1, 12, 1), nested.get("range"));
            assertTrue(actions(nested).isEmpty());

            var duplicate = prefix + "let n = 1;;";
            change(22, duplicate);
            var old = diagnostics(22).getFirst();
            change(23, duplicate);
            var current = diagnostics(23).getFirst();
            assertTrue(actions(old).isEmpty());
            change(22, "1");
            var fixes = actions(current);
            assertEquals(1, fixes.size());
            var fix = fixes.get(0).getAsJsonObject();
            assertEquals("quickfix", fix.get("kind").getAsString());
            var change = fix.getAsJsonObject("edit").getAsJsonArray("documentChanges").get(0).getAsJsonObject();
            assertEquals(GSON.toJsonTree(Map.of("uri", URI, "version", 23)), change.get("textDocument"));
            var edits = change.getAsJsonArray("edits");
            assertEquals(1, edits.size());
            var edit = edits.get(0).getAsJsonObject();
            assertEquals("", edit.get("newText").getAsString());
            assertEquals(range(0, duplicate.length() - 1, 1), edit.get("range"));
            change(24, duplicate.substring(0, duplicate.length() - 1));
            assertTrue(diagnostics(24).isEmpty());
            assertTrue(actions(current).isEmpty());

            var call = Files.readString(Path.of("../conformance/diagnostics/positional-types/program.re"));
            change(25, call);
            var warnings = diagnostics(25);
            assertEquals(1, warnings.size(), warnings.toString());
            var warning = warnings.getFirst();
            assertEquals("RL2023", warning.get("code").getAsString());
            assertEquals(2, warning.get("severity").getAsInt());
            assertEquals(range(1, 0, 21), warning.get("range"));
            var positions = warning.getAsJsonArray("relatedInformation");
            assertEquals(2, positions.size());
            assertEquals(range(1, 5, 1), positions.get(0).getAsJsonObject().getAsJsonObject("location").get("range"));
            assertEquals(range(1, 13, 1), positions.get(1).getAsJsonObject().getAsJsonObject("location").get("range"));
            assertTrue(warning.get("message").getAsString().contains("b: 2, more: true"));
            assertTrue(actions(warning).isEmpty());
            change(26, call.replace("2, true", "b: 2, more: true"));
            assertTrue(diagnostics(26).isEmpty());
            change(27, call.replace("2, true", "false, true"));
            var errors = diagnostics(27);
            assertEquals(1, errors.size());
            assertEquals("RL2001", errors.getFirst().get("code").getAsString());

            checkBindings(prefix);
            checkStatements(prefix);
            change(39, prefix + "checkpoint");
            assertError(39, "RL2002", prefix.length(), "checkpoint".length());
            change(40, prefix + "checkpoint;");
            assertError(40, "RL2002", prefix.length(), "checkpoint".length());
            change(41, prefix + "resolved(1)");
            assertError(41, "RL2004", prefix.length(), "resolved(1)".length());
            change(42, prefix + "pending()");
            assertError(42, "RL2004", prefix.length(), "pending()".length());
            change(43, Files.readString(Path.of("../relang-textmate/test/identifiers.re")));
            assertTrue(diagnostics(43).isEmpty());
            change(44, prefix + "7 / 2.0");
            assertError(44, "RL2006", prefix.length(), "7 / 2.0".length());
            change(45, prefix + "(7 as Float) / 2.0");
            assertTrue(diagnostics(45).isEmpty());
            change(46, prefix + "-9223372036854775809ms");
            assertError(46, "RL2021", prefix.length(), "-9223372036854775809ms".length());
            change(47, prefix + "let d = -9223372036854775808ms; 18446744073709551616");
            assertTrue(diagnostics(47).isEmpty());
            change(48, prefix + "Int.parse(");
            assertTrue(diagnostics(48).getFirst().get("code").getAsString().startsWith("RL1"));
            var mixed = "Int.parse(\"4\") +? 2.0";
            change(49, prefix + mixed);
            assertError(49, "RL2006", prefix.length(), mixed.length());
            var arithmetic = Files.readString(Path.of("../relang-textmate/test/arithmetic.re")).strip();
            change(50, prefix + "Int.parse(42)");
            assertError(50, "RL2001", prefix.length() + "Int.parse(".length(), 2);
            change(51, arithmetic);
            assertTrue(diagnostics(51).isEmpty());
            for (var binding : java.util.List.of("parsed", "total")) {
                assertEquals("let " + binding + ": Int?", hover(arithmetic.indexOf(binding)).getAsJsonObject()
                        .getAsJsonObject("contents").get("value").getAsString());
            }

            change(52, "type Pair = Int &");
            assertTrue(diagnostics(52).getFirst().get("code").getAsString().startsWith("RL1"));
            var absent = "type Count = Int; " + prefix + "let n: Count = none;";
            change(53, absent);
            assertError(53, "RL2001", absent.indexOf("none"), 4);
            var products = Files.readString(Path.of("../relang-textmate/test/products.re")).strip();
            change(54, "type None = Int");
            assertError(54, "RL2020", 5, 4);
            change(55, "let ((x & y) & z) = (1 & (2 & 3)); x");
            assertEquals("RL2001", diagnostics(55).getFirst().get("code").getAsString());
            change(56, prefix + "1 & 2");
            assertError(56, "RL1002", prefix.length() + 2, 1);
            change(57, products);
            assertTrue(diagnostics(57).isEmpty());
            for (var entry : Map.of("left", "let left: Int", "right", "let right: Int",
                    "label", "let label: String?", "price", "for price: Int", "count", "for count: Int").entrySet()) {
                var column = products.indexOf(entry.getKey());
                var leaf = hover(column).getAsJsonObject();
                assertEquals(range(0, column, entry.getKey().length()), leaf.get("range"));
                assertEquals(entry.getValue(), leaf.getAsJsonObject("contents").get("value").getAsString());
            }
            assertTrue(hover(products.indexOf("(left")).isJsonNull());

            change(58, "42 as?");
            assertTrue(diagnostics(58).getFirst().get("code").getAsString().startsWith("RL1"));
            change(59, prefix + "42 as! Int");
            assertError(59, "RL1001", prefix.length() + 3, 3);
            change(60, prefix + "1.5 as? Bool");
            assertError(60, "RL2022", prefix.length() + 8, 4);
            var casts = Files.readString(Path.of("../relang-textmate/test/casts.re")).strip();
            change(61, casts);
            assertTrue(diagnostics(61).isEmpty());
            for (var entry : Map.of("measured", "Int?", "precise", "Int", "optional", "Int?", "fixed", "Int").entrySet()) {
                var column = casts.indexOf(entry.getKey());
                var result = hover(column).getAsJsonObject();
                assertEquals(range(0, column, entry.getKey().length()), result.get("range"));
                assertEquals("let " + entry.getKey() + ": " + entry.getValue(),
                        result.getAsJsonObject("contents").get("value").getAsString());
            }

            checkConstructors();
            var variants = Files.readString(Path.of("../relang-textmate/test/variants.re")).strip();
            change(67, "type Decision = Approved |");
            assertTrue(diagnostics(67).getFirst().get("code").getAsString().startsWith("RL1"));
            var repeated = "type Icon { value: String = \"😀\" } " + "type Approved {} " + variants;
            change(68, repeated);
            var duplicateMember = diagnostics(68).getFirst();
            assertEquals("RL2020", duplicateMember.get("code").getAsString());
            assertEquals(range(0, repeated.indexOf("type Approved", repeated.indexOf("type Decision")) + 5, 8), duplicateMember.get("range"));
            assertTrue(actions(duplicateMember).isEmpty());
            change(69, variants);
            assertTrue(diagnostics(69).isEmpty());
            assertEquals(java.util.List.of("Approved", "Declined"), completions(URI, 0, variants.indexOf("Approved(")));
            assertEquals("let choice: Approved | Declined", hover(variants.indexOf("choice")).getAsJsonObject()
                    .getAsJsonObject("contents").get("value").getAsString());
            var match = Files.readString(Path.of("../relang-textmate/test/match.re")).strip();
            change(70, match.substring(0, match.indexOf(", rejection:")) + " }");
            var uncovered = diagnostics(70).getFirst();
            assertEquals("RL2028", uncovered.get("code").getAsString());
            assertEquals(range(0, match.indexOf("match"), 5), uncovered.get("range"));
            assertTrue(uncovered.get("message").getAsString().contains("Declined"));
            assertTrue(actions(uncovered).isEmpty());
            change(71, "match { true -> 1 }");
            var condition = diagnostics(71).getFirst();
            assertEquals("RL2028", condition.get("code").getAsString());
            assertTrue(actions(condition).isEmpty());
            change(72, match);
            assertTrue(diagnostics(72).isEmpty());
            int rejection = match.indexOf("rejection:");
            var pattern = hover(rejection).getAsJsonObject();
            assertEquals(range(0, rejection, "rejection".length()), pattern.get("range"));
            assertEquals("match rejection: Declined", pattern.getAsJsonObject("contents").get("value").getAsString());
            assertEquals("let reason: String", hover(match.indexOf("reason }")).getAsJsonObject()
                    .getAsJsonObject("contents").get("value").getAsString());
            change(73, "match 2 { n -> n, _ -> 0 }");
            var catchAll = diagnostics(73).getFirst();
            assertEquals("RL2029", catchAll.get("code").getAsString());
            assertEquals(2, catchAll.get("severity").getAsInt());
            assertEquals(range(0, 10, 1), catchAll.get("range"));
            assertTrue(actions(catchAll).isEmpty());
            checkOptionals();
            checkListAccess();
            checkMapAccess();
            checkEquality();
            checkRecordDecoding();
            checkTransfer();
            checkRuntimeFailures();
            checkPositionalNames();
            checkFallibleDefaults();
            checkCompoundAssignments(prefix);
            var handlers = Files.readString(Path.of("../relang-textmate/test/fallible.re")).strip();
            change(116, handlers.substring(0, handlers.indexOf("->") + 2));
            assertTrue(diagnostics(116).getFirst().get("code").getAsString().startsWith("RL1"));
            var invalidReturn = handlers.replace("catch return", "catch return 123");
            change(117, invalidReturn);
            assertError(117, "RL1002", invalidReturn.indexOf("123"), 3);
            change(118, handlers);
            assertTrue(diagnostics(118).isEmpty());
            int binding = handlers.indexOf("problem");
            var handlerHover = hover(binding).getAsJsonObject();
            assertEquals(range(0, binding, 7), handlerHover.get("range"));
            assertEquals("catch problem: Failure", handlerHover.getAsJsonObject("contents").get("value").getAsString());
            checkUnwrap();
            checkHandleSources();
            checkWaitAndAwait();
            checkExplicitCancellation();
            checkJoin();
            checkRace();
            checkListAwait();
            checkImmediateMap();
            checkImmediatePredicates();
            checkFoldSort();
            checkDispatchLimits();
            send("textDocument/didClose", null, Map.of("textDocument", Map.of("uri", URI)));
            assertTrue(receive().getAsJsonObject("params").getAsJsonArray("diagnostics").isEmpty());
            assertTrue(actions(current).isEmpty());
            checkModules();
            send("shutdown", 3, Map.of());
            assertTrue(receive().get("result").isJsonNull());
            send("exit", null, Map.of());
            server.get(5, TimeUnit.SECONDS);
        }
    }

    private void checkImmediateMap() throws IOException {
        var source = Files.readString(Path.of("../relang-textmate/test/immediate-map.re")).strip();
        change(144, source.substring(0, source.length() - 1));
        assertTrue(diagnostics(144).getFirst().get("code").getAsString().startsWith("RL1"));
        change(145, "[1, 2].map { missing }");
        assertError(145, "RL2002", 13, 7);
        change(146, source);
        var issues = diagnostics(146);
        assertEquals(1, issues.size(), issues.toString());
        var warning = issues.getFirst();
        assertEquals("RL2031", warning.get("code").getAsString());
        assertEquals(2, warning.get("severity").getAsInt());
        assertEquals(range(1, 7, 3), warning.get("range"));
        assertTrue(actions(warning).isEmpty());
        assertTrue(effectHover(URI, 1, 13, 5).contains("may suspend"));
        change(147, "[1, 2].map { request(\"echo\", it, 1, 10s) }.map { await it }");
        assertTrue(diagnostics(147).isEmpty());
        var corrected = "let smile = \"😀\"; let copies = [1, 2].map { it + 1 }";
        change(148, corrected);
        assertTrue(diagnostics(148).isEmpty());
        assertEquals("let copies: [Int]", hover(corrected.indexOf("copies")).getAsJsonObject()
                .getAsJsonObject("contents").get("value").getAsString());
    }

    private void checkImmediatePredicates() throws IOException {
        var source = Files.readString(Path.of("../relang-textmate/test/immediate-predicates.re")).strip();
        int version = 149;
        change(version, source.substring(0, source.length() - 1));
        assertTrue(diagnostics(version++).getFirst().get("code").getAsString().startsWith("RL1"));
        for (var method : java.util.List.of("filter", "find", "any", "all")) {
            var start = "[1, 2]." + method + " { ";
            change(version, start + "it }");
            assertError(version++, "RL2013", start.length(), 2);
            var helper = "fn keep(n: Int): Bool { let reply: Int = await request(\"echo\", n, 1, 10s) catch 0; reply > 0 }\n";
            change(version, helper + start + "keep(it) }");
            var issues = diagnostics(version++);
            assertEquals(1, issues.size(), issues.toString());
            var warning = issues.getFirst();
            assertEquals("RL2031", warning.get("code").getAsString());
            assertEquals(2, warning.get("severity").getAsInt());
            assertEquals(range(1, 7, method.length()), warning.get("range"));
            assertTrue(actions(warning).isEmpty());
            assertTrue(effectHover(URI, 1, start.length(), 4).contains("may suspend"));
            change(version, start + "request(\"echo\", it, 1, 10s); it > 0 }");
            assertTrue(diagnostics(version++).isEmpty());
            change(version, "[1, 2].map { request(\"echo\", it, 1, 10s) }." + method
                    + " { let n: Int = await it catch 0; n > 0 }");
            assertTrue(diagnostics(version++).isEmpty());
        }
        change(version, source);
        assertTrue(diagnostics(version).isEmpty());
        for (var entry : Map.of("kept", "[Int]", "first", "Int?", "some", "Bool", "every", "Bool").entrySet()) {
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(), hover(source.indexOf(entry.getKey()))
                    .getAsJsonObject().getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkDispatchLimits() throws IOException {
        var source = Files.readString(Path.of("../relang-textmate/test/dispatch-limit.re")).strip();
        int version = 190;
        change(version, source.substring(0, source.length() - 1));
        assertTrue(diagnostics(version++).getFirst().get("code").getAsString().startsWith("RL1"));
        change(version, source.replace("concurrency(1)", "concurrency(false)"));
        assertError(version++, "RL2001", source.lastIndexOf('1'), 5);
        var late = "let tasks = [request(\"echo\", 1, 1, 1h)]\nawait timer(1s)\ntasks.concurrency(1)";
        var helper = "fn start(x: Int) { let h = request(\"echo\", x, 1, 1h); await timer(1s); h }";
        for (var code : java.util.List.of("RL2032", "RL2033")) {
            boolean committed = code.equals("RL2032");
            change(version, committed ? late : helper + "\n[1, 2].map { start(it) }.concurrency(1)");
            var issues = diagnostics(version++);
            assertEquals(1, issues.size(), issues.toString());
            var warning = issues.getFirst();
            assertEquals(code, warning.get("code").getAsString());
            assertEquals(2, warning.get("severity").getAsInt());
            assertEquals(committed ? range(2, 6, 11) : range(0, helper.indexOf("await"), 5), warning.get("range"));
            assertTrue(actions(warning).isEmpty());
        }
        change(version, source);
        assertTrue(diagnostics(version).isEmpty());
        assertEquals("let limited: [*Int]", hover(source.indexOf("limited")).getAsJsonObject()
                .getAsJsonObject("contents").get("value").getAsString());
    }

    private void checkFoldSort() throws IOException {
        var source = Files.readString(Path.of("../relang-textmate/test/fold-sort.re")).strip();
        int version = 170;
        change(version, source.substring(0, source.length() - 1));
        assertTrue(diagnostics(version++).getFirst().get("code").getAsString().startsWith("RL1"));
        for (var invalid : java.util.List.of("[1].reduce(0) { a, x -> false }", "[1].sortedBy { false }")) {
            change(version, invalid);
            assertError(version++, "RL2001", invalid.indexOf("false"), 5);
        }
        var helper = "fn fetch(n: Int): Int { let reply: Int = await request(\"echo\", n, 1, 10s) catch 0; reply }\n";
        for (var method : java.util.List.of("reduce", "sortedBy")) {
            boolean fold = method.equals("reduce");
            var call = "[1, 2]." + (fold ? "reduce(0) { a, x -> a + fetch(x) }" : "sortedBy { fetch(it) }");
            change(version, helper + call);
            var issues = diagnostics(version++);
            assertEquals(1, issues.size(), issues.toString());
            var warning = issues.getFirst();
            assertEquals("RL2031", warning.get("code").getAsString());
            assertEquals(2, warning.get("severity").getAsInt());
            assertEquals(range(1, 7, method.length()), warning.get("range"));
            if (!fold) assertTrue(warning.get("message").getAsString().contains("once in input order"));
            assertTrue(actions(warning).isEmpty());
            assertTrue(effectHover(URI, 1, call.indexOf("fetch"), 5).contains("may suspend"));
            change(version, "[1, 2].map { request(\"echo\", it, 1, 10s) }."
                    + (fold ? "reduce(0) { a, x -> let n: Int = await x catch 0; a + n }"
                            : "sortedBy { let n: Int = await it catch 0; n }"));
            assertTrue(diagnostics(version++).isEmpty());
        }
        change(version, source);
        assertTrue(diagnostics(version).isEmpty());
        for (var entry : Map.of("total", "Int", "names", "[String]", "ranked", "[Float]").entrySet()) {
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(), hover(source.indexOf(entry.getKey()))
                    .getAsJsonObject().getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkListAwait() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/list-await.re")).strip();
        int column = source.indexOf("await tasks");
        change(140, source.substring(0, column) + "await [a,");
        assertTrue(diagnostics(140).getFirst().get("code").getAsString().startsWith("RL1"));
        change(141, source.replace("await tasks", "wait tasks"));
        assertError(141, "RL2008", column, "wait tasks".length());
        change(142, source.replace("await tasks", "await tasks catch return"));
        assertError(142, "RL2006", column + "await tasks ".length(), "catch".length());
        change(143, source);
        assertTrue(diagnostics(143).isEmpty());
        for (var entry : Map.of("visible", "[Awaitable<Int | String, *Int | *String>]",
                "merged", "[*(Int | String)]", "tasks", "[*Int]", "outcomes", "[Failure | Int]").entrySet()) {
            int start = source.indexOf(entry.getKey());
            var result = hover(start).getAsJsonObject();
            assertEquals(range(0, start, entry.getKey().length()), result.get("range"));
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(),
                    result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkRace() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/race.re")).strip();
        change(136, source.substring(0, source.indexOf("or b") + 2));
        assertTrue(diagnostics(136).getFirst().get("code").getAsString().startsWith("RL1"));
        change(137, source.replace("wait race", "wait hidden"));
        assertError(137, "RL2008", source.indexOf("wait race"), "wait hidden".length());
        var removed = "race.awaitables()";
        change(138, source.substring(0, source.indexOf("wait race")) + removed);
        assertError(138, "RL2010", source.indexOf("wait race"), removed.length());
        change(139, source);
        assertTrue(diagnostics(139).isEmpty());
        for (var entry : Map.of("winner", "*Timestamp", "fired", "Timestamp").entrySet()) {
            int start = source.indexOf(entry.getKey());
            var result = hover(start).getAsJsonObject();
            assertEquals(range(0, start, entry.getKey().length()), result.get("range"));
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(),
                    result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkJoin() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/join.re")).strip();
        change(133, source.substring(0, source.indexOf("and b") + 3));
        assertTrue(diagnostics(133).getFirst().get("code").getAsString().startsWith("RL1"));
        change(134, source.replace("wait pair", "wait hidden"));
        assertError(134, "RL2008", source.indexOf("wait pair"), "wait hidden".length());
        change(135, source);
        assertTrue(diagnostics(135).isEmpty());
        for (var entry : Map.of("selected", "*Timestamp & *Timestamp", "values", "Timestamp & Timestamp").entrySet()) {
            int start = source.indexOf(entry.getKey());
            var result = hover(start).getAsJsonObject();
            assertEquals(range(0, start, entry.getKey().length()), result.get("range"));
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(),
                    result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkExplicitCancellation() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/cancel.re")).strip();
        int column = source.indexOf("tasks.cancel");
        var prefix = source.substring(0, column);
        change(130, prefix + "tasks.cancel(");
        assertTrue(diagnostics(130).getFirst().get("code").getAsString().startsWith("RL1"));
        var invalid = "[1, 2].cancel()";
        change(131, prefix + invalid);
        assertError(131, "RL2010", column, invalid.length());
        change(132, source);
        assertTrue(diagnostics(132).isEmpty());
        int binding = source.indexOf("stopped");
        var result = hover(binding).getAsJsonObject();
        assertEquals(range(0, binding, 7), result.get("range"));
        assertEquals("let stopped: Unit", result.getAsJsonObject("contents").get("value").getAsString());
    }

    private void checkWaitAndAwait() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/wait-await.re")).strip();
        int column = source.indexOf("wait alarm");
        var prefix = source.substring(0, column);
        change(126, prefix + "wait (alarm");
        assertTrue(diagnostics(126).getFirst().get("code").getAsString().startsWith("RL1"));
        change(127, prefix + "wait hidden");
        assertError(127, "RL2008", column, "wait hidden".length());
        change(128, prefix + "alarm.wait()");
        assertError(128, "RL1001", column + "alarm.".length(), "wait".length());
        change(129, source);
        assertTrue(diagnostics(129).isEmpty());
        for (var entry : Map.of("selected", "*Timestamp", "fired", "Timestamp").entrySet()) {
            int start = source.indexOf(entry.getKey());
            var result = hover(start).getAsJsonObject();
            assertEquals(range(0, start, entry.getKey().length()), result.get("range"));
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(),
                    result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkHandleSources() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/handle-sources.re")).strip();
        change(122, source.substring(0, source.indexOf("1ms") + 3));
        assertTrue(diagnostics(122).getFirst().get("code").getAsString().startsWith("RL1"));
        var invalid = "[alarm] == [alarm]";
        change(123, source.replace("alarm == hidden", invalid));
        assertError(123, "RL2006", source.indexOf("alarm == hidden"), invalid.length());
        var arity = source.substring(0, source.indexOf("let hidden")).replace(", *Timestamp", "");
        change(124, arity);
        assertError(124, "RL2020", arity.indexOf("Awaitable"), "Awaitable<Timestamp>".length());
        change(125, source);
        assertTrue(diagnostics(125).isEmpty());
        for (var entry : Map.of("alarm", "Awaitable<Timestamp, *Timestamp>",
                "hidden", "*Timestamp", "same", "Bool").entrySet()) {
            int column = source.indexOf(entry.getKey());
            var result = hover(column).getAsJsonObject();
            assertEquals(range(0, column, entry.getKey().length()), result.get("range"));
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(),
                    result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkUnwrap() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/unwrap.re")).strip();
        change(119, source.substring(0, source.indexOf(".count") + 1));
        assertTrue(diagnostics(119).getFirst().get("code").getAsString().startsWith("RL1"));
        var invalid = source.replace("!Int?", "!Int");
        change(120, invalid);
        var error = diagnostics(120).getFirst();
        assertEquals("RL2006", error.get("code").getAsString());
        assertEquals(range(0, invalid.lastIndexOf('!'), 1), error.get("range"));
        assertTrue(error.get("message").getAsString().contains("catch return"));
        assertTrue(actions(error).isEmpty());
        change(121, source);
        assertTrue(diagnostics(121).isEmpty());
        for (var entry : Map.of("total", "Int", "outcome", "Failure | Int").entrySet()) {
            int column = source.indexOf(entry.getKey());
            var result = hover(column).getAsJsonObject();
            assertEquals(range(0, column, entry.getKey().length()), result.get("range"));
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(),
                    result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkOptionals() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/optionals.re")).strip();
        int member = source.indexOf("?.") + 2;
        change(74, source.substring(0, member));
        assertTrue(diagnostics(74).getFirst().get("code").getAsString().startsWith("RL1"));
        change(75, source.substring(0, member) + "missing");
        var unknown = diagnostics(75).getFirst();
        assertEquals("RL2010", unknown.get("code").getAsString());
        assertEquals(range(0, member, "missing".length()), unknown.get("range"));
        assertTrue(actions(unknown).isEmpty());
        change(76, source);
        assertTrue(diagnostics(76).isEmpty());
        for (var entry : Map.of("score", "Float?", "total", "Int").entrySet()) {
            int column = source.indexOf(entry.getKey());
            var result = hover(column).getAsJsonObject();
            assertEquals(range(0, column, entry.getKey().length()), result.get("range"));
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(),
                    result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkCompoundAssignments(String prefix) throws IOException {
        var source = prefix + Files.readString(Path.of("../relang-textmate/test/compound-assignment.re")).strip();
        int op = source.indexOf("+=");
        change(112, source.substring(0, op + 2));
        assertTrue(diagnostics(112).getFirst().get("code").getAsString().startsWith("RL1"));
        change(113, source.replace("+=2*3", "+=0.5"));
        assertError(113, "RL2006", op, 2);

        var firstUpdate = source.substring(0, source.indexOf(';', op));
        change(114, firstUpdate.replace("var", "let"));
        var immutable = diagnostics(114).getFirst();
        assertEquals("RL2026", immutable.get("code").getAsString());
        assertEquals(range(0, op - 5, 5), immutable.get("range"));
        assertEquals("Change 'let' to 'var'", actions(immutable).get(0).getAsJsonObject().get("title").getAsString());
        change(115, source);
        assertTrue(diagnostics(115).isEmpty());
        assertTrue(actions(immutable).isEmpty());
        assertEquals("var total: Int", hover(source.indexOf("total")).getAsJsonObject()
                .getAsJsonObject("contents").get("value").getAsString());
    }

    private void checkRuntimeFailures() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/failures.re")).strip();
        var prefix = source + "; ";
        change(104, prefix + "Failure(");
        assertTrue(diagnostics(104).getFirst().get("code").getAsString().startsWith("RL1"));
        change(105, prefix + "Failure(\"forged\")");
        assertError(105, "RL2004", prefix.length(), "Failure".length());
        change(106, source);
        assertTrue(diagnostics(106).isEmpty());
        for (var entry : Map.of("joined", "match joined: AndFailed", "details", "let details: FailureMeta",
                "sourceId", "let sourceId: String").entrySet()) {
            int column = source.indexOf(entry.getKey());
            var result = hover(column).getAsJsonObject();
            assertEquals(range(0, column, entry.getKey().length()), result.get("range"));
            assertEquals(entry.getValue(), result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkFallibleDefaults() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/fallible.re")).strip();
        int keyword = source.indexOf("catch");
        change(109, source.substring(0, keyword + "catch".length()));
        assertTrue(diagnostics(109).getFirst().get("code").getAsString().startsWith("RL1"));
        var invalid = source.replace("read(42)", "42");
        change(110, invalid);
        assertError(110, "RL2006", invalid.indexOf("catch"), "catch".length());
        change(111, source);
        assertTrue(diagnostics(111).isEmpty());
        for (var entry : Map.of("total", "Int", "first", "Timestamp").entrySet()) {
            int column = source.indexOf(entry.getKey());
            var result = hover(column).getAsJsonObject();
            assertEquals(range(0, column, entry.getKey().length()), result.get("range"));
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(),
                    result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkPositionalNames() throws IOException {
        var source = Files.readString(Path.of("src/test/resources/positional-names.re"));
        change(107, source);
        var warnings = diagnostics(107);
        assertEquals(1, warnings.size(), warnings.toString());
        var warning = warnings.getFirst();
        assertEquals("RL2023", warning.get("code").getAsString());
        assertEquals(range(2, 0, "f(x, a, y, other)".length()), warning.get("range"));
        var notes = warning.getAsJsonArray("relatedInformation");
        assertEquals(2, notes.size());
        var second = notes.get(0).getAsJsonObject();
        var fourth = notes.get(1).getAsJsonObject();
        assertEquals(range(2, 5, 1), second.getAsJsonObject("location").get("range"));
        assertEquals(range(2, 11, 5), fourth.getAsJsonObject("location").get("range"));
        assertEquals("Argument 2 binds to 'a' (String)", second.get("message").getAsString());
        assertEquals("Argument 4 binds to 'b' (String)", fourth.get("message").getAsString());
        assertTrue(warning.get("message").getAsString().contains("Use labels in source order: a: a, y: y, b: other."));
        assertTrue(actions(warning).isEmpty());

        change(108, source.replace("other", "b"));
        assertTrue(diagnostics(108).isEmpty());
        assertTrue(actions(warning).isEmpty());
    }

    private void checkTransfer() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/transfer.re")).strip();
        int payload = source.lastIndexOf("payload");
        change(100, source.substring(0, payload));
        assertTrue(diagnostics(100).getFirst().get("code").getAsString().startsWith("RL1"));
        change(101, source.replace("label, payload", "label, timer(1m)"));
        assertError(101, "RL2030", payload, "timer(1m)".length());
        change(102, "signal Update { ids: [*Int] }");
        assertError(102, "RL2030", "signal Update { ids: ".length(), "[*Int]".length());
        change(103, source);
        assertTrue(diagnostics(103).isEmpty());
        var result = hover(source.indexOf("payload")).getAsJsonObject();
        assertEquals("let payload: Update", result.getAsJsonObject("contents").get("value").getAsString());
    }

    private void checkRecordDecoding() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/record-decoding.re")).strip();
        int target = source.indexOf("as? User") + 4;
        change(97, source.substring(0, target));
        assertTrue(diagnostics(97).getFirst().get("code").getAsString().startsWith("RL1"));
        var invalid = source.substring(0, target + 4).replace("id: Int", "id: *Int");
        change(98, invalid);
        assertError(98, "RL2022", invalid.lastIndexOf("User"), 4);
        change(99, source);
        assertTrue(diagnostics(99).isEmpty());
        for (var entry : Map.of("candidate", "User?", "decoded", "User").entrySet()) {
            int column = source.indexOf(entry.getKey());
            var result = hover(column).getAsJsonObject();
            assertEquals(range(0, column, entry.getKey().length()), result.get("range"));
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(),
                    result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkEquality() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/equality.re")).strip();
        var declarations = source.substring(0, source.indexOf("let rounded"));
        int version = 83;
        change(version, declarations + "next >");
        assertTrue(diagnostics(version).getFirst().get("code").getAsString().startsWith("RL1"));
        for (var operator : java.util.List.of("==", "!=", "<", "<=", ">", ">=")) {
            for (var expression : java.util.List.of("next " + operator + " cursor", "cursor " + operator + " next")) {
                change(++version, declarations + expression);
                var issues = diagnostics(version);
                assertEquals(1, issues.size(), expression + " " + issues);
                var diagnostic = issues.getFirst();
                assertEquals("RL2006", diagnostic.get("code").getAsString(), expression);
                assertEquals(range(0, declarations.length(), expression.length()), diagnostic.get("range"));
                assertTrue(actions(diagnostic).isEmpty(), expression);
            }
        }
        change(++version, source);
        assertTrue(diagnostics(version).isEmpty());
        for (var name : java.util.List.of("rounded", "exact", "ordered", "distinct")) {
            int column = source.indexOf(name);
            var result = hover(column).getAsJsonObject();
            assertEquals(range(0, column, name.length()), result.get("range"));
            assertEquals("let " + name + ": Bool", result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkMapAccess() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/map-access.re")).strip();
        int key = source.indexOf("?[") + 2;
        change(81, source.substring(0, key) + "42]");
        assertError(81, "RL2001", key, 2);
        change(82, source);
        assertTrue(diagnostics(82).isEmpty());
        for (var entry : Map.of("score", "Int", "updated", "Map<String, Int>?", "payload", "Json").entrySet()) {
            int column = source.indexOf(entry.getKey());
            var result = hover(column).getAsJsonObject();
            assertEquals(range(0, column, entry.getKey().length()), result.get("range"));
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(),
                    result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkListAccess() throws Exception {
        var source = Files.readString(Path.of("../relang-textmate/test/list-access.re")).strip();
        int index = source.indexOf("?[") + 2;
        change(77, source.substring(0, index));
        assertTrue(diagnostics(77).getFirst().get("code").getAsString().startsWith("RL1"));
        change(78, source.substring(0, index) + "\"bad\"]");
        var selector = diagnostics(78).getFirst();
        assertEquals("RL2001", selector.get("code").getAsString());
        assertEquals(range(0, index, "\"bad\"".length()), selector.get("range"));
        assertTrue(actions(selector).isEmpty());
        change(79, "let xs = [1]; xs[0]?");
        assertError(79, "RL1001", "let xs = [1]; xs[0]".length(), 1);
        change(80, source);
        assertTrue(diagnostics(80).isEmpty());
        for (var entry : Map.of("part", "[Item]?", "label", "String", "head", "[Int]").entrySet()) {
            int column = source.indexOf(entry.getKey());
            var result = hover(column).getAsJsonObject();
            assertEquals(range(0, column, entry.getKey().length()), result.get("range"));
            assertEquals("let " + entry.getKey() + ": " + entry.getValue(),
                    result.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    @Test
    void refreshesImportsAcrossUnsavedChangesAndClose(@TempDir Path root) throws Exception {
        var fixture = Path.of("../relang-textmate/test/modules");
        Files.createDirectory(root.resolve("shop"));
        for (var name : java.util.List.of("main.relang", "catalog.relang", "shop/items.relang")) {
            Files.copy(fixture.resolve(name), root.resolve(name));
        }
        var caller = root.resolve("main.relang");
        var dependency = root.resolve("shop/items.relang");
        var uri = caller.toUri().toString();
        var items = dependency.toUri().toString();
        var source = Files.readString(caller).replace("\n", "\r\n");
        var declaration = Files.readString(dependency).strip();
        var call = source.lines().toList().getLast();
        var column = call.indexOf("cost");
        try (var tasks = Executors.newSingleThreadExecutor();
             var listener = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
             var client = new Socket(listener.getInetAddress(), listener.getLocalPort())) {
            socket = client;
            client.setSoTimeout(10000);
            var server = tasks.submit(() -> {
                try (var session = new ReLangLspSession(listener.accept())) {
                    session.run();
                }
                return null;
            });
            send("initialize", 1, Map.of("capabilities", Map.of(), "rootUri", root.toUri().toString()));
            var caps = receive().getAsJsonObject("result").getAsJsonObject("capabilities");
            assertTrue(caps.get("definitionProvider").getAsBoolean());
            assertEquals("utf-16", caps.get("positionEncoding").getAsString());
            send("initialized", null, Map.of());
            open(uri, source);
            assertTrue(diagnostics(uri, 1).isEmpty());
            var target = definition(uri, 1, column);
            assertEquals(items, target.get("uri").getAsString());
            assertEquals(range(0, declaration.indexOf("price"), 5), target.get("range"));

            send("textDocument/hover", 7, Map.of("textDocument", Map.of("uri", uri),
                    "position", Map.of("line", 1, "character", call.indexOf("icon"))));
            assertEquals("let icon: String", receive().getAsJsonObject("result")
                    .getAsJsonObject("contents").get("value").getAsString());
            var updated = "// 😀\r\n" + declaration.replace("Int): Int", "String): String");
            open(items, updated);
            assertTrue(diagnostics(items, 1).isEmpty());
            var diagnostic = diagnostics(uri, 1).getFirst();
            assertEquals("RL2001", diagnostic.get("code").getAsString());
            assertEquals(range(1, call.indexOf('3'), 1), diagnostic.get("range"));
            var note = diagnostic.getAsJsonArray("relatedInformation").get(0).getAsJsonObject()
                    .getAsJsonObject("location");
            assertEquals(items, note.get("uri").getAsString());
            assertEquals(range(1, declaration.indexOf("n:"), 1), note.get("range"));
            assertEquals(range(1, declaration.indexOf("price"), 5), definition(uri, 1, column).get("range"));

            change(items, 2, "// 😀\r\n" + declaration);
            assertTrue(diagnostics(items, 2).isEmpty());
            assertTrue(diagnostics(uri, 1).isEmpty());
            change(items, 1, updated);
            assertEquals(range(1, declaration.indexOf("price"), 5), definition(uri, 1, column).get("range"));
            change(items, 3, updated);
            assertTrue(diagnostics(items, 3).isEmpty());
            assertEquals("RL2001", diagnostics(uri, 1).getFirst().get("code").getAsString());
            send("textDocument/didClose", null, Map.of("textDocument", Map.of("uri", items)));
            assertTrue(receive().getAsJsonObject("params").getAsJsonArray("diagnostics").isEmpty());
            assertTrue(diagnostics(uri, 1).isEmpty());
            assertEquals(target, definition(uri, 1, column));
            send("textDocument/definition", 6, Map.of("textDocument", Map.of("uri", uri, "version", 0),
                    "position", Map.of("line", 1, "character", column)));
            assertTrue(receive().get("result").isJsonNull());

            var invalid = declaration.replace("= n", "= missing");
            Files.writeString(dependency, "// header\r\n" + invalid);
            change(uri, 2, source);
            assertTrue(diagnostics(uri, 2).isEmpty());
            var disk = receive().getAsJsonObject("params");
            assertEquals(items, disk.get("uri").getAsString());
            assertFalse(disk.has("version"));
            assertEquals(range(1, invalid.indexOf("missing"), 7),
                    disk.getAsJsonArray("diagnostics").get(0).getAsJsonObject().get("range"));
            change(uri, 3, "fn main(): Int = 0");
            assertTrue(diagnostics(uri, 3).isEmpty());
            var cleared = receive().getAsJsonObject("params");
            assertEquals(items, cleared.get("uri").getAsString());
            assertTrue(cleared.getAsJsonArray("diagnostics").isEmpty());
            // The imported file exists only in memory. A changed import invalidates the caller's
            // previous quick fixes even when its own document version did not change.
            var virtual = root.resolve("virtual.relang").toUri().toString();
            var importing = "import count from virtual\nfn main(): Int { var x = count(); x }";
            change(uri, 4, importing);
            assertFalse(diagnostics(uri, 4).isEmpty());
            open(virtual, "fn count(): Int = 1");
            assertTrue(diagnostics(virtual, 1).isEmpty());
            var old = diagnostics(uri, 4).getFirst();
            assertEquals("RL2027", old.get("code").getAsString());
            assertEquals(1, actions(uri, old).size());
            change(virtual, 2, "fn count(): Int = 2");
            assertTrue(diagnostics(virtual, 2).isEmpty());
            var current = diagnostics(uri, 4).getFirst();
            assertTrue(actions(uri, old).isEmpty());
            assertEquals(1, actions(uri, current).size());
            send("textDocument/didClose", null, Map.of("textDocument", Map.of("uri", virtual)));
            assertTrue(receive().getAsJsonObject("params").getAsJsonArray("diagnostics").isEmpty());
            assertFalse(diagnostics(uri, 4).isEmpty());

            var choices = Files.readString(fixture.resolve("choices.relang"));
            Files.copy(fixture.resolve("decisions.relang"), root.resolve("decisions.relang"));
            change(uri, 5, choices);
            assertTrue(diagnostics(uri, 5).isEmpty());
            int imported = choices.lines().toList().get(2).indexOf("Allow(");
            int qualified = choices.lines().toList().get(3).indexOf("Declined(");
            assertEquals(java.util.List.of("Allow"), completions(uri, 2, imported));
            assertEquals(java.util.List.of("Approved", "Declined", "Ordinary"), completions(uri, 3, qualified));
            var original = definition(uri, 2, imported);
            assertEquals(root.resolve("decisions.relang").toUri().toString(), original.get("uri").getAsString());
            assertEquals(range(1, 5, 8), original.get("range"));
            change(uri, 6, choices.replace("D.Declined(reason: \"no\")", "D.De"));
            assertFalse(diagnostics(uri, 6).isEmpty());
            assertEquals(java.util.List.of("Declined"), completions(uri, 3, qualified + 2));
            checkPaymentSignatureReload(root, uri);
            checkHttpArgument(root, uri);
            send("shutdown", 3, Map.of());
            assertTrue(receive().get("result").isJsonNull());
            send("exit", null, Map.of());
            server.get(5, TimeUnit.SECONDS);
        }
    }

    private void checkHttpArgument(Path root, String uri) throws IOException {
        var examples = Path.of("../examples/bindings");
        var binding = Files.copy(examples.resolve("http.relang"), root.resolve("http.relang"));
        var caller = Files.readString(examples.resolve("fetch.relang"));
        var call = caller.lines().filter(line -> line.contains("http.get(url)")).findFirst().orElseThrow();
        int line = caller.lines().toList().indexOf(call);
        change(uri, 9, caller.replace("http.get(url)", "http.get(42)"));
        var error = diagnostics(uri, 9).getFirst();
        assertEquals("RL2001", error.get("code").getAsString());
        assertEquals(range(line, call.indexOf("get(") + 4, 2), error.get("range"));
        assertTrue(error.get("message").getAsString().contains("expected String but got Int"));
        change(uri, 10, caller);
        assertTrue(diagnostics(uri, 10).isEmpty());
        assertEquals(binding.toUri().toString(), definition(uri, line, call.indexOf("get(") + 1).get("uri").getAsString());
    }

    private void checkPaymentSignatureReload(Path root, String uri) throws IOException {
        var binding = root.resolve("payments.relang");
        Files.copy(Path.of("../examples/bindings/payments.relang"), binding);
        var payments = binding.toUri().toString();
        var adapter = Files.readString(binding);
        var caller = Files.readString(Path.of("src/test/resources/transfer.relang"));
        var call = caller.lines().toList().getLast();
        change(uri, 7, caller);
        var warning = diagnostics(uri, 7).getFirst();
        assertEquals("RL2023", warning.get("code").getAsString());
        assertTrue(warning.get("message").getAsString().contains("recipient: payee"));
        assertEquals(payments, definition(uri, 1, call.indexOf("transfer")).get("uri").getAsString());

        // The adapter changes in memory while the caller remains at the same document version.
        open(payments, adapter.replace("recipient: AccountId", "recipient: PaymentId"));
        assertTrue(diagnostics(payments, 1).isEmpty());
        var errors = diagnostics(uri, 7);
        assertEquals(1, errors.size(), errors::toString);
        var error = errors.getFirst();
        assertEquals("RL2001", error.get("code").getAsString());
        assertEquals(range(1, call.lastIndexOf("payee"), 5), error.get("range"));
        assertTrue(error.get("message").getAsString().contains("payments.PaymentId"));
        assertFalse(error.get("message").getAsString().contains("recipient: payee"));
        change(uri, 8, caller.replace("payee: payments.AccountId", "payee: payments.PaymentId"));
        assertTrue(diagnostics(uri, 8).isEmpty());
    }

    @Test
    void refreshesEffectHintsAcrossSettingsDefaultsAndImportedEdits(@TempDir Path root) throws Exception {
        var fixture = Path.of("../relang-textmate/test");
        var source = Files.readString(fixture.resolve("effects.re")).strip();
        int call = source.lastIndexOf("rows");
        var scope = range(0, call, source.length() - call);
        try (var tasks = Executors.newSingleThreadExecutor();
             var listener = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
             var client = new Socket(listener.getInetAddress(), listener.getLocalPort())) {
            socket = client;
            client.setSoTimeout(10000);
            var server = tasks.submit(() -> {
                try (var session = new ReLangLspSession(listener.accept())) {
                    session.run();
                }
                return null;
            });
            send("initialize", 1, Map.of("rootUri", root.toUri().toString(),
                    "initializationOptions", hintSettings(true, false),
                    "capabilities", Map.of(
                            "textDocument", Map.of("inlayHint", Map.of(), "hover", Map.of()),
                            "workspace", Map.of("inlayHint", Map.of("refreshSupport", true)))));
            var caps = receive().getAsJsonObject("result").getAsJsonObject("capabilities");
            assertTrue(caps.get("hoverProvider").getAsBoolean());
            assertTrue(caps.get("inlayHintProvider").getAsBoolean());
            send("initialized", null, Map.of());
            open(URI, source);
            assertTrue(diagnostics(1).isEmpty());
            assertEquals("rows → [Int]\nmay suspend, impure", effectHover(URI, 0, call, 4));
            assertEquals("rows → [Int]\nmay suspend, impure", effectHover(URI, 0, source.indexOf("rows"), 4));
            var waits = hints(URI, scope);
            assertEquals(1, waits.size());
            assertHint(waits, 0, 0, call, "may suspend");
            send("workspace/didChangeConfiguration", null, Map.of("settings", hintSettings(false, true)));
            expectRefresh();
            var lists = hints(URI, scope);
            assertEquals(1, lists.size());
            assertHint(lists, 0, 0, call + "rows()".length(), ": [Int]");
            assertTrue(hints(URI, range(0, call, "rows()".length())).isEmpty());
            send("workspace/didChangeConfiguration", null, Map.of("settings", hintSettings(true, true)));
            expectRefresh();
            change(2, source.substring(0, call) + "rows(");
            assertTrue(diagnostics(2).getFirst().get("code").getAsString().startsWith("RL1"));
            assertTrue(hints(URI, scope).isEmpty());
            change(3, source.replace("rows()", "rows(false)"));
            assertError(3, "RL2001", call + 5, 5);
            assertTrue(hover(call).isJsonNull());
            change(4, source.replace("rows()", "rows(5)"));
            assertTrue(diagnostics(4).isEmpty());
            assertEquals("rows → [Int]\ndoes not suspend, pure", effectHover(URI, 0, call, 4));
            var corrected = hints(URI, scope);
            assertEquals(1, corrected.size());
            assertHint(corrected, 0, 0, call + "rows(5)".length(), ": [Int]");
            var last = "fn values() = [1]; values()";
            change(5, last);
            assertTrue(diagnostics(5).isEmpty());
            var end = hints(URI, range(0, 0, last.length()));
            assertEquals(1, end.size());
            assertHint(end, 0, 0, last.length(), ": [Int]");

            var collection = Files.readString(fixture.resolve("list-await.re")).strip();
            change(6, collection);
            assertTrue(diagnostics(6).isEmpty());
            int results = collection.indexOf("outcomes");
            var positions = hints(URI, range(0, results, collection.length() - results));
            assertEquals(1, positions.size());
            assertHint(positions, 0, 0, results + "outcomes".length(), ": [Failure | Int]");

            var spawn = Files.readString(fixture.resolve("spawn.re")).strip();
            int argument = spawn.lastIndexOf("icon");
            change(7, spawn.substring(0, argument));
            assertTrue(diagnostics(7).getFirst().get("code").getAsString().startsWith("RL1"));
            change(8, spawn.substring(0, argument) + "42)");
            assertError(8, "RL2001", argument, 2);
            change(9, spawn);
            assertTrue(diagnostics(9).isEmpty());
            assertEquals("child → String\nmay suspend, impure", effectHover(URI, 0, spawn.indexOf("child"), 5));
            assertEquals("child → Awaitable<String, *String>\ndoes not suspend, impure",
                    effectHover(URI, 0, spawn.lastIndexOf("child"), 5));
            assertTrue(hints(URI, range(0, 0, spawn.length())).isEmpty());

            var random = Files.readString(fixture.resolve("random.re")).strip();
            change(10, random.substring(0, random.indexOf("random(") + "random(".length()));
            assertTrue(diagnostics(10).getFirst().get("code").getAsString().startsWith("RL1"));
            var wrongType = random.replace("Float", "Int");
            change(11, wrongType);
            assertError(11, "RL2001", wrongType.lastIndexOf("draw"), "draw()".length());
            change(12, random);
            assertTrue(diagnostics(12).isEmpty());
            assertEquals("random → Float\ndoes not suspend, impure", effectHover(URI, 0, random.indexOf("random"), 6));
            assertEquals("draw → Float\ndoes not suspend, impure", effectHover(URI, 0, random.lastIndexOf("draw"), 4));
            assertTrue(hints(URI, range(0, 0, random.length())).isEmpty());

            Files.createDirectory(root.resolve("shop"));
            for (var file : java.util.List.of("catalog.relang", "shop/items.relang")) {
                Files.copy(fixture.resolve("modules").resolve(file), root.resolve(file));
            }
            var module = root.resolve("main.relang").toUri().toString();
            var items = root.resolve("shop/items.relang").toUri().toString();
            var caller = Files.readString(fixture.resolve("modules/main.relang")).replace("\n", "\r\n");
            int column = caller.lines().toList().getLast().indexOf("cost");
            var target = range(1, 0, column + 7);
            open(module, caller);
            assertTrue(diagnostics(module, 1).isEmpty());
            assertEquals("cost → Int\ndoes not suspend, pure", effectHover(module, 1, column, 4));
            assertTrue(hints(module, target).isEmpty());
            var dependency = "fn price(n: Int): Int { run(); n }\nfn run() { await timer(1ms); 0 }";
            open(items, dependency);
            assertTrue(diagnostics(items, 1).isEmpty());
            assertTrue(diagnostics(module, 1).isEmpty());
            expectRefresh();
            // The first line beyond this buffer contains price in the linked graph.
            send("textDocument/hover", 9, Map.of("textDocument", Map.of("uri", module),
                    "position", Map.of("line", caller.split("\n", -1).length, "character", 3)));
            assertTrue(receive().get("result").isJsonNull());
            assertEquals("cost → Int\nmay suspend, impure", effectHover(module, 1, column, 4));
            assertEquals("main → Int\nmay suspend, impure", effectHover(module, 1, 3, 4));
            var imported = hints(module, target);
            assertEquals(1, imported.size());
            assertHint(imported, 0, 1, column, "may suspend");
            change(items, 2, "\n" + dependency.replace("await timer(1ms); ", ""));
            assertTrue(diagnostics(items, 2).isEmpty());
            assertTrue(diagnostics(module, 1).isEmpty());
            expectRefresh();
            assertTrue(hints(module, target).isEmpty());
            assertEquals("cost → Int\ndoes not suspend, pure", effectHover(module, 1, column, 4));
            var declaration = definition(module, 1, column);
            assertEquals(items, declaration.get("uri").getAsString());
            assertEquals(range(1, 3, 5), declaration.get("range"));
            send("textDocument/didClose", null, Map.of("textDocument", Map.of("uri", items)));
            assertTrue(receive().getAsJsonObject("params").getAsJsonArray("diagnostics").isEmpty());
            assertTrue(diagnostics(module, 1).isEmpty());
            expectRefresh();
            assertTrue(hints(module, target).isEmpty());
            send("shutdown", 3, Map.of());
            assertTrue(receive().get("result").isJsonNull());
            send("exit", null, Map.of());
            server.get(5, TimeUnit.SECONDS);
        }
    }

    private static Map<String, ?> hintSettings(boolean waits, boolean collections) {
        return Map.of("relang", Map.of("inlayHints", Map.of("implicitWaits", waits, "collectionTypes", collections)));
    }

    private String effectHover(String uri, int line, int column, int width) throws IOException {
        send("textDocument/hover", 7, Map.of("textDocument", Map.of("uri", uri),
                "position", Map.of("line", line, "character", column)));
        var result = receive().getAsJsonObject("result");
        assertEquals(range(line, column, width), result.get("range"));
        return result.getAsJsonObject("contents").get("value").getAsString();
    }

    private JsonArray hints(String uri, JsonObject scope) throws IOException {
        send("textDocument/inlayHint", 8, Map.of("textDocument", Map.of("uri", uri), "range", scope));
        return receive().getAsJsonArray("result");
    }

    private static void assertHint(JsonArray hints, int index, int line, int column, String label) {
        var hint = hints.get(index).getAsJsonObject();
        assertEquals(range(line, column, 0).get("start"), hint.get("position"));
        assertEquals(label, hint.get("label").getAsString());
    }

    private void expectRefresh() throws IOException {
        var request = receive();
        assertEquals("workspace/inlayHint/refresh", request.get("method").getAsString());
        var response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", request.get("id"));
        response.add("result", com.google.gson.JsonNull.INSTANCE);
        write(response);
    }

    private void open(String uri, String source) throws IOException {
        send("textDocument/didOpen", null, Map.of("textDocument", Map.of("uri", uri, "version", 1, "text", source)));
    }

    private java.util.List<String> completions(String uri, int line, int column) throws IOException {
        send("textDocument/completion", 10, Map.of("textDocument", Map.of("uri", uri),
                "position", Map.of("line", line, "character", column)));
        var items = receive().getAsJsonArray("result");
        return items.asList().stream().map(item -> {
            var choice = item.getAsJsonObject();
            assertEquals(4, choice.get("kind").getAsInt());
            return choice.get("label").getAsString();
        }).toList();
    }

    private JsonObject definition(String uri, int line, int column) throws IOException {
        send("textDocument/definition", 6, Map.of("textDocument", Map.of("uri", uri),
                "position", Map.of("line", line, "character", column)));
        return receive().getAsJsonObject("result");
    }

    private void checkConstructors() throws IOException {
        var fixtures = Path.of("../relang-textmate/test");
        var source = Files.readString(fixtures.resolve("record-fields.re")).strip();
        change(62, "type User { name: String } User(name:");
        assertTrue(diagnostics(62).getFirst().get("code").getAsString().startsWith("RL1"));
        change(63, source.replace(", age: 42", ""));
        var errors = diagnostics(63);
        assertEquals(1, errors.size(), errors.toString());
        var missing = errors.getFirst();
        assertEquals("RL2011", missing.get("code").getAsString());
        assertEquals(range(0, source.indexOf("User("), 4), missing.get("range"));
        assertTrue(missing.get("message").getAsString().contains("age"));
        assertTrue(actions(missing).isEmpty());
        change(64, source);
        assertTrue(diagnostics(64).isEmpty());
        assertTrue(actions(missing).isEmpty());

        var points = Files.readString(fixtures.resolve("records.re")).strip();
        var positional = points.replace("1, y: 3", "1, 3");
        change(65, positional);
        var warnings = diagnostics(65);
        assertEquals(1, warnings.size(), warnings.toString());
        var warning = warnings.getFirst();
        assertEquals("RL2023", warning.get("code").getAsString());
        assertEquals(range(0, positional.indexOf("Point("), "Point(1, 3)".length()), warning.get("range"));
        assertEquals(2, warning.getAsJsonArray("relatedInformation").size());
        assertTrue(warning.get("message").getAsString().contains("x: 1, y: 3"));
        assertTrue(actions(warning).isEmpty());
        change(66, points);
        assertTrue(diagnostics(66).isEmpty());
        for (var entry : Map.of("x", "let x: Int", "y", "for y: Int").entrySet()) {
            var column = points.indexOf("{ " + entry.getKey() + " }") + 2;
            var value = hover(column).getAsJsonObject();
            assertEquals(range(0, column, 1), value.get("range"));
            assertEquals(entry.getValue(), value.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    private void checkModules() throws IOException {
        var module = "file:///shop/orders.relang";
        var source = Files.readString(Path.of("../conformance/modules/named/orders.relang"));
        send("textDocument/didOpen", null, Map.of("textDocument", Map.of("uri", module, "version", 1, "text", source)));
        assertTrue(diagnostics(module, 1).isEmpty());
        send("textDocument/hover", 5, Map.of("textDocument", Map.of("uri", module),
                "position", Map.of("line", 0, "character", 6)));
        assertEquals("const N: Int", receive().getAsJsonObject("result").getAsJsonObject("contents").get("value").getAsString());
        change(module, 2, source + "total()");
        assertEquals("RL1001", diagnostics(module, 2).getFirst().get("code").getAsString());
        change(module, 3, "const S = \"$name\"");
        assertEquals("RL2020", diagnostics(module, 3).getFirst().get("code").getAsString());
        change(module, 4, source);
        assertTrue(diagnostics(module, 4).isEmpty());
        send("textDocument/didClose", null, Map.of("textDocument", Map.of("uri", module)));
        assertTrue(receive().getAsJsonObject("params").getAsJsonArray("diagnostics").isEmpty());

        var bad = "file:///shop/invalid-file.relang";
        send("textDocument/didOpen", null, Map.of("textDocument", Map.of("uri", bad, "version", 1, "text", source)));
        assertEquals("RL2020", diagnostics(bad, 1).getFirst().get("code").getAsString());
        send("textDocument/didClose", null, Map.of("textDocument", Map.of("uri", bad)));
        assertTrue(receive().getAsJsonObject("params").getAsJsonArray("diagnostics").isEmpty());

        send("textDocument/didOpen", null, Map.of("textDocument", Map.of("uri", URI, "version", 1, "text", "let x = 1; x")));
        assertTrue(diagnostics(1).isEmpty());
        send("textDocument/didClose", null, Map.of("textDocument", Map.of("uri", URI)));
        assertTrue(receive().getAsJsonObject("params").getAsJsonArray("diagnostics").isEmpty());
    }

    private void checkBindings(String prefix) throws IOException {
        var source = prefix + Files.readString(Path.of("../relang-textmate/test/bindings.re")).strip();
        var keyword = source.indexOf("var");
        var name = source.indexOf("count");
        var write = source.indexOf("count", name + 1);
        change(28, "var count = ");
        assertTrue(diagnostics(28).getFirst().get("code").getAsString().startsWith("RL1"));
        assertTrue(hover(4).isJsonNull());

        change(29, source.replace("var", "let"));
        var immutable = diagnostics(29).getFirst();
        assertEquals("RL2026", immutable.get("code").getAsString());
        assertEquals(range(0, write, 5), immutable.get("range"));
        var related = immutable.getAsJsonArray("relatedInformation").get(0).getAsJsonObject();
        assertEquals(range(0, name, 5), related.getAsJsonObject("location").get("range"));
        var actions = actions(immutable);
        assertEquals(1, actions.size());
        var action = actions.get(0).getAsJsonObject();
        assertEquals("Change 'let' to 'var'", action.get("title").getAsString());
        var changes = action.getAsJsonObject("edit").getAsJsonArray("documentChanges");
        assertEquals(1, changes.size());
        var change = changes.get(0).getAsJsonObject();
        assertEquals(GSON.toJsonTree(Map.of("uri", URI, "version", 29)), change.get("textDocument"));
        var edits = change.getAsJsonArray("edits");
        assertEquals(1, edits.size());
        assertEquals(GSON.toJsonTree(Map.of("range", range(0, keyword, 3), "newText", "var")), edits.get(0));

        change(30, source);
        assertTrue(diagnostics(30).isEmpty());
        assertTrue(actions(immutable).isEmpty());
        var count = hover(name + 1).getAsJsonObject();
        assertEquals(range(0, name, 5), count.get("range"));
        assertEquals("var count: Int", count.getAsJsonObject("contents").get("value").getAsString());
        assertEquals("let step: Int", hover(source.indexOf("step")).getAsJsonObject()
                .getAsJsonObject("contents").get("value").getAsString());
        assertTrue(hover(name + 5).isJsonNull());

        change(31, source.substring(0, write));
        var warning = diagnostics(31).getFirst();
        assertEquals("RL2027", warning.get("code").getAsString());
        assertEquals(2, warning.get("severity").getAsInt());
        assertEquals(range(0, name, 5), warning.get("range"));
        var warningActions = actions(warning);
        assertEquals(1, warningActions.size());
        var warningAction = warningActions.get(0).getAsJsonObject();
        assertEquals("Change 'var' to 'let'", warningAction.get("title").getAsString());
        var correction = warningAction.getAsJsonObject("edit").getAsJsonArray("documentChanges").get(0).getAsJsonObject();
        assertEquals(GSON.toJsonTree(Map.of("uri", URI, "version", 31)), correction.get("textDocument"));
        assertEquals(GSON.toJsonTree(java.util.List.of(Map.of("range", range(0, keyword, 3), "newText", "let"))),
                correction.get("edits"));
        change(32, source.substring(0, write).replace("var", "let"));
        assertTrue(diagnostics(32).isEmpty());
        assertTrue(actions(warning).isEmpty());
    }

    private void checkStatements(String prefix) throws IOException {
        var source = Files.readString(Path.of("../relang-textmate/test/statements.re")).strip();
        change(33, "for item in [1, 2] {");
        assertTrue(diagnostics(33).getFirst().get("code").getAsString().startsWith("RL1"));
        change(34, prefix + "break");
        assertError(34, "RL2017", prefix.length(), 5);
        change(35, source);
        assertTrue(diagnostics(35).isEmpty());
        assertEquals("let answer: Int", hover(source.indexOf("answer")).getAsJsonObject()
                .getAsJsonObject("contents").get("value").getAsString());

        change(36, "fn stop(): Int { return\r\n7 } stop()");
        assertEquals("RL2001", diagnostics(36).getFirst().get("code").getAsString());
        change(37, "fn stop(): Int { return 7 } stop()");
        assertTrue(diagnostics(37).isEmpty());
        var declaration = "fn stop() { let x = 7 } let result = stop(); result";
        change(38, declaration);
        assertTrue(diagnostics(38).isEmpty());
        assertEquals("let result: Unit", hover(declaration.indexOf("result")).getAsJsonObject()
                .getAsJsonObject("contents").get("value").getAsString());
    }

    private JsonElement hover(int column) throws IOException {
        send("textDocument/hover", 4, Map.of("textDocument", Map.of("uri", URI),
                "position", Map.of("line", 0, "character", column)));
        return receive().get("result");
    }

    private JsonArray actions(JsonObject diagnostic) throws IOException {
        return actions(URI, diagnostic);
    }

    private JsonArray actions(String uri, JsonObject diagnostic) throws IOException {
        send("textDocument/codeAction", 2, Map.of("textDocument", Map.of("uri", uri),
                "range", diagnostic.get("range"), "context", Map.of("diagnostics", java.util.List.of(diagnostic))));
        return receive().getAsJsonArray("result");
    }

    private static JsonObject range(int line, int offset, int width) {
        return GSON.toJsonTree(Map.of("start", Map.of("line", line, "character", offset),
                "end", Map.of("line", line, "character", offset + width))).getAsJsonObject();
    }

    private static void assertMismatch(JsonObject diagnostic, int line, int offset, String actual, int width) {
        assertEquals("RL2001", diagnostic.get("code").getAsString());
        assertEquals(1, diagnostic.get("severity").getAsInt());
        assertEquals(range(line, offset, width), diagnostic.get("range"));
        var data = diagnostic.getAsJsonObject("data");
        assertEquals("Int", data.get("relangExpected").getAsString());
        assertEquals(actual, data.get("relangActual").getAsString());
        assertFalse(data.has("relangQuickFixes"));
        var note = diagnostic.getAsJsonArray("relatedInformation").get(0).getAsJsonObject();
        assertEquals("Declared type Int", note.get("message").getAsString());
        assertEquals(range(line, offset - 6, 3), note.getAsJsonObject("location").get("range"));
    }

    private void assertError(int version, String code, int offset, int width) throws IOException {
        var errors = diagnostics(version);
        assertEquals(1, errors.size(), errors.toString());
        var error = errors.getFirst();
        assertEquals(code, error.get("code").getAsString());
        assertEquals(GSON.toJsonTree(Map.of(
                "start", Map.of("line", 0, "character", offset),
                "end", Map.of("line", 0, "character", offset + width))), error.get("range"));
    }

    private void change(int version, String text) throws IOException {
        change(URI, version, text);
    }

    private void change(String uri, int version, String text) throws IOException {
        send("textDocument/didChange", null, Map.of("textDocument", Map.of("uri", uri, "version", version),
                "contentChanges", java.util.List.of(Map.of("text", text))));
    }

    private java.util.List<JsonObject> diagnostics(int version) throws IOException {
        return diagnostics(URI, version);
    }

    private java.util.List<JsonObject> diagnostics(String uri, int version) throws IOException {
        var message = receive();
        assertEquals("textDocument/publishDiagnostics", message.get("method").getAsString());
        var params = message.getAsJsonObject("params");
        assertEquals(uri, params.get("uri").getAsString());
        assertEquals(version, params.get("version").getAsInt());
        return params.getAsJsonArray("diagnostics").asList().stream().map(e -> e.getAsJsonObject()).toList();
    }

    private void send(String method, Integer id, Map<String, ?> params) throws IOException {
        var message = new JsonObject();
        message.addProperty("jsonrpc", "2.0");
        if (id != null) message.addProperty("id", id);
        message.addProperty("method", method);
        message.add("params", GSON.toJsonTree(params));
        write(message);
    }

    private void write(JsonObject message) throws IOException {
        var body = GSON.toJson(message).getBytes(UTF_8);
        var out = socket.getOutputStream();
        out.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(US_ASCII));
        out.write(body);
        out.flush();
    }

    private JsonObject receive() throws IOException {
        var input = new DataInputStream(socket.getInputStream());
        var header = new StringBuilder();
        while (!header.toString().endsWith("\r\n\r\n")) header.append((char) input.readUnsignedByte());
        int length = Integer.parseInt(header.toString().substring("Content-Length: ".length()).trim());
        return JsonParser.parseString(new String(input.readNBytes(length), UTF_8)).getAsJsonObject();
    }
}
