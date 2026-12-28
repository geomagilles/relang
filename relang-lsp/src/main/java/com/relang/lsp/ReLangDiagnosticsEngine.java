package com.relang.lsp;

import com.google.gson.JsonObject;
import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;

import java.util.ArrayList;
import java.util.List;

/**
 * Computes static diagnostics (syntax + type) for a ReLang document.
 */
final class ReLangDiagnosticsEngine {

    private ReLangDiagnosticsEngine() {
        // Utility class
    }

    static JsonObject bindingHover(String uri, String text, int line, int column) {
        try {
            var checked = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, uri).build());
            var lines = text.split("\\r?\\n", -1);
            for (var entry : checked.types().entrySet()) {
                if (!(entry.getKey() instanceof ReLangParser.StatementLetContext binding)) continue;
                var name = binding.ID().getSymbol();
                if (name.getLine() - 1 != line) continue;
                var range = SourceRange.fromSnippet(name.getLine(), name.getCharPositionInLine(), name.getText())
                        .toUtf16(lines);
                if (column < range.startColumn() || column >= range.endColumn()) continue;
                var contents = new JsonObject();
                contents.addProperty("kind", "plaintext");
                contents.addProperty("value", binding.start.getText() + " " + name.getText() + ": " + entry.getValue().displayName());
                var hover = new JsonObject();
                hover.add("contents", contents);
                hover.add("range", LspDiagnosticMapper.toRange(range));
                return hover;
            }
        } catch (ReLangSyntaxException | ReLangTypeCheckException ignored) {
            // Diagnostics already describe the invalid text. A stale type would mislead the user.
        }
        return null;
    }

    static List<ReLangDiagnostic> analyze(String uri, String sourceText) {
        if (sourceText == null) {
            return List.of();
        }

        try {
            var sourceName = uri == null || uri.isBlank() ? "<memory>" : uri;
            var source = Source.newBuilder("relang", sourceText, sourceName).build();

            var tree = ReLangTruffleParser.parseAntlr(source);
            var checker = new ReLangTypeChecker();
            var diagnostics = new ArrayList<>(checker.check(tree).stream().map(TypeError::toDiagnostic).toList());
            diagnostics.addAll(checker.getWarnings());
            return List.copyOf(diagnostics);
        } catch (ReLangSyntaxException syntaxException) {
            return syntaxException.getDiagnostics();
        } catch (Exception e) {
            var message = "Internal diagnostic failure: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            var diagnostic = ReLangDiagnostic.error(
                    DiagnosticCodes.INTERNAL_GENERIC,
                    message,
                    SourceRange.point(1, 0)
            ).withHelp("Please report this issue with the failing source snippet.");
            return List.of(diagnostic);
        }
    }
}
