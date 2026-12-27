package com.relang.lsp;

import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.ReLangDiagnostic;

/** No guessing declarations, inserting values or discarding arguments. */
final class LspQuickFixSuggester {
    private LspQuickFixSuggester() {}

    static boolean canRemoveExtraSemicolon(String uri, String source, ReLangDiagnostic diagnostic) {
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
        return ReLangDiagnosticsEngine.analyze(uri, corrected).isEmpty();
    }
}
