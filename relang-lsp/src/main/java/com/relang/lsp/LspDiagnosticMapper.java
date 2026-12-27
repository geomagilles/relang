package com.relang.lsp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.relang.diagnostics.DiagnosticFix;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.diagnostics.DiagnosticTextEdit;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;

import java.util.ArrayList;

/**
 * Maps ReLang diagnostics to LSP Diagnostic JSON payloads.
 */
final class LspDiagnosticMapper {

    private LspDiagnosticMapper() {
        // Utility class
    }

    static JsonObject toLspDiagnostic(String uri, String sourceText, ReLangDiagnostic diagnostic) {
        var lsp = new JsonObject();
        var lines = sourceText.split("\n", -1);
        var primary = utf16(lines, diagnostic.primaryRange());
        lsp.add("range", toRange(primary));
        lsp.addProperty("severity", toSeverity(diagnostic.severity()));
        lsp.addProperty("code", diagnostic.code().value());
        lsp.addProperty("source", "relang");
        lsp.addProperty("message", diagnostic.message());

        var data = new JsonObject();
        if (diagnostic.help() != null && !diagnostic.help().isBlank()) {
            data.addProperty("relangHelp", diagnostic.help());
        }

        var allFixes = new ArrayList<DiagnosticFix>();
        for (var fix : diagnostic.fixes()) {
            allFixes.add(new DiagnosticFix(fix.title(), fix.edits().stream()
                    .map(edit -> new DiagnosticTextEdit(utf16(lines, edit.range()), edit.newText())).toList()));
        }
        // The suggester uses Java string offsets, which are already UTF-16.
        diagnostic = new ReLangDiagnostic(diagnostic.code(), diagnostic.severity(), diagnostic.message(),
                primary, diagnostic.notes(), diagnostic.help(), diagnostic.fixes());
        allFixes.addAll(LspQuickFixSuggester.suggest(sourceText, diagnostic));
        if (!allFixes.isEmpty()) {
            data.add("relangQuickFixes", toQuickFixes(allFixes));
        }

        if (data.size() > 0) {
            lsp.add("data", data);
        }

        var related = new JsonArray();
        for (var note : diagnostic.notes()) {
            if (note.range() == null) {
                continue;
            }
            var info = new JsonObject();
            var location = new JsonObject();
            location.addProperty("uri", uri);
            location.add("range", toRange(utf16(lines, note.range())));
            info.add("location", location);
            info.addProperty("message", note.message());
            related.add(info);
        }
        if (!related.isEmpty()) {
            lsp.add("relatedInformation", related);
        }

        return lsp;
    }

    private static JsonArray toQuickFixes(Iterable<DiagnosticFix> fixes) {
        var array = new JsonArray();
        for (var fix : fixes) {
            var jsonFix = new JsonObject();
            jsonFix.addProperty("title", fix.title());
            var edits = new JsonArray();
            for (var edit : fix.edits()) {
                edits.add(toQuickFixEdit(edit));
            }
            jsonFix.add("edits", edits);
            array.add(jsonFix);
        }
        return array;
    }

    private static JsonObject toQuickFixEdit(DiagnosticTextEdit edit) {
        var jsonEdit = new JsonObject();
        jsonEdit.add("range", toRange(edit.range()));
        jsonEdit.addProperty("newText", edit.newText());
        return jsonEdit;
    }

    // ANTLR reports starts in code points. SourceRange.fromSnippet uses Java string lengths.
    private static SourceRange utf16(String[] lines, SourceRange range) {
        var line = lines[range.startLine() - 1];
        var start = line.offsetByCodePoints(0, Math.min(range.startColumn(), line.codePointCount(0, line.length())));
        var end = range.startLine() == range.endLine()
                ? Math.min(line.length(), start + range.endColumn() - range.startColumn())
                : Math.min(lines[range.endLine() - 1].length(), range.endColumn());
        return new SourceRange(range.startLine(), start, range.endLine(), end);
    }

    private static JsonObject toRange(SourceRange range) {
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
