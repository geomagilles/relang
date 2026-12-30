package com.relang.lsp;

import com.google.gson.JsonObject;
import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.parser.CheckedSource;
import com.relang.parser.FailureTypes;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One analysis uses the same source texts for diagnostics, navigation and edit validation. */
final class ReLangDiagnosticsEngine {

    private ReLangDiagnosticsEngine() {}

    record Buffer(String uri, String text) {
        Path path() {
            return uri.startsWith("file:") ? Path.of(URI.create(uri)).normalize()
                    : Path.of(uri).toAbsolutePath().normalize();
        }

        Path modulePath() {
            if (uri == null || !uri.endsWith(".relang")) return null;
            try {
                return path();
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }

        JsonObject location(SourceRange range) {
            var location = new JsonObject();
            location.addProperty("uri", uri);
            location.add("range", LspDiagnosticMapper.toRange(range.toUtf16(text.split("\\r?\\n", -1))));
            return location;
        }
    }

    // A session handles one request at a time and replaces the whole analysis after
    // edits to this document or an import. Share one lazy model across editor queries.
    static final class Analysis {
        private final Buffer source;
        private final List<ReLangDiagnostic> diagnostics;
        private final Graph graph;
        private FunctionInsights insights;

        Analysis(Buffer source, List<ReLangDiagnostic> diagnostics, Graph graph) {
            this.source = source;
            this.diagnostics = diagnostics;
            this.graph = graph;
        }

        Buffer source() { return source; }
        List<ReLangDiagnostic> diagnostics() { return diagnostics; }
        Graph graph() { return graph; }

        List<ReLangDiagnostic> local() {
            if (graph == null) return diagnostics;
            return diagnostics.stream().filter(d -> graph.local(d.primaryRange())).toList();
        }

        JsonObject map(ReLangDiagnostic diagnostic) {
            return graph == null ? LspDiagnosticMapper.toLspDiagnostic(source.uri(), source.text(), diagnostic)
                    : LspDiagnosticMapper.toLspDiagnostic(diagnostic, graph::location);
        }

        private FunctionInsights insights() {
            if (insights != null) return insights;
            try {
                var checked = graph != null ? graph.checked() : ReLangTypeChecker.parseAndCheck(
                        Source.newBuilder("relang", source.text(), source.uri()).build());
                if (checked != null) insights = new FunctionInsights(checked, source.text());
                return insights;
            } catch (ReLangSyntaxException | ReLangTypeCheckException | IllegalArgumentException ignored) {
                return null;
            }
        }

        JsonObject hover(int line, int column) {
            var model = insights();
            if (model == null) return null;
            var binding = bindingHover(source.text(), model.checked(), line, column);
            return binding != null ? binding : model.hover(line, column);
        }

        List<FunctionInsights.Hint> hints(JsonObject range, FunctionInsights.Settings settings) {
            if (!settings.implicitWaits() && !settings.collectionTypes()) return List.of();
            var model = insights();
            return model == null ? List.of() : model.hints(range, settings);
        }
    }

    // Merged code-point positions must first be projected to a file, then converted using that file's text.
    record Graph(String module, Map<String, Buffer> files, ModuleLinker.Locations locations, ModuleLinker.Linked linked) {
        CheckedSource checked() {
            return linked == null ? null : linked.checked();
        }

        boolean local(SourceRange range) {
            return module.equals(locations.at(range).module());
        }

        JsonObject location(SourceRange range) {
            return location(locations.at(range));
        }

        private JsonObject location(ModuleLinker.Location target) {
            return files.get(target.module()).location(target.range());
        }

        JsonObject definition(int line, int column) {
            var lines = files.get(module).text().split("\\r?\\n", -1);
            if (line < 0 || line >= lines.length || column < 0 || column >= lines[line].length()) return null;
            var target = locations.definition(module, line + 1, lines[line].codePointCount(0, column));
            return target == null ? null : location(target);
        }

        Map<String, String> sourcesWith(String corrected) {
            var sources = new HashMap<String, String>();
            files.forEach((name, file) -> sources.put(name, file.text()));
            sources.put(module, corrected);
            return sources;
        }

        boolean validates(String corrected) {
            try {
                ModuleLinker.link(module, sourcesWith(corrected), List.of());
                return true;
            } catch (IllegalArgumentException | ReLangSyntaxException | ReLangTypeCheckException failed) {
                return false;
            }
        }
    }

    private static Path sourceRoot(Path file, Path root) {
        if (root != null) {
            try {
                ModuleLaunch.name(root, file);
                return root;
            } catch (IllegalArgumentException ignored) {
                // A workspace can contain several source roots or open an external file.
            }
        }
        return file.getParent();
    }

    private static Analysis module(Buffer source, Path root, Map<Path, Buffer> buffers) throws IOException {
        var path = source.path();
        var base = sourceRoot(path, root);
        var overlays = new HashMap<Path, String>();
        buffers.forEach((key, buffer) -> overlays.put(key, buffer.text()));
        overlays.put(path, source.text());
        var bundle = ModuleBundle.load(base, path, overlays);
        var module = bundle.module();
        var files = new HashMap<String, Buffer>();
        bundle.sources().forEach((name, text) -> {
            var file = base.resolve(ModuleBundle.path(name)).normalize();
            files.put(name, name.equals(module) ? source : buffers.getOrDefault(file, new Buffer(file.toUri().toString(), text)));
        });
        try {
            var linked = ModuleLinker.link(module, bundle.sources(), List.of());
            var graph = new Graph(module, files, linked.locations(), linked);
            return new Analysis(source, linked.checked().warnings(), graph);
        } catch (ModuleLinker.LinkException failure) {
            var graph = new Graph(module, files, failure.locations(), null);
            return new Analysis(source, failure.diagnostics(), graph);
        }
    }

    static JsonObject bindingHover(String uri, String text, Path root, int line, int column) {
        return inspect(new Buffer(uri, text), root, Map.of()).hover(line, column);
    }

    private static JsonObject bindingHover(String text, CheckedSource checked, int line, int column) {
        if (checked == null) return null;
        var lines = text.split("\\r?\\n", -1);
        if (line < 0 || line >= lines.length || column < 0 || column >= lines[line].length()) return null;
        int offset = lines[line].codePointCount(0, column);
        for (var entry : checked.types().entrySet()) {
            var binding = entry.getKey();
            var name = switch (binding) {
                case ReLangParser.StatementLetContext local when local.ID() != null -> local.ID().getSymbol();
                case ReLangParser.CatchHandlerContext handler -> handler.ID().getSymbol();
                case ReLangParser.PatternBindingContext pattern -> pattern.ID().getSymbol();
                case ReLangParser.BindingContext component when component.ID() != null -> component.ID().getSymbol();
                case ReLangParser.RecordBindingContext record -> record.fields.stream()
                        .filter(token -> token.getLine() == line + 1 && token.getCharPositionInLine() <= offset
                                && offset < token.getCharPositionInLine() + token.getText().length())
                        .findFirst().orElse(null);
                case ReLangParser.ConstantContext constant -> constant.ID().getSymbol();
                case ReLangParser.ExprFieldAccessContext field when checked.executionFields().contains(field) ->
                        field.ID().getSymbol();
                default -> null;
            };
            // The linker places the root first and qualifies top-level names internally.
            if (name == null || name.getLine() - 1 != line) continue;
            var identifier = name.getText().substring(name.getText().lastIndexOf('.') + 1);
            var range = SourceRange.fromSnippet(name.getLine(), name.getCharPositionInLine(), identifier).toUtf16(lines);
            if (column < range.startColumn() || column >= range.endColumn()) continue;
            var type = entry.getValue();
            if (binding instanceof ReLangParser.RecordBindingContext) {
                if (!(type instanceof ReLangType.UserType record)) return null;
                var constructor = checked.constructors().get(record.name());
                type = constructor == null ? FailureTypes.fields(record.name()).get(identifier)
                        : constructor.params().stream().filter(field -> field.name().equals(identifier))
                                .map(ReLangTypeChecker.ParamSignature::type).findFirst().orElse(null);
                if (type == null) return null;
            }
            var contents = new JsonObject();
            contents.addProperty("kind", "plaintext");
            var owner = binding;
            while (owner instanceof ReLangParser.RecordBindingContext || owner instanceof ReLangParser.ProductBindingContext
                    || owner instanceof ReLangParser.BindingContext) {
                owner = owner.getParent();
            }
            var prefix = switch (owner) {
                case ReLangParser.ConstantContext ignored -> "const ";
                case ReLangParser.CatchHandlerContext ignored -> "catch ";
                case ReLangParser.PatternBindingContext ignored -> "match ";
                case ReLangParser.ExprFieldAccessContext ignored -> "self.";
                default -> owner.start.getText() + " ";
            };
            contents.addProperty("value", prefix + identifier + ": " + type.displayName());
            var hover = new JsonObject();
            hover.add("contents", contents);
            hover.add("range", LspDiagnosticMapper.toRange(range));
            return hover;
        }
        return null;
    }

    static List<ReLangDiagnostic> analyze(String uri, String sourceText) {
        return analyze(uri, sourceText, null);
    }

    static List<ReLangDiagnostic> analyze(String uri, String sourceText, Path root) {
        if (sourceText == null) return List.of();
        return inspect(new Buffer(uri, sourceText), root, Map.of()).local();
    }

    static Analysis inspect(Buffer source, Path root, Map<Path, Buffer> buffers) {
        var diagnostics = new ArrayList<ReLangDiagnostic>();
        var name = source.uri() == null || source.uri().isBlank() ? "<memory>" : source.uri();
        try {
            if (name.endsWith(".relang")) {
                try {
                    return module(source, root, buffers);
                } catch (IOException | IllegalArgumentException loadFailure) {
                    diagnostics.add(ReLangDiagnostic.error(DiagnosticCodes.TYPE_INVALID_DECLARATION,
                            loadFailure.getMessage(), SourceRange.point(1, 0)));
                    // Scan with a valid placeholder name even when the file name is invalid.
                    // Standalone analysis would reject every valid import and re-export.
                    if (!ModuleLinker.dependencies("document", source.text()).isEmpty()) {
                        return new Analysis(source, List.copyOf(diagnostics), null);
                    }
                }
            }
            var tree = ReLangTruffleParser.parseAntlr(Source.newBuilder("relang", source.text(), name).build());
            var checker = new ReLangTypeChecker();
            diagnostics.addAll(checker.check(tree).stream().map(TypeError::toDiagnostic).toList());
            diagnostics.addAll(checker.getWarnings());
        } catch (ReLangSyntaxException syntaxException) {
            diagnostics.addAll(syntaxException.getDiagnostics());
        } catch (Exception e) {
            var message = "Internal diagnostic failure: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            diagnostics.add(ReLangDiagnostic.error(DiagnosticCodes.INTERNAL_GENERIC, message, SourceRange.point(1, 0))
                    .withHelp("Please report this issue with the failing source snippet."));
        }
        return new Analysis(source, List.copyOf(diagnostics), null);
    }
}
