package com.relang.parser;

import com.relang.diagnostics.DiagnosticCode;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.DiagnosticFix;
import com.relang.diagnostics.DiagnosticNote;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;

import java.util.List;
import java.util.Objects;

/**
 * A single type error found during static analysis.
 */
public record TypeError(
        String code,
        int line,
        int column,
        String message,
        String sourceSnippet,
        String help,
        List<DiagnosticNote> notes,
        String expected,
        String actual,
        List<DiagnosticFix> fixes
) {
    public TypeError(String code, int line, int column, String message, String sourceSnippet, String help,
                     List<DiagnosticNote> notes, String expected, String actual) {
        this(code, line, column, message, sourceSnippet, help, notes, expected, actual, List.of());
    }

    public TypeError(String code, int line, int column, String message, String sourceSnippet, String help,
                     List<DiagnosticNote> notes) {
        this(code, line, column, message, sourceSnippet, help, notes, null, null);
    }

    public TypeError {
        code = Objects.requireNonNullElse(code, DiagnosticCodes.TYPE_GENERIC.value());
        message = Objects.requireNonNull(message, "message");
        fixes = List.copyOf(fixes);
        notes = List.copyOf(Objects.requireNonNullElse(notes, List.of()));
    }

    public TypeError(int line, int column, String message, String sourceSnippet) {
        this(DiagnosticCodes.TYPE_GENERIC.value(), line, column, message, sourceSnippet, null, List.of());
    }

    public TypeError(DiagnosticCode code, int line, int column, String message, String sourceSnippet) {
        this(code.value(), line, column, message, sourceSnippet, null, List.of());
    }

    public TypeError(DiagnosticCode code, int line, int column, String message, String sourceSnippet, String help) {
        this(code.value(), line, column, message, sourceSnippet, help, List.of());
    }

    public TypeError(
            DiagnosticCode code,
            int line,
            int column,
            String message,
            String sourceSnippet,
            String help,
            List<DiagnosticNote> notes
    ) {
        this(code.value(), line, column, message, sourceSnippet, help, notes);
    }

    public ReLangDiagnostic toDiagnostic() {
        var diagnosticCode = DiagnosticCodes.find(code).orElse(DiagnosticCodes.TYPE_GENERIC);
        return new ReLangDiagnostic(diagnosticCode, DiagnosticSeverity.ERROR, message,
                SourceRange.fromSnippet(line, column, sourceSnippet), notes, help, fixes, expected, actual);
    }

    public String format() {
        return "TypeError[" + code + "] at line " + line + ", column " + column + ": " + message;
    }
}
