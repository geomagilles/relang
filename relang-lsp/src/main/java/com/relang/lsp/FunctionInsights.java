package com.relang.lsp;

import com.google.gson.JsonObject;
import com.relang.diagnostics.SourceRange;
import com.relang.lsp.LspCodeActionMapper.Document;
import com.relang.parser.CheckedSource;
import com.relang.parser.FunctionEffects;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangType;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.misc.Interval;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** One checked script or linked module graph per document snapshot. */
final class FunctionInsights {
    private final CheckedSource checked;
    private final FunctionEffects effects;
    private final String[] lines;

    FunctionInsights(CheckedSource checked, String text) {
        this.checked = checked;
        effects = FunctionEffects.analyze(checked);
        lines = text.split("\\r?\\n", -1);
    }

    CheckedSource checked() { return checked; }

    record Settings(boolean implicitWaits, boolean collectionTypes) {
        static Settings read(JsonObject settings) {
            var hints = settings != null && settings.get("relang") instanceof JsonObject relang
                    && relang.get("inlayHints") instanceof JsonObject options ? options : new JsonObject();
            return new Settings(enabled(hints, "implicitWaits"), enabled(hints, "collectionTypes"));
        }

        private static boolean enabled(JsonObject options, String key) {
            var value = options.get(key);
            return value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()
                    || value.getAsBoolean();
        }
    }

    record Position(int line, int character) implements Comparable<Position> {
        static Position read(JsonObject range, String key) {
            if (!(range.get(key) instanceof JsonObject point)) return null;
            var line = Document.readInteger(point.get("line"));
            var character = Document.readInteger(point.get("character"));
            return line == null || line < 0 || character == null || character < 0 ? null : new Position(line, character);
        }

        @Override public int compareTo(Position other) {
            return line == other.line ? Integer.compare(character, other.character) : Integer.compare(line, other.line);
        }
    }

    record Hint(Position position, String label, boolean paddingRight) {}

    List<Hint> hints(JsonObject range, Settings settings) {
        var start = Position.read(range, "start");
        var end = Position.read(range, "end");
        if (start == null || end == null || start.compareTo(end) >= 0) return List.of();
        var result = new ArrayList<Hint>();
        for (var entry : checked.types().entrySet()) {
            var node = entry.getKey();
            // The linker places the active module first. Other modules use later lines.
            if (node.start.getLine() > lines.length || node.stop.getLine() <= start.line()
                    || node.start.getLine() > end.line() + 1) continue;
            if (node instanceof ReLangParser.ExprCallContext call) {
                if (settings.implicitWaits() && effects.call(call).maySuspend()) {
                    result.add(new Hint(position(call.start, false), "may suspend", true));
                }
                if (settings.collectionTypes() && collection(entry.getValue())) {
                    result.add(new Hint(position(call.stop, true), ": " + entry.getValue().displayName(), false));
                }
            } else if (settings.collectionTypes() && node instanceof ReLangParser.StatementLetContext local
                    && local.ID() != null && local.typeRef() == null && !(local.expr() instanceof ReLangParser.ExprCallContext)
                    && collection(entry.getValue())) {
                result.add(new Hint(position(local.ID().getSymbol(), true), ": " + entry.getValue().displayName(), false));
            }
        }
        // The last call's type sits at EOF. No later range can include that position.
        boolean throughEof = end.line() == lines.length - 1 && end.character() == lines[end.line()].length();
        result.removeIf(hint -> hint.position().compareTo(start) < 0 || hint.position().compareTo(end) > 0
                || !throughEof && hint.position().equals(end));
        result.sort(Comparator.comparing(Hint::position));
        return result;
    }

    private static boolean collection(ReLangType type) {
        return switch (type) {
            case ReLangType.ListType ignored -> true;
            case ReLangType.MapType ignored -> true;
            case ReLangType.OptionalType optional -> collection(optional.inner());
            case ReLangType.UnionType union -> union.alternatives().stream().anyMatch(FunctionInsights::collection);
            default -> false;
        };
    }

    private Position position(Token token, boolean after) {
        var line = lines[token.getLine() - 1];
        int offset = line.offsetByCodePoints(0, token.getCharPositionInLine());
        return new Position(token.getLine() - 1, offset + (after ? token.getText().length() : 0));
    }

    JsonObject hover(int line, int column) {
        if (line < 0 || line >= lines.length || column < 0 || column >= lines[line].length()) return null;
        for (var signature : checked.functions().values()) {
            var range = signature.declarationRange();
            if (range == null || range.startLine() != line + 1) continue;
            range = range.toUtf16(lines);
            if (contains(range, column)) {
                return describe(range, signature.returnType(), effects.function(signature.name()));
            }
        }
        for (var call : checked.callSignatures().keySet()) {
            var name = call.ID().getSymbol();
            if (name.getLine() != line + 1) continue;
            // Keep the original alias or namespace width even after internal qualification.
            var spelling = checked.tree().start.getInputStream().getText(Interval.of(name.getStartIndex(), name.getStopIndex()));
            var range = SourceRange.fromSnippet(name.getLine(), name.getCharPositionInLine(), spelling).toUtf16(lines);
            if (range.startLine() == range.endLine() && contains(range, column)) {
                return describe(range, checked.typeOf(call), effects.call(call));
            }
        }
        return null;
    }

    private static boolean contains(SourceRange range, int column) {
        return column >= range.startColumn() && column < range.endColumn();
    }

    private JsonObject describe(SourceRange range, ReLangType result, FunctionEffects.Summary summary) {
        if (summary == null) return null;
        var name = lines[range.startLine() - 1].substring(range.startColumn(), range.endColumn());
        var text = name + " → " + result.displayName() + "\n";
        if (!summary.proven()) {
            text += "Effects unproven";
        } else {
            text += summary.maySuspend() ? "may suspend" : "does not suspend";
            text += summary.pure() ? ", pure" : ", impure";
            if (summary.conditionalSnapshotRead()) text += ", may read the current snapshot conditionally";
            else if (summary.readsSnapshot()) text += ", reads the current snapshot";
        }
        var contents = new JsonObject();
        contents.addProperty("kind", "plaintext");
        contents.addProperty("value", text);
        var hover = new JsonObject();
        hover.add("contents", contents);
        hover.add("range", LspDiagnosticMapper.toRange(range));
        return hover;
    }
}
