package com.relang.lsp;

import com.google.gson.JsonObject;
import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import com.relang.module.ModuleLaunch;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Computes static diagnostics (syntax + type) for a ReLang document.
 */
final class ReLangDiagnosticsEngine {

    private ReLangDiagnosticsEngine() {
        // Utility class
    }

    private static String moduleName(Path file, Path root) {
        if (root != null && !root.equals(file.getParent())) {
            try {
                return ModuleLaunch.name(root, file);
            } catch (IllegalArgumentException ignored) {
                // A workspace can contain several source roots or open an external file.
            }
        }
        return ModuleLaunch.name(file.getParent(), file);
    }

    private static Source source(String uri, String text, Path root, List<ReLangDiagnostic> diagnostics) {
        var name = uri == null || uri.isBlank() ? "<memory>" : uri;
        if (name.endsWith(".relang")) {
            try {
                var file = uri.startsWith("file:") ? Path.of(URI.create(uri)) : Path.of(uri).toAbsolutePath();
                name = moduleName(file, root).replace('.', '/') + ".relang";
            } catch (IllegalArgumentException invalidName) {
                // Keep parsing the document in module mode even if the filename is invalid.
                diagnostics.add(ReLangDiagnostic.error(DiagnosticCodes.TYPE_INVALID_DECLARATION,
                        invalidName.getMessage(), SourceRange.point(1, 0)));
            }
        }
        return Source.newBuilder("relang", text, name).build();
    }

    static JsonObject bindingHover(String uri, String text, Path root, int line, int column) {
        try {
            var checked = ReLangTypeChecker.parseAndCheck(source(uri, text, root, new ArrayList<>()));
            var lines = text.split("\\r?\\n", -1);
            for (var entry : checked.types().entrySet()) {
                var binding = entry.getKey();
                var name = switch (binding) {
                    case ReLangParser.StatementLetContext local -> local.ID().getSymbol();
                    case ReLangParser.ConstantContext constant -> constant.ID().getSymbol();
                    default -> null;
                };
                if (name == null) continue;
                if (name.getLine() - 1 != line) continue;
                var range = SourceRange.fromSnippet(name.getLine(), name.getCharPositionInLine(), name.getText())
                        .toUtf16(lines);
                if (column < range.startColumn() || column >= range.endColumn()) continue;
                var contents = new JsonObject();
                contents.addProperty("kind", "plaintext");
                var keyword = binding instanceof ReLangParser.ConstantContext ? "const" : binding.start.getText();
                contents.addProperty("value", keyword + " " + name.getText() + ": " + entry.getValue().displayName());
                var hover = new JsonObject();
                hover.add("contents", contents);
                hover.add("range", LspDiagnosticMapper.toRange(range));
                return hover;
            }
        } catch (ReLangSyntaxException | ReLangTypeCheckException | IllegalArgumentException ignored) {
            // Diagnostics already describe the invalid text. A stale type would mislead the user.
        }
        return null;
    }

    static List<ReLangDiagnostic> analyze(String uri, String sourceText) {
        return analyze(uri, sourceText, null);
    }

    static List<ReLangDiagnostic> analyze(String uri, String sourceText, Path root) {
        if (sourceText == null) {
            return List.of();
        }

        var diagnostics = new ArrayList<ReLangDiagnostic>();
        try {
            var tree = ReLangTruffleParser.parseAntlr(source(uri, sourceText, root, diagnostics));
            var checker = new ReLangTypeChecker();
            diagnostics.addAll(checker.check(tree).stream().map(TypeError::toDiagnostic).toList());
            diagnostics.addAll(checker.getWarnings());
        } catch (ReLangSyntaxException syntaxException) {
            diagnostics.addAll(syntaxException.getDiagnostics());
        } catch (Exception e) {
            var message = "Internal diagnostic failure: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            var diagnostic = ReLangDiagnostic.error(
                    DiagnosticCodes.INTERNAL_GENERIC,
                    message,
                    SourceRange.point(1, 0)
            ).withHelp("Please report this issue with the failing source snippet.");
            diagnostics.add(diagnostic);
        }
        return List.copyOf(diagnostics);
    }
}
