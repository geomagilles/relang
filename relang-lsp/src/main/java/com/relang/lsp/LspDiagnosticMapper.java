package com.relang.lsp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;

import java.util.function.Function;

/**
 * Maps ReLang diagnostics to LSP Diagnostic JSON payloads.
 */
final class LspDiagnosticMapper {

    private LspDiagnosticMapper() {
        // Utility class
    }

    static JsonObject toLspDiagnostic(String uri, String sourceText, ReLangDiagnostic diagnostic) {
        return toLspDiagnostic(diagnostic, new ReLangDiagnosticsEngine.Buffer(uri, sourceText)::location);
    }

    static JsonObject toLspDiagnostic(ReLangDiagnostic diagnostic, Function<SourceRange, JsonObject> location) {
        var lsp = new JsonObject();
        lsp.add("range", location.apply(diagnostic.primaryRange()).get("range"));
        lsp.addProperty("severity", toSeverity(diagnostic.severity()));
        lsp.addProperty("code", diagnostic.code().value());
        lsp.addProperty("source", "relang");
        lsp.addProperty("message", diagnostic.message());

        var data = new JsonObject();
        if (diagnostic.help() != null && !diagnostic.help().isBlank()) {
            data.addProperty("relangHelp", diagnostic.help());
            // Standard clients display only the message in their Problems panel.
            lsp.addProperty("message", diagnostic.message() + "\nhelp: " + diagnostic.help());
        }

        if (diagnostic.expected() != null) data.addProperty("relangExpected", diagnostic.expected());
        if (diagnostic.actual() != null) data.addProperty("relangActual", diagnostic.actual());
        if (data.size() > 0) {
            lsp.add("data", data);
        }

        var related = new JsonArray();
        for (var note : diagnostic.notes()) {
            if (note.range() == null) {
                continue;
            }
            var info = new JsonObject();
            info.add("location", location.apply(note.range()));
            info.addProperty("message", note.message());
            related.add(info);
        }
        if (!related.isEmpty()) {
            lsp.add("relatedInformation", related);
        }

        return lsp;
    }

    static JsonObject toRange(SourceRange range) {
        var lspRange = new JsonObject();
        lspRange.add("start", toPosition(range.startLine(), range.startColumn()));
        lspRange.add("end", toPosition(range.endLine(), range.endColumn()));
        return lspRange;
    }

    private static JsonObject toPosition(int oneBasedLine, int zeroBasedColumn) {
        var pos = new JsonObject();
        pos.addProperty("line", Math.max(0, oneBasedLine - 1));
        pos.addProperty("character", Math.max(0, zeroBasedColumn));
        return pos;
    }

    private static int toSeverity(DiagnosticSeverity severity) {
        return switch (severity) {
            case ERROR -> 1;   // LSP DiagnosticSeverity.Error
            case WARNING -> 2; // LSP DiagnosticSeverity.Warning
            case INFO -> 3;    // LSP DiagnosticSeverity.Information
        };
    }
}
