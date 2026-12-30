package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.CliDiagnosticRenderer;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.DiagnosticNote;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import org.antlr.v4.runtime.BailErrorStrategy;
import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonToken;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.ListTokenSource;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.TokenSource;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.antlr.v4.runtime.misc.Interval;
import org.antlr.v4.runtime.misc.Pair;
import org.antlr.v4.runtime.misc.ParseCancellationException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/** Resolve each file independently, then infer signatures over the bound declaration trees. */
public final class ModuleLinker {
    public record Location(String module, SourceRange range) {}

    /** One coordinate space for the checker, with original line endings and no generated source. */
    public static final class Locations {
        private record Start(int line, int utf16Offset) {}
        private final Map<String, Start> starts = new LinkedHashMap<>();
        private final TreeMap<Integer, String> modules = new TreeMap<>();
        private final Map<String, String> sources;
        private final Map<SourceRange, SourceRange> definitions = new LinkedHashMap<>();

        private Locations(String root, Map<String, String> sources) {
            if (!sources.containsKey(root)) throw new IllegalArgumentException("Missing root module " + root);
            this.sources = Map.copyOf(sources);
            var names = new ArrayList<>(sources.keySet());
            names.remove(root);
            names.sort(String::compareTo);
            names.addFirst(root);
            int line = 1;
            int utf16Offset = 0;
            for (var name : names) {
                ModuleSource.validateName(name);
                starts.put(name, new Start(line, utf16Offset));
                utf16Offset += sources.get(name).length() + 1;
                modules.put(line, name);
                line += Math.toIntExact(sources.get(name).chars().filter(c -> c == '\n').count()) + 1;
            }
        }

        public int firstLine(String module) { return starts.get(module).line(); }
        public int firstOffset(String module) { return starts.get(module).utf16Offset(); }
        public String module(int line) { return modules.floorEntry(line).getValue(); }

        public Location at(SourceRange range) {
            var name = module(range.startLine());
            int offset = firstLine(name) - 1;
            return new Location(name, new SourceRange(range.startLine() - offset, range.startColumn(),
                    range.endLine() - offset, range.endColumn()));
        }

        public Location definition(String module, int line, int column) {
            if (!starts.containsKey(module) || line < 1 || column < 0) return null;
            int global = firstLine(module) + line - 1;
            if (global < 1 || !module(global).equals(module)) return null;
            for (var entry : definitions.entrySet()) {
                var range = entry.getKey();
                boolean startsBefore = range.startLine() < global
                        || range.startLine() == global && range.startColumn() <= column;
                boolean endsAfter = range.endLine() > global
                        || range.endLine() == global && range.endColumn() > column;
                if (startsBefore && endsAfter) {
                    return at(entry.getValue());
                }
            }
            return null;
        }

        public String render(ReLangDiagnostic diagnostic) {
            var primary = at(diagnostic.primaryRange());
            var notes = new ArrayList<DiagnosticNote>();
            for (var note : diagnostic.notes()) {
                if (note.range() == null) {
                    notes.add(note);
                    continue;
                }
                var target = at(note.range());
                var range = target.range().toUtf16(sources.get(target.module()).split("\\r?\\n", -1));
                notes.add(new DiagnosticNote(note.message() + " at " + path(target.module()) + ":"
                        + range.startLine() + ":" + (range.startColumn() + 1), null));
            }
            var local = new ReLangDiagnostic(diagnostic.code(), diagnostic.severity(), diagnostic.message(),
                    primary.range(), notes, diagnostic.help(), List.of(), diagnostic.expected(), diagnostic.actual());
            return CliDiagnosticRenderer.renderSingle(local, path(primary.module()), sources.get(primary.module()));
        }
    }

    public static Locations locations(String root, Map<String, String> sources) {
        return new Locations(root, sources);
    }

    public static final class LinkException extends IllegalArgumentException {
        private final Locations locations;
        private final List<ReLangDiagnostic> diagnostics;

        private LinkException(Locations locations, List<ReLangDiagnostic> diagnostics) {
            super(diagnostics.stream().map(locations::render).collect(Collectors.joining("\n\n")));
            this.locations = locations;
            this.diagnostics = List.copyOf(diagnostics);
        }

        public Locations locations() { return locations; }
        public List<ReLangDiagnostic> diagnostics() { return diagnostics; }
    }

    /** Snapshot namespace edges without retaining parser units or enumerating all import paths. */
    public record Scope(Map<String, String> names, Map<String, String> namespaces) {}

    public record Linked(CheckedSource checked, Locations locations, Map<String, String> entries,
                         Completion completion) {
        public String entry(String function) {
            var name = entries.get(function);
            if (name == null) throw new IllegalArgumentException("Unknown or private entry function '" + function + "'");
            return name;
        }

        public String symbol(String name) { return completion.symbol(name); }
        public Map<String, String> symbols() { return completion.symbols(); }
        public String nominalName(String canonical) { return completion.nominalName(canonical); }
        public String sealedParent(String canonical) { return completion.sealedParent(canonical); }
        public Map<String, String> visibleSymbols(String namespace) { return completion.visibleSymbols(namespace); }
    }

    /** Declaration metadata only. A successful lookup does not imply a runnable program. */
    public record Completion(String root, Map<String, String> symbols, Map<String, Scope> scopes,
                             Map<String, String> aliases, Map<String, String> parents, Set<Integer> shadowed) {
        public String symbol(String name) { return symbols.get(name); }

        /** Offset of the namespace head in the root file, in Unicode code points. */
        public boolean shadowed(int codePointOffset) { return shadowed.contains(codePointOffset); }

        public String nominalName(String canonical) { return aliases.getOrDefault(canonical, canonical); }

        public String sealedParent(String canonical) { return parents.get(nominalName(canonical)); }

        /** Simple names available in the root ("") or under a possibly nested namespace alias. */
        public Map<String, String> visibleSymbols(String namespace) {
            var scope = scopes.get(root);
            if (!namespace.isEmpty()) {
                for (var part : namespace.split("\\.", -1)) {
                    var module = scope.namespaces().get(part);
                    if (module == null) return Map.of();
                    scope = scopes.get(module);
                }
            }
            return scope.names();
        }
    }

    private static String path(String name) { return name.replace('.', '/') + ".relang"; }

    /** Parse only directive headers to discover files before namespace-qualified calls can be parsed. */
    public static List<String> dependencies(String module, String source) {
        ModuleSource.validateName(module);
        return headers(source, 1).stream().map(d -> d.modulePath().getText()).distinct().toList();
    }

    private static List<ReLangParser.DirectiveContext> headers(String source, int firstLine) {
        var lexer = new ReLangLexer(CharStreams.fromString(source));
        lexer.module = true;
        lexer.setLine(firstLine);
        lexer.removeErrorListeners();
        var input = new CommonTokenStream(lexer);
        var parser = new ReLangParser(input);
        parser.removeErrorListeners();
        parser.setErrorHandler(new BailErrorStrategy());
        var result = new ArrayList<ReLangParser.DirectiveContext>();
        while (input.LA(1) != Token.EOF) {
            if (input.LA(1) == ReLangParser.IMPORT || input.LA(1) == ReLangParser.EXPORT) {
                try {
                    result.add(parser.directive());
                } catch (ParseCancellationException ignored) {
                    // The full parse below supplies the diagnostic with the original file and position.
                    break;
                }
            } else input.consume();
        }
        return result;
    }

    private final Locations locations;
    private final CharStream text;
    private final Source source;
    private final Map<String, Unit> units = new LinkedHashMap<>();
    private Unit completionRoot;
    private final Map<String, Unit> sealedOwners = new HashMap<>();
    private final Map<String, String> parents = new HashMap<>();
    private final Map<String, Set<String>> sealedGroups = new HashMap<>();
    private final Set<String> resolving = new HashSet<>();
    private final Set<String> builtins;
    private final Map<String, Integer> codePointOffsets = new HashMap<>();

    private ModuleLinker(String root, Map<String, String> sources, List<FunctionSignature> builtins) {
        this.locations = locations(root, sources);
        this.builtins = ReLangTypeChecker.builtinNames(builtins);
        var merged = new StringBuilder();
        int offset = 0;
        for (var name : locations.starts.keySet()) {
            var file = sources.get(name);
            codePointOffsets.put(name, offset);
            offset += file.codePointCount(0, file.length()) + 1;
            if (!name.equals(root)) merged.append('\n');
            merged.append(file);
        }
        text = CharStreams.fromString(merged.toString());
        source = Source.newBuilder("relang", merged.toString(), path(root)).build();
    }

    /** Check a saved operator against the original syntax, including namespace
     * calls and interpolations. The named file is the root here, so offsets are local. */
    public static boolean strictOperatorAt(Map<String, String> files, String path, int point, String operator) {
        try {
            if (!path.endsWith(".relang")) {
                var source = Source.newBuilder("relang", files.get(path), path).build();
                return strictOperatorAt(ReLangTruffleParser.parseAntlr(source), null, point, operator);
            }
            var sources = new HashMap<String, String>();
            files.forEach((file, text) -> sources.put(moduleName(file), text));
            var root = moduleName(path);
            var unit = new ModuleLinker(root, sources, List.of()).resolve(root);
            return strictOperatorAt(unit.tree, unit, point, operator);
        } catch (ReLangSyntaxException | ReLangTypeCheckException invalid) {
            return false;
        }
    }

    private static String moduleName(String file) {
        if (!file.endsWith(".relang")) throw new IllegalArgumentException("Invalid module path");
        return file.substring(0, file.length() - ".relang".length()).replace('/', '.');
    }

    private static boolean strictOperatorAt(ParserRuleContext tree, Unit unit, int point, String operator) {
        if (tree.start.getStartIndex() > point || tree.stop.getStopIndex() < point) return false;
        var token = switch (tree) {
            case ReLangParser.ExprIndexContext access -> access.op;
            case ReLangParser.ExprCastContext cast -> cast.op;
            default -> null;
        };
        if (token != null && token.getStartIndex() == point) return token.getText().equals(operator);
        if (tree instanceof ReLangParser.ExprStringContext string) {
            for (var part : Literals.string(string, unit)) {
                if (part instanceof Literals.Embedded expr
                        && strictOperatorAt(expr.expression(), unit, point, operator)) return true;
            }
        }
        for (int i = 0; i < tree.getChildCount(); i++) {
            if (tree.getChild(i) instanceof ParserRuleContext child
                    && strictOperatorAt(child, unit, point, operator)) return true;
        }
        return false;
    }

    public static Linked link(String root, Map<String, String> sources, List<FunctionSignature> builtins) {
        var linker = new ModuleLinker(root, sources, builtins);
        return linker.linkTree(root, tree -> {
            var checker = new ReLangTypeChecker();
            var checked = checker.checkTree(linker.source, tree, builtins, linker);
            var main = linker.units.get(root);
            var entries = new LinkedHashMap<String, String>();
            main.exports.forEach((name, symbol) -> {
                if (symbol.namespace == null && checked.functions().containsKey(symbol.name)) entries.put(name, symbol.name);
            });
            return new Linked(checked, linker.locations, Map.copyOf(entries), linker.snapshot(main, checker));
        });
    }

    /** Resolve imports and types even when an expression is only partially entered. */
    public static Completion completion(String root, Map<String, String> sources, List<FunctionSignature> builtins) {
        var linker = new ModuleLinker(root, sources, builtins);
        return linker.linkTree(root, tree -> {
            var checker = new ReLangTypeChecker();
            // The editor may be completing the last alias of a re-exported family.
            linker.completionRoot = linker.units.get(root);
            checker.checkTypeDeclarations(linker.source, tree, linker);
            return linker.snapshot(linker.units.get(root), checker);
        });
    }

    private Completion snapshot(Unit main, ReLangTypeChecker checker) {
        var symbols = new LinkedHashMap<String, String>();
        main.visible.forEach((name, symbol) -> {
            if (symbol.namespace == null) symbols.put(name, symbol.name);
        });
        var scopes = new LinkedHashMap<String, Scope>();
        units.forEach((module, unit) -> {
            var names = new LinkedHashMap<String, String>();
            var namespaces = new LinkedHashMap<String, String>();
            (unit == main ? unit.visible : unit.exports).forEach((alias, symbol) -> {
                if (symbol.namespace != null) namespaces.put(alias, symbol.namespace.name);
                else if (!alias.contains(".")) names.put(alias, symbol.name);
            });
            scopes.put(module, new Scope(Map.copyOf(names), Map.copyOf(namespaces)));
        });
        return new Completion(main.name, Map.copyOf(symbols), Map.copyOf(scopes), checker.nominalAliases(),
                Map.copyOf(parents), Set.copyOf(main.shadowed));
    }

    private <T> T linkTree(String root, Function<ReLangParser.SourceContext, T> action) {
        try {
            var main = resolve(root);
            if (units.size() != locations.sources.size()) {
                throw new IllegalArgumentException("Bundle contains unreachable modules");
            }
            var tree = new ReLangParser.SourceContext(null, -1);
            tree.module = true;
            tree.start = main.tree.start;
            for (var name : locations.starts.keySet()) {
                var file = units.get(name).tree;
                for (var child : file.children) {
                    if (child instanceof ParserRuleContext declaration && !(child instanceof ReLangParser.DirectiveContext)) {
                        tree.addChild(declaration);
                        declaration.setParent(tree);
                    }
                }
                tree.stop = file.stop;
            }
            tree.addChild(units.get(locations.modules.lastEntry().getValue()).tree.EOF());
            return action.apply(tree);
        } catch (ReLangSyntaxException e) {
            throw new LinkException(locations, e.getDiagnostics());
        } catch (ReLangTypeCheckException e) {
            throw new LinkException(locations, e.getDiagnostics());
        }
    }

    private Unit resolve(String name) {
        if (units.containsKey(name)) return units.get(name);
        resolving.add(name);
        var unit = new Unit(name);
        var body = locations.sources.get(name);
        for (var directive : headers(body, unit.firstLine)) {
            var path = directive.modulePath();
            var dependency = path.getText();
            if (resolving.contains(dependency)) throw error(path.start, "Cyclic module dependency '" + dependency + "'");
            if (!locations.sources.containsKey(dependency)) throw error(path.start, "Missing module '" + dependency + "'");
            unit.include(directive, resolve(dependency));
        }
        var file = Source.newBuilder("relang", body, path(name)).build();
        unit.tree = ReLangTruffleParser.parseAntlr(file, unit);
        // A lexical value takes precedence over a namespace, including in an interpolation.
        // Reparse only a file where a folded namespace access was actually a local field access.
        if (unit.visible.values().stream().anyMatch(symbol -> symbol.namespace != null)) {
            unit.visit(unit.tree);
            ReLangTypeChecker.findShadowedNamespaces(unit.tree, unit);
            if (!unit.shadowed.isEmpty()) {
                unit.tree = ReLangTruffleParser.parseAntlr(file, unit);
                unit.visit(unit.tree);
            }
        }
        unit.declare();
        resolving.remove(name);
        units.put(name, unit);
        return unit;
    }

    /** Build the groups only after transparent aliases have resolved across the linked closure. */
    void bindSealedParents(UnaryOperator<String> nominalName) {
        units.values().forEach(unit -> unit.bindSealedParents(nominalName));
        for (var unit : units.values()) {
            if (unit != completionRoot) unit.checkReexports(nominalName);
        }
    }

    Unit unit(Token token) { return units.get(locations.module(token.getLine())); }

    private static SourceRange range(Token token) {
        return SourceRange.fromSnippet(token.getLine(), token.getCharPositionInLine(), token.getText());
    }

    private LinkException error(Token token, String message) {
        return new LinkException(locations, List.of(ReLangDiagnostic.error(
                DiagnosticCodes.TYPE_INVALID_DECLARATION, message, range(token))));
    }

    private record Symbol(String name, SourceRange declaration, Unit namespace) {}

    /** Only run for references, never labels, record fields or locally bound identifiers. */
    void bind(Token token) {
        var symbol = unit(token).visible.get(token.getText());
        if (symbol == null && token.getText().contains(".")) {
            throw error(token, "Unknown or private namespace member '" + token.getText() + "'");
        }
        if (symbol == null) return;
        if (symbol.namespace != null) throw error(token, "Expected a member of namespace '" + token.getText() + "'");
        var spelling = text.getText(Interval.of(token.getStartIndex(), token.getStopIndex()));
        locations.definitions.put(SourceRange.fromSnippet(token.getLine(), token.getCharPositionInLine(), spelling),
                symbol.declaration);
        ((CommonToken) token).setText(symbol.name);
    }

    final class Unit extends ReLangBaseVisitor<Void> {
        private final String name;
        final int firstLine;
        private final Map<String, Symbol> visible = new LinkedHashMap<>();
        private final Map<String, Symbol> exports = new LinkedHashMap<>();
        private ReLangParser.SourceContext tree;
        private final Map<String, Token> reexports = new LinkedHashMap<>();
        final Set<Integer> shadowed = new HashSet<>();

        private Unit(String name) {
            this.name = name;
            firstLine = locations.firstLine(name);
        }

        // A folded path is a reference. It cannot be used as a parameter, label or declared name.
        @Override public Void visitTerminal(TerminalNode node) {
            var token = node.getSymbol();
            if (token.getType() == ReLangParser.ID && token.getText().contains(".")) {
                switch (node.getParent()) {
                    case ReLangParser.TypeRefAtomContext ignored -> {}
                    case ReLangParser.ExprCallContext ignored -> {}
                    case ReLangParser.ExprTrailingLambdaContext ignored -> {}
                    case ReLangParser.RecordBindingContext binding when binding.name == token -> {}
                    case ReLangParser.ExprReceiveContext ignored -> {}
                    case ReLangParser.ExprIdContext ignored -> {}
                    case ReLangParser.AssignmentContext ignored -> {}
                    default -> {
                        var original = new CommonToken(token);
                        original.setText(text.getText(Interval.of(token.getStartIndex(), token.getStopIndex())));
                        throw error(original, "Expected an unqualified identifier");
                    }
                }
            }
            return null;
        }

        private void add(String alias, Symbol symbol, Token token, boolean exported) {
            if (builtins.contains(alias) || visible.putIfAbsent(alias, symbol) != null) {
                throw error(token, "Ambiguous or duplicate module binding '" + alias + "'");
            }
            if (exported) exports.put(alias, symbol);
        }

        private void includeName(String alias, Symbol symbol, Token token, boolean exported) {
            if (!(ReLangType.intrinsic(alias) instanceof ReLangType.UnknownType)) {
                throw error(token, "Import conflicts with built-in type '" + alias + "'");
            }
            add(alias, symbol, token, exported);
            if (exported && symbol.namespace == null) reexports.put(symbol.name, token);
        }

        // Check the final set, since a module may expose one group under aliases on separate lines.
        private void checkReexports(UnaryOperator<String> nominalName) {
            var exported = reexports.keySet().stream().map(nominalName).collect(Collectors.toSet());
            var checked = new HashSet<String>();
            var visited = new HashSet<Unit>();
            reexports.forEach((name, token) -> {
                var target = nominalName.apply(name);
                var family = parents.getOrDefault(target, target);
                var group = sealedGroups.get(family);
                // The checker validates local families, including their private aliases.
                if (group == null || sealedOwners.get(family) == this || !checked.add(family)) return;
                if (!exported.containsAll(group) && visited.isEmpty()) {
                    // Namespace exports also make all their public members reachable.
                    collectExportedNames(nominalName, exported, visited);
                }
                if (!exported.containsAll(group)) {
                    throw error(token, "Re-export the complete sealed group containing '" + name
                            + "' or keep the alias private");
                }
            });
        }

        private void collectExportedNames(UnaryOperator<String> nominalName, Set<String> names, Set<Unit> visited) {
            if (!visited.add(this)) return;
            for (var symbol : exports.values()) {
                if (symbol.namespace == null) names.add(nominalName.apply(symbol.name));
                else symbol.namespace.collectExportedNames(nominalName, names, visited);
            }
        }

        private void include(ReLangParser.DirectiveContext directive, Unit dependency) {
            boolean exported = directive.EXPORT() != null;
            if (directive.namespace != null) {
                var alias = directive.namespace;
                includeName(alias.getText(), new Symbol(null, range(alias), dependency), alias, exported);
            } else if (directive.importItem().isEmpty()) {
                dependency.exports.forEach((alias, symbol) -> includeName(alias, symbol, directive.start, exported));
            } else {
                for (var item : directive.importItem()) {
                    var symbol = dependency.exports.get(item.name.getText());
                    if (symbol == null) throw error(item.name, "Unknown or private member '" + item.name.getText()
                            + "' in module '" + dependency.name + "'");
                    var alias = item.alias == null ? item.name : item.alias;
                    includeName(alias.getText(), symbol, alias, exported);
                    locations.definitions.put(range(item.name), symbol.declaration);
                    locations.definitions.put(range(alias), symbol.declaration);
                }
            }
        }

        private void declare() {
            for (var child : tree.children) {
                if (!(child instanceof ParserRuleContext declaration) || child instanceof ReLangParser.DirectiveContext) continue;
                var token = (CommonToken) declaration.getToken(ReLangParser.ID, 0).getSymbol();
                var alias = token.getText();
                var qualified = locations.sources.size() == 1 ? alias : name + "." + alias;
                boolean exported = declaration.start.getType() != ReLangParser.PRIVATE;
                if (declaration instanceof ReLangParser.TypeDeclContext
                        && !(ReLangType.intrinsic(alias) instanceof ReLangType.UnknownType)) {
                    throw error(token, "Duplicate type '" + alias + "'");
                }
                if (declaration instanceof ReLangParser.DeclSealedContext) sealedOwners.put(qualified, this);
                if (exported && declaration instanceof ReLangParser.DeclAliasContext) {
                    // A transparent alias also exposes its target. Keep the unqualified source span.
                    reexports.put(qualified, new CommonToken(token));
                }
                add(alias, new Symbol(qualified, range(token), null), token, exported);
                locations.definitions.put(range(token), range(token));
                token.setText(qualified);
            }
        }

        private void bindSealedParents(UnaryOperator<String> nominalName) {
            for (var declaration : tree.typeDecl()) {
                if (declaration instanceof ReLangParser.DeclSealedContext group) {
                    group.sealedMembers().variants.forEach(ModuleLinker.this::bind);
                }
                if (!(declaration instanceof ReLangParser.DeclTypeContext type) || type.ID().size() == 1) continue;
                var parent = type.ID(1).getSymbol();
                var original = new CommonToken(parent);
                bind(parent);
                var family = nominalName.apply(parent.getText());
                var owner = sealedOwners.get(family);
                if (owner == null) continue; // The checker diagnoses unknown and non-sealed parents.
                if (owner != this) throw error(original, "Cannot extend sealed type '" + family + "' outside its module");
                var group = sealedGroups.computeIfAbsent(family, key -> new HashSet<>(Set.of(key)));
                var variant = type.ID(0).getText();
                parents.put(variant, family);
                group.add(variant);
            }
        }

        // Collapse a namespace path before parsing so ordinary calls, types and reads share the same grammar.
        // Leave field access after a member and the original source span intact.
        CommonTokenStream tokens(ReLangLexer lexer, int interpolationOffset) {
            boolean embedded = interpolationOffset >= 0;
            var input = lexer.getInputStream();
            var tokens = new ArrayList<Token>();
            var all = new CommonTokenStream(lexer);
            all.fill();
            int offset = embedded ? 0 : codePointOffsets.get(name);
            var origin = new Pair<TokenSource, CharStream>(lexer, embedded ? input : text);
            for (int i = 0; i < all.size(); i++) {
                var first = all.get(i);
                var last = first;
                var spelling = first.getText();
                var member = visible.get(spelling);
                int position = first.getStartIndex() + (embedded ? interpolationOffset : offset);
                if (first.getType() == ReLangParser.ID && !shadowed.contains(position)
                        && (i == 0 || all.get(i - 1).getType() != ReLangParser.FROM
                        && !all.get(i - 1).getText().equals(".") && !all.get(i - 1).getText().equals("?."))) {
                    while (member != null && member.namespace != null && i + 2 < all.size()
                            && all.get(i + 1).getText().equals(".") && all.get(i + 2).getType() == ReLangParser.ID) {
                        i += 2;
                        last = all.get(i);
                        var child = member.namespace.exports.get(last.getText());
                        spelling += "." + last.getText();
                        if (child == null) break;
                        member = child;
                        visible.put(spelling, member);
                    }
                }
                var token = new CommonToken(origin, first.getType(), first.getChannel(),
                        first.getStartIndex() + offset, last.getStopIndex() + offset);
                token.setLine(first.getLine());
                token.setCharPositionInLine(first.getCharPositionInLine());
                token.setText(spelling);
                tokens.add(token);
            }
            return new CommonTokenStream(new ListTokenSource(tokens));
        }
    }
}
