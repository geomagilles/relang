package com.relang.lsp;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangTypeChecker;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("ReLang Diagnostics Engine")
class ReLangDiagnosticsEngineTest {

    @Test
    void exposesRecursiveFallbackEffectsAndSnapshotReads() {
        var source = """
                fn first(x: !Int): Int = second(x)
                fn second(x: !Int): Int = x catch { failure -> await timer(1ms); first(0) }
                fn read(task: *Timestamp) = task.isResolved()
                fn ready(task: *Timestamp, check: Bool) = check and read(task)
                fn start() = timer(1ms)
                fn both(h: *Timestamp) = h.isResolved() and h.hasSucceeded()
                """;
        var analysis = ReLangDiagnosticsEngine.inspect(new ReLangDiagnosticsEngine.Buffer("file:///example.re", source),
                null, Map.of());
        assertTrue(analysis.diagnostics().isEmpty(), analysis.diagnostics().toString());
        var expected = List.of("first → Int\nmay suspend, impure", "second → Int\nmay suspend, impure",
                "read → Bool\ndoes not suspend, pure, reads the current snapshot",
                "ready → Bool\ndoes not suspend, pure, may read the current snapshot conditionally",
                "start → Awaitable<Timestamp, *Timestamp>\ndoes not suspend, impure",
                "both → Bool\ndoes not suspend, pure, reads the current snapshot");
        for (int line = 0; line < expected.size(); line++) {
            var hover = analysis.hover(line, 3);
            assertEquals(expected.get(line), hover.getAsJsonObject("contents").get("value").getAsString());
        }
    }

    @Test
    void retainsKnownEffectsAlongsideDynamicCoordination() {
        var source = """
                fn plain(a: *Timestamp, b: *Timestamp) { var xs = []; xs = [a]; xs[0] or b }
                fn mixed(a: *Timestamp, b: *Timestamp) { a.isResolved(); await a; plain(a, b) }
                """;
        var analysis = ReLangDiagnosticsEngine.inspect(new ReLangDiagnosticsEngine.Buffer("file:///example.re", source),
                null, Map.of());
        assertTrue(analysis.diagnostics().isEmpty(), analysis.diagnostics().toString());
        assertTrue(analysis.hover(0, 3).getAsJsonObject("contents").get("value").getAsString()
                .endsWith("does not suspend, purity unproven"));
        assertTrue(analysis.hover(1, 3).getAsJsonObject("contents").get("value").getAsString()
                .endsWith("may suspend, purity unproven, reads the current snapshot"));
    }

    @Test
    void infersLocalCollectionsAndIgnoresExplicitBindings() {
        var text = "let data: Map<String, Int>? = none; let copy = data; let list = [1]; list";
        var analysis = ReLangDiagnosticsEngine.inspect(new ReLangDiagnosticsEngine.Buffer("file:///example.re", text),
                null, Map.of());
        assertTrue(analysis.diagnostics().isEmpty());
        var range = com.google.gson.JsonParser.parseString("""
                {"start":{"line":0,"character":0},"end":{"line":1,"character":0}}
                """).getAsJsonObject();
        var hints = analysis.hints(range, FunctionInsights.Settings.read(null));
        assertEquals(List.of(": Map<String, Int>?", ": [Int]"), hints.stream().map(FunctionInsights.Hint::label).toList());
        assertEquals(text.indexOf("copy") + 4, hints.getFirst().position().character());
    }

    @Test
    void completesPartialVariantsInReferencedExpressions(@TempDir Path root) throws IOException {
        var family = "type Choice = Yes | No type Yes {} type No {} type Allow = Yes ";
        var script = family + "let x = Al; x";
        var caret = script.indexOf("Al;") + 2;
        assertEquals(List.of("Allow"), variants(root, "main.re", script, 0, caret));
        assertEquals(List.of("Allow", "No", "Yes"), variants(root, "main.re", script, 0, caret - 2));
        var emoji = family + "let s = \"😀\"; let x = Al; x";
        assertEquals(List.of("Allow"), variants(root, "main.re", emoji, 0, emoji.indexOf("Al;") + 2));
        assertTrue(variants(root, "main.re", emoji, 0, emoji.indexOf("😀") + 1).isEmpty());
        assertTrue(variants(root, "main.re", emoji, 0, Integer.MAX_VALUE).isEmpty());
        assertEquals(List.of("Allow"), variants(root, "main.re", script, 0, family.indexOf("Allow") + 2));
        var quoted = family + "let x = \"Al\"; x";
        assertTrue(variants(root, "main.re", quoted, 0, quoted.indexOf("Al\"") + 2).isEmpty());
        var comment = family + "let x_cursor = Yes(); x_cursor // Al";
        assertTrue(variants(root, "main.re", comment, 0, comment.length()).isEmpty());

        Files.copy(Path.of("../relang-textmate/test/modules/decisions.relang"), root.resolve("decisions.relang"));
        var imports = "import * as D from decisions\r\n";
        var call = "fn read() = D.";
        assertEquals(List.of("Approved", "Declined", "Ordinary"), variants(root, "main.relang", imports + call, 1, call.length()));
        assertEquals(List.of("Declined"), variants(root, "main.relang", imports + call + "\r\n De", 2, 3));
        var shadow = "type Box { Declined: Int } fn read(D: Box): Int = D.Declined";
        assertTrue(variants(root, "main.relang", imports + shadow, 1, shadow.indexOf(".De") + 3).isEmpty());
        var partial = shadow.replace(".Declined", ".De");
        assertTrue(variants(root, "main.relang", imports + partial, 1, partial.length()).isEmpty());
    }

    @Test
    void distinguishesComparableAndHandleBearingProducts() {
        var uri = "file:///example.re";
        var maps = """
                type Counts = Map<String, Int>
                let left: Counts = { "a": 1, "b": 2 }
                let right: Counts = { "b": 2, "a": 1 }
                let direct = left == right
                let nested = ([left] & 1) == ([right] & 1)
                direct and nested
                """;
        var result = ReLangDiagnosticsEngine.analyze(uri, maps);
        assertTrue(result.isEmpty(), result.toString());
        var invalid = """
                let task = timer(1ms)
                let pair = ([task] & 1)
                pair == pair
                """;
        var issues = ReLangDiagnosticsEngine.analyze(uri, invalid);
        assertEquals(1, issues.size(), issues.toString());
        var issue = issues.getFirst();
        assertEquals("RL2006", issue.code().value());
        assertEquals(3, issue.primaryRange().startLine());
        assertEquals(0, issue.primaryRange().startColumn());
        assertEquals("pair == pair".length(), issue.primaryRange().endColumn());
    }

    @Test
    void optionalAccessDoesNotCompleteUnrelatedVariantConstructors(@TempDir Path root) {
        var family = "type Choice = Yes | No type Yes {} type No {} ";
        var body = "fn read(value: Yes?) = value?.";
        for (var file : List.of("main.re", "main.relang")) {
            assertTrue(variants(root, file, family + "\r\n" + body, 1, body.length()).isEmpty());
            assertTrue(variants(root, file, family + "\r\n" + body + "Y", 1, body.length() + 1).isEmpty());
        }
    }

    @Test
    void completesAliasTargetsAndFieldTypes(@TempDir Path root) throws IOException {
        var family = "type Choice = Yes | No type Yes {} type No {} ";
        for (var file : List.of("main.re", "main.relang")) {
            for (var target : List.of("Awaitable<Ye^", "Awaitable<Yes, *Ye^", "Awaitable<Ye^, *Yes>", "Awaitable<Yes, *Ye^>")) {
                var text = family + "type Reply = " + target;
                assertEquals(List.of("Yes"), variants(root, file, text.replace("^", ""), 0, text.indexOf('^')));
            }
            for (var slot : List.of("type X = ", "type P { x: ", "type X = No | ", "type P { x: Int | ",
                    "type X = !", "type P { x: !")) {
                var prefix = family + slot;
                var suffix = slot.contains("{") ? " }" : "";
                var expected = slot.contains("{") ? List.of("No", "P", "Yes") : List.of("No", "Yes");
                assertEquals(expected, variants(root, file, prefix, 0, prefix.length()));
                assertEquals(expected, variants(root, file, prefix + suffix, 0, prefix.length()));
                assertEquals(List.of("Yes"), variants(root, file, prefix + "Ye" + suffix, 0, prefix.length() + 2));
                assertTrue(variants(root, file, prefix + suffix + " type Other = Missing", 0, prefix.length()).isEmpty());
            }
        }
        Files.copy(Path.of("../relang-textmate/test/modules/decisions.relang"), root.resolve("decisions.relang"));
        var imports = "import * as D from decisions\n";
        var list = "type X = [D.De]";
        assertEquals(List.of("Declined"), variants(root, "main.relang", imports + list, 1, list.length() - 1));
        var group = imports + "type Family = D.Decision\ntype Other = D.Declined\n";
        var last = "type X = D.Ap";
        assertEquals(List.of("Approved"), variants(root, "main.relang", group + last, 3, last.length()));
        for (var slot : List.of("type X = D.", "type P { x: D.", "type X = D.Approved | D.",
                "type P { x: Int | D.", "type X = Int & D.", "type X = !D.", "type P { x: !D.")) {
            var suffix = slot.contains("{") ? " }" : "";
            assertEquals(List.of("Approved", "Declined", "Ordinary"),
                    variants(root, "main.relang", imports + slot + suffix, 1, slot.length()));
            assertEquals(List.of("Declined"),
                    variants(root, "main.relang", imports + slot + "De" + suffix, 1, slot.length() + 2));
        }
    }

    @Test
    void keepsImportedVariantsNamedLikeTheCompletionMarker(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("decisions.relang"),
                "type S = _cursor | B type _cursor {} type B {}");
        var family = "type Choice = _cursor | No type _cursor {} type No {} type X = ";
        assertEquals(List.of("No", "_cursor"), variants(root, "main.re", family, 0, family.length()));
        var call = "fn read() = D.";
        var source = "import * as D from decisions\n" + call;
        assertEquals(List.of("B", "_cursor"), variants(root, "main.relang", source, 1, call.length()));
    }

    private static List<String> variants(Path root, String file, String source, int line, int column) {
        var buffer = new ReLangDiagnosticsEngine.Buffer(root.resolve(file).toUri().toString(), source);
        var analysis = ReLangDiagnosticsEngine.inspect(buffer, root, Map.of());
        return VariantCompletion.at(analysis, line, column).stream().map(VariantCompletion.Item::label).toList();
    }

    @Test
    void missingSeparatorHighlightsTheSecondStatement() {
        var uri = "file:///repo/example.re";
        var error = ReLangDiagnosticsEngine.analyze(uri, "let x = 1 x").getFirst();
        assertEquals("RL1002", error.code().value());
        assertEquals(10, error.primaryRange().startColumn());
        assertEquals("Expected a newline or ';' between statements.", error.message());
        assertTrue(ReLangDiagnosticsEngine.analyze(uri, "let x = 1; x").isEmpty());
    }

    @Test
    void invalidFilenameDoesNotBlameAValidImport(@TempDir Path root) {
        var uri = root.resolve("bad-name.relang").toUri().toString();
        var errors = ReLangDiagnosticsEngine.analyze(uri, "import price from a.items", root);
        assertEquals(List.of("RL2020"), errors.stream().map(d -> d.code().value()).toList());
        assertEquals("Invalid module name 'bad-name'", errors.getFirst().message());
    }

    @Test
    void duplicateModuleFileDoesNotBlameValidImports(@TempDir Path root) throws IOException {
        var a = Files.writeString(root.resolve("a.relang"), "fn price(): Int = 1");
        Files.createLink(root.resolve("b.relang"), a);
        var uri = root.resolve("main.relang").toUri().toString();
        var errors = ReLangDiagnosticsEngine.analyze(uri, "import price from a\nimport price as cost from b", root);
        assertEquals(List.of("RL2020"), errors.stream().map(d -> d.code().value()).toList());
        assertEquals("Duplicate module file for a and b", errors.getFirst().message());
    }

    @Test
    void workspaceFolderCanDifferFromTheModuleRoot() {
        var root = Path.of("/repo");
        for (var uri : List.of("file:///repo/my-app/src/orders.relang", "file:///other/orders.relang")) {
            var valid = "const N = 3\nfn main(): Int = N";
            assertTrue(ReLangDiagnosticsEngine.analyze(uri, valid, root).isEmpty(), uri);
            var hover = ReLangDiagnosticsEngine.bindingHover(uri, valid, root, 0, 6);
            assertEquals("const N: Int", hover.getAsJsonObject("contents").get("value").getAsString());
            var errors = ReLangDiagnosticsEngine.analyze(uri, "fn main(): Int = \"s\"", root);
            assertEquals(List.of("RL2001"), errors.stream().map(d -> d.code().value()).toList(), uri);
        }
    }

    @Test
    void hoversNestedPatternDeclarationsInScriptsAndModules(@TempDir Path root) {
        var source = "fn read(): Int = match (1 & (2 & true)) { (first & (count: Int & true)) -> first + count, _ -> 0 }";
        for (var file : List.of("main.re", "main.relang")) {
            var buffer = new ReLangDiagnosticsEngine.Buffer(root.resolve(file).toUri().toString(), source);
            var analysis = ReLangDiagnosticsEngine.inspect(buffer, root, Map.of());
            assertTrue(analysis.local().isEmpty(), analysis.local().toString());
            for (var name : List.of("first", "count")) {
                var hover = analysis.hover(0, source.indexOf(name));
                assertNotNull(hover, name);
                assertEquals("match " + name + ": Int", hover.getAsJsonObject("contents").get("value").getAsString());
                assertNull(analysis.hover(0, source.lastIndexOf(name)));
            }
            assertNull(analysis.hover(0, source.indexOf("_")));
        }
    }

    @Test
    void hoversOnlyCheckedExecutionFieldsInScriptsAndModules(@TempDir Path root) {
        var fields = Map.of("id", "String", "parentId", "String?", "createdAt", "Timestamp");
        var line = "fn identity() = (\"😄\" & self.id & self.parentId & self.createdAt)";
        var shadow = "fn read(self: Item): Int = self.id";
        var source = "type Item { id: Int }\r\n" + line + "\r\n" + shadow;
        for (var file : List.of("main.re", "main.relang")) {
            var buffer = new ReLangDiagnosticsEngine.Buffer(root.resolve(file).toUri().toString(), source);
            var analysis = ReLangDiagnosticsEngine.inspect(buffer, root, Map.of());
            assertTrue(analysis.local().isEmpty(), analysis.local().toString());
            for (var field : fields.entrySet()) {
                var name = field.getKey();
                int column = line.indexOf("." + name) + 1;
                var hover = analysis.hover(1, column + 1);
                assertNotNull(hover, name);
                assertEquals("self." + name + ": " + field.getValue(),
                        hover.getAsJsonObject("contents").get("value").getAsString());
                var range = hover.getAsJsonObject("range");
                assertEquals(column, range.getAsJsonObject("start").get("character").getAsInt());
                assertEquals(column + name.length(), range.getAsJsonObject("end").get("character").getAsInt());
                assertNull(analysis.hover(1, column + name.length()));
            }
            assertNull(analysis.hover(2, shadow.lastIndexOf("id")));
        }
    }

    @Test
    void bracesInExpressionsAreNotConstructors() {
        var uri = "file:///example.re";
        var type = "type Point { x: Int } ";
        assertEquals("RL1001", ReLangDiagnosticsEngine.analyze(uri, type + "Point { x: 1 }")
                .getFirst().code().value());
        assertEquals("RL2019", ReLangDiagnosticsEngine.analyze(uri, type + "let x = 1; Point { x }")
                .getFirst().code().value());
        assertTrue(ReLangDiagnosticsEngine.analyze(uri, type + "\"value: ${Point(x: 1).x}\"").isEmpty());
    }

    @Test
    void suggestedConstructorLabelsPreserveSignatureAndEvaluation() {
        var source = "type Amount = Int; type Pair { left: Amount, right: Int, note: String } "
                + "let p = Pair(40, 2, \"ok\"); p.left - p.right";
        var warnings = ReLangDiagnosticsEngine.analyze("file:///example.re", source);
        assertEquals(1, warnings.size(), warnings.toString());
        var warning = warnings.getFirst();
        assertEquals("RL2023", warning.code().value());
        var labels = warning.help().replaceFirst("^Use labels in source order: ", "").replaceFirst("\\.$", "");
        assertEquals("left: 40, right: 2, note: \"ok\"", labels);
        var labeled = source.replace("40, 2, \"ok\"", labels);
        assertTrue(ReLangDiagnosticsEngine.analyze("file:///example.re", labeled).isEmpty());
        var original = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", source, "example.re").build());
        var corrected = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", labeled, "example.re").build());
        var signature = original.constructors().get("Pair");
        assertNotNull(signature);
        for (var checked : List.of(original, corrected)) {
            assertEquals(List.of(signature), List.copyOf(checked.callSignatures().values()));
            try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
                assertEquals(38, context.eval("relang", checked.source().getCharacters()).asInt());
            }
        }
    }

    @Test
    void findsTheImportedConstructorAndHoversBoundFields(@TempDir Path root) throws IOException {
        var declaration = Files.writeString(root.resolve("geo.relang"), "type Point { x: Int, note: String? }");
        var line = "fn read(): Int { let icon = \"😀\"; let { note, x } = Place(1); x }";
        var source = "import Point as Place from geo\r\n" + line;
        var buffer = new ReLangDiagnosticsEngine.Buffer(root.resolve("main.relang").toUri().toString(), source);
        var analysis = ReLangDiagnosticsEngine.inspect(buffer, root, Map.of());
        assertTrue(analysis.local().isEmpty(), analysis.local().toString());
        var target = analysis.graph().definition(1, line.indexOf("Place("));
        assertEquals(declaration.toUri().toString(), target.get("uri").getAsString());
        assertEquals(5, target.getAsJsonObject("range").getAsJsonObject("start").get("character").getAsInt());
        assertEquals("let note: String?", analysis.hover(1, line.indexOf("note") + 1)
                .getAsJsonObject("contents").get("value").getAsString());
        assertEquals("let x: Int", analysis.hover(1, line.indexOf("x }"))
                .getAsJsonObject("contents").get("value").getAsString());
        assertNull(analysis.hover(1, line.indexOf("note") + 4));
    }

    @Test
    void invalidModuleFilenameDoesNotHideSourceErrors() {
        var errors = ReLangDiagnosticsEngine.analyze("file:///repo/bad-name.relang",
                "fn main(): Int = \"s\"", Path.of("/repo"));
        assertEquals(List.of("RL2020", "RL2001"), errors.stream().map(d -> d.code().value()).toList());
    }

    @Test
    void reportsOneUnclosedStringAtTheOpeningQuote() {
        var uri = "file:///tmp/test.re";
        var text = "let t = \"a\r\nb\";";
        var errors = ReLangDiagnosticsEngine.analyze(uri, text);
        assertEquals(1, errors.size());
        var mapped = LspDiagnosticMapper.toLspDiagnostic(uri, text, errors.getFirst());
        assertEquals("RL1000", mapped.get("code").getAsString());
        assertTrue(mapped.get("message").getAsString().contains("use \\n for a line break"));
        var range = mapped.getAsJsonObject("range");
        assertEquals(8, range.getAsJsonObject("start").get("character").getAsInt());
        assertEquals(9, range.getAsJsonObject("end").get("character").getAsInt());
        var invalidEscape = ReLangDiagnosticsEngine.analyze(uri, "\"bad\\q\"");
        assertEquals(1, invalidEscape.size());
        assertEquals("Invalid escape in string.", invalidEscape.getFirst().message());
        assertEquals(4, invalidEscape.getFirst().primaryRange().startColumn());
    }

    @Test
    @DisplayName("arity mismatch includes function declaration as related information")
    void arityMismatchIncludesDeclarationNote() {
        var source = """
                fn add(a: Int, b: Int): Int = a + b;
                add(1);
                """;

        var diagnostics = ReLangDiagnosticsEngine.analyze("file:///tmp/test.re", source);
        assertFalse(diagnostics.isEmpty(), "Expected at least one diagnostic");

        var first = diagnostics.getFirst();
        assertEquals("RL2003", first.code().value());
        assertFalse(first.notes().isEmpty(), "Expected declaration note");
        assertTrue(first.notes().getFirst().message().contains("declared"));

        var mapped = LspDiagnosticMapper.toLspDiagnostic("file:///tmp/test.re", source, first);
        assertTrue(mapped.has("relatedInformation"), "Expected LSP relatedInformation");
        var related = mapped.getAsJsonArray("relatedInformation");
        assertFalse(related.isEmpty());
    }
}
