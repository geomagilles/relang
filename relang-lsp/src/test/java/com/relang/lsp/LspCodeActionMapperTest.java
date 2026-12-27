package com.relang.lsp;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.relang.lsp.LspCodeActionMapper.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LspCodeActionMapperTest {
    private static final String URI = "file:///test.re";
    private static final String SOURCE = "let n = 1;;";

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
