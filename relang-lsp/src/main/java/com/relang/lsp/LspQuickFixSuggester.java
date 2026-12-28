package com.relang.lsp;

import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import com.relang.lsp.LspCodeActionMapper.Document;

/** No guessing declarations, inserting values or discarding arguments. */
final class LspQuickFixSuggester {
    private LspQuickFixSuggester() {}

    record Fix(String title, SourceRange utf16Range, String replacement) {}

    static Fix suggest(Document document, ReLangDiagnostic diagnostic) {
        var source = document.text();
        if (canRemoveExtraSemicolon(document, diagnostic)) {
            return new Fix("Remove duplicate final semicolon", diagnostic.primaryRange().toUtf16(source.split("\\n", -1)), "");
        }
        var makeMutable = diagnostic.code().equals(DiagnosticCodes.TYPE_IMMUTABLE_BINDING);
        if (!makeMutable && !diagnostic.code().equals(DiagnosticCodes.TYPE_NEVER_REASSIGNED)) return null;
        if (diagnostic.fixes().size() != 1) return null;
        var fix = diagnostic.fixes().getFirst();
        if (fix.edits().size() != 1) return null;
        var edit = fix.edits().getFirst();
        // Keep CRs so the corrected document has the same line endings as the source.
        var lines = source.split("\\n", -1);
        var range = edit.range().toUtf16(lines);
        if (!edit.newText().equals(makeMutable ? "var" : "let") || range.startLine() != range.endLine() || range.startLine() > lines.length
                || range.endColumn() - range.startColumn() != 3) return null;
        var line = lines[range.startLine() - 1];
        if (!line.startsWith(makeMutable ? "let" : "var", range.startColumn())) return null;
        lines[range.startLine() - 1] = line.substring(0, range.startColumn()) + edit.newText() + line.substring(range.endColumn());
        if (!isErrorFree(document, String.join("\n", lines))) return null;
        return new Fix(fix.title(), range, edit.newText());
    }

    static boolean canRemoveExtraSemicolon(Document document, ReLangDiagnostic diagnostic) {
        var source = document.text();
        if (!diagnostic.code().equals(DiagnosticCodes.SYNTAX_UNEXPECTED_TOKEN)) return false;
        var trimmed = source.stripTrailing();
        if (!trimmed.endsWith(";;")) return false;

        // Only the second token at EOF, never punctuation in an enclosing statement.
        var lines = trimmed.split("\\r?\\n", -1);
        var range = diagnostic.primaryRange().toUtf16(lines);
        var end = lines[lines.length - 1].length();
        if (range.startLine() != lines.length || range.endLine() != lines.length
                || range.startColumn() != end - 1 || range.endColumn() != end) return false;

        var corrected = trimmed.substring(0, trimmed.length() - 1) + source.substring(trimmed.length());
        return isErrorFree(document, corrected);
    }

    private static boolean isErrorFree(Document document, String source) {
        var graph = document.analysis().graph();
        if (graph != null) return graph.validates(source);
        return ReLangDiagnosticsEngine.analyze(document.uri(), source, document.root()).stream()
                .noneMatch(issue -> issue.severity() == DiagnosticSeverity.ERROR);
    }
}
