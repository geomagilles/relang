package com.relang.lsp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("ReLang Diagnostics Engine")
class ReLangDiagnosticsEngineTest {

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
