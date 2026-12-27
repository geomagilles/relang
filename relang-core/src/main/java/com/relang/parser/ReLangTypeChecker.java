package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.diagnostics.DiagnosticNote;
import com.relang.diagnostics.SourceRange;
import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.misc.Interval;
import org.antlr.v4.runtime.tree.ParseTree;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * Static type checker for ReLang, implemented as an ANTLR visitor.
 * <p>
 * Like Kotlin, every expression must have a concrete type. Untyped code is rejected:
 * <ul>
 *   <li>All function parameters must have type annotations</li>
 *   <li>Return types may be omitted for non-recursive functions (inferred from body)</li>
 *   <li>Recursive functions without explicit return types are rejected</li>
 *   <li>Variables must be declared with {@code let} before use</li>
 * </ul>
 * <p>
 * Four-pass approach:
 * <ol>
 *   <li>Register builtins + collect all function signatures (return types may be null if omitted)</li>
 *   <li>Infer return types for functions without explicit annotation</li>
 *   <li>Check all function bodies (with all return types now known)</li>
 *   <li>Check top-level commands</li>
 * </ol>
 * <p>
 * UnknownType allows dynamic host inputs as well as preventing cascading errors.
 */
public class ReLangTypeChecker extends ReLangBaseVisitor<ReLangType> {

    private final Map<ReLangParser.ExprStringContext, List<Literals.Part>> templates = new IdentityHashMap<>();
    private final Map<ReLangParser.CallArgContext, Integer> argumentIndices = new IdentityHashMap<>();
    private final Map<ParserRuleContext, ReLangType> types = new IdentityHashMap<>();
    private final IntCastProof intInputs = new IntCastProof();
    private CharStream source;
    private final List<ReLangParser.ExprContext> castOperands = new ArrayList<>();
    private final List<ReLangDiagnostic> warnings = new ArrayList<>();
    private final Set<ParserRuleContext> invalid = new HashSet<>();
    private final Set<SourceRange> unresolvedBindings = new HashSet<>();

    public List<ReLangDiagnostic> getWarnings() {
        return List.copyOf(warnings);
    }

    protected final void warn(ReLangDiagnostic warning) {
        if (warning.severity() != DiagnosticSeverity.WARNING) throw new IllegalArgumentException("Expected warning");
        warnings.add(warning);
    }

    private final List<TypeError> errors = new ArrayList<>();
    private final Set<DiagnosticKey> emittedDiagnostics = new HashSet<>();
    private final Map<String, FunctionSignature> functionSignatures = new HashMap<>();
    private final Map<String, SourceRange> outOfScopeDeclarations = new HashMap<>();
    private Scope currentScope = new Scope(null);
    private ReLangType currentFunctionReturnType = null;
    private boolean insideLoop = false;
    private boolean inPredicate;
    private final Set<String> typeNames = new HashSet<>();

    // Shape is a property of the expression and its unmodified aliases, never of *T alone.
    private record Shape(String kind, List<ReLangType> children, List<SourceRange> aliases) {
        static Shape primitive() { return new Shape("primitive", List.of(), List.of()); }
        Shape alias(SourceRange declaration) {
            var path = new ArrayList<>(aliases);
            path.add(declaration);
            return new Shape(kind, children, List.copyOf(path));
        }
    }
    private final Map<ReLangParser.ExprContext, Shape> shapes = new IdentityHashMap<>();
    private final Map<SourceRange, Shape> inferredShapes = new HashMap<>();
    private final Set<SourceRange> reassigned = new HashSet<>();
    private final Map<ReLangParser.ExprContext, Shape> inspected = new IdentityHashMap<>();

    /** Tracks which functions are currently being inferred, to detect recursion. */
    private final Set<String> inferring = new HashSet<>();
    /** During return type inference, tracks the type seen in explicit return statements. */
    private ReLangType inferredReturnFromStatements = null;

    /** Registry of user-declared types (both sealed markers and concrete record types). */
    private final Map<String, UserTypeInfo> userTypes = new HashMap<>();

    public enum DeclarationKind { SEALED, RECORD, SIGNAL }

    public record UserTypeInfo(String name, DeclarationKind kind, String sealedParent,
                               Map<String, ReLangType> fields, SourceRange declarationRange) {}

    // ---- Inner classes ----

    private static class Scope {
        private final Scope parent;
        private final Map<String, ReLangType> variables = new HashMap<>();
        private final Map<String, SourceRange> declarations = new HashMap<>();
        private final Set<String> parameters = new HashSet<>();

        Scope(Scope parent) {
            this.parent = parent;
        }

        void define(String name, ReLangType type, SourceRange declarationRange) {
            variables.put(name, type);
            declarations.put(name, declarationRange);
        }

        void defineParameter(String name, ReLangType type, SourceRange declarationRange) {
            define(name, type, declarationRange);
            parameters.add(name);
        }

        ReLangType lookup(String name) {
            if (variables.containsKey(name)) return variables.get(name);
            if (parent != null) return parent.lookup(name);
            return null;
        }

        boolean isDefined(String name) {
            return lookup(name) != null;
        }

        SourceRange lookupDeclaration(String name) {
            if (declarations.containsKey(name)) return declarations.get(name);
            if (parent != null) return parent.lookupDeclaration(name);
            return null;
        }

        boolean isParameter(String name) {
            if (variables.containsKey(name)) return parameters.contains(name);
            if (parent != null) return parent.isParameter(name);
            return false;
        }

        Map<String, SourceRange> localDeclarations() {
            return declarations;
        }

        /** Update an existing variable (walks up scope chain). Returns false if not found. */
        boolean assign(String name, ReLangType type) {
            if (variables.containsKey(name)) {
                variables.put(name, type);
                return true;
            }
            if (parent != null) return parent.assign(name, type);
            return false;
        }
    }

    private record DiagnosticKey(String code, int line, int column) {}

    public record FunctionSignature(
            String name,
            List<ParamSignature> params,
            int requiredCount,
            ReLangType returnType,
            SourceRange declarationRange
    ) {
        /** Return a new signature with the given return type. */
        FunctionSignature withReturnType(ReLangType rt) {
            return new FunctionSignature(name, params, requiredCount, rt, declarationRange);
        }
    }

    public record ParamSignature(String name, ReLangType type, SourceRange declarationRange) {}

    // ---- Public API ----

    /** The last visit during body checking supersedes any provisional inference result. */
    @Override
    public ReLangType visit(ParseTree tree) {
        var type = super.visit(tree);
        if (tree instanceof ReLangParser.ExprContext expr) types.put(expr, type);
        return type;
    }

    public static CheckedSource parseAndCheck(Source source) {
        return parseAndCheck(source, List.of());
    }

    /** Additional builtins belong only to the caller's execution environment. */
    public static CheckedSource parseAndCheck(Source source, List<FunctionSignature> builtins) {
        return new ReLangTypeChecker().checkSource(source, builtins);
    }

    protected final CheckedSource checkSource(Source source, List<FunctionSignature> builtins) {
        var tree = ReLangTruffleParser.parseAntlr(source);
        for (var signature : builtins) functionSignatures.put(signature.name(), signature);
        var errors = check(tree);
        if (!errors.isEmpty()) {
            throw new ReLangTypeCheckException(errors, source.getName(), source.getCharacters().toString());
        }
        return new CheckedSource(source, tree, types, functionSignatures,
                templates, argumentIndices, getWarnings());
    }

    /**
     * Run the type checker on a parsed source tree.
     * @return list of type errors (empty if code is well-typed)
     */
    public List<TypeError> check(ReLangParser.SourceContext tree) {
        source = tree.start.getInputStream();
        emittedDiagnostics.clear();
        warnings.clear();
        invalid.clear();
        unresolvedBindings.clear();
        outOfScopeDeclarations.clear();

        // Pass 0: collect user type declarations
        collectTypes(tree);

        // Pass 1: register builtins and collect function signatures
        registerBuiltins();
        for (var func : tree.function()) {
            collectFunctionSignature(func);
        }

        // Pass 1.5: infer return types for functions without explicit annotation
        for (var func : tree.function()) {
            inferReturnTypeIfNeeded(func);
        }

        // Pass 2: check function bodies
        for (var func : tree.function()) {
            checkFunctionBody(func);
        }

        // Pass 3: check top-level commands
        var topScope = new Scope(null);
        currentScope = topScope;
        currentFunctionReturnType = null;
        outOfScopeDeclarations.clear();
        for (var cmd : tree.command()) {
            visit(cmd.statement());
        }

        inspected.forEach((expr, shape) -> {
            if (shape.aliases().stream().anyMatch(reassigned::contains)) {
                addError(expr, TypeDiagnostics.unknownFieldOnType(expr.getText(), ReLangType.UnknownType.INSTANCE));
            }
        });
        for (var operand : castOperands) {
            if (!intInputs.proven(operand, types)) addError(operand, TypeDiagnostics.invalidCastOperand());
        }
        return List.copyOf(errors);
    }

    // ---- Pass 1: Signature collection ----

    private void registerBuiltins() {
        // resolved(value) -> Awaitable<Unknown>
        functionSignatures.put("resolved", new FunctionSignature(
                "resolved",
                List.of(new ParamSignature("value", ReLangType.UnknownType.INSTANCE, null)),
                1,
                new ReLangType.AwaitableType(ReLangType.UnknownType.INSTANCE),
                null
        ));
        // pending() -> Awaitable<Unknown>
        functionSignatures.put("pending", new FunctionSignature(
                "pending",
                List.of(),
                0,
                new ReLangType.AwaitableType(ReLangType.UnknownType.INSTANCE),
                null
        ));
        functionSignatures.put("timer", new FunctionSignature("timer",
                List.of(new ParamSignature("d", new ReLangType.UnionType(
                        List.of(ReLangType.DurationType.INSTANCE, ReLangType.TimestampType.INSTANCE)), null)), 1,
                new ReLangType.AwaitableType(ReLangType.TimestampType.INSTANCE), null));
        functionSignatures.put("request", new FunctionSignature("request", List.of(
                new ParamSignature("name", ReLangType.StringType.INSTANCE, null),
                new ParamSignature("argument", ReLangType.UnknownType.INSTANCE, null),
                new ParamSignature("attempts", ReLangType.IntType.INSTANCE, null),
                new ParamSignature("timeout", ReLangType.DurationType.INSTANCE, null)), 4,
                new ReLangType.AwaitableType(ReLangType.UnknownType.INSTANCE), null));
        // now() -> Timestamp
        functionSignatures.put("now", new FunctionSignature(
                "now",
                List.of(),
                0,
                ReLangType.TimestampType.INSTANCE,
                null
        ));
        // Failure(message: String) -> Failure
        functionSignatures.put("Failure", new FunctionSignature(
                "Failure",
                List.of(new ParamSignature("message", ReLangType.StringType.INSTANCE, null)),
                1,
                ReLangType.FailureType.INSTANCE,
                null
        ));
        // json(text: String) -> Json
        functionSignatures.put("json", new FunctionSignature(
                "json",
                List.of(new ParamSignature("text", ReLangType.StringType.INSTANCE, null)),
                1,
                ReLangType.JsonType.INSTANCE,
                null
        ));
    }

    /** Register names first so fields can reference later declarations or their own type. */
    public Map<String, UserTypeInfo> collectTypes(ReLangParser.SourceContext tree) {
        for (var decl : tree.typeDecl()) {
            if (decl instanceof ReLangParser.DeclSealedContext parent) typeNames.add(parent.ID().getText());
            if (decl instanceof ReLangParser.DeclTypeContext record) typeNames.add(record.ID(0).getText());
        }
        tree.typeDecl().forEach(this::collectTypeDeclaration);
        return Map.copyOf(userTypes);
    }

    private void collectTypeDeclaration(ReLangParser.TypeDeclContext ctx) {
        switch (ctx) {
            case ReLangParser.DeclSealedContext sd -> {
                var name = sd.ID().getText();
                userTypes.put(name, new UserTypeInfo(name, DeclarationKind.SEALED, null, Map.of(),
                        sourceRangeFromToken(sd.ID().getSymbol(), name)));
            }
            case ReLangParser.DeclTypeContext td -> {
                var name = td.ID(0).getText();
                var kind = td.start.getText().equals("signal") ? DeclarationKind.SIGNAL : DeclarationKind.RECORD;
                String parent = td.ID().size() > 1 ? td.ID(1).getText() : null;
                var fields = new LinkedHashMap<String, ReLangType>();
                for (var field : td.fieldDecl()) {
                    var fieldName = field.ID().getText();
                    var fieldType = resolveType(field.typeRef());
                    fields.put(fieldName, fieldType);
                }
                userTypes.put(name, new UserTypeInfo(name, kind, parent, fields,
                        sourceRangeFromToken(td.ID(0).getSymbol(), name)));
            }
            default -> {}
        }
    }

    /**
     * Resolve a typeRef to a ReLangType, including user-defined types.
     * Replaces direct calls to {@code ReLangType.fromTypeRef()} in this checker.
     */
    private ReLangType resolveType(ReLangParser.TypeRefContext ctx) {
        if (ctx == null) return ReLangType.UnknownType.INSTANCE;
        return switch (ctx) {
            case ReLangParser.TypeRefListContext list -> new ReLangType.ListType(resolveType(list.typeRef()));
            case ReLangParser.TypeRefSimpleContext simple -> resolveTypeAtom(simple.typeRefAtom());
            case ReLangParser.TypeRefProductContext product -> {
                var components = new ArrayList<ReLangType>();
                for (var atom : product.typeRefAtom()) {
                    components.add(resolveTypeAtom(atom));
                }
                yield new ReLangType.ProductType(components);
            }
            case ReLangParser.TypeRefUnionContext union -> {
                var alternatives = new ArrayList<ReLangType>();
                for (var atom : union.typeRefAtom()) {
                    alternatives.add(resolveTypeAtom(atom));
                }
                yield new ReLangType.UnionType(alternatives);
            }
            default -> ReLangType.UnknownType.INSTANCE;
        };
    }

    private ReLangType resolveTypeAtom(ReLangParser.TypeRefAtomContext ctx) {
        if (ctx == null) return ReLangType.UnknownType.INSTANCE;
        var name = ctx.ID().getText();
        boolean optional = ctx.getText().endsWith("?");
        var base = switch (name) {
            case "Int" -> ReLangType.IntType.INSTANCE;
            case "Float" -> ReLangType.FloatType.INSTANCE;
            case "Bool" -> ReLangType.BoolType.INSTANCE;
            case "String" -> ReLangType.StringType.INSTANCE;
            case "Unit" -> ReLangType.UnitType.INSTANCE;
            case "None" -> ReLangType.NoneType.INSTANCE;
            case "Bytes" -> ReLangType.BytesType.INSTANCE;
            case "Duration" -> ReLangType.DurationType.INSTANCE;
            case "Timestamp" -> ReLangType.TimestampType.INSTANCE;
            case "Json" -> ReLangType.JsonType.INSTANCE;
            case "Failure" -> ReLangType.FailureType.INSTANCE;
            default -> {
                if (typeNames.contains(name)) {
                    yield new ReLangType.UserType(name);
                }
                yield ReLangType.UnknownType.INSTANCE;
            }
        };
        if (ctx.getText().startsWith("*")) return new ReLangType.AwaitableType(base);
        return optional ? new ReLangType.OptionalType(base) : base;
    }

    private void collectFunctionSignature(ReLangParser.FunctionContext func) {
        var id = func instanceof ReLangParser.FunctionBlockContext block
                ? block.ID() : ((ReLangParser.FunctionExprContext) func).ID();
        var params = func.getRuleContext(ReLangParser.TypedParametersContext.class, 0);
        var annotation = func.getRuleContext(ReLangParser.TypeRefContext.class, 0);
        var name = id.getText();
        if (functionSignatures.containsKey(name)) {
            addError(func, TypeDiagnostics.duplicateDeclaration("Function", name));
            return;
        }
        var signature = new FunctionSignature(name, collectParams(params), countRequired(params),
                annotation == null ? null : resolveType(annotation), sourceRangeFromToken(id.getSymbol(), name));
        functionSignatures.put(name, signature);
    }

    private List<ParamSignature> collectParams(ReLangParser.TypedParametersContext ctx) {
        if (ctx == null) return List.of();
        var result = new ArrayList<ParamSignature>();
        var names = new HashSet<String>();
        boolean optional = false;
        for (var p : ctx.typedParam()) {
            var name = p.ID().getText();
            if (!names.add(name)) addError(p, TypeDiagnostics.duplicateDeclaration("Parameter", name));
            if (optional && p.expr() == null) addError(p, TypeDiagnostics.requiredAfterDefault(name));
            optional |= p.expr() != null;
            if (p.typeRef() == null) addError(p, TypeDiagnostics.missingTypeAnnotation(name));
            result.add(new ParamSignature(name, resolveType(p.typeRef()), sourceRangeFromToken(p.ID().getSymbol(), name)));
        }
        return List.copyOf(result);
    }

    private int countRequired(ReLangParser.TypedParametersContext ctx) {
        if (ctx == null) return 0;
        int count = 0;
        for (var p : ctx.typedParam()) {
            if (p.expr() == null) count++;
            else break; // once we see a default, all subsequent have defaults
        }
        return count;
    }

    // ---- Pass 1.5: Return type inference ----

    private void inferReturnTypeIfNeeded(ReLangParser.FunctionContext func) {
        switch (func) {
            case ReLangParser.FunctionBlockContext fb -> {
                var name = fb.ID().getText();
                var sig = functionSignatures.get(name);
                if (sig.returnType() == null) {
                    inferReturnType(name, sig, fb.block(), null);
                }
            }
            case ReLangParser.FunctionExprContext fe -> {
                var name = fe.ID().getText();
                var sig = functionSignatures.get(name);
                if (sig.returnType() == null) {
                    inferReturnType(name, sig, null, fe.expr());
                }
            }
            default -> {}
        }
    }

    private void inferReturnType(String name, FunctionSignature sig,
                                  ReLangParser.BlockContext blockCtx,
                                  ReLangParser.ExprContext exprCtx) {
        outOfScopeDeclarations.clear();

        // Mark as currently inferring to detect recursion
        inferring.add(name);

        // Set up function scope with param types
        var funcScope = new Scope(null);
        for (var p : sig.params()) {
            funcScope.defineParameter(p.name(), p.type(), p.declarationRange());
        }
        var savedScope = currentScope;
        var savedReturn = currentFunctionReturnType;
        var savedInferred = inferredReturnFromStatements;
        currentScope = funcScope;
        // During inference, we don't know the return type yet
        currentFunctionReturnType = null;
        inferredReturnFromStatements = null;

        ReLangType bodyType;
        if (exprCtx != null) {
            bodyType = visit(exprCtx);
        } else {
            bodyType = visitBlock(blockCtx);
        }

        // If body type is Unit but we saw explicit return statements, use the return type
        if (bodyType instanceof ReLangType.UnitType && inferredReturnFromStatements != null) {
            bodyType = inferredReturnFromStatements;
        }

        currentScope = savedScope;
        currentFunctionReturnType = savedReturn;
        inferredReturnFromStatements = savedInferred;
        inferring.remove(name);

        // Store the inferred return type
        functionSignatures.put(name, sig.withReturnType(bodyType));
        if (bodyType instanceof ReLangType.UnknownType && invalid.contains(exprCtx != null ? exprCtx : blockCtx)) {
            unresolvedBindings.add(sig.declarationRange());
        }
    }

    // ---- Pass 2: Function body checking ----

    private void checkFunctionBody(ReLangParser.FunctionContext func) {
        outOfScopeDeclarations.clear();

        if (func instanceof ReLangParser.FunctionBlockContext block) {
            checkBody(block.ID().getText(), block.typedParameters(), block.block(), null);
        } else if (func instanceof ReLangParser.FunctionExprContext expression) {
            checkBody(expression.ID().getText(), expression.typedParameters(), null, expression.expr());
        }
    }

    private void checkBody(String name, ReLangParser.TypedParametersContext params,
                           ReLangParser.BlockContext block, ReLangParser.ExprContext expr) {
        var sig = functionSignatures.get(name);
        var savedScope = currentScope;
        var savedReturn = currentFunctionReturnType;
        currentScope = new Scope(null);
        currentFunctionReturnType = sig.returnType();
        // A default can use earlier parameters and suspend before later parameters are initialized.
        for (int i = 0; i < sig.params().size(); i++) {
            var param = sig.params().get(i);
            if (params != null && i < params.typedParam().size() && params.typedParam(i).expr() != null) {
                var value = params.typedParam(i).expr();
                var type = visit(value);
                intInputs.write(param.declarationRange(), value);
                if (!fitsSlot(type, param.type())) {
                    addMismatch(value, param.type(), TypeDiagnostics::declaredAssignmentMismatch, List.of());
                }
            }
            currentScope.defineParameter(param.name(), param.type(), param.declarationRange());
        }
        if (block != null) {
            var result = visitBlock(block);
            // Full implicit return checking belongs to 005. Reject absence in required slots now.
            if (!(sig.returnType() instanceof ReLangType.UnitType) && result.containsAbsence()) {
                for (var value : branchResults(block)) {
                    if (types.get(value).containsAbsence()) checkReturnType(types.get(value), sig.returnType(), value);
                }
            }
        } else checkReturnType(visit(expr), sig.returnType(), expr);
        currentScope = savedScope;
        currentFunctionReturnType = savedReturn;
    }

    private boolean fitsSlot(ReLangType actual, ReLangType target) {
        return actual.isAssignableTo(target, (variant, family) -> {
            var parent = userTypes.get(family);
            var child = userTypes.get(variant);
            return parent != null && parent.kind() == DeclarationKind.SEALED
                    && child != null && family.equals(child.sealedParent());
        });
    }

    private void checkReturnType(ReLangType actual, ReLangType expected, org.antlr.v4.runtime.ParserRuleContext ctx) {
        if (expected instanceof ReLangType.UnknownType || actual instanceof ReLangType.UnknownType) return;
        if (expected == null) return; // should not happen after inference, but guard
        if (!fitsSlot(actual, expected)) {
            addMismatch(ctx, expected, TypeDiagnostics::returnTypeMismatch, List.of());
        }
    }

    private record Mismatch(ParserRuleContext value, ReLangType expected) {}

    private void addMismatch(ParserRuleContext value, ReLangType expected,
                             BiFunction<ReLangType, ReLangType, TypeDiagnostics.Spec> describeSlot,
                             List<DiagnosticNote> notes) {
        var site = mismatchSite(value, expected);
        var actual = types.get(site.value());
        // Branches still supply the original slot. Only lists and products change its target type.
        var diagnostic = expected.equals(site.expected())
                ? describeSlot.apply(expected, actual)
                : TypeDiagnostics.componentMismatch(site.expected(), actual);
        addError(site.value(), diagnostic, notes);
    }

    private Mismatch mismatchSite(ParserRuleContext value, ReLangType expected) {
        // Preserve the required-slot diagnostic when more than one arm is incompatible.
        ReLangParser.ExprContext first = null;
        for (var result : branchResults(value)) {
            var actual = types.get(result);
            if (actual == null || fitsSlot(actual, expected)) continue;
            if (actual.containsAbsence()) return mismatchSite(result, expected);
            if (first == null) first = result;
        }
        if (first != null) return mismatchSite(first, expected);
        if (value instanceof ReLangParser.ExprListContext list && expected instanceof ReLangType.ListType target) {
            for (var item : list.expr()) {
                if (!fitsSlot(types.get(item), target.element())) return mismatchSite(item, target.element());
            }
        }
        if (value instanceof ReLangParser.ExprProductContext pair && expected instanceof ReLangType.ProductType product) {
            int split = types.get(pair.left) instanceof ReLangType.ProductType left ? left.components().size() : 1;
            var parts = product.components();
            if (split < parts.size()) {
                var left = productSlice(parts.subList(0, split));
                if (!fitsSlot(types.get(pair.left), left)) return mismatchSite(pair.left, left);
                return mismatchSite(pair.right, productSlice(parts.subList(split, parts.size())));
            }
        }
        return new Mismatch(value, expected);
    }

    private static ReLangType productSlice(List<ReLangType> components) {
        return components.size() == 1 ? components.getFirst() : new ReLangType.ProductType(components);
    }

    /** Expressions that supply the result of a branch, excluding conditions and earlier statements. */
    static List<ReLangParser.ExprContext> branchResults(ParserRuleContext value) {
        return switch (value) {
            case ReLangParser.ExprParenContext group -> List.of(group.expr());
            case ReLangParser.StatementReturnContext ret -> List.of(ret.expr());
            case ReLangParser.StatementExprContext last -> List.of(last.expr());
            case ReLangParser.StatementLetContext let -> List.of(let.expr());
            case ReLangParser.StatementAssignmentContext set -> List.of(set.assignment().expr());
            case ReLangParser.BlockContext block when !block.statement().isEmpty() ->
                    branchResults(block.statement().getLast());
            case ReLangParser.MatchBodyContext body ->
                    body.expr() == null ? branchResults(body.block()) : List.of(body.expr());
            default -> {
                var results = new ArrayList<ReLangParser.ExprContext>();
                for (var block : value.getRuleContexts(ReLangParser.BlockContext.class)) results.addAll(branchResults(block));
                for (var arm : value.getRuleContexts(ReLangParser.MatchArmContext.class)) results.addAll(branchResults(arm.matchBody()));
                yield results;
            }
        };
    }

    // ---- Visitor overrides: Literals ----

    @Override
    public ReLangType visitExprInt(ReLangParser.ExprIntContext ctx) {
        try {
            Literals.integer(ctx);
        } catch (NumberFormatException e) {
            if (!(ctx.getParent() instanceof ReLangParser.ExprNegateContext n && Literals.isMinimumInt(n))) {
                addError(ctx, TypeDiagnostics.literalOutOfRange("Int"));
            }
        }
        return ReLangType.IntType.INSTANCE;
    }

    @Override
    public ReLangType visitExprFloat(ReLangParser.ExprFloatContext ctx) {
        return ReLangType.FloatType.INSTANCE;
    }

    @Override
    public ReLangType visitExprTrue(ReLangParser.ExprTrueContext ctx) {
        return ReLangType.BoolType.INSTANCE;
    }

    @Override
    public ReLangType visitExprFalse(ReLangParser.ExprFalseContext ctx) {
        return ReLangType.BoolType.INSTANCE;
    }

    @Override
    public ReLangType visitExprString(ReLangParser.ExprStringContext ctx) {
        try {
            for (var part : templates.computeIfAbsent(ctx, Literals::string)) {
                if (part instanceof Literals.Embedded embedded) visit(embedded.expression());
            }
        } catch (Literals.InterpolationError error) {
            var problem = error.problem;
            if (emittedDiagnostics.add(new DiagnosticKey(problem.code(), problem.line(), problem.column()))) {
                errors.add(problem);
            }
        }
        return ReLangType.StringType.INSTANCE;
    }

    @Override
    public ReLangType visitExprNone(ReLangParser.ExprNoneContext ctx) {
        return ReLangType.NoneType.INSTANCE;
    }

    @Override
    public ReLangType visitExprUnit(ReLangParser.ExprUnitContext ctx) {
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitExprDuration(ReLangParser.ExprDurationContext ctx) {
        try {
            Literals.durationMillis(ctx);
        } catch (NumberFormatException | ArithmeticException e) {
            addError(ctx, TypeDiagnostics.literalOutOfRange("Duration"));
        }
        return ReLangType.DurationType.INSTANCE;
    }

    @Override
    public ReLangType visitExprBytes(ReLangParser.ExprBytesContext ctx) {
        return ReLangType.BytesType.INSTANCE;
    }

    // ---- Visitor overrides: Unary ----

    @Override
    public ReLangType visitExprCast(ReLangParser.ExprCastContext ctx) {
        var operand = visit(ctx.expr());
        var target = ctx.typeRefAtom();
        if (!target.getText().equals("Float")) {
            addError(target, TypeDiagnostics.unsupportedCast(target.getText()));
            return ReLangType.UnknownType.INSTANCE;
        }
        if (invalid.contains(ctx.expr()) && (operand instanceof ReLangType.UnknownType
                || operand instanceof ReLangType.IntType)) return ReLangType.UnknownType.INSTANCE;
        if (inferring.isEmpty()) castOperands.add(ctx.expr());
        return ReLangType.FloatType.INSTANCE;
    }

    @Override
    public ReLangType visitExprNegate(ReLangParser.ExprNegateContext ctx) {
        var operand = visit(ctx.expr());
        if (operand instanceof ReLangType.UnknownType) return ReLangType.UnknownType.INSTANCE;
        if (operand instanceof ReLangType.IntType) return ReLangType.IntType.INSTANCE;
        if (operand instanceof ReLangType.FloatType) return ReLangType.FloatType.INSTANCE;
        addError(ctx, TypeDiagnostics.invalidNegationOperand(operand));
        return ReLangType.UnknownType.INSTANCE;
    }

    @Override
    public ReLangType visitExprNot(ReLangParser.ExprNotContext ctx) {
        var operand = visit(ctx.expr());
        if (operand instanceof ReLangType.UnknownType) return ReLangType.UnknownType.INSTANCE;
        if (!(operand instanceof ReLangType.BoolType)) {
            addError(ctx, TypeDiagnostics.invalidNotOperand(operand));
        }
        return ReLangType.BoolType.INSTANCE;
    }

    // ---- Visitor overrides: Binary ----

    @Override
    public ReLangType visitExprBinary(ReLangParser.ExprBinaryContext ctx) {
        var leftType = visit(ctx.left);
        var rightType = visit(ctx.right);

        // UnknownType propagation
        if (leftType instanceof ReLangType.UnknownType || rightType instanceof ReLangType.UnknownType) {
            return ReLangType.UnknownType.INSTANCE;
        }

        var op = ctx.op.getText();
        return switch (op) {
            case "+" -> checkAdd(leftType, rightType, ctx);
            case "-", "*", "/" -> checkArithmetic(op, leftType, rightType, ctx);
            case "%" -> checkModulo(leftType, rightType, ctx);
            case "<", "<=", ">", ">=" -> checkOrdering(op, leftType, rightType, ctx);
            case "==", "!=" -> checkEquality(op, leftType, rightType, ctx);
            default -> {
                addError(ctx, TypeDiagnostics.unknownOperator(op));
                yield ReLangType.UnknownType.INSTANCE;
            }
        };
    }

    private ReLangType checkAdd(ReLangType left, ReLangType right, ReLangParser.ExprBinaryContext ctx) {
        if (left instanceof ReLangType.IntType && right instanceof ReLangType.IntType) return ReLangType.IntType.INSTANCE;
        if (left instanceof ReLangType.FloatType && right instanceof ReLangType.FloatType) return ReLangType.FloatType.INSTANCE;
        if (left.isNumeric() && right.isNumeric()) return ReLangType.FloatType.INSTANCE;
        if (left instanceof ReLangType.StringType && right instanceof ReLangType.StringType) return ReLangType.StringType.INSTANCE;
        addError(ctx, TypeDiagnostics.invalidBinaryOperator("+", left, right, "Use two numeric operands or two String operands."));
        return ReLangType.UnknownType.INSTANCE;
    }

    private ReLangType checkArithmetic(String op, ReLangType left, ReLangType right, ReLangParser.ExprBinaryContext ctx) {
        if (left instanceof ReLangType.IntType && right instanceof ReLangType.IntType) return ReLangType.IntType.INSTANCE;
        if (left instanceof ReLangType.FloatType && right instanceof ReLangType.FloatType) return ReLangType.FloatType.INSTANCE;
        if (left.isNumeric() && right.isNumeric()) return ReLangType.FloatType.INSTANCE;
        addError(ctx, TypeDiagnostics.invalidBinaryOperator(op, left, right, "Use numeric operands for `" + op + "`."));
        return ReLangType.UnknownType.INSTANCE;
    }

    private ReLangType checkModulo(ReLangType left, ReLangType right, ReLangParser.ExprBinaryContext ctx) {
        if (left instanceof ReLangType.IntType && right instanceof ReLangType.IntType) return ReLangType.IntType.INSTANCE;
        addError(ctx, TypeDiagnostics.invalidModuloOperands(left, right));
        return ReLangType.UnknownType.INSTANCE;
    }

    private ReLangType checkOrdering(String op, ReLangType left, ReLangType right, ReLangParser.ExprBinaryContext ctx) {
        if (left instanceof ReLangType.IntType && right instanceof ReLangType.IntType) return ReLangType.BoolType.INSTANCE;
        if (left instanceof ReLangType.FloatType && right instanceof ReLangType.FloatType) return ReLangType.BoolType.INSTANCE;
        if (left.isNumeric() && right.isNumeric()) return ReLangType.BoolType.INSTANCE;
        addError(ctx, TypeDiagnostics.invalidBinaryOperator(op, left, right, "Use numeric operands for ordering comparisons."));
        return ReLangType.BoolType.INSTANCE;
    }

    private ReLangType checkEquality(String op, ReLangType left, ReLangType right, ReLangParser.ExprBinaryContext ctx) {
        if (left instanceof ReLangType.IntType && right instanceof ReLangType.IntType) return ReLangType.BoolType.INSTANCE;
        if (left instanceof ReLangType.FloatType && right instanceof ReLangType.FloatType) return ReLangType.BoolType.INSTANCE;
        if (left.isNumeric() && right.isNumeric()) return ReLangType.BoolType.INSTANCE;
        if (left instanceof ReLangType.BoolType && right instanceof ReLangType.BoolType) return ReLangType.BoolType.INSTANCE;
        if (left instanceof ReLangType.StringType && right instanceof ReLangType.StringType) return ReLangType.BoolType.INSTANCE;
        // Structural equality for user-defined record types (same type name)
        if (left instanceof ReLangType.UserType utL && right instanceof ReLangType.UserType utR
                && utL.name().equals(utR.name())) return ReLangType.BoolType.INSTANCE;
        // Product equality
        if (left instanceof ReLangType.ProductType && right instanceof ReLangType.ProductType) return ReLangType.BoolType.INSTANCE;
        addError(ctx, TypeDiagnostics.invalidBinaryOperator(op, left, right, "Compare values with compatible types."));
        return ReLangType.BoolType.INSTANCE;
    }

    // ---- Visitor overrides: Logical ----

    @Override
    public ReLangType visitExprAnd(ReLangParser.ExprAndContext ctx) {
        var left = visit(ctx.left);
        var right = visit(ctx.right);
        if (left instanceof ReLangType.AwaitableType a && right instanceof ReLangType.AwaitableType b) {
            return coordinate(ctx, "and", ctx.left, ctx.right, a, b);
        }
        if (left instanceof ReLangType.UnknownType || right instanceof ReLangType.UnknownType) {
            return ReLangType.UnknownType.INSTANCE;
        }
        if (!(left instanceof ReLangType.BoolType)) {
            addError(ctx, TypeDiagnostics.logicalOperandMustBeBool("and", left));
        }
        if (!(right instanceof ReLangType.BoolType)) {
            addError(ctx, TypeDiagnostics.logicalOperandMustBeBool("and", right));
        }
        return ReLangType.BoolType.INSTANCE;
    }

    @Override
    public ReLangType visitExprOr(ReLangParser.ExprOrContext ctx) {
        var left = visit(ctx.left);
        var right = visit(ctx.right);
        if (left instanceof ReLangType.AwaitableType a && right instanceof ReLangType.AwaitableType b) {
            return coordinate(ctx, "or", ctx.left, ctx.right, a, b);
        }
        if (left instanceof ReLangType.UnknownType || right instanceof ReLangType.UnknownType) {
            return ReLangType.UnknownType.INSTANCE;
        }
        if (!(left instanceof ReLangType.BoolType)) {
            addError(ctx, TypeDiagnostics.logicalOperandMustBeBool("or", left));
        }
        if (!(right instanceof ReLangType.BoolType)) {
            addError(ctx, TypeDiagnostics.logicalOperandMustBeBool("or", right));
        }
        return ReLangType.BoolType.INSTANCE;
    }

    @Override
    public ReLangType visitExprList(ReLangParser.ExprListContext ctx) {
        ReLangType element = ReLangType.UnknownType.INSTANCE;
        for (var item : ctx.expr()) {
            var type = visit(item);
            if (element instanceof ReLangType.UnknownType) element = type;
            else if (element.containsAbsence() || type.containsAbsence()) {
                element = unifyTypes(element, type);
            } else if (!type.isAssignableTo(element)) addError(item, TypeDiagnostics.declaredAssignmentMismatch(element, type));
        }
        return new ReLangType.ListType(element);
    }

    @Override
    public ReLangType visitExprTraversal(ReLangParser.ExprTraversalContext ctx) {
        var input = visit(ctx.receiver);
        var method = ctx.method.getText();
        if (invalid.contains(ctx.receiver) && input instanceof ReLangType.UnknownType) {
            return ReLangType.UnknownType.INSTANCE;
        }
        if (!(input instanceof ReLangType.ListType list) || !Set.of("any", "all", "find").contains(method)) {
            addError(ctx, TypeDiagnostics.unknownFieldOnType(method, input));
            return ReLangType.UnknownType.INSTANCE;
        }
        var outer = currentScope;
        boolean previous = inPredicate;
        inPredicate = true;
        currentScope = new Scope(outer);
        var name = ctx.item == null ? "it" : ctx.item.getText();
        var declaration = sourceRangeFromToken(ctx.item == null ? ctx.method : ctx.item, name);
        currentScope.defineParameter(name, list.element(), declaration);
        if (invalid.contains(ctx.receiver)) unresolvedBindings.add(declaration);
        intInputs.elements(declaration, ctx.receiver);
        checkBoolCondition(visit(ctx.predicate), ctx.predicate, method);
        currentScope = outer;
        inPredicate = previous;
        return method.equals("find") ? new ReLangType.OptionalType(list.element()) : ReLangType.BoolType.INSTANCE;
    }

    private ReLangType coordinate(ReLangParser.ExprContext ctx, String kind, ReLangParser.ExprContext left,
                                  ReLangParser.ExprContext right, ReLangType.AwaitableType a, ReLangType.AwaitableType b) {
        var children = new ArrayList<ReLangType>();
        var shape = shapes.get(left);
        if (shape != null && shape.kind().equals(kind)) children.addAll(shape.children());
        else children.add(a);
        var rightShape = shapes.get(right);
        if (rightShape != null && rightShape.kind().equals(kind)) children.addAll(rightShape.children());
        else children.add(b);
        shapes.put(ctx, new Shape(kind, List.copyOf(children), List.of()));
        var results = children.stream().map(t -> ((ReLangType.AwaitableType) t).inner()).toList();
        var distinct = results.stream().distinct().toList();
        return new ReLangType.AwaitableType(kind.equals("and") ? new ReLangType.ProductType(results)
                : distinct.size() == 1 ? distinct.getFirst() : new ReLangType.UnionType(distinct));
    }

    @Override
    public ReLangType visitExprReceive(ReLangParser.ExprReceiveContext ctx) {
        shapes.put(ctx, Shape.primitive());
        var name = ctx.ID().getText();
        var declaration = userTypes.get(name);
        if (declaration == null || declaration.kind() != DeclarationKind.SIGNAL) {
            addError(ctx, TypeDiagnostics.unknownType(name));
        }
        return new ReLangType.AwaitableType(new ReLangType.UserType(name));
    }

    @Override
    public ReLangType visitExprPropagate(ReLangParser.ExprPropagateContext ctx) {
        var type = visit(ctx.expr());
        if (type instanceof ReLangType.UnionType union) {
            var successes = union.alternatives().stream().filter(t -> !(t instanceof ReLangType.FailureType)).toList();
            return successes.size() == 1 ? successes.getFirst() : new ReLangType.UnionType(successes);
        }
        return type.unwrapOptional();
    }

    @Override
    public ReLangType visitExprHandleMethod(ReLangParser.ExprHandleMethodContext ctx) {
        var type = visit(ctx.expr());
        var name = ctx.ID().getText();
        if (type instanceof ReLangType.AwaitableType handle) {
            switch (name) {
                case "isResolved", "isSucceeded", "isFailed" -> { return ReLangType.BoolType.INSTANCE; }
                case "resolvedAt" -> { return new ReLangType.OptionalType(ReLangType.TimestampType.INSTANCE); }
                case "data" -> { return new ReLangType.OptionalType(handle.inner()); }
                case "failure" -> { return new ReLangType.OptionalType(ReLangType.FailureType.INSTANCE); }
                case "awaitables" -> {
                    var shape = shapes.get(ctx.expr());
                    if (shape != null && !shape.children().isEmpty()) {
                        inspected.put(ctx, shape);
                        return new ReLangType.ProductType(shape.children());
                    }
                }
            }
        }
        addError(ctx, TypeDiagnostics.unknownFieldOnType(name, type));
        return ReLangType.UnknownType.INSTANCE;
    }

    // ---- Visitor overrides: Product ----

    @Override
    public ReLangType visitExprProduct(ReLangParser.ExprProductContext ctx) {
        var leftType = visit(ctx.left);
        var rightType = visit(ctx.right);
        // Flatten nested products
        var components = new ArrayList<ReLangType>();
        if (leftType instanceof ReLangType.ProductType lp) {
            components.addAll(lp.components());
        } else {
            components.add(leftType);
        }
        if (rightType instanceof ReLangType.ProductType rp) {
            components.addAll(rp.components());
        } else {
            components.add(rightType);
        }
        return new ReLangType.ProductType(components);
    }

    // ---- Visitor overrides: Variables ----

    @Override
    public ReLangType visitExprId(ReLangParser.ExprIdContext ctx) {
        var name = ctx.ID().getText();
        var type = currentScope.lookup(name);
        if (type == null) {
            addUndefinedOrOutOfScopeError(ctx, name);
            return ReLangType.UnknownType.INSTANCE;
        }
        var declaration = currentScope.lookupDeclaration(name);
        if (unresolvedBindings.contains(declaration)) markInvalid(ctx);
        intInputs.read(ctx, declaration);
        var shape = inferredShapes.get(declaration);
        if (shape != null) shapes.put(ctx, shape);
        return type;
    }

    @Override
    public ReLangType visitExprParen(ReLangParser.ExprParenContext ctx) {
        var type = visit(ctx.expr());
        if (shapes.containsKey(ctx.expr())) shapes.put(ctx, shapes.get(ctx.expr()));
        return type;
    }

    // ---- Visitor overrides: Function call ----

    @Override
    public ReLangType visitExprCall(ReLangParser.ExprCallContext ctx) {
        var funcName = ctx.ID().getText();
        var sig = functionSignatures.get(funcName);
        if (sig == null) {
            addError(ctx, TypeDiagnostics.unknownFunction(funcName));
            return ReLangType.UnknownType.INSTANCE;
        }

        if (sig.declarationRange() == null && sig.returnType() instanceof ReLangType.AwaitableType) {
            shapes.put(ctx, Shape.primitive());
        }
        var expectedSignature = signatureFor(sig);
        var callArgs = ctx.callArguments() != null ? ctx.callArguments().callArg() : List.<ReLangParser.CallArgContext>of();
        var argCount = callArgs.size();
        var parameterCount = sig.params().size();
        if (argCount > parameterCount) {
            addError(
                    ctx,
                    TypeDiagnostics.arityAtMost(funcName, parameterCount, argCount, expectedSignature),
                    declarationNote("Function declared here", sig.declarationRange())
            );
        }

        var assigned = new boolean[parameterCount];
        var boundArguments = new ReLangParser.ExprContext[parameterCount];
        var seenNamed = false;
        var nextPositional = 0;

        for (var callArg : callArgs) {
            switch (callArg) {
                case ReLangParser.CallArgPositionalContext positional -> {
                    if (seenNamed) {
                        addError(callArg, TypeDiagnostics.positionalAfterNamedArgument(funcName, expectedSignature));
                        continue;
                    }
                    if (nextPositional >= parameterCount) {
                        continue;
                    }
                    argumentIndices.put(callArg, nextPositional);
                    assigned[nextPositional] = true;
                    boundArguments[nextPositional] = positional.expr();
                    nextPositional++;
                }
                case ReLangParser.CallArgNamedContext named -> {
                    seenNamed = true;
                    var argumentName = named.ID().getText();
                    var parameterIndex = funcName.equals("timer") && argumentName.equals("at")
                            ? 0 : findParameterIndex(sig, argumentName);
                    if (parameterIndex < 0) {
                        addError(
                                named,
                                TypeDiagnostics.unknownNamedArgument(funcName, argumentName, expectedSignature),
                                declarationNote("Function declared here", sig.declarationRange())
                        );
                        continue;
                    }
                    if (assigned[parameterIndex]) {
                        addError(
                                named,
                                TypeDiagnostics.duplicateNamedArgument(funcName, argumentName, expectedSignature),
                                declarationNote("Parameter declared here", sig.params().get(parameterIndex).declarationRange())
                        );
                        continue;
                    }
                    argumentIndices.put(callArg, parameterIndex);
                    assigned[parameterIndex] = true;
                    boundArguments[parameterIndex] = named.expr();
                }
                default -> {}
            }
        }

        var assignedRequiredCount = 0;
        for (var i = 0; i < sig.requiredCount(); i++) {
            if (assigned[i]) {
                assignedRequiredCount++;
            }
        }
        if (assignedRequiredCount < sig.requiredCount()) {
            addError(
                    ctx,
                    TypeDiagnostics.arityAtLeast(funcName, sig.requiredCount(), argCount, expectedSignature),
                    declarationNote("Function declared here", sig.declarationRange())
            );
        }

        for (var i = 0; i < parameterCount; i++) {
            var argExpr = boundArguments[i];
            if (argExpr == null) {
                continue;
            }
            var argType = visit(argExpr);
            intInputs.write(sig.params().get(i).declarationRange(), argExpr);
            var paramType = sig.params().get(i).type();
            if (funcName.equals("timer") && callArgs.getFirst() instanceof ReLangParser.CallArgNamedContext named) {
                paramType = named.ID().getText().equals("at") ? ReLangType.TimestampType.INSTANCE : ReLangType.DurationType.INSTANCE;
            }
            if (paramType instanceof ReLangType.UnknownType || argType instanceof ReLangType.UnknownType) {
                continue;
            }
            if (!fitsSlot(argType, paramType)) {
                var parameterRange = sig.params().get(i).declarationRange();
                var label = argExpr.getParent() instanceof ReLangParser.CallArgNamedContext named
                        ? "'" + named.ID().getText() + "'" : Integer.toString(i + 1);
                addMismatch(argExpr, paramType,
                        (expected, actual) -> TypeDiagnostics.argumentTypeMismatch(funcName, label, expected, actual),
                        declarationNote("Parameter declared here", parameterRange)
                );
            }
        }

        // During return type inference, if the called function's return type is still pending
        // (null) and it's currently being inferred, we have a recursive call needing explicit annotation
        if (sig.declarationRange() != null && unresolvedBindings.contains(sig.declarationRange())) markInvalid(ctx);
        var returnType = sig.returnType();
        if (returnType == null) {
            if (inferring.contains(funcName)) {
                addError(ctx, TypeDiagnostics.recursiveReturnTypeInference(funcName));
            }
            return ReLangType.UnknownType.INSTANCE;
        }
        return returnType;
    }

    // ---- Visitor overrides: Await ----

    @Override
    public ReLangType visitExprAwait(ReLangParser.ExprAwaitContext ctx) {
        var inner = visit(ctx.expr());
        if (inPredicate) addError(ctx, TypeDiagnostics.awaitInPredicate());
        if (inner instanceof ReLangType.AwaitableType awaitable) {
            if (awaitable.inner() instanceof ReLangType.UnknownType) return awaitable.inner();
            return new ReLangType.UnionType(List.of(awaitable.inner(), ReLangType.FailureType.INSTANCE));
        }
        if (inner instanceof ReLangType.UnknownType) {
            return ReLangType.UnknownType.INSTANCE;
        }
        addError(ctx, TypeDiagnostics.invalidAwaitOperand(inner));
        return ReLangType.UnknownType.INSTANCE;
    }

    // ---- Visitor overrides: Field access and construction ----

    @Override
    public ReLangType visitExprFieldAccess(ReLangParser.ExprFieldAccessContext ctx) {
        var receiverType = visit(ctx.expr());
        var fieldName = ctx.ID().getText();

        if (receiverType instanceof ReLangType.AwaitableType) {
            var shape = shapes.get(ctx.expr());
            if (shape != null && shape.kind().equals("primitive")
                    && (fieldName.equals("id") || fieldName.equals("createdAt"))) {
                inspected.put(ctx, shape);
                return fieldName.equals("id") ? ReLangType.StringType.INSTANCE : ReLangType.TimestampType.INSTANCE;
            }
        }
        if (receiverType instanceof ReLangType.FailureType || receiverType instanceof ReLangType.UnionType) {
            if (Set.of("meta", "variant", "message", "operation", "cause").contains(fieldName)) return ReLangType.UnknownType.INSTANCE;
        }
        if (receiverType instanceof ReLangType.UserType ut) {
            var typeInfo = userTypes.get(ut.name());
            if (typeInfo != null && typeInfo.fields().containsKey(fieldName)) {
                return typeInfo.fields().get(fieldName);
            }
            addError(
                    ctx,
                    TypeDiagnostics.unknownFieldInType(fieldName, ut.name()),
                    declarationNote("Type declared here", typeInfo != null ? typeInfo.declarationRange() : null)
            );
            return ReLangType.UnknownType.INSTANCE;
        }
        if (receiverType instanceof ReLangType.UnknownType) return ReLangType.UnknownType.INSTANCE;

        addError(ctx, TypeDiagnostics.unknownFieldOnType(fieldName, receiverType));
        return ReLangType.UnknownType.INSTANCE;
    }

    @Override
    public ReLangType visitExprConstruct(ReLangParser.ExprConstructContext ctx) {
        var typeName = ctx.ID().getText();
        var typeInfo = userTypes.get(typeName);
        if (typeInfo == null) {
            addError(ctx, TypeDiagnostics.unknownType(typeName));
            return ReLangType.UnknownType.INSTANCE;
        }

        // Check provided fields
        var providedFields = new HashSet<String>();
        for (var fi : ctx.fieldInit()) {
            var fieldName = fi.ID().getText();
            providedFields.add(fieldName);
            var exprType = visit(fi.expr());

            var expectedType = typeInfo.fields().get(fieldName);
            if (expectedType == null) {
                addError(
                        fi,
                        TypeDiagnostics.unknownFieldInConstruction(fieldName, typeName),
                        declarationNote("Type declared here", typeInfo.declarationRange())
                );
            } else if (!(exprType instanceof ReLangType.UnknownType) && !fitsSlot(exprType, expectedType)) {
                addMismatch(fi.expr(), expectedType,
                        (expected, actual) -> TypeDiagnostics.fieldTypeMismatch(fieldName, expected, actual),
                        declarationNote("Type declared here", typeInfo.declarationRange())
                );
            }
        }

        // Check all required fields are provided
        for (var requiredField : typeInfo.fields().keySet()) {
            if (!providedFields.contains(requiredField)) {
                addError(
                        ctx,
                        TypeDiagnostics.missingField(requiredField, typeName),
                        declarationNote("Type declared here", typeInfo.declarationRange())
                );
            }
        }

        return new ReLangType.UserType(typeName);
    }

    // ---- Visitor overrides: Statements ----

    @Override
    public ReLangType visitStatementLet(ReLangParser.StatementLetContext ctx) {
        var rhsType = visit(ctx.expr());
        var varName = ctx.ID().getText();

        if (ctx.typeRef() != null) {
            var declaredType = resolveType(ctx.typeRef());
            if (!(declaredType instanceof ReLangType.UnknownType) && !(rhsType instanceof ReLangType.UnknownType)) {
                if (!fitsSlot(rhsType, declaredType)) {
                    addMismatch(ctx.expr(), declaredType, TypeDiagnostics::declaredAssignmentMismatch,
                            declarationNote("Declared type " + declaredType.displayName(), rangeOf(ctx.typeRef())));
                }
            }
            types.put(ctx, declaredType);
            currentScope.define(varName, declaredType, sourceRangeFromToken(ctx.ID().getSymbol(), varName));
        } else {
            types.put(ctx, rhsType);
            var range = sourceRangeFromToken(ctx.ID().getSymbol(), varName);
            currentScope.define(varName, rhsType, range);
            var shape = shapes.get(ctx.expr());
            if (shape != null) inferredShapes.put(range, shape.alias(range));
        }
        var declaration = currentScope.lookupDeclaration(varName);
        if (invalid.contains(ctx.expr())) {
            unresolvedBindings.add(declaration);
        }
        intInputs.write(declaration, ctx.expr());
        return types.get(ctx);
    }

    @Override
    public ReLangType visitStatementAssignment(ReLangParser.StatementAssignmentContext ctx) {
        var assign = ctx.assignment();
        var varName = assign.ID().getText();
        var rhsType = visit(assign.expr());

        var existingType = currentScope.lookup(varName);
        if (existingType == null) {
            addUndefinedOrOutOfScopeError(ctx, varName);
        } else {
            var declarationRange = currentScope.lookupDeclaration(varName);
            intInputs.write(declarationRange, assign.expr());
            reassigned.add(declarationRange);
            // Check parameter immutability
            if (currentScope.isParameter(varName)) {
                addError(
                        ctx,
                        TypeDiagnostics.immutableParameterReassignment(varName),
                        declarationNote("Parameter declared here", declarationRange)
                );
            }
            // Check type compatibility
            if (!(existingType instanceof ReLangType.UnknownType) && !(rhsType instanceof ReLangType.UnknownType)) {
                if (!fitsSlot(rhsType, existingType)) {
                    addMismatch(assign.expr(), existingType, TypeDiagnostics::assignmentMismatch,
                            declarationNote("Variable declared here", declarationRange)
                    );
                }
            }
        }
        return rhsType;
    }

    @Override
    public ReLangType visitStatementIf(ReLangParser.StatementIfContext ctx) {
        var condType = visit(ctx.expr());
        checkBoolCondition(condType, ctx.expr(), "if");
        var thenType = visitBlock(ctx.block(0));
        var elseType = ctx.block().size() > 1 ? visitBlock(ctx.block(1)) : ReLangType.UnitType.INSTANCE;
        return unifyTypes(thenType, elseType);
    }

    @Override
    public ReLangType visitStatementIfNoParens(ReLangParser.StatementIfNoParensContext ctx) {
        var condType = visit(ctx.expr());
        checkBoolCondition(condType, ctx.expr(), "if");
        var thenType = visitBlock(ctx.block(0));
        var elseType = ctx.block().size() > 1 ? visitBlock(ctx.block(1)) : ReLangType.UnitType.INSTANCE;
        return unifyTypes(thenType, elseType);
    }

    @Override
    public ReLangType visitStatementWhile(ReLangParser.StatementWhileContext ctx) {
        var condType = visit(ctx.expr());
        checkBoolCondition(condType, ctx.expr(), "while");
        var savedInsideLoop = insideLoop;
        insideLoop = true;
        visitBlock(ctx.block());
        insideLoop = savedInsideLoop;
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementWhileNoParens(ReLangParser.StatementWhileNoParensContext ctx) {
        var condType = visit(ctx.expr());
        checkBoolCondition(condType, ctx.expr(), "while");
        var savedInsideLoop = insideLoop;
        insideLoop = true;
        visitBlock(ctx.block());
        insideLoop = savedInsideLoop;
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementForRange(ReLangParser.StatementForRangeContext ctx) {
        var startType = visit(ctx.expr(0));
        var endType = visit(ctx.expr(1));
        checkIntBound(startType, ctx.expr(0), "for-range start");
        checkIntBound(endType, ctx.expr(1), "for-range end");

        var loopScope = new Scope(currentScope);
        loopScope.define(
                ctx.ID().getText(),
                ReLangType.IntType.INSTANCE,
                sourceRangeFromToken(ctx.ID().getSymbol(), ctx.ID().getText())
        );
        var savedScope = currentScope;
        var savedInsideLoop = insideLoop;
        currentScope = loopScope;
        insideLoop = true;
        visitBlock(ctx.block());
        currentScope = savedScope;
        insideLoop = savedInsideLoop;
        registerOutOfScopeDeclarations(loopScope);
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementForRangeInclusive(ReLangParser.StatementForRangeInclusiveContext ctx) {
        var startType = visit(ctx.expr(0));
        var endType = visit(ctx.expr(1));
        checkIntBound(startType, ctx.expr(0), "for-range start");
        checkIntBound(endType, ctx.expr(1), "for-range end");

        var loopScope = new Scope(currentScope);
        loopScope.define(
                ctx.ID().getText(),
                ReLangType.IntType.INSTANCE,
                sourceRangeFromToken(ctx.ID().getSymbol(), ctx.ID().getText())
        );
        var savedScope = currentScope;
        var savedInsideLoop = insideLoop;
        currentScope = loopScope;
        insideLoop = true;
        visitBlock(ctx.block());
        currentScope = savedScope;
        insideLoop = savedInsideLoop;
        registerOutOfScopeDeclarations(loopScope);
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementReturn(ReLangParser.StatementReturnContext ctx) {
        var exprType = visit(ctx.expr());
        if (currentFunctionReturnType != null) {
            checkReturnType(exprType, currentFunctionReturnType, ctx.expr());
        }
        // During return type inference, track the return expression type
        if (inferredReturnFromStatements == null) {
            inferredReturnFromStatements = exprType;
        } else {
            inferredReturnFromStatements = unifyTypes(inferredReturnFromStatements, exprType);
        }
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementBreak(ReLangParser.StatementBreakContext ctx) {
        if (!insideLoop) {
            addError(ctx, TypeDiagnostics.breakOutsideLoop());
        }
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementContinue(ReLangParser.StatementContinueContext ctx) {
        if (!insideLoop) {
            addError(ctx, TypeDiagnostics.continueOutsideLoop());
        }
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementCheckpoint(ReLangParser.StatementCheckpointContext ctx) {
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementExpr(ReLangParser.StatementExprContext ctx) {
        return visit(ctx.expr());
    }

    // ---- Visitor overrides: Block ----

    @Override
    public ReLangType visitBlock(ReLangParser.BlockContext ctx) {
        var blockScope = new Scope(currentScope);
        var savedScope = currentScope;
        currentScope = blockScope;

        ReLangType lastType = ReLangType.UnitType.INSTANCE;
        for (var stmt : ctx.statement()) {
            lastType = visit(stmt);
        }

        currentScope = savedScope;
        registerOutOfScopeDeclarations(blockScope);
        return lastType;
    }

    // ---- Visitor overrides: If-else expression ----

    @Override
    public ReLangType visitExprIfElse(ReLangParser.ExprIfElseContext ctx) {
        var condType = visit(ctx.expr());
        checkBoolCondition(condType, ctx.expr(), "if");
        var thenType = visitBlock(ctx.block(0));
        var elseType = visitBlock(ctx.block(1));
        return unifyTypes(thenType, elseType);
    }

    // ---- Visitor overrides: Match expressions ----

    @Override
    public ReLangType visitExprMatchSubject(ReLangParser.ExprMatchSubjectContext ctx) {
        var subjectType = visit(ctx.expr());

        var results = new ArrayList<ReLangType>();
        for (var arm : ctx.matchArm()) {
            // Check pattern type vs subject type
            var patternCtx = arm.matchPattern();
            if (patternCtx instanceof ReLangParser.PatternExprContext pec) {
                var patType = visit(pec.expr());
                if (!(subjectType instanceof ReLangType.UnknownType) && !(patType instanceof ReLangType.UnknownType)) {
                    if (!patType.isAssignableTo(subjectType) && !subjectType.isAssignableTo(patType)) {
                        // Only error on clearly incompatible types, but be lenient
                    }
                }
            }
            // Visit arm body
            results.add(visitMatchBody(arm.matchBody()));
        }
        return matchResult(results);
    }

    @Override
    public ReLangType visitExprMatchSubjectless(ReLangParser.ExprMatchSubjectlessContext ctx) {
        var results = new ArrayList<ReLangType>();
        for (var arm : ctx.matchArm()) {
            var patternCtx = arm.matchPattern();
            if (patternCtx instanceof ReLangParser.PatternExprContext pec) {
                var patType = visit(pec.expr());
                // In subjectless match, non-wildcard patterns should evaluate to Bool
                if (!(patType instanceof ReLangType.UnknownType) && !(patType instanceof ReLangType.BoolType)) {
                    addError(pec, TypeDiagnostics.invalidSubjectlessMatchPattern(patType));
                }
            }
            // Wildcard and none patterns are always ok
            results.add(visitMatchBody(arm.matchBody()));
        }
        return matchResult(results);
    }

    private ReLangType matchResult(List<ReLangType> results) {
        // Join absence first so two earlier, unrelated arms cannot collapse to Unknown.
        // Arm visitation and evaluation still follow source order.
        var first = results.stream().filter(ReLangType::containsAbsence).findFirst();
        if (first.isPresent()) {
            results.remove(first.get());
            return results.stream().reduce(first.get(), this::unifyTypes);
        }
        return results.stream().reduce(this::unifyTypes).orElse(ReLangType.UnknownType.INSTANCE);
    }

    @Override
    public ReLangType visitMatchBody(ReLangParser.MatchBodyContext ctx) {
        if (ctx.block() != null) {
            return visitBlock(ctx.block());
        }
        return visit(ctx.expr());
    }

    // ---- Helpers ----

    private static int findParameterIndex(FunctionSignature signature, String parameterName) {
        for (var i = 0; i < signature.params().size(); i++) {
            if (signature.params().get(i).name().equals(parameterName)) {
                return i;
            }
        }
        return -1;
    }

    private static String signatureFor(FunctionSignature signature) {
        var params = new ArrayList<String>(signature.params().size());
        for (var i = 0; i < signature.params().size(); i++) {
            var parameter = signature.params().get(i);
            var hasDefault = i >= signature.requiredCount();
            var suffix = hasDefault ? " = ..." : "";
            params.add(parameter.name() + ": " + parameter.type().displayName() + suffix);
        }
        var returnType = signature.returnType() == null ? "Unknown" : signature.returnType().displayName();
        return signature.name() + "(" + String.join(", ", params) + "): " + returnType;
    }

    private void addUndefinedOrOutOfScopeError(org.antlr.v4.runtime.ParserRuleContext ctx, String name) {
        var declarationRange = outOfScopeDeclarations.get(name);
        if (declarationRange == null) {
            addError(ctx, TypeDiagnostics.undefinedVariable(name));
            return;
        }
        addError(
                ctx,
                TypeDiagnostics.outOfScopeVariable(name),
                declarationNote("Variable declared here", declarationRange)
        );
    }

    private void registerOutOfScopeDeclarations(Scope scope) {
        for (var entry : scope.localDeclarations().entrySet()) {
            outOfScopeDeclarations.put(entry.getKey(), entry.getValue());
        }
    }

    private void checkBoolCondition(ReLangType condType, org.antlr.v4.runtime.ParserRuleContext ctx, String keyword) {
        if (condType instanceof ReLangType.UnknownType) return;
        if (!(condType instanceof ReLangType.BoolType)) {
            addError(ctx, TypeDiagnostics.invalidCondition(keyword, condType));
        }
    }

    private void checkIntBound(ReLangType boundType, org.antlr.v4.runtime.ParserRuleContext ctx, String label) {
        if (boundType instanceof ReLangType.UnknownType) return;
        if (!(boundType instanceof ReLangType.IntType)) {
            addError(ctx, TypeDiagnostics.invalidRangeBound(label, boundType));
        }
    }

    /**
     * Unify two types for branches (if-else, match arms).
     * Preserve known absence through nested components, even alongside dynamic alternatives.
     */
    private ReLangType unifyTypes(ReLangType a, ReLangType b) {
        if (a.equals(b)) return a;
        if (!a.containsAbsence() && !b.containsAbsence()) return ReLangType.UnknownType.INSTANCE;
        if (a instanceof ReLangType.ListType left && b instanceof ReLangType.ListType right) {
            return new ReLangType.ListType(unifyTypes(left.element(), right.element()));
        }
        if (a instanceof ReLangType.ProductType left && b instanceof ReLangType.ProductType right
                && left.components().size() == right.components().size()) {
            var parts = new ArrayList<ReLangType>();
            for (int i = 0; i < left.components().size(); i++) {
                var x = left.components().get(i);
                var y = right.components().get(i);
                // Keep both products if joining unrelated siblings would lose a known restriction.
                if (!x.equals(y) && !x.containsAbsence() && !y.containsAbsence()) {
                    return new ReLangType.UnionType(List.of(a, b));
                }
                parts.add(unifyTypes(x, y));
            }
            return new ReLangType.ProductType(parts);
        }
        if (a instanceof ReLangType.NoneType) return optional(b);
        if (b instanceof ReLangType.NoneType) return optional(a);
        // Unknown accepts any assignment, but must never erase a known alternative during inference.
        if (a instanceof ReLangType.OptionalType optA && b.equals(optA.inner())) return a;
        if (b instanceof ReLangType.OptionalType optB && a.equals(optB.inner())) return b;
        return new ReLangType.UnionType(List.of(a, b));
    }

    private static ReLangType optional(ReLangType type) {
        if (type instanceof ReLangType.OptionalType || type instanceof ReLangType.UnionType
                && ReLangType.NoneType.INSTANCE.isAssignableTo(type)) return type;
        return new ReLangType.OptionalType(type);
    }

    private String snippet(ParserRuleContext ctx) {
        return source.getText(Interval.of(ctx.start.getStartIndex(), ctx.stop.getStopIndex()));
    }

    private SourceRange rangeOf(ParserRuleContext ctx) {
        return sourceRangeFromToken(ctx.start, snippet(ctx));
    }

    private void addError(ParserRuleContext ctx, TypeDiagnostics.Spec diagnostic) {
        addError(ctx, diagnostic, List.of());
    }

    private void markInvalid(ParserRuleContext node) {
        while (node != null && invalid.add(node)) node = node.getParent();
    }

    private void addError(ParserRuleContext ctx, TypeDiagnostics.Spec diagnostic, List<DiagnosticNote> notes) {
        markInvalid(ctx);
        int line = ctx.start.getLine();
        int col = ctx.start.getCharPositionInLine();
        var key = new DiagnosticKey(diagnostic.code().value(), line, col);
        if (!emittedDiagnostics.add(key)) return;
        errors.add(new TypeError(key.code(), line, col, diagnostic.message(), snippet(ctx), diagnostic.help(),
                notes, diagnostic.expected(), diagnostic.actual()));
    }

    private static List<DiagnosticNote> declarationNote(String message, SourceRange range) {
        if (range == null) {
            return List.of();
        }
        return List.of(new DiagnosticNote(message, range));
    }

    private static SourceRange sourceRangeFromToken(Token token, String snippet) {
        if (token == null) {
            return null;
        }
        return SourceRange.fromSnippet(token.getLine(), token.getCharPositionInLine(), snippet);
    }
}
