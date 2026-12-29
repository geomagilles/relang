package com.relang.lsp;

import com.oracle.truffle.api.source.Source;
import com.relang.lsp.ReLangDiagnosticsEngine.Analysis;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangLexer;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.antlr.v4.runtime.CharStreams;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** Complete a constructor name only. The caller chooses its arguments. */
final class VariantCompletion {
    private VariantCompletion() {}

    record Item(String label, int kind, String detail) {}

    static List<Item> at(Analysis analysis, int line, int column) {
        var source = analysis.source();
        var text = source.text();
        int caret = offset(text, line, column);
        if (caret < 0) return List.of();

        // Insert an identifier at the caret so a trailing dot is parseable. Locate it by
        // position, not spelling, since the user's identifiers can contain the same text.
        var marker = "_cursor";
        var probe = text.substring(0, caret) + marker + text.substring(caret);
        var offset = text.codePointCount(0, caret);
        var lexer = new ReLangLexer(CharStreams.fromString(probe));
        lexer.module = source.modulePath() != null;
        lexer.removeErrorListeners();
        var tokens = lexer.getAllTokens();
        int i = 0;
        while (i < tokens.size() && tokens.get(i).getStopIndex() < offset) i++;
        if (i == tokens.size() || tokens.get(i).getType() != ReLangLexer.ID
                || tokens.get(i).getStartIndex() > offset) return List.of();
        var prefix = tokens.get(i).getText().substring(0, offset - tokens.get(i).getStartIndex());
        // Preserve the actual spelling of existing declarations, including type aliases.
        if (tokens.get(i).getText().length() > marker.length()) probe = text;
        var path = new ArrayList<String>();
        while (i > 0 && tokens.get(i - 1).getText().equals(".")) {
            if (i < 2 || tokens.get(i - 2).getType() != ReLangLexer.ID) return List.of();
            i -= 2;
            path.addFirst(tokens.get(i).getText());
        }
        var names = new TreeMap<String, String>();
        try {
            var graph = analysis.graph();
            if (graph != null) {
                var scope = graph.linked() == null
                        ? ModuleLinker.completion(graph.module(), graph.sourcesWith(probe), List.of())
                        : graph.linked().completion();
                if (!path.isEmpty() && scope.shadowed(tokens.get(i).getStartIndex())) return List.of();
                for (var entry : scope.visibleSymbols(String.join(".", path)).entrySet()) {
                    var family = scope.sealedParent(entry.getValue());
                    if (family != null) names.put(entry.getKey(), family);
                }
            } else if (path.isEmpty() && source.modulePath() == null) {
                names.putAll(ReLangTypeChecker.variantParents(Source.newBuilder("relang", probe, source.uri()).build()));
            }
        } catch (IllegalArgumentException | ReLangSyntaxException | ReLangTypeCheckException invalid) {
            return List.of();
        }
        if (!probe.equals(text) && !text.contains(marker) && (analysis.graph() == null ||
                analysis.graph().files().values().stream().noneMatch(file -> file.text().contains(marker)))) {
            names.remove(marker);
        }
        return names.entrySet().stream().filter(entry -> entry.getKey().startsWith(prefix))
                .map(entry -> new Item(entry.getKey(), 4, "Variant of " + entry.getValue())).toList();
    }

    private static int offset(String text, int line, int column) {
        if (line < 0 || column < 0) return -1;
        int start = 0;
        for (int i = 0; i < line; i++) {
            start = text.indexOf('\n', start) + 1;
            if (start == 0) return -1;
        }
        int end = text.indexOf('\n', start);
        if (end < 0) end = text.length();
        if (end > start && text.charAt(end - 1) == '\r') end--;
        if (column > end - start) return -1;
        int pos = start + column;
        if (pos < end && Character.isLowSurrogate(text.charAt(pos))) return -1;
        return pos;
    }
}
