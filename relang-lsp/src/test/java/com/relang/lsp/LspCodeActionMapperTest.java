package com.relang.lsp;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.relang.lsp.LspCodeActionMapper.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LspCodeActionMapperTest {
    private static final String URI = "file:///test.re";
    private static final String SOURCE = "let n = 1;;";

    @Test
    void rechecksModuleEditsAgainstTheWorkspaceRoot(@TempDir Path root) throws IOException {
        var source = "fn main(): Int { var x = 1; x }";
        var target = Files.createDirectory(root.resolve("generated")).resolve("orders.relang");
        Files.writeString(target, source);
        var link = Files.createDirectory(root.resolve("shop")).resolve("orders.relang");
        Files.createSymbolicLink(link, target);
        var document = new Document(link.toUri().toString(), source, new JsonPrimitive(7), root);
        var warning = document.diagnostics().get(0).getAsJsonObject();
        assertEquals("RL2027", warning.get("code").getAsString());
        var params = request(warning);
        params.getAsJsonObject("textDocument").addProperty("uri", document.uri());
        var actions = LspCodeActionMapper.toCodeActions(document, params);
        assertEquals(1, actions.size());
        var change = actions.get(0).getAsJsonObject().getAsJsonObject("edit")
                .getAsJsonArray("documentChanges").get(0).getAsJsonObject();
        assertEquals(new Gson().toJsonTree(Map.of("uri", document.uri(), "version", 7)), change.get("textDocument"));
        assertEquals("let", change.getAsJsonArray("edits").get(0).getAsJsonObject().get("newText").getAsString());
    }

    @Test
    void removesDuplicateSemicolonWithWarningsButRejectsRemainingErrors() {
        for (var source : List.of("var n = 1;;", "var n = 1; n;;")) {
            var document = new Document(URI, source, new JsonPrimitive(1));
            var actions = LspCodeActionMapper.toCodeActions(document, request(document.diagnostics().get(0).getAsJsonObject()));
            assertEquals(1, actions.size(), source);
            assertEquals("Remove duplicate final semicolon", actions.get(0).getAsJsonObject().get("title").getAsString());
        }
        var invalid = new Document(URI, "var n = missing;;", new JsonPrimitive(1));
        var diagnostic = invalid.diagnostics().get(0).getAsJsonObject();
        assertTrue(LspCodeActionMapper.toCodeActions(invalid, request(diagnostic)).isEmpty());
    }

    @Test
    void requiresOriginalDocumentAndUnmodifiedDiagnostic() {
        var document = new Document(URI, SOURCE, new JsonPrimitive(1));
        var diagnostic = document.diagnostics().get(0).getAsJsonObject();
        var params = request(diagnostic);
        assertEquals(1, LspCodeActionMapper.toCodeActions(document, params).size());
        for (var other : List.of(
                new Document("file:///other.re", SOURCE, new JsonPrimitive(1)),
                new Document(URI, SOURCE, new JsonPrimitive(2)),
                new Document(URI, "let n = 2;;", new JsonPrimitive(1)),
                new Document(URI, SOURCE, new JsonPrimitive(1)),
                new Document(URI, SOURCE, null))) {
            assertTrue(LspCodeActionMapper.toCodeActions(other, params).isEmpty());
        }
        var stale = params.deepCopy();
        stale.getAsJsonObject("textDocument").addProperty("version", 0);
        assertTrue(LspCodeActionMapper.toCodeActions(document, stale).isEmpty());
        var elsewhere = params.deepCopy();
        elsewhere.getAsJsonObject("range").getAsJsonObject("start").addProperty("character", 0);
        elsewhere.getAsJsonObject("range").getAsJsonObject("end").addProperty("character", 1);
        assertTrue(LspCodeActionMapper.toCodeActions(document, elsewhere).isEmpty());
        diagnostic.getAsJsonObject("data").addProperty("relangQuickFixes", "forged");
        assertTrue(LspCodeActionMapper.toCodeActions(document, request(diagnostic)).isEmpty());
        diagnostic.remove("data");
        assertTrue(LspCodeActionMapper.toCodeActions(document, request(diagnostic)).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"9,10,0", "11,12,0", "9,11,1", "10,11,1", "11,10,0", "9,9,0", "10,10,1", "11,11,1", "12,12,0"})
    void limitsSelectionsAndCursorsToTheSecondSemicolon(int start, int end, int count) {
        var document = new Document(URI, SOURCE + " ", new JsonPrimitive(1));
        var params = request(document.diagnostics().get(0).getAsJsonObject());
        var range = params.getAsJsonObject("range");
        range.getAsJsonObject("start").addProperty("character", start);
        range.getAsJsonObject("end").addProperty("character", end);
        assertEquals(count, LspCodeActionMapper.toCodeActions(document, params).size());
    }

    @Test
    void changesOnlyTheResolvedDeclarationAndRejectsStaleEdits() {
        var source = "let x = 1;\r\nif true { let x = 2; x = 3 }";
        var document = new Document(URI, source, new JsonPrimitive(1));
        var params = request(document.diagnostics().get(0).getAsJsonObject());
        var actions = LspCodeActionMapper.toCodeActions(document, params);
        assertEquals(1, actions.size());
        var edit = actions.get(0).getAsJsonObject().getAsJsonObject("edit")
                .getAsJsonArray("documentChanges").get(0).getAsJsonObject()
                .getAsJsonArray("edits").get(0).getAsJsonObject();
        assertEquals("var", edit.get("newText").getAsString());
        assertEquals(new Gson().toJsonTree(Map.of("line", 1, "character", 10)), edit.getAsJsonObject("range").get("start"));
        var newer = new Document(URI, source, new JsonPrimitive(2));
        assertTrue(LspCodeActionMapper.toCodeActions(newer, params).isEmpty());
    }

    @Test
    void unrelatedWarningsDoNotHideAValidBindingCorrection() {
        var document = new Document(URI, "var unused = 0; let x = 1; x = 2; x", new JsonPrimitive(1));
        var diagnostic = document.diagnostics().get(0).getAsJsonObject();
        assertEquals("RL2026", diagnostic.get("code").getAsString());
        assertEquals(1, LspCodeActionMapper.toCodeActions(document, request(diagnostic)).size());
    }

    @Test
    void repeatedWritesOfferOneCorrectionAtEitherWriteOrAcrossBoth() {
        var source = "let x = 1; x = 2; x = 3; x";
        var document = new Document(URI, source, new JsonPrimitive(1));
        var diagnostics = document.diagnostics();
        assertEquals(2, diagnostics.size());
        for (var diagnostic : diagnostics) {
            var actions = LspCodeActionMapper.toCodeActions(document, request(diagnostic.getAsJsonObject()));
            assertEquals(1, actions.size());
            assertEquals(diagnostic, actions.get(0).getAsJsonObject().getAsJsonArray("diagnostics").get(0));
        }
        var both = request(diagnostics.get(0).getAsJsonObject());
        both.getAsJsonObject("context").add("diagnostics", diagnostics);
        both.getAsJsonObject("range").add("end", diagnostics.get(1).getAsJsonObject().getAsJsonObject("range").get("end"));
        var actions = LspCodeActionMapper.toCodeActions(document, both);
        assertEquals(1, actions.size());
        var edits = actions.get(0).getAsJsonObject().getAsJsonObject("edit").getAsJsonArray("documentChanges")
                .get(0).getAsJsonObject().getAsJsonArray("edits");
        assertEquals(1, edits.size());
        assertEquals("var", edits.get(0).getAsJsonObject().get("newText").getAsString());
    }

    @Test
    void neverReassignedWarningCanBeFixedAlongsideOtherWarnings() {
        var source = "var first = 1; var second = 2; first + second";
        var document = new Document(URI, source, new JsonPrimitive(1));
        var diagnostics = document.diagnostics();
        assertEquals(2, diagnostics.size());
        for (var diagnostic : diagnostics) {
            var params = request(diagnostic.getAsJsonObject());
            var actions = LspCodeActionMapper.toCodeActions(document, params);
            assertEquals(1, actions.size());
            assertEquals("Change 'var' to 'let'", actions.get(0).getAsJsonObject().get("title").getAsString());
            var stale = new Document(URI, source, new JsonPrimitive(2));
            assertTrue(LspCodeActionMapper.toCodeActions(stale, params).isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "var (a & b) = (1 & 2); a = 1; a + b",
            "type Pair { a: Int, b: Int } var Pair { a, b } = Pair(a: 1, b: 2); a = 1; a + b"
    })
    void changingOneComponentPreventsMakingTheWholeBindingImmutable(String source) {
        var document = new Document(URI, source, new JsonPrimitive(1));
        var diagnostics = document.diagnostics();
        assertEquals(1, diagnostics.size());
        var warning = diagnostics.get(0).getAsJsonObject();
        assertEquals("RL2027", warning.get("code").getAsString());
        assertEquals(source.indexOf('b', source.indexOf("var")),
                warning.getAsJsonObject("range").getAsJsonObject("start").get("character").getAsInt());
        assertTrue(LspCodeActionMapper.toCodeActions(document, request(warning)).isEmpty());
    }

    @Test
    void unrelatedErrorsPreventBothBindingCorrections() {
        for (var source : List.of("let x = 0; x = 1; x = 2; missing", "var x = 1; missing",
                "let x = 1; let y = 2; x = 2; y = 3")) {
            var document = new Document(URI, source, new JsonPrimitive(1));
            var diagnostics = document.diagnostics();
            assertTrue(diagnostics.size() >= 2, source);
            for (var diagnostic : diagnostics) {
                assertTrue(LspCodeActionMapper.toCodeActions(document, request(diagnostic.getAsJsonObject())).isEmpty(), source);
            }
        }
    }

    @Test
    void neverRewritesParametersIterationVariablesOrMismatchedAssignments() {
        for (var source : List.of("fn f(n: Int) { n = 1 }", "for i in 0..3 { i = 1 }", "let x = 1; x = true")) {
            var document = new Document(URI, source, new JsonPrimitive(1));
            var diagnostics = document.diagnostics();
            assertFalse(diagnostics.isEmpty(), source);
            for (var diagnostic : diagnostics) {
                assertTrue(LspCodeActionMapper.toCodeActions(document, request(diagnostic.getAsJsonObject())).isEmpty(), source);
            }
        }
    }

    @Test
    void honorsRequestedActionKinds() {
        var document = new Document(URI, SOURCE, new JsonPrimitive(1));
        var params = request(document.diagnostics().get(0).getAsJsonObject());
        var kinds = new JsonArray();
        params.getAsJsonObject("context").add("only", kinds);
        kinds.add("refactor");
        assertTrue(LspCodeActionMapper.toCodeActions(document, params).isEmpty());
        kinds.add("quickfix");
        assertEquals(1, LspCodeActionMapper.toCodeActions(document, params).size());
    }

    private static JsonObject request(JsonObject diagnostic) {
        return new Gson().toJsonTree(Map.of("textDocument", Map.of("uri", URI),
                "range", diagnostic.get("range"),
                "context", Map.of("diagnostics", List.of(diagnostic)))).getAsJsonObject();
    }
}
