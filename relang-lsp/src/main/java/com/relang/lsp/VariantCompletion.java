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
        var marker = marker(analysis);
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
        int end = tokens.get(i).getStopIndex() + 1 - marker.length();
        var path = new ArrayList<String>();
        while (i > 0 && tokens.get(i - 1).getText().equals(".")) {
            if (i < 2 || tokens.get(i - 2).getType() != ReLangLexer.ID) return List.of();
            i -= 2;
            path.addFirst(tokens.get(i).getText());
        }
        // Safe navigation selects a member of a value, never a module namespace.
        if (i > 0 && tokens.get(i - 1).getText().equals("?.")) return List.of();
        var head = tokens.get(i).getStartIndex();
        var names = visible(analysis, probe, path, head);
        if (names == null) {
            // Alias targets and field types participate in declaration resolution. Replace
            // only the unfinished reference in a private copy, retaining its lookup path.
            boolean alias = i >= 3 && tokens.get(i - 3).getText().equals("type")
                    && tokens.get(i - 1).getText().equals("=");
            boolean field = i >= 2 && tokens.get(i - 1).getText().equals(":");
            boolean nested = i > 0 && switch (tokens.get(i - 1).getText()) {
                case "|", "&", "[", "(", "*", "!" -> true;
                case "<" -> i >= 2 && tokens.get(i - 2).getText().equals("Awaitable");
                default -> false;
            };
            if (!alias && !field && !nested) return List.of();
            var suffix = text.substring(text.offsetByCodePoints(0, end));
            var repaired = text.substring(0, text.offsetByCodePoints(0, head)) + "Int" + suffix;
            names = visible(analysis, repaired, path, head);
            if (names == null && nested && suffix.isBlank()) {
                var previous = tokens.get(i - 1).getText();
                if (previous.equals("<")) names = visible(analysis, repaired + ", *Int>", path, head);
                if (previous.equals("*")) names = visible(analysis, repaired + ">", path, head);
            }
            if (names == null && (field || nested) && suffix.isBlank()) names = visible(analysis, repaired + "}", path, head);
            if (names == null) return List.of();
        }
        names.remove(marker);
        return names.entrySet().stream().filter(entry -> entry.getKey().startsWith(prefix))
                .map(entry -> new Item(entry.getKey(), 4, "Constructor of " + entry.getValue())).toList();
    }

    // A real variant can be named _cursor, even in an imported module. Never resolve
    // an unfinished alias to that variant or filter the user's own declaration.
    private static String marker(Analysis analysis) {
        String marker = "_cursor";
        while (analysis.source().text().contains(marker)) marker += marker;
        if (analysis.graph() != null) {
            for (var file : analysis.graph().files().values()) {
                while (file.text().contains(marker)) marker += marker;
            }
        }
        return marker;
    }

    private static TreeMap<String, String> visible(Analysis analysis, String probe, List<String> path, int head) {
        var source = analysis.source();
        var names = new TreeMap<String, String>();
        try {
            var graph = analysis.graph();
            if (graph != null) {
                var scope = graph.linked() == null
                        ? ModuleLinker.completion(graph.module(), graph.sourcesWith(probe), List.of())
                        : graph.linked().completion();
                if (!path.isEmpty() && scope.shadowed(head)) return names;
                for (var entry : scope.visibleSymbols(String.join(".", path)).entrySet()) {
                    var recordType = scope.recordConstructor(entry.getValue());
                    if (recordType != null) names.put(entry.getKey(), recordType);
                }
            } else if (path.isEmpty() && source.modulePath() == null) {
                names.putAll(ReLangTypeChecker.recordConstructors(Source.newBuilder("relang", probe, source.uri()).build()));
            }
        } catch (IllegalArgumentException | ReLangSyntaxException | ReLangTypeCheckException invalid) {
            return null;
        }
        return names;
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
