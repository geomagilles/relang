package com.relang.diagnostics;

import com.relang.parser.CheckedSource;

import java.io.OutputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;

/**
 * Renders diagnostics for CLI and REPL output.
 */
public final class CliDiagnosticRenderer {

    private CliDiagnosticRenderer() {
        // Utility class
    }

    /** The caller owns the stream. Emit once at compilation, never at resume sites. */
    public static void printWarnings(CheckedSource checked, OutputStream stream) {
        if (checked.warnings().isEmpty()) return;
        var source = checked.source();
        var err = new PrintWriter(stream, true, StandardCharsets.UTF_8);
        err.println(render(checked.warnings(), source.getName(), source.getCharacters().toString()));
    }

    public static String render(List<ReLangDiagnostic> diagnostics, String sourceName, String sourceText) {
        Objects.requireNonNull(diagnostics, "diagnostics");
        if (diagnostics.isEmpty()) {
            return "No diagnostics.";
        }

        var joiner = new StringJoiner("\n\n");
        for (var diagnostic : diagnostics) {
            joiner.add(renderSingle(diagnostic, sourceName, sourceText));
        }
        return joiner.toString();
    }

    public static String renderSingle(ReLangDiagnostic diagnostic, String sourceName, String sourceText) {
        return renderSingle(diagnostic, sourceName, sourceText, false);
    }

    /** Runtime SourceSections already count columns in UTF-16 units. */
    public static String renderUtf16(ReLangDiagnostic diagnostic, String sourceName, String sourceText) {
        return renderSingle(diagnostic, sourceName, sourceText, true);
    }

    private static String renderSingle(ReLangDiagnostic diagnostic, String sourceName, String sourceText, boolean utf16) {
        Objects.requireNonNull(diagnostic, "diagnostic");

        var lines = sourceText == null ? new String[0] : sourceText.split("\\r?\\n", -1);
        var range = utf16 ? diagnostic.primaryRange() : diagnostic.primaryRange().toUtf16(lines);
        var location = (sourceName == null || sourceName.isBlank() ? "<source>" : sourceName)
                + ":" + range.startLine() + ":" + (range.startColumn() + 1);
        var title = switch (diagnostic.severity()) {
            case ERROR -> "error";
            case WARNING -> "warning";
            case INFO -> "info";
        };

        var builder = new StringBuilder();
        builder.append(title)
                .append("[")
                .append(diagnostic.code().value())
                .append("]")
                .append(": ")
                .append(diagnostic.message())
                .append('\n');
        builder.append(" --> ").append(location);

        var frame = renderCodeFrame(range, lines);
        if (!frame.isEmpty()) {
            builder.append('\n').append(frame);
        }

        for (var note : diagnostic.notes()) {
            builder.append('\n').append("note: ").append(note.message());
            if (note.range() != null) {
                var site = utf16 ? note.range() : note.range().toUtf16(lines);
                builder.append(" at ").append(site.startLine()).append(':').append(site.startColumn() + 1);
            }
        }

        if (diagnostic.help() != null && !diagnostic.help().isBlank()) {
            builder.append('\n').append("help: ").append(diagnostic.help());
        }

        return builder.toString();
    }

    private static String renderCodeFrame(SourceRange range, String[] lines) {
        var lineIndex = range.startLine() - 1;
        if (lineIndex < 0 || lineIndex >= lines.length) {
            return "";
        }

        var lineText = lines[lineIndex];
        var startColumn = Math.min(Math.max(0, range.startColumn()), lineText.length());
        var endColumn = range.endLine() > range.startLine() ? lineText.length() : Math.min(Math.max(startColumn + 1, range.endColumn()), lineText.length());
        var pointerLength = Math.max(1, endColumn - startColumn);

        var builder = new StringBuilder();
        builder.append("  |\n");
        builder.append(range.startLine()).append(" | ").append(lineText).append('\n');
        builder.append("  | ");
        builder.append(" ".repeat(startColumn));
        builder.append("^".repeat(pointerLength));
        return builder.toString();
    }
}
