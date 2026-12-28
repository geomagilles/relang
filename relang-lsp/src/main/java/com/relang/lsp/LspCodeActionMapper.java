package com.relang.lsp;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.DiagnosticFix;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.diagnostics.ReLangDiagnostic;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class LspCodeActionMapper {
    private static final Gson GSON = new Gson();

    private LspCodeActionMapper() {}

    // A fresh identity binds an immutable URI/version/text tuple, even after close and reopen.
    record Document(String uri, String text, Integer version, String snapshot, Path root,
                    ReLangDiagnosticsEngine.Analysis analysis) {
        Document(String uri, String text, JsonElement version) {
            this(uri, text, version, null);
        }

        Document(String uri, String text, JsonElement version, Path root) {
            this(new ReLangDiagnosticsEngine.Buffer(uri, text), readInteger(version), root, Map.of());
        }

        Document(ReLangDiagnosticsEngine.Buffer source, Integer version, Path root,
                 Map<Path, ReLangDiagnosticsEngine.Buffer> buffers) {
            this(source.uri(), source.text(), version, UUID.randomUUID().toString(), root,
                    ReLangDiagnosticsEngine.inspect(source, root, buffers));
        }

        static Integer readInteger(JsonElement value) {
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return null;
            try {
                return Integer.valueOf(value.getAsString());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }

        boolean accepts(JsonElement next) {
            var incoming = readInteger(next);
            return version == null || (incoming != null && incoming > version);
        }

        JsonArray diagnostics() {
            var result = new JsonArray();
            for (var diagnostic : analysis.local()) {
                result.add(map(diagnostic));
            }
            return result;
        }

        private JsonObject map(ReLangDiagnostic diagnostic) {
            var mapped = analysis.map(diagnostic);
            var data = mapped.has("data") ? mapped.getAsJsonObject("data") : new JsonObject();
            data.addProperty("relangSnapshot", snapshot);
            if (version != null) data.addProperty("relangVersion", version);
            mapped.add("data", data);
            return mapped;
        }
    }

    static JsonArray toCodeActions(Document document, JsonObject params) {
        var result = new JsonArray();
        if (document.version() == null || !(params.get("context") instanceof JsonObject context)
                || !(context.get("diagnostics") instanceof JsonArray supplied) || supplied.isEmpty()
                || !(params.get("range") instanceof JsonObject range)) return result;
        if (context.has("only") && (!(context.get("only") instanceof JsonArray kinds)
                || !kinds.contains(new JsonPrimitive("quickfix")))) return result;
        var target = params.getAsJsonObject("textDocument");
        if (!document.uri().equals(target.get("uri").getAsString())
                || target.has("version") && !document.version().equals(Document.readInteger(target.get("version")))) {
            return result;
        }

        var diagnostics = document.analysis().local();
        var errors = diagnostics.stream().filter(d -> d.severity() == DiagnosticSeverity.ERROR).count();
        var seen = new HashSet<DiagnosticFix>();
        for (var diagnostic : diagnostics) {
            if (diagnostic.code().equals(DiagnosticCodes.SYNTAX_UNEXPECTED_TOKEN) && errors != 1) continue;
            if (diagnostic.severity() == DiagnosticSeverity.WARNING && errors != 0) continue;
            var current = document.map(diagnostic);
            if (!supplied.contains(current) || !overlaps(range, current.getAsJsonObject("range"))) continue;
            // Several writes can point at one declaration. Check its edit only once per request.
            if (diagnostic.fixes().size() == 1 && !seen.add(diagnostic.fixes().getFirst())) continue;
            var fix = LspQuickFixSuggester.suggest(document, diagnostic);
            if (fix == null) continue;

            var identifier = Map.of("uri", document.uri(), "version", document.version());
            var edits = List.of(Map.of("range", LspDiagnosticMapper.toRange(fix.utf16Range()), "newText", fix.replacement()));
            var changes = List.of(Map.of("textDocument", identifier, "edits", edits));
            result.add(GSON.toJsonTree(Map.of(
                    "title", fix.title(),
                    "kind", "quickfix",
                    "edit", Map.of("documentChanges", changes),
                    "diagnostics", List.of(current))));
        }
        return result;
    }

    private static boolean overlaps(JsonObject range, JsonObject location) {
        if (!(range.get("start") instanceof JsonObject start) || !(range.get("end") instanceof JsonObject end)) {
            return false;
        }
        try {
            var first = position(start);
            var last = position(end);
            var tokenStart = position(location.getAsJsonObject("start"));
            var tokenEnd = position(location.getAsJsonObject("end"));
            // A caret just after typing the duplicate belongs to it. Selections stay half-open.
            if (first == last) return tokenStart <= first && first <= tokenEnd;
            return first < last && first < tokenEnd && tokenStart < last;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static long position(JsonObject point) {
        var line = Document.readInteger(point.get("line"));
        var column = Document.readInteger(point.get("character"));
        if (line == null || column == null || line < 0 || column < 0) throw new IllegalArgumentException();
        return ((long) line << 32) | column;
    }
}
