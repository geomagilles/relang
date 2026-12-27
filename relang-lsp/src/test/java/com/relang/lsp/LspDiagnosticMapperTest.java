package com.relang.lsp;

import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.DiagnosticNote;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LspDiagnosticMapperTest {
    @Test
    void exposesReviewGuidanceWithoutInventingValues() {
        var source = "fn main(): Int { x }";
        var analyzed = ReLangDiagnosticsEngine.analyze("test.re", source).getFirst();
        var mapped = LspDiagnosticMapper.toLspDiagnostic("file:///tmp/test.re", source, analyzed);
        assertEquals("RL2002", mapped.get("code").getAsString());
        assertEquals("relang", mapped.get("source").getAsString());
        assertEquals("Undefined variable 'x'\nhelp: Declare it first with `let x = ...`.", mapped.get("message").getAsString());
        assertEquals(1, mapped.get("severity").getAsInt());
        assertEquals("Declare it first with `let x = ...`.", mapped.getAsJsonObject("data").get("relangHelp").getAsString());
        assertFalse(mapped.getAsJsonObject("data").has("relangQuickFixes"));
    }

    @Test
    void preservesWarningSeverityAndOrderedRelatedSitesInUtf16() {
        var warning = new ReLangDiagnostic(DiagnosticCodes.TYPE_GENERIC, DiagnosticSeverity.WARNING,
                "Test warning", SourceRange.point(2, 0), List.of(
                        new DiagnosticNote("Later", SourceRange.point(2, 2)),
                        new DiagnosticNote("Earlier", SourceRange.point(1, 4))), null, List.of());
        var mapped = LspDiagnosticMapper.toLspDiagnostic("file:///test.re", "\"😀\";1\r\n2+3", warning);
        assertEquals(2, mapped.get("severity").getAsInt());
        var related = mapped.getAsJsonArray("relatedInformation");
        assertEquals(2, related.size());
        assertEquals("Later", related.get(0).getAsJsonObject().get("message").getAsString());
        var second = related.get(1).getAsJsonObject();
        assertEquals("Earlier", second.get("message").getAsString());
        var location = second.getAsJsonObject("location");
        assertEquals("file:///test.re", location.get("uri").getAsString());
        assertEquals(5, location.getAsJsonObject("range").getAsJsonObject("start").get("character").getAsInt());
    }
}
