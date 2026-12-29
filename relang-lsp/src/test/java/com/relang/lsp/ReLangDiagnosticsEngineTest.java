package com.relang.lsp;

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
