package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.DiagnosticFix;
import com.relang.diagnostics.DiagnosticTextEdit;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.diagnostics.DiagnosticNote;
import com.relang.diagnostics.SourceRange;
import com.relang.nodes.HttpBinding;
import com.relang.nodes.PaymentBinding;
import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.misc.Interval;
import org.antlr.v4.runtime.tree.ParseTree;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Static type checker for ReLang, implemented as an ANTLR visitor.
 * <p>
 * Like Kotlin, every expression must have a concrete type. Untyped code is rejected:
 * <ul>
 *   <li>All function parameters must have type annotations</li>
 *   <li>Return types may be omitted for non-recursive functions (inferred from body)</li>
 *   <li>Recursive functions without explicit return types are rejected</li>
 *   <li>Variables must be declared with {@code let} or {@code var} before use</li>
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

    private static final ReLangType OPTIONAL_STRING = new ReLangType.OptionalType(ReLangType.StringType.INSTANCE);
    private ModuleLinker linker;
    private final Map<ReLangParser.ExprStringContext, List<Literals.Part>> templates = new IdentityHashMap<>();
    private final Map<ReLangParser.CallArgContext, Integer> argumentIndices = new IdentityHashMap<>();
    private final Map<ReLangParser.ExprCallContext, FunctionSignature> callSignatures = new IdentityHashMap<>();
    private final Map<ReLangParser.ExprIdContext, ReLangParser.ExprContext> initialReads = new IdentityHashMap<>();
    private final Set<ReLangParser.ExprIdContext> absentReads = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<ReLangParser.ExprIdContext, ReLangParser.ExprContext> constantReads = new IdentityHashMap<>();
    private final Map<SourceRange, ReLangParser.ConstantContext> constants = new HashMap<>();
    private final Scope moduleScope = new Scope(null);
    private final Map<ParserRuleContext, ReLangType> types = new IdentityHashMap<>();
    private final Map<ParserRuleContext, Map<SourceRange, ReLangType>> resumeTypes = new IdentityHashMap<>();
    private final Map<ReLangParser.ExprContext, List<ReLangType>> listOperandTypes = new IdentityHashMap<>();
    private final Map<ParserRuleContext, ReLangType> bindingAlternativesBySource = new IdentityHashMap<>();
    private record Local(String name, ReLangParser.StatementLetContext owner) {}
    private final Map<SourceRange, Local> locals = new LinkedHashMap<>();
    private final Map<SourceRange, Integer> firstBindingWrites = new HashMap<>();
    private final Map<ParserRuleContext, Set<SourceRange>> writes = new IdentityHashMap<>();
    private final Map<ParserRuleContext, Map<SourceRange, EmptyParts>> loopOrigins = new IdentityHashMap<>();
    private final Set<ReLangParser.ExprFieldAccessContext> executionFields = new HashSet<>();
    private final Set<ReLangParser.ExprIdContext> selfReads = new HashSet<>();
    private final Set<ParserRuleContext> repeatedReads = new HashSet<>();
    private final Map<SourceRange, ReLangType> initialReadTypes = new HashMap<>();
    private CharStream source;
    private final List<ReLangDiagnostic> warnings = new ArrayList<>();
    private final List<ReLangParser.ExprCallContext> warningCalls = new ArrayList<>();
    private final Set<ParserRuleContext> invalid = new HashSet<>();
    private final Set<ParserRuleContext> nonCompleting = new HashSet<>();
    private final Set<ParserRuleContext> legacyDynamicValues = new HashSet<>();
    private final Set<SourceRange> legacyDynamicBindings = new HashSet<>();
    private final Set<ParserRuleContext> contextualEmptyValues = new HashSet<>();
    private final Map<ParserRuleContext, List<ParserRuleContext>> listSources = new IdentityHashMap<>();
    private record ListContext(ParserRuleContext value, ReLangType expected) {}
    private record Projection(ParserRuleContext source, ProductPath path, boolean loop, ReLangParser.BindingContext binding) {
        ListContext context(ReLangType expected) {
            // The context belongs only to the selected leaf. An unknown sibling supplies no evidence.
            var missing = ReLangType.UnknownType.INSTANCE;
            for (var step = path; step != null; step = step.parent()) {
                expected = new ReLangType.ProductType(step.index() == 0
                        ? List.of(expected, missing) : List.of(missing, expected));
            }
            // Assignments can form cycles through loop bindings. Bound the synthesized
            // context before it is hashed, just as for other inferred types.
            return new ListContext(source, TypeExpansionLimit.inferred(loop ? new ReLangType.ListType(expected) : expected));
        }
    }
    private final List<ListContext> listContexts = new ArrayList<>();
    private final List<ListContext> siblingContexts = new ArrayList<>();
    private final List<ListContext> inferredReturnContexts = new ArrayList<>();
    private final Map<ReLangParser.ExprAppendContext, List<ListContext>> appendContexts = new LinkedHashMap<>();
    private final Map<ReLangParser.ExprContext, ReLangType> destinations = new IdentityHashMap<>();
    private final Map<SourceRange, Projection> projectedBindings = new HashMap<>();
    private final Map<ParserRuleContext, Projection> projectedReads = new IdentityHashMap<>();
    private final Map<ReLangParser.ExprListContext, TypeErrorSite> pendingLists = new LinkedHashMap<>();
    private record TypeErrorSite(ParserRuleContext at, TypeDiagnostics.Spec diagnostic) {}
    private final Set<SourceRange> contextualEmptyBindings = new HashSet<>();
    private final Map<ParserRuleContext, EmptyParts> mixedValues = new IdentityHashMap<>();
    private final Map<SourceRange, EmptyParts> mixedBindings = new HashMap<>();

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
    private final Map<String, List<FunctionSignature>> runtimeOverloads = new HashMap<>();
    private final Map<String, ReLangParser.FunctionContext> functionDeclarations = new LinkedHashMap<>();
    private final Map<String, SourceRange> outOfScopeDeclarations = new HashMap<>();
    private Scope currentScope = new Scope(null);
    private ReLangType currentFunctionReturnType = null;
    private boolean currentReturnInferred;
    private boolean checkingFieldDefault;
    private List<ReLangParser.ExprContext> currentResults;
    private boolean insideLoop = false;
    private final Map<String, ReLangParser.DeclAliasContext> aliases = new LinkedHashMap<>();
    private final Map<String, ReLangType> expanded = new HashMap<>();
    private final Set<String> expanding = new HashSet<>();
    private final Set<String> typeNames = new HashSet<>();

    // Only contiguous operators share an identity. A binding or parentheses end the chain.
    private final Map<ReLangParser.ExprContext, String> flattenedJoins = new IdentityHashMap<>();
    private final Map<ReLangParser.ExprContext, List<ReLangType>> chains = new IdentityHashMap<>();

    /** Tracks which functions are currently being inferred, to detect recursion. */
    private final Set<String> inferring = new HashSet<>();
    private final Map<String, InferredResult> inferredBodies = new HashMap<>();
    private final Map<ReLangParser.ExprContext, InferredResult> inferredDefaultExits = new IdentityHashMap<>();
    private final Set<ReLangParser.ExprContext> inferringDefaultExits = new HashSet<>();
    private final Map<ReLangParser.ExprContext, String> recursiveDefaults = new LinkedHashMap<>();
    private Map<ReLangParser.ExprContext, InferredResult> previousDefaultExits = Map.of();
    /** During return type inference, tracks the type seen in explicit return statements. */
    private ReLangType inferredReturnFromStatements = null;

    private final Map<String, UserTypeInfo> userTypes = new HashMap<>();
    private final Map<ReLangParser.MatchPatternContext, ReLangType> patternSources = new IdentityHashMap<>();
    private final Set<SourceRange> patternBindings = new HashSet<>();
    private final Map<String, FunctionSignature> constructors = new LinkedHashMap<>();
    private final Map<String, ReLangParser.DeclTypeContext> records = new LinkedHashMap<>();

    public enum DeclarationKind { RECORD, SIGNAL }

    public record UserTypeInfo(String name, DeclarationKind kind,
                               Map<String, ReLangType> fields, SourceRange declarationRange) {}

    // ---- Inner classes ----

    private static class Scope {
        private final Scope parent;
        private final Map<String, ReLangType> variables = new HashMap<>();
        private final Map<String, SourceRange> declarations = new HashMap<>();
        private final Set<String> parameters = new HashSet<>();
        // A later declaration in this same scope can hide a still-live slot by name.
        private final Set<SourceRange> optionalSlots = new HashSet<>();
        private final Map<SourceRange, ReLangType> refinements = new HashMap<>();
        // Mutations affect the join of alternative bodies, never their siblings.
        private Set<SourceRange> branchWrites;

        ReLangType refined(SourceRange range) {
            var type = refinements.get(range);
            if (type != null || parent == null || branchWrites != null && branchWrites.contains(range)) return type;
            return parent.refined(range);
        }

        void invalidate(SourceRange range) {
            refinements.remove(range);
            if (branchWrites != null) branchWrites.add(range);
            else if (parent != null) parent.invalidate(range);
        }

        Scope(Scope parent) {
            this.parent = parent;
        }

        void define(String name, ReLangType type, SourceRange declarationRange) {
            variables.put(name, type);
            declarations.put(name, declarationRange);
            if (admitsAbsence(type)) optionalSlots.add(declarationRange);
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

    static void findShadowedNamespaces(ReLangParser.SourceContext tree, ModuleLinker.Unit unit) {
        var visitor = new ReLangTypeChecker().new BindingWrites();
        visitor.namespaceProbe = unit;
        visitor.visit(tree);
    }

    /** Discover which locals need a reassignment domain before checking their reads, including loop back edges. */
    private final class BindingWrites extends ReLangBaseVisitor<Void> {
        private final Map<SourceRange, Integer> declarationRepeatDepths = new HashMap<>();
        private final Set<String> assignmentTargets = new HashSet<>();
        private Scope scope = new Scope(null);
        private int repeatDepth;
        private List<ParserRuleContext> trackedWrites = new ArrayList<>();
        private ModuleLinker.Unit namespaceProbe;

        private void checkShadow(Token token) {
            if (namespaceProbe == null) return;
            var name = token.getText();
            int dot = name.indexOf('.');
            if (scope.isDefined(dot < 0 ? name : name.substring(0, dot))) {
                namespaceProbe.shadowed.add(token.getStartIndex());
            }
        }

        private Void withScope(Scope parent, Runnable body) {
            var saved = scope;
            scope = new Scope(parent);
            body.run();
            scope = saved;
            return null;
        }

        private void declare(Token token, String name) {
            var declaration = sourceRangeFromToken(token, name);
            declarationRepeatDepths.put(declaration, repeatDepth);
            scope.define(name, ReLangType.UnknownType.INSTANCE, declaration);
        }

        private void trackWrites(ParserRuleContext owner, Runnable body) {
            trackedWrites.add(owner);
            body.run();
            trackedWrites.removeLast();
        }

        private Void withRepeatedEvaluation(ParserRuleContext owner, Runnable body) {
            repeatDepth++;
            trackWrites(owner, body);
            repeatDepth--;
            return null;
        }

        @Override public Void visitTerminal(org.antlr.v4.runtime.tree.TerminalNode node) {
            if (node.getParent() instanceof ReLangParser.ExprCallContext
                    || node.getParent() instanceof ReLangParser.ExprTrailingLambdaContext) checkShadow(node.getSymbol());
            if (linker != null && node.getSymbol().getType() == ReLangParser.ID) {
                switch (node.getParent()) {
                    case ReLangParser.TypeRefAtomContext ignored -> linker.bind(node.getSymbol());
                    case ReLangParser.ExprCallContext ignored -> linker.bind(node.getSymbol());
                    case ReLangParser.ExprTrailingLambdaContext ignored -> linker.bind(node.getSymbol());
                    case ReLangParser.ExprReceiveContext ignored -> linker.bind(node.getSymbol());
                    default -> {}
                }
            }
            return null;
        }

        @Override public Void visitFunctionBlock(ReLangParser.FunctionBlockContext ctx) {
            return withScope(null, () -> super.visitFunctionBlock(ctx));
        }

        @Override public Void visitFunctionExpr(ReLangParser.FunctionExprContext ctx) {
            return withScope(null, () -> super.visitFunctionExpr(ctx));
        }

        @Override public Void visitBlock(ReLangParser.BlockContext ctx) {
            return withScope(scope, () -> super.visitBlock(ctx));
        }

        @Override public Void visitCatchHandler(ReLangParser.CatchHandlerContext ctx) {
            return withScope(scope, () -> {
                declare(ctx.ID().getSymbol(), ctx.ID().getText());
                super.visitCatchHandler(ctx);
            });
        }

        @Override public Void visitDeclType(ReLangParser.DeclTypeContext ctx) {
            return withScope(null, () -> {
                for (var field : ctx.fieldDecl()) {
                    visit(field);
                    declare(field.ID().getSymbol(), field.ID().getText());
                }
            });
        }

        @Override public Void visitTypedParam(ReLangParser.TypedParamContext ctx) {
            super.visitTypedParam(ctx);
            declare(ctx.ID().getSymbol(), ctx.ID().getText());
            return null;
        }

        @Override public Void visitMatchArm(ReLangParser.MatchArmContext ctx) {
            return withScope(scope, () -> super.visitMatchArm(ctx));
        }

        @Override public Void visitPatternBinding(ReLangParser.PatternBindingContext ctx) {
            if (ctx.typeRefAtom() != null) visit(ctx.typeRefAtom());
            declare(ctx.ID().getSymbol(), ctx.ID().getText());
            return null;
        }

        @Override public Void visitStatementLet(ReLangParser.StatementLetContext ctx) {
            if (ctx.typeRef() != null) visit(ctx.typeRef());
            visit(ctx.expr());
            if (ctx.ID() != null) declareLocal(ctx.ID().getSymbol(), ctx);
            else if (ctx.recordBinding() != null) declareRecord(ctx.recordBinding(), ctx);
            else declareProduct(ctx.productBinding(), ctx);
            return null;
        }

        private void declareLocal(Token token, ReLangParser.StatementLetContext owner) {
            if (owner != null) locals.put(sourceRangeFromToken(token, token.getText()), new Local(token.getText(), owner));
            declare(token, token.getText());
        }

        private void declareRecord(ReLangParser.RecordBindingContext binding, ReLangParser.StatementLetContext owner) {
            for (var field : binding.fields) declareLocal(field, owner);
        }

        private void declareProduct(ReLangParser.ProductBindingContext group, ReLangParser.StatementLetContext owner) {
            for (var part : group.binding()) {
                if (part.ID() != null) declareLocal(part.ID().getSymbol(), owner);
                else if (part.recordBinding() != null) declareRecord(part.recordBinding(), owner);
                else declareProduct(part.productBinding(), owner);
            }
        }

        @Override public Void visitExprCoalesce(ReLangParser.ExprCoalesceContext ctx) {
            if (trackedWrites.isEmpty() || !presentLiteral(withoutParens(ctx.left))) return super.visitExprCoalesce(ctx);
            // Still resolve the skipped fallback and any loops within it. Its assignments
            // cannot reach a back edge of an enclosing loop.
            visit(ctx.left);
            var enclosing = trackedWrites;
            trackedWrites = new ArrayList<>();
            visit(ctx.right);
            trackedWrites = enclosing;
            return null;
        }

        @Override public Void visitAssignment(ReLangParser.AssignmentContext ctx) {
            if (linker != null && !scope.isDefined(ctx.ID().getText())) linker.bind(ctx.ID().getSymbol());
            var name = ctx.ID().getText();
            var declaration = scope.lookupDeclaration(name);
            if (declaration != null) {
                if (!ctx.assignmentOperator().getText().equals("=") && repeatDepth > declarationRepeatDepths.get(declaration)) {
                    repeatedReads.add(ctx);
                }
                // The old value remains visible until the right-hand side finishes.
                firstBindingWrites.merge(declaration, ctx.expr().stop.getStopIndex() + 1, Integer::min);
                if (!trackedWrites.isEmpty()) {
                    var origins = resetOrigins(ctx.expr());
                    for (var owner : trackedWrites) {
                        loopOrigins.computeIfAbsent(owner, key -> new HashMap<>())
                                .merge(declaration, origins, EmptyParts::common);
                    }
                }
            }
            // Track syntactic targets here so interpolation counts, but called function bodies do not.
            var added = assignmentTargets.add(name);
            visit(ctx.expr());
            if (added) assignmentTargets.remove(name);
            return null;
        }

        @Override public Void visitExprId(ReLangParser.ExprIdContext ctx) {
            checkShadow(ctx.ID().getSymbol());
            if (linker != null && !scope.isDefined(ctx.ID().getText())) linker.bind(ctx.ID().getSymbol());
            var name = ctx.ID().getText();
            var declaration = scope.lookupDeclaration(name);
            if (declaration == null && assignmentTargets.contains(name)) selfReads.add(ctx);
            if (declaration != null && repeatDepth > declarationRepeatDepths.get(declaration)) repeatedReads.add(ctx);
            return null;
        }

        @Override public Void visitStatementWhile(ReLangParser.StatementWhileContext ctx) {
            return withRepeatedEvaluation(ctx.block(), () -> super.visitStatementWhile(ctx));
        }

        @Override public Void visitStatementWhileNoParens(ReLangParser.StatementWhileNoParensContext ctx) {
            return withRepeatedEvaluation(ctx.block(), () -> super.visitStatementWhileNoParens(ctx));
        }

        @Override public Void visitStatementForRange(ReLangParser.StatementForRangeContext ctx) {
            return visitRange(ctx.expr(), ctx.ID().getSymbol(), ctx.block());
        }

        @Override public Void visitStatementForRangeInclusive(ReLangParser.StatementForRangeInclusiveContext ctx) {
            return visitRange(ctx.expr(), ctx.ID().getSymbol(), ctx.block());
        }

        @Override public Void visitStatementForList(ReLangParser.StatementForListContext ctx) {
            if (ctx.ID() != null) return visitRange(List.of(ctx.expr()), ctx.ID().getSymbol(), ctx.block());
            visit(ctx.expr());
            return withScope(scope, () -> withRepeatedEvaluation(ctx.block(), () -> {
                if (ctx.recordBinding() != null) declareRecord(ctx.recordBinding(), null);
                else declareProduct(ctx.productBinding(), null);
                visit(ctx.block());
            }));
        }

        private Void visitRange(List<ReLangParser.ExprContext> bounds, Token name, ReLangParser.BlockContext body) {
            bounds.forEach(this::visit);
            return withScope(scope, () -> withRepeatedEvaluation(body, () -> {
                declare(name, name.getText());
                visit(body);
            }));
        }

        @Override public Void visitTrailingLambda(ReLangParser.TrailingLambdaContext ctx) {
            if (namespaceProbe == null) return visitChildren(ctx);
            // During namespace discovery a folded xs.any may still be a local list
            // traversal. Its item must shadow imports in the same pass as xs.
            return withScope(scope, () -> {
                if (ctx.lambdaParameter().isEmpty()) declare(ctx.start, "it");
                for (var item : ctx.lambdaParameter()) declare(item.ID().getSymbol(), item.ID().getText());
                ctx.statement().forEach(this::visit);
            });
        }

        @Override public Void visitExprTraversal(ReLangParser.ExprTraversalContext ctx) {
            visit(ctx.receiver);
            if (ctx.initial != null) visit(ctx.initial);
            var body = ctx.trailingLambda();
            return withScope(scope, () -> withRepeatedEvaluation(body, () -> {
                if (body.lambdaParameter().isEmpty()) declare(ctx.method, "it");
                for (var item : body.lambdaParameter()) {
                    if (item.typeRef() != null) visit(item.typeRef());
                    declare(item.ID().getSymbol(), item.ID().getText());
                }
                body.statement().forEach(this::visit);
            }));
        }

        @Override public Void visitExprString(ReLangParser.ExprStringContext ctx) {
            try {
                for (var part : templates.computeIfAbsent(ctx, string -> Literals.string(string,
                        linker == null ? namespaceProbe : linker.unit(string.start)))) {
                    if (part instanceof Literals.Embedded embedded) visit(embedded.expression());
                }
            } catch (Literals.InterpolationError ignored) {
                // The checker reports malformed interpolation in its ordinary pass.
            }
            return null;
        }
    }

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

    public record ParamSignature(String name, ReLangType type, SourceRange declarationRange, boolean hasDefault) {
        public ParamSignature(String name, ReLangType type, SourceRange declarationRange) {
            this(name, type, declarationRange, false);
        }
    }

    // ---- Public API ----

    @Override
    public ReLangType visit(ParseTree tree) {
        ReLangType type;
        try {
            // Inference can duplicate a shared subtree just like an alias declaration.
            // Bound it before any provenance walk or insertion into checked slot metadata.
            type = TypeExpansionLimit.inferred(super.visit(tree));
        } catch (TypeExpansionLimit limit) {
            if (tree instanceof ParserRuleContext node) limit.at(node);
            throw limit;
        }
        if (tree instanceof ParserRuleContext node) {
            if (node instanceof ReLangParser.ExprContext || node instanceof ReLangParser.StatementContext
                    && !(node instanceof ReLangParser.StatementLetContext)) {
                types.put(node, type);
            }
            if (hasNonCompletingOperand(node)) nonCompleting.add(node);
            if (inferring.isEmpty() && (node instanceof ReLangParser.ExprAwaitContext || node instanceof ReLangParser.ExprCallContext)) {
                resumeTypes.put(node, resumeFacts());
            }
            if (node instanceof ReLangParser.ExprCatchContext fallback && fallback.handler != null) {
                inheritLegacyDynamic(node, type, List.of(fallback.left, fallback.handler.statement().getLast()));
            } else if (!(node instanceof ReLangParser.ExprCallContext || node instanceof ReLangParser.ExprTraversalContext
                    || node instanceof ReLangParser.ExprIfElseContext
                    || node instanceof ReLangParser.StatementIfContext || node instanceof ReLangParser.StatementIfNoParensContext
                    || node instanceof ReLangParser.ExprMatchSubjectContext || node instanceof ReLangParser.ExprMatchSubjectlessContext)) {
                inheritLegacyDynamic(node, type, node.getRuleContexts(ReLangParser.ExprContext.class));
            }
        }
        return type;
    }

    // Sample after operands and supplied arguments. A nested call can still mutate a guarded local.
    // Key by declaration so an outer slot remains protected across a shadowing block.
    private Map<SourceRange, ReLangType> resumeFacts() {
        var facts = new HashMap<SourceRange, ReLangType>();
        for (var scope = currentScope; scope != null && scope != moduleScope; scope = scope.parent) {
            for (var range : scope.optionalSlots) {
                var refined = currentScope.refined(range);
                if (refined instanceof ReLangType.NoneType || refined != null && !admitsAbsence(refined)) {
                    facts.put(range, refined);
                }
            }
        }
        return Map.copyOf(facts);
    }

    private boolean hasNonCompletingOperand(ParserRuleContext node) {
        // The right operand always runs for eager coordination or a Boolean that requires it.
        return switch (node) {
            case ReLangParser.ExprAndContext and -> nonCompleting.contains(and.left)
                    || (types.get(and) instanceof ReLangType.AwaitableType || isLiteralTrue(and.left))
                    && nonCompleting.contains(and.right);
            case ReLangParser.ExprOrContext or -> nonCompleting.contains(or.left)
                    || (types.get(or) instanceof ReLangType.AwaitableType
                    || withoutParens(or.left) instanceof ReLangParser.ExprFalseContext) && nonCompleting.contains(or.right);
            // The checker marks a terminating handler only when no success path exists.
            case ReLangParser.ExprCatchContext fallback -> nonCompleting.contains(fallback.left);
            case ReLangParser.ExprCoalesceContext fallback -> nonCompleting.contains(fallback.left)
                    || types.get(fallback.left) instanceof ReLangType.NoneType && nonCompleting.contains(fallback.right);
            // List steps account for skipped selectors and abrupt exits in visitCollectionStep.
            case ReLangParser.ExprIndexContext ignored -> false;
            case ReLangParser.ExprAppendContext ignored -> false;
            case ReLangParser.ExprPutContext ignored -> false;
            case ReLangParser.ExprTraversalContext traversal -> nonCompleting.contains(traversal.receiver);
            case ReLangParser.StatementAssignmentContext set -> nonCompleting.contains(set.assignment().expr());
            default -> node.getRuleContexts(ReLangParser.ExprContext.class).stream().anyMatch(nonCompleting::contains);
        };
    }

    public static CheckedSource parseAndCheck(Source source) {
        return parseAndCheck(source, List.of());
    }

    /** Additional builtins belong only to the caller's execution environment. */
    public static CheckedSource parseAndCheck(Source source, List<FunctionSignature> builtins) {
        return new ReLangTypeChecker().checkSource(source, builtins);
    }

    protected final CheckedSource checkSource(Source source, List<FunctionSignature> builtins) {
        return checkTree(source, ReLangTruffleParser.parseAntlr(source), builtins, null);
    }

    Set<String> recordNames() { return constructors.keySet(); }

    /** Constructor names and their concrete record types, including transparent aliases. */
    public static Map<String, String> recordConstructors(Source source) {
        var checker = new ReLangTypeChecker();
        checker.checkTypeDeclarations(source, ReLangTruffleParser.parseAntlr(source), null);
        var names = new LinkedHashMap<String, String>();
        for (var name : checker.typeNames) {
            var target = checker.nominalName(name);
            if (checker.constructors.containsKey(target)) names.put(name, target);
        }
        return Map.copyOf(names);
    }

    Map<String, String> nominalAliases() {
        var names = new HashMap<String, String>();
        expanded.forEach((alias, type) -> {
            if (type instanceof ReLangType.UserType nominal) names.put(alias, nominal.name());
        });
        return Map.copyOf(names);
    }

    void checkTypeDeclarations(Source file, ReLangParser.SourceContext tree, ModuleLinker linker) {
        this.linker = linker;
        source = tree.start.getInputStream();
        if (linker != null) {
            var visitor = new BindingWrites();
            for (var declaration : tree.typeDecl()) {
                if (declaration instanceof ReLangParser.DeclAliasContext alias) visitor.visit(alias.typeRef());
                if (declaration instanceof ReLangParser.DeclTypeContext record) {
                    for (var field : record.fieldDecl()) visitor.visit(field.typeRef());
                }
            }
        }
        collectTypes(tree);
        if (!errors.isEmpty()) {
            throw new ReLangTypeCheckException(errors, file.getName(), file.getCharacters().toString());
        }
    }

    CheckedSource checkTree(Source source, ReLangParser.SourceContext tree,
                            List<FunctionSignature> builtins, ModuleLinker linker) {
        this.linker = linker;
        for (var signature : builtins) registerRuntime(signature);
        var errors = check(tree);
        if (!errors.isEmpty()) {
            throw new ReLangTypeCheckException(errors, source.getName(), source.getCharacters().toString());
        }
        return new CheckedSource(source, tree, types, functionSignatures, constructors,
                templates, callSignatures, argumentIndices, constantReads, executionFields,
                patternSources, flattenedJoins, resumeTypes, listOperandTypes, getWarnings());
    }

    /**
     * Run the type checker on a parsed source tree.
     * @return list of type errors (empty if code is well-typed)
     */
    public List<TypeError> check(ReLangParser.SourceContext tree) {
        try {
            return checkProgram(tree);
        } catch (TypeExpansionLimit limit) {
            // Stop this pass. Continuing with an unknown type could expand later aliases or joins again.
            addError(limit.site() == null ? tree : limit.site(), TypeDiagnostics.typeExpansionLimit());
            return List.copyOf(errors);
        }
    }

    private List<TypeError> checkProgram(ReLangParser.SourceContext tree) {
        source = tree.start.getInputStream();
        emittedDiagnostics.clear();
        warnings.clear();
        warningCalls.clear();
        invalid.clear();
        nonCompleting.clear();
        bindingAlternativesBySource.clear();
        locals.clear();
        firstBindingWrites.clear();
        writes.clear();
        loopOrigins.clear();
        executionFields.clear();
        flattenedJoins.clear();
        selfReads.clear();
        repeatedReads.clear();
        initialReadTypes.clear();
        legacyDynamicValues.clear();
        legacyDynamicBindings.clear();
        contextualEmptyValues.clear();
        contextualEmptyBindings.clear();
        mixedValues.clear();
        mixedBindings.clear();
        inferredBodies.clear();
        inferredReturnContexts.clear();
        inferredDefaultExits.clear();
        inferringDefaultExits.clear();
        recursiveDefaults.clear();
        previousDefaultExits = Map.of();
        unresolvedBindings.clear();
        outOfScopeDeclarations.clear();
        new BindingWrites().visit(tree);

        // Pass 0: collect user type declarations
        collectTypes(tree);

        // Pass 1: register builtins and collect function signatures
        registerBuiltins();
        if (tree.module) collectModuleDeclarations(tree);
        else for (var declaration : tree.typeDecl()) {
            var id = declaration.getToken(ReLangParser.ID, 0).getSymbol();
            if (functionSignatures.containsKey(id.getText())) {
                addNameError(declaration, id, TypeDiagnostics.duplicateDeclaration("Binding", id.getText()));
            }
        }
        for (var func : tree.function()) {
            collectFunctionSignature(func);
        }

        // Pass 1.5: infer return types for functions without explicit annotation
        inferFunctionResults();

        // Pass 2: check function bodies
        resumeTypes.clear();
        listOperandTypes.clear();
        listContexts.clear();
        siblingContexts.clear();
        siblingContexts.addAll(inferredReturnContexts);
        appendContexts.clear();
        destinations.clear();
        projectedBindings.clear();
        projectedReads.clear();
        listSources.clear();
        absentReads.clear();
        initialReads.clear();
        pendingLists.clear();
        nonCompleting.clear();
        bindingAlternativesBySource.clear();
        initialReadTypes.clear();
        legacyDynamicValues.clear();
        legacyDynamicBindings.clear();
        contextualEmptyValues.clear();
        contextualEmptyBindings.clear();
        mixedValues.clear();
        mixedBindings.clear();
        records.values().forEach(this::checkFieldDefaults);
        functionDeclarations.values().forEach(this::checkFunctionBody);

        // Pass 3: check top-level commands
        var topScope = new Scope(null);
        currentScope = topScope;
        currentFunctionReturnType = null;
        outOfScopeDeclarations.clear();
        for (var cmd : tree.command()) {
            visit(cmd.statement());
        }

        checkListContexts();
        var written = new HashSet<ReLangParser.StatementLetContext>();
        for (var range : firstBindingWrites.keySet()) {
            var local = locals.get(range);
            if (local != null) written.add(local.owner());
        }
        locals.forEach((range, local) -> {
            var owner = local.owner();
            if (owner.start.getText().equals("var") && !firstBindingWrites.containsKey(range) && !invalid.contains(owner)) {
                boolean shared = written.contains(owner);
                warn(new ReLangDiagnostic(DiagnosticCodes.TYPE_NEVER_REASSIGNED, DiagnosticSeverity.WARNING,
                        "Variable '" + local.name() + "' is never reassigned", range, List.of(),
                        shared ? "Split the binding to declare this name with `let`."
                                : "Use `let` for a binding that never changes.",
                        shared ? List.of() : bindingFix(owner, "let")));
            }
        });
        warningCalls.sort(Comparator.comparingInt(call -> call.start.getStartIndex()));
        for (var call : warningCalls) {
            var signature = callSignatures.get(call);
            if (!invalid.contains(call) && !invalid.contains(functionDeclarations.get(signature.name()))
                    && !invalid.contains(records.get(signature.name()))) {
                warnRepeatedPositionalTypes(call);
            }
        }
        if (errors.isEmpty()) SequentialRequests.check(tree, callSignatures, argumentIndices, templates, types, absentReads, initialReads, this::warn);
        return List.copyOf(errors);
    }

    // ---- Pass 1: Signature collection ----

    private void collectModuleDeclarations(ReLangParser.SourceContext tree) {
        var names = new HashSet<>(functionSignatures.keySet());
        for (var child : tree.children) {
            if (!(child instanceof ParserRuleContext declaration)) continue;
            var id = declaration.getToken(ReLangParser.ID, 0);
            if (!names.add(id.getText())) {
                addError(declaration, TypeDiagnostics.duplicateDeclaration("Module member", id.getText()));
            }
            if (declaration instanceof ReLangParser.ConstantContext constant) collectConstant(constant);
        }
    }

    private void collectConstant(ReLangParser.ConstantContext constant) {
        var value = constant.expr();
        boolean scalar = value instanceof ReLangParser.ExprIntContext || value instanceof ReLangParser.ExprFloatContext
                || value instanceof ReLangParser.ExprDurationContext || value instanceof ReLangParser.ExprBytesContext
                || value instanceof ReLangParser.ExprTrueContext || value instanceof ReLangParser.ExprFalseContext
                || value instanceof ReLangParser.ExprUnitContext || value instanceof ReLangParser.ExprNoneContext;
        if (value instanceof ReLangParser.ExprStringContext string) {
            try {
                scalar = templates.computeIfAbsent(string, Literals::string).stream()
                        .noneMatch(Literals.Embedded.class::isInstance);
            } catch (Literals.InterpolationError error) {
                scalar = false;
            }
        }
        ReLangType type = ReLangType.UnknownType.INSTANCE;
        if (!scalar) {
            addError(value, TypeDiagnostics.invalidConstant());
        } else {
            var literal = visit(value);
            type = constant.typeRef() == null ? literal : resolveType(constant.typeRef());
            if (!fitsCheckedSlot(value, literal, type)) {
                addMismatch(value, type, TypeDiagnostics::declaredAssignmentMismatch,
                        declarationNote("Declared type " + type.displayName(), rangeOf(constant.typeRef())));
            }
        }
        var name = constant.ID().getText();
        var range = sourceRangeFromToken(constant.ID().getSymbol(), name);
        moduleScope.define(name, type, range);
        constants.put(range, constant);
        types.put(constant, type);
    }

    static Set<String> builtinNames(List<FunctionSignature> extra) {
        var checker = new ReLangTypeChecker();
        checker.registerBuiltins();
        extra.forEach(checker::registerRuntime);
        return checker.functionSignatures.keySet();
    }

    private static final List<FunctionSignature> BUILTINS = List.of(
        new FunctionSignature("timer",
                List.of(new ParamSignature("d", ReLangType.DurationType.INSTANCE, null)), 1,
                ReLangType.AwaitableType.primitive(ReLangType.TimestampType.INSTANCE), null),
        new FunctionSignature("timer",
                List.of(new ParamSignature("at", ReLangType.TimestampType.INSTANCE, null)), 1,
                ReLangType.AwaitableType.primitive(ReLangType.TimestampType.INSTANCE), null),
        new FunctionSignature("request", List.of(
                new ParamSignature("name", ReLangType.StringType.INSTANCE, null),
                new ParamSignature("argument", ReLangType.UnknownType.INSTANCE, null),
                new ParamSignature("attempts", ReLangType.IntType.INSTANCE, null),
                new ParamSignature("timeout", ReLangType.DurationType.INSTANCE, null)), 4,
                ReLangType.AwaitableType.primitive(ReLangType.UnknownType.INSTANCE), null),
        new FunctionSignature("random", List.of(), 0, ReLangType.FloatType.INSTANCE, null),
        // now() -> Timestamp
        new FunctionSignature(
                "now",
                List.of(),
                0,
                ReLangType.TimestampType.INSTANCE,
                null
        ),
        // json(text: String) -> Json
        new FunctionSignature(
                "json",
                List.of(new ParamSignature("text", ReLangType.StringType.INSTANCE, null)),
                1,
                ReLangType.JsonType.INSTANCE,
                null
        ));

    private void registerBuiltins() {
        BUILTINS.forEach(this::registerRuntime);
        boundActionSignatures().signatures.forEach(this::registerRuntime);
    }

    private BoundActionSignatures boundActionSignatures() {
        return linker != null && linker.qualifiedNames() ? BoundActionSignatures.LINKED : BoundActionSignatures.LOCAL;
    }

    // An injected overload may share a builtin name without sharing its effects.
    static boolean isBuiltin(FunctionSignature signature) {
        return BUILTINS.stream().anyMatch(builtin -> builtin == signature)
                || BoundActionSignatures.LOCAL.owns(signature) || BoundActionSignatures.LINKED.owns(signature);
    }

    private void registerRuntime(FunctionSignature signature) {
        var first = functionSignatures.putIfAbsent(signature.name(), signature);
        if (first != null) {
            runtimeOverloads.computeIfAbsent(signature.name(), ignored -> new ArrayList<>(List.of(first))).add(signature);
        }
    }

    /** Register names first so fields can reference later declarations or their own type. */
    public Map<String, UserTypeInfo> collectTypes(ReLangParser.SourceContext tree) {
        for (var decl : tree.typeDecl()) {
            var token = decl.getToken(ReLangParser.ID, 0).getSymbol();
            var name = token.getText();
            // Script record constructors may share intrinsic spellings. None is reserved everywhere.
            var reserved = (tree.module || name.equals("None") || decl instanceof ReLangParser.DeclAliasContext)
                    && !(ReLangType.intrinsic(name) instanceof ReLangType.UnknownType);
            if (FailureTypes.reserved(name)) {
                addNameError(decl, token, TypeDiagnostics.runtimeDeclaration(name));
            } else if (!typeNames.add(name) || reserved) {
                addNameError(decl, token, TypeDiagnostics.duplicateDeclaration("Type", name));
            } else if (decl instanceof ReLangParser.DeclAliasContext alias) {
                aliases.put(name, alias);
            }
        }
        aliases.forEach((name, declaration) -> expand(name, declaration));
        tree.typeDecl().forEach(this::collectTypeDeclaration);
        for (var record : records.values()) {
            if (!record.kind.getText().equals("signal") || invalid.contains(record)) continue;
            for (var field : record.fieldDecl()) {
                var type = types.get(field);
                if (type != null && TransferRules.containsHandle(type, userTypes)) {
                    addError(field.typeRef(), TypeDiagnostics.notTransferable(type));
                }
            }
        }
        return Map.copyOf(userTypes);
    }

    private ReLangType expand(String name, ReLangParser.DeclAliasContext declaration) {
        var resolved = expanded.get(name);
        if (resolved != null) return resolved;
        if (expanding.size() >= TypeExpansionLimit.MAX_DEPTH) throw new TypeExpansionLimit();
        if (!expanding.add(name)) {
            addNameError(declaration, declaration.ID().getSymbol(), TypeDiagnostics.recursiveAlias(name));
            return ReLangType.UnknownType.INSTANCE;
        }
        var result = resolveType(declaration.typeRef());
        expanded.put(name, result);
        expanding.remove(name);
        types.put(declaration, result);
        return result;
    }

    private void collectTypeDeclaration(ReLangParser.TypeDeclContext ctx) {
        switch (ctx) {
            case ReLangParser.DeclTypeContext td -> {
                var name = td.ID().getText();
                if (FailureTypes.reserved(name)) return;
                var kind = td.kind.getText().equals("signal") ? DeclarationKind.SIGNAL : DeclarationKind.RECORD;
                var fields = new LinkedHashMap<String, ReLangType>();
                var parameters = new ArrayList<ParamSignature>();
                for (var field : td.fieldDecl()) {
                    var fieldName = field.ID().getText();
                    if (fields.containsKey(fieldName)) {
                        addError(field, TypeDiagnostics.duplicateDeclaration("Field", fieldName));
                        continue;
                    }
                    var fieldType = resolveType(field.typeRef());
                    fields.put(fieldName, fieldType);
                    types.put(field, fieldType);
                    boolean omittable = field.expr() != null || ReLangType.NoneType.INSTANCE.isAssignableTo(fieldType);
                    parameters.add(new ParamSignature(fieldName, fieldType,
                            sourceRangeFromToken(field.ID().getSymbol(), fieldName), omittable));
                }
                var range = sourceRangeFromToken(td.ID().getSymbol(), name);
                userTypes.put(name, new UserTypeInfo(name, kind, fields, range));
                records.put(name, td);
                int required = (int) parameters.stream().filter(p -> !p.hasDefault()).count();
                constructors.put(name, new FunctionSignature(name, List.copyOf(parameters), required,
                        new ReLangType.UserType(name), range));
            }
            default -> {}
        }
    }

    private ReLangType resolveType(ReLangParser.TypeRefContext ctx) {
        try {
            return ReLangType.resolve(ctx, this::resolveName);
        } catch (TypeExpansionLimit limit) {
            if (ctx.getParent() instanceof ReLangParser.DeclAliasContext alias) {
                addNameError(alias, alias.ID().getSymbol(), TypeDiagnostics.typeExpansionLimit());
            } else {
                addError(ctx, TypeDiagnostics.typeExpansionLimit());
            }
            return ReLangType.UnknownType.INSTANCE;
        }
    }

    private ReLangType resolveName(ReLangParser.TypeRefAtomContext atom) {
        if (atom.awaitableType() != null) {
            var args = atom.awaitableType().typeRef();
            if (args.size() != 2) {
                addError(atom.awaitableType(), TypeDiagnostics.awaitableArity());
                return ReLangType.UnknownType.INSTANCE;
            }
            return new ReLangType.AwaitableType(resolveType(args.getFirst()), resolveType(args.getLast()));
        }
        if (atom.mapType() != null) {
            var key = resolveType(atom.mapType().typeRef(0));
            if (!(key instanceof ReLangType.StringType || key instanceof ReLangType.IntType
                    || key instanceof ReLangType.UnknownType)) {
                addError(atom.mapType().typeRef(0), TypeDiagnostics.collection("Invalid map key type " + key.displayName(),
                        "Use String or Int as the key type."));
            }
            return new ReLangType.MapType(key, resolveType(atom.mapType().typeRef(1)));
        }
        var name = atom.ID().getText();
        var declaration = aliases.get(name);
        if (declaration != null) return expand(name, declaration);
        var base = ReLangType.intrinsic(name);
        if (base instanceof ReLangType.UnknownType) {
            if (typeNames.contains(name)) return new ReLangType.UserType(name);
            addError(atom, TypeDiagnostics.unknownType(name));
        }
        return base;
    }

    private void collectFunctionSignature(ReLangParser.FunctionContext func) {
        var id = func instanceof ReLangParser.FunctionBlockContext block
                ? block.ID() : ((ReLangParser.FunctionExprContext) func).ID();
        var params = func.getRuleContext(ReLangParser.TypedParametersContext.class, 0);
        var annotation = func.getRuleContext(ReLangParser.TypeRefContext.class, 0);
        var name = id.getText();
        if (FailureTypes.reserved(name)) {
            addNameError(func, id.getSymbol(), TypeDiagnostics.runtimeDeclaration(name));
            return;
        }
        if (functionSignatures.containsKey(name) || typeNames.contains(name)) {
            addError(func, TypeDiagnostics.duplicateDeclaration("Function", name));
            return;
        }
        var parameters = collectParams(params);
        var required = (int) parameters.stream().filter(p -> !p.hasDefault()).count();
        var signature = new FunctionSignature(name, parameters, required,
                annotation == null ? null : resolveType(annotation), sourceRangeFromToken(id.getSymbol(), name));
        functionSignatures.put(name, signature);
        functionDeclarations.put(name, func);
    }

    private List<ParamSignature> collectParams(ReLangParser.TypedParametersContext ctx) {
        if (ctx == null) return List.of();
        var result = new ArrayList<ParamSignature>();
        var names = new HashSet<String>();
        for (var p : ctx.typedParam()) {
            var name = p.ID().getText();
            if (!names.add(name)) addError(p, TypeDiagnostics.duplicateDeclaration("Parameter", name));
            if (p.typeRef() == null) addError(p, TypeDiagnostics.missingTypeAnnotation(name));
            result.add(new ParamSignature(name, resolveType(p.typeRef()),
                    sourceRangeFromToken(p.ID().getSymbol(), name), p.expr() != null));
        }
        return List.copyOf(result);
    }

    // ---- Pass 1.5: Return type inference ----

    private enum ReturnProvenance { STATIC, DEFERRED_CHECK, CONTEXTUAL_EMPTY }

    private record InferredResult(ReLangType type, ReturnProvenance provenance, boolean terminalDefault) {
        private InferredResult(ReLangType type, ReturnProvenance provenance) {
            this(type, provenance, false);
        }

        private static final InferredResult NO_EXIT = new InferredResult(null, ReturnProvenance.STATIC);
    }

    private void inferFunctionResults() {
        var declaredSignatures = Map.copyOf(functionSignatures);
        var declarationTypes = Map.copyOf(types);
        var declarationErrorCount = errors.size();
        var declarationDiagnostics = Set.copyOf(emittedDiagnostics);
        var invalidDeclarations = Set.copyOf(invalid);
        inferFunctionResultPass();
        if (recursiveDefaults.isEmpty()) return;

        // A recursive default read used a provisional result. Revisit the defaults and
        // callers that consumed those results, using the previous pass at back edges.
        // A stable empty summary does not introduce a Failure. Require an annotation
        // if a recursive result keeps expanding its type instead of stabilizing.
        var limit = inferredBodies.size() + inferredDefaultExits.size() + 1;
        for (int i = 0; i < limit; i++) {
            var previousBodies = Map.copyOf(inferredBodies);
            previousDefaultExits = Map.copyOf(inferredDefaultExits);
            functionSignatures.clear();
            functionSignatures.putAll(declaredSignatures);
            errors.subList(declarationErrorCount, errors.size()).clear();
            emittedDiagnostics.clear();
            emittedDiagnostics.addAll(declarationDiagnostics);
            invalid.clear();
            invalid.addAll(invalidDeclarations);
            clearProvisionalInference();
            types.putAll(declarationTypes);
            inferFunctionResultPass();
            if (recursiveDefaults.isEmpty() || sameResults(previousDefaultExits, inferredDefaultExits)
                    && sameResults(previousBodies, inferredBodies)) {
                previousDefaultExits = Map.of();
                return;
            }
        }
        recursiveDefaults.forEach((value, name) -> addError(value, TypeDiagnostics.recursiveReturnTypeInference(name)));
        previousDefaultExits = Map.of();
    }

    private void inferFunctionResultPass() {
        for (var name : functionDeclarations.keySet()) inferReturnTypeIfNeeded(name);
        for (var name : functionDeclarations.keySet()) finalizeInferredSignature(name);
    }

    private void clearProvisionalInference() {
        inferredBodies.clear();
        inferredReturnContexts.clear();
        destinations.clear();
        inferredDefaultExits.clear();
        recursiveDefaults.clear();
        nonCompleting.clear();
        legacyDynamicValues.clear();
        legacyDynamicBindings.clear();
        contextualEmptyValues.clear();
        contextualEmptyBindings.clear();
        mixedValues.clear();
        mixedBindings.clear();
        unresolvedBindings.clear();
        outOfScopeDeclarations.clear();
        types.clear();
        bindingAlternativesBySource.clear();
        initialReadTypes.clear();
        chains.clear();
        callSignatures.clear();
        flattenedJoins.clear();
        argumentIndices.clear();
    }

    private static <K> boolean sameResults(Map<K, InferredResult> previous, Map<K, InferredResult> current) {
        if (previous.size() != current.size()) return false;
        for (var entry : previous.entrySet()) {
            var left = entry.getValue();
            var right = current.get(entry.getKey());
            if (right == null || left.provenance() != right.provenance() || left.terminalDefault() != right.terminalDefault()) return false;
            if (left.type() == null || right.type() == null) {
                if (left.type() != right.type()) return false;
            } else if (!normalizedType(left.type()).equals(normalizedType(right.type()))) {
                return false;
            }
        }
        return true;
    }

    private void inferReturnTypeIfNeeded(String name) {
        var signature = functionSignatures.get(name);
        if (signature.returnType() != null) return;
        var body = switch (functionDeclarations.get(name)) {
            case ReLangParser.FunctionBlockContext block -> block.block();
            case ReLangParser.FunctionExprContext expr -> expr.expr();
            default -> throw new IllegalStateException("Missing declaration for " + name);
        };
        var inferred = inferResult(name, body, () -> {
            for (var parameter : signature.params()) {
                currentScope.defineParameter(parameter.name(), parameter.type(), parameter.declarationRange());
            }
            return body instanceof ReLangParser.BlockContext block ? visitBlock(block) : visit(body);
        });
        inferredBodies.put(name, inferred);
        functionSignatures.put(name, signature.withReturnType(inferred.type()));
        if (inferred.type() instanceof ReLangType.UnknownType && invalid.contains(body)) {
            unresolvedBindings.add(signature.declarationRange());
        }
    }

    private void finalizeInferredSignature(String name) {
        var body = inferredBodies.get(name);
        if (body == null) return;
        var signature = functionSignatures.get(name);
        var defaults = new ArrayList<Integer>();
        for (int i = 0; i < signature.params().size(); i++) {
            if (signature.params().get(i).hasDefault()) defaults.add(i);
        }
        var inferred = resultWithDefaults(name, body, defaults, false);
        if (!inferred.type().equals(signature.returnType())) {
            functionSignatures.put(name, signature.withReturnType(inferred.type()));
        }
    }

    private InferredResult resultWithDefaults(String name, InferredResult body, List<Integer> omitted,
                                               boolean specificCall) {
        ReLangType exits = null;
        ReturnProvenance provenance = null;
        var reachesBody = true;
        for (var index : omitted) {
            var exit = inferDefaultExit(name, index);
            if (exit.type() == null) continue;
            exits = exits == null ? exit.type() : unifyTypes(exits, exit.type());
            if (hasUnknownValue(exit.type())) {
                provenance = joinReturnProvenance(provenance, exit.provenance());
            }
            // The declaration must cover callers that supply this parameter and reach later defaults.
            if (specificCall && exit.terminalDefault()) {
                reachesBody = false;
                break;
            }
        }
        if (exits == null) return body;
        if (reachesBody && hasUnknownValue(body.type())) {
            provenance = joinReturnProvenance(provenance, body.provenance());
        }
        var combined = reachesBody ? unifyTypes(exits, body.type()) : exits;
        if (provenance == null || provenance == ReturnProvenance.DEFERRED_CHECK && !supportsDeferredReturnCheck(combined)) {
            provenance = ReturnProvenance.STATIC;
        }
        return new InferredResult(combined, provenance);
    }

    private static ReturnProvenance joinReturnProvenance(ReturnProvenance body, ReturnProvenance exit) {
        if (body == null || body == exit) return exit;
        return body == ReturnProvenance.STATIC || exit == ReturnProvenance.STATIC
                ? ReturnProvenance.STATIC : ReturnProvenance.DEFERRED_CHECK;
    }

    private InferredResult inferDefaultExit(String name, int index) {
        var params = functionDeclarations.get(name).getRuleContext(ReLangParser.TypedParametersContext.class, 0);
        var value = params.typedParam(index).expr();
        var known = inferredDefaultExits.get(value);
        if (known != null) return known;
        if (!inferringDefaultExits.add(value)) {
            recursiveDefaults.putIfAbsent(value, name);
            return previousDefaultExits.getOrDefault(value, InferredResult.NO_EXIT);
        }
        var signature = functionSignatures.get(name);
        var exit = containsEarlyExit(value) ? inferResult(name, null, () -> {
            // Defaults can reference only earlier parameters, whether supplied or defaulted.
            for (var parameter : signature.params().subList(0, index)) {
                currentScope.defineParameter(parameter.name(), parameter.type(), parameter.declarationRange());
            }
            visit(value);
            return null;
        }) : InferredResult.NO_EXIT;
        if (nonCompleting.contains(value)) exit = new InferredResult(exit.type(), exit.provenance(), true);
        inferredDefaultExits.put(value, exit);
        inferringDefaultExits.remove(value);
        return exit;
    }

    private InferredResult inferResult(String name, ParserRuleContext implicitResult, Supplier<ReLangType> evaluate) {
        var savedDeclarations = new HashMap<>(outOfScopeDeclarations);
        outOfScopeDeclarations.clear();
        var added = inferring.add(name);

        var savedScope = currentScope;
        var savedReturn = currentFunctionReturnType;
        var savedInferred = inferredReturnFromStatements;
        var savedResults = currentResults;
        var savedInsideLoop = insideLoop;
        currentScope = new Scope(moduleScope);
        currentFunctionReturnType = null;
        inferredReturnFromStatements = null;
        currentResults = new ArrayList<>();
        insideLoop = false;

        var type = evaluate.get();
        var resultSites = new ArrayList<ParserRuleContext>(currentResults);
        var fallsThrough = implicitResult != null && !nonCompleting.contains(implicitResult);
        if (fallsThrough) resultSites.add(implicitResult);
        if (inferredReturnFromStatements != null) {
            type = fallsThrough ? unifyTypes(inferredReturnFromStatements, type) : inferredReturnFromStatements;
            if (resultSites.size() > 1 && hasUnknownValue(type)) {
                var joined = joinResults(null, resultSites.stream().map(types::get).toList(), resultSites, List.of());
                // Propagation and bare returns have no result expression in resultSites.
                for (var exit : choices(type)) {
                    if (isFailure(exit) || exit instanceof ReLangType.UnitType) {
                        joined = unifyTypes(joined, exit);
                    }
                }
                var origins = resultSites.stream().map(this::emptyParts).reduce(EmptyParts.Leaf.EMPTY, EmptyParts::common);
                type = contextualizeRows(joined, origins);
            }
        }
        if (resultSites.size() == 1) type = inferEmptyList(resultSites.getFirst(), type);

        currentScope = savedScope;
        currentFunctionReturnType = savedReturn;
        inferredReturnFromStatements = savedInferred;
        currentResults = savedResults;
        insideLoop = savedInsideLoop;
        outOfScopeDeclarations.clear();
        outOfScopeDeclarations.putAll(savedDeclarations);
        if (added) inferring.remove(name);
        return new InferredResult(type, returnProvenance(type, resultSites));
    }

    private boolean containsEarlyExit(ParseTree tree) {
        if (tree instanceof ReLangParser.StatementReturnContext
                || tree instanceof ReLangParser.ExprCatchContext fallback && fallback.propagate != null) {
            return true;
        }
        if (tree instanceof ReLangParser.ExprStringContext string) {
            try {
                for (var part : templates.computeIfAbsent(string, Literals::string)) {
                    if (part instanceof Literals.Embedded embedded && containsEarlyExit(embedded.expression())) return true;
                }
            } catch (Literals.InterpolationError ignored) {
                // The normal checking pass reports invalid interpolation.
            }
        }
        for (int i = 0; i < tree.getChildCount(); i++) {
            if (containsEarlyExit(tree.getChild(i))) return true;
        }
        return false;
    }

    private ReturnProvenance returnProvenance(ReLangType result, List<ParserRuleContext> results) {
        var unknown = results.stream().filter(value -> hasUnknownValue(types.get(value))).toList();
        if (unknown.isEmpty()) return ReturnProvenance.STATIC;
        if (unknown.stream().allMatch(site -> contextualEmptyValues.contains(site)
                && emptyParts(site) == EmptyParts.Leaf.EMPTY)) return ReturnProvenance.CONTEXTUAL_EMPTY;
        if (supportsDeferredReturnCheck(result) && unknown.stream().allMatch(value ->
                contextualEmptyValues.contains(value) || legacyDynamicValues.contains(value))) {
            return ReturnProvenance.DEFERRED_CHECK;
        }
        return ReturnProvenance.STATIC;
    }

    private static boolean supportsDeferredReturnCheck(ReLangType type) {
        return type instanceof ReLangType.AwaitableType || type instanceof ReLangType.ListType
                || type instanceof ReLangType.OptionalType;
    }

    // ---- Pass 2: Function body checking ----

    private void checkFieldDefaults(ReLangParser.DeclTypeContext declaration) {
        var savedScope = currentScope;
        outOfScopeDeclarations.clear();
        currentScope = new Scope(moduleScope);
        // A constructor has a resumable frame, but its fields have no enclosing function.
        checkingFieldDefault = true;
        for (var field : declaration.fieldDecl()) {
            var expected = types.get(field);
            if (expected == null) continue; // Duplicate field already reported.
            var name = field.ID().getText();
            var range = sourceRangeFromToken(field.ID().getSymbol(), name);
            if (field.expr() != null) {
                expectObjects(field.expr(), expected);
                var actual = visit(field.expr());
                if (!fitsCheckedSlot(field.expr(), actual, expected)) {
                    addMismatch(field.expr(), expected, (want, got) -> TypeDiagnostics.fieldTypeMismatch(name, want, got),
                            declarationNote("Field declared here", range));
                }
            }
            currentScope.defineParameter(name, expected, range);
        }
        checkingFieldDefault = false;
        currentScope = savedScope;
    }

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
        currentScope = new Scope(moduleScope);
        currentFunctionReturnType = sig.returnType();
        currentReturnInferred = inferredBodies.containsKey(name);
        // A default can use earlier parameters and suspend before later parameters are initialized.
        for (int i = 0; i < sig.params().size(); i++) {
            var param = sig.params().get(i);
            if (params != null && i < params.typedParam().size() && params.typedParam(i).expr() != null) {
                var value = params.typedParam(i).expr();
                expectObjects(value, param.type());
                // Callers can supply this argument, bypassing every guard in its default.
                var outer = currentScope;
                currentScope = new Scope(outer);
                var type = visit(value);
                currentScope = outer;
                if (!fitsCheckedSlot(value, type, param.type())) {
                    addMismatch(value, param.type(), TypeDiagnostics::declaredAssignmentMismatch, List.of());
                }
            }
            currentScope.defineParameter(param.name(), param.type(), param.declarationRange());
        }
        if (!currentReturnInferred) expectObjects(block != null ? block : expr, sig.returnType());
        if (block != null) {
            var result = visitBlock(block);
            if (!nonCompleting.contains(block)) {
                checkReturnType(result, sig.returnType(), block);
            }
        } else {
            var result = visit(expr);
            if (!nonCompleting.contains(expr)) {
                checkReturnType(result, sig.returnType(), expr);
            }
        }
        currentReturnInferred = false;
        currentScope = savedScope;
        currentFunctionReturnType = savedReturn;
    }

    private boolean fitsSlot(ReLangType actual, ReLangType target) {
        return actual.isAssignableTo(target);
    }

    private boolean fitsCheckedSlot(ParserRuleContext value, ReLangType actual, ReLangType target) {
        if (!hasUnknownValue(target)) listContexts.add(new ListContext(value, target));
        return fitsValue(value, actual, target);
    }

    private boolean fitsInferredSlot(ParserRuleContext value, ReLangType actual, ReLangType target) {
        // Even a partially known inferred result can supply a list in one product
        // position or union arm. It cannot authorize its own mixed elements.
        siblingContexts.add(new ListContext(value, target));
        return fitsValue(value, actual, target);
    }

    private boolean fitsValue(ParserRuleContext value, ReLangType actual, ReLangType target) {
        if (invalid.contains(value) || nonCompleting.contains(value)) return true;
        if (hasUnknownValue(actual) && !hasUnknownValue(target)
                && !contextualEmptyValues.contains(value) && !legacyDynamicValues.contains(value)) return false;
        if (fitsSlot(actual, target)) return true;
        return (contextualEmptyValues.contains(value) || mixedValues.containsKey(value))
                && fitsEmptyRows(actual, target, emptyParts(value));
    }

    // Only a genuinely empty list can acquire a source-bearing element type
    // from its destination. Check correlated product positions independently.
    private boolean fitsEmptyRows(ReLangType actual, ReLangType target, EmptyParts origins) {
        if (fitsSlot(actual, target)) return true;
        if (origins == EmptyParts.Leaf.DYNAMIC || origins == EmptyParts.Leaf.REPEATED || !hasUnknownValue(actual)) return false;
        if (actual instanceof ReLangType.UnionType || actual instanceof ReLangType.OptionalType) {
            return choices(actual).stream().allMatch(row -> fitsEmptyRows(row, target, origins));
        }
        if (target instanceof ReLangType.UnionType || target instanceof ReLangType.OptionalType) {
            return choices(target).stream().anyMatch(row -> fitsEmptyRows(actual, row, origins));
        }
        if (actual instanceof ReLangType.ListType list && target instanceof ReLangType.ListType expected) {
            return list.element() instanceof ReLangType.UnknownType && origins == EmptyParts.Leaf.EMPTY
                    || fitsEmptyRows(list.element(), expected.element(), origins);
        }
        if (actual instanceof ReLangType.ProductType pair && target instanceof ReLangType.ProductType expected) {
            return fitsEmptyRows(pair.components().getFirst(), expected.components().getFirst(), origins.component(0))
                    && fitsEmptyRows(pair.components().getLast(), expected.components().getLast(), origins.component(1));
        }
        return false;
    }

    private record ProductPath(ProductPath parent, int index) {}

    /** Empty-list provenance for mixed products. Lists carry the provenance of their elements. */
    private sealed interface EmptyParts {
        // REPEATED is still untyped at the read, but a prior iteration
        // could have populated it. Only EMPTY can acquire a source type.
        enum Leaf implements EmptyParts { EMPTY, REPEATED, DYNAMIC }
        record Pair(EmptyParts left, EmptyParts right) implements EmptyParts {}

        static EmptyParts pair(EmptyParts left, EmptyParts right) {
            return left == right && left instanceof Leaf ? left : new Pair(left, right);
        }

        default EmptyParts component(int index) {
            if (!(this instanceof Pair pair)) return this;
            return index == 0 ? pair.left : pair.right;
        }

        default EmptyParts at(ProductPath path) {
            return path == null ? this : at(path.parent()).component(path.index());
        }

        default EmptyParts common(EmptyParts other) {
            if (this == other || other == Leaf.EMPTY) return this;
            if (this == Leaf.EMPTY) return other;
            if (this == Leaf.DYNAMIC || other == Leaf.DYNAMIC) return Leaf.DYNAMIC;
            return pair(component(0).common(other.component(0)), component(1).common(other.component(1)));
        }

        default boolean hasDynamic() {
            return this == Leaf.DYNAMIC || this instanceof Pair parts
                    && (parts.left.hasDynamic() || parts.right.hasDynamic());
        }
    }

    private EmptyParts emptyParts(ParserRuleContext node) {
        // A concrete sibling contributes no unknowns to the provenance of another row.
        var origins = mixedValues.getOrDefault(node, contextualEmptyValues.contains(node)
                ? EmptyParts.Leaf.EMPTY : EmptyParts.Leaf.DYNAMIC);
        return unknownParts(types.get(node), origins);
    }

    private static EmptyParts unknownParts(ReLangType type, EmptyParts origins) {
        if (origins == EmptyParts.Leaf.EMPTY || !hasUnknownValue(type)) return EmptyParts.Leaf.EMPTY;
        if (type instanceof ReLangType.ProductType pair && origins instanceof EmptyParts.Pair parts) {
            return EmptyParts.pair(unknownParts(pair.components().getFirst(), parts.left()),
                    unknownParts(pair.components().getLast(), parts.right()));
        }
        return origins;
    }

    // A contextual assignment can still fill one previously empty list with concrete elements.
    private static EmptyParts assignedContext(ReLangType slot, ReLangType value) {
        if (slot instanceof ReLangType.UnionType union) {
            return union.alternatives().stream().map(row -> assignedContext(row, value))
                    .reduce(EmptyParts.Leaf.EMPTY, EmptyParts::common);
        }
        if (value instanceof ReLangType.UnionType union) {
            // Different rows can supply elements at different positions.
            return union.alternatives().stream().map(row -> assignedContext(slot, row))
                    .reduce(EmptyParts.Leaf.EMPTY, EmptyParts::common);
        }
        if (slot instanceof ReLangType.ListType target && value instanceof ReLangType.ListType list) {
            return assignedContext(target.element(), list.element());
        }
        if (slot instanceof ReLangType.ProductType target && value instanceof ReLangType.ProductType pair) {
            var left = assignedContext(target.components().getFirst(), pair.components().getFirst());
            var right = assignedContext(target.components().getLast(), pair.components().getLast());
            return EmptyParts.pair(left, right);
        }
        // A nonempty row can itself contain an empty list. Its siblings
        // still fill this slot and must not regain a hidden handle source.
        if (slot instanceof ReLangType.UnknownType && !(value instanceof ReLangType.UnknownType)) {
            return EmptyParts.Leaf.DYNAMIC;
        }
        return hasUnknownValue(slot) && !hasUnknownValue(value) ? EmptyParts.Leaf.DYNAMIC : EmptyParts.Leaf.EMPTY;
    }

    /** Values with deferred validation retain it only along their value path. */
    private void inheritLegacyDynamic(ParserRuleContext node, ReLangType type, List<? extends ParserRuleContext> inputs) {
        if (!hasUnknownValue(type)) return;
        var unknown = inputs.stream().filter(input -> hasUnknownValue(types.get(input))).toList();
        if (unknown.isEmpty()) return;
        if (unknown.stream().allMatch(input -> contextualEmptyValues.contains(input)
                || legacyDynamicValues.contains(input))) {
            var contextual = unknown.stream().allMatch(contextualEmptyValues::contains);
            if (contextual) contextualEmptyValues.add(node);
            else legacyDynamicValues.add(node);
            var parts = node instanceof ReLangParser.ExprProductContext pair
                    ? EmptyParts.pair(emptyParts(pair.left), emptyParts(pair.right))
                    : unknown.stream().map(this::emptyParts).reduce(EmptyParts.Leaf.EMPTY, EmptyParts::common);
            if (parts != (contextual ? EmptyParts.Leaf.EMPTY : EmptyParts.Leaf.DYNAMIC)) mixedValues.put(node, parts);
        }
    }

    public static boolean hasUnknownValue(ReLangType type) {
        return switch (type) {
            case null -> false;
            case ReLangType.UnknownType ignored -> true;
            case ReLangType.OptionalType optional -> hasUnknownValue(optional.inner());
            case ReLangType.UnionType union -> union.alternatives().stream().anyMatch(ReLangTypeChecker::hasUnknownValue);
            case ReLangType.AwaitableType awaitable -> hasUnknownValue(awaitable.inner());
            case ReLangType.ListType list -> hasUnknownValue(list.element());
            case ReLangType.MapType map -> hasUnknownValue(map.key()) || hasUnknownValue(map.value());
            case ReLangType.ProductType product -> product.components().stream().anyMatch(ReLangTypeChecker::hasUnknownValue);
            default -> false;
        };
    }

    private void checkReturnType(ReLangType actual, ReLangType expected, org.antlr.v4.runtime.ParserRuleContext ctx) {
        if (expected == null) return; // should not happen after inference, but guard
        if (currentReturnInferred && contextualEmptyValues.contains(ctx)) {
            siblingContexts.add(new ListContext(ctx, contextualizeRows(actual, emptyParts(ctx))));
        }
        var compatible = currentReturnInferred ? fitsInferredSlot(ctx, actual, expected) : fitsCheckedSlot(ctx, actual, expected);
        if (!compatible) {
            addMismatch(ctx, expected, TypeDiagnostics::returnTypeMismatch, List.of());
        }
    }

    private record Mismatch(ParserRuleContext value, ReLangType expected) {}

    private void addMismatch(ParserRuleContext value, ReLangType expected,
                             BiFunction<ReLangType, ReLangType, TypeDiagnostics.Spec> describeSlot,
                             List<DiagnosticNote> notes) {
        var site = mismatchSite(value, expected);
        // StatementLet metadata records the storage type, even though its statement produces Unit.
        var actual = site.value() instanceof ReLangParser.StatementLetContext ? ReLangType.UnitType.INSTANCE
                : types.get(site.value());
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
            if (actual == null || fitsCheckedSlot(result, actual, expected)) continue;
            if (actual.containsAbsence()) return mismatchSite(result, expected);
            if (first == null) first = result;
        }
        if (first != null) return mismatchSite(first, expected);
        if (value instanceof ReLangParser.BlockContext block && !block.statement().isEmpty()) {
            var statement = block.statement().getLast();
            if (types.containsKey(statement)) return new Mismatch(statement, expected);
        }
        if (value instanceof ReLangParser.ExprListContext list && expected instanceof ReLangType.ListType target) {
            for (var item : list.expr()) {
                if (!fitsCheckedSlot(item, types.get(item), target.element())) return mismatchSite(item, target.element());
            }
        }
        if (value instanceof ReLangParser.ExprProductContext pair && expected instanceof ReLangType.ProductType product) {
            var left = product.components().getFirst();
            if (!fitsCheckedSlot(pair.left, types.get(pair.left), left)) return mismatchSite(pair.left, left);
            var right = product.components().getLast();
            if (!fitsCheckedSlot(pair.right, types.get(pair.right), right)) return mismatchSite(pair.right, right);
        }
        return new Mismatch(value, expected);
    }

    private List<ReLangParser.ExprContext> branchResults(ParserRuleContext value) {
        if (nonCompleting.contains(value)) return List.of();
        return switch (value) {
            case ReLangParser.ExprParenContext group -> List.of(group.expr());
            case ReLangParser.StatementReturnContext ignored -> List.of();
            case ReLangParser.StatementExprContext last -> List.of(last.expr());
            case ReLangParser.StatementLetContext ignored -> List.of();
            case ReLangParser.StatementAssignmentContext ignored -> List.of();
            case ReLangParser.BlockContext block when !block.statement().isEmpty() ->
                    branchResults(block.statement().getLast());
            case ReLangParser.CatchHandlerContext handler -> branchResults(handler.statement().getLast());
            case ReLangParser.MatchBodyContext body -> body.expr() == null ? branchResults(matchValue(body)) : List.of(body.expr());
            default -> {
                if (value instanceof ReLangParser.ExprIfElseContext || value instanceof ReLangParser.StatementIfContext
                        || value instanceof ReLangParser.StatementIfNoParensContext) {
                    var blocks = value.getRuleContexts(ReLangParser.BlockContext.class);
                    if (blocks.size() == 1) yield List.of();
                    yield blocks.stream()
                            .flatMap(block -> branchResults(block).stream()).toList();
                }
                yield value.getRuleContexts(ReLangParser.MatchArmContext.class).stream()
                        .flatMap(arm -> branchResults(arm.matchBody()).stream()).toList();
            }
        };
    }

    // ---- Visitor overrides: Literals ----

    @Override
    public ReLangType visitExprInt(ReLangParser.ExprIntContext ctx) {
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
                if (part instanceof Literals.Embedded embedded) {
                    var expression = embedded.expression();
                    if (nonCompleting.contains(ctx)) visitUnreachable(expression);
                    else {
                        visit(expression);
                        if (nonCompleting.contains(expression)) nonCompleting.add(ctx);
                    }
                }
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
            var literal = Literals.hasStrictMinus(ctx) ? ctx.getParent() : ctx;
            addError(literal, TypeDiagnostics.literalOutOfRange("Duration"));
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
        ReLangType castType;
        try {
            castType = ReLangType.resolveAtom(target, this::resolveName);
            TypeExpansionLimit.check(List.of(castType));
        } catch (TypeExpansionLimit limit) {
            addError(target, TypeDiagnostics.typeExpansionLimit());
            return ReLangType.UnknownType.INSTANCE;
        }
        if (hasUnknownValue(castType) || invalid.contains(ctx.expr()) && hasUnknownValue(operand)) {
            return ReLangType.UnknownType.INSTANCE;
        }
        var safe = ctx.op.getText().equals("as?");
        var result = safe ? optional(castType) : castType;
        // An optional union need not have an OptionalType wrapper after normalization.
        if (operand.equals(castType) || safe && operand.equals(result)) {
            return result;
        }
        var sourceType = safe ? operand.unwrapOptional() : operand;
        if (sourceType.isNumeric() && castType.isNumeric()) return result;
        if (operand.unwrapOptional() instanceof ReLangType.JsonType && castType instanceof ReLangType.UserType record) {
            var problem = decodingProblem(record);
            if (problem == null && sourceType instanceof ReLangType.JsonType) return result;
            if (!nonCompleting.contains(ctx.expr())) {
                addError(target, TypeDiagnostics.invalidDecode(operand, ctx.op.getText(), record, problem));
            }
            return ReLangType.UnknownType.INSTANCE;
        }
        if (!nonCompleting.contains(ctx.expr())) {
            addError(castType.isNumeric() ? ctx.expr() : target,
                    TypeDiagnostics.unsupportedCast(operand, ctx.op.getText(), castType));
        }
        return ReLangType.UnknownType.INSTANCE;
    }

    /** Check every reachable field once, even when lists or optionals lead back to a record. */
    private String decodingProblem(ReLangType.UserType target) {
        var pending = new ArrayList<ReLangType.UserType>();
        var seen = new HashSet<String>();
        pending.add(target);
        while (!pending.isEmpty()) {
            var record = pending.removeLast();
            if (!seen.add(record.name())) continue;
            var declaration = userTypes.get(record.name());
            if (declaration == null || declaration.kind() != DeclarationKind.RECORD) {
                return record.name() + " must be a concrete record.";
            }
            for (var field : declaration.fields().entrySet()) {
                var type = field.getValue().unwrapOptional();
                while (type instanceof ReLangType.ListType list) type = list.element().unwrapOptional();
                if (type instanceof ReLangType.UserType nested) pending.add(nested);
                else if (!type.isNumeric() && !(type instanceof ReLangType.StringType)
                        && !(type instanceof ReLangType.BoolType) && !(type instanceof ReLangType.JsonType)) {
                    return "Cannot decode " + record.name() + "." + field.getKey() + " of type "
                            + field.getValue().displayName() + " from Json.";
                }
            }
        }
        return null;
    }

    @Override
    public ReLangType visitExprNegate(ReLangParser.ExprNegateContext ctx) {
        var operand = visit(ctx.expr());
        if ("-?".equals(ctx.start.getText())) {
            if (invalid.contains(ctx.expr()) || nonCompleting.contains(ctx.expr())) return ReLangType.UnknownType.INSTANCE;
            var choices = NEGATABLE.stream().filter(base -> operand.isAssignableTo(optional(base))).toList();
            if (choices.size() == 1) return optional(choices.getFirst());
            if (!choices.isEmpty() && hasUnknownValue(operand)) return optional(new ReLangType.UnknownType(choices));
            addError(ctx, TypeDiagnostics.invalidSafeNegation(operand));
            return ReLangType.UnknownType.INSTANCE;
        }
        if (operand instanceof ReLangType.UnknownType) return operand;
        if (isNumericValue(operand) || operand instanceof ReLangType.DurationType) return operand;
        if (partlyOpaque(operand) && operand.isAssignableTo(ReLangType.union(NEGATABLE))) {
            return ReLangType.union(choices(operand).stream()
                    .map(t -> t instanceof ReLangType.UnknownType ? ReLangType.UnknownType.SUCCESS : t).toList());
        }
        if (!nonCompleting.contains(ctx.expr())) addError(ctx, TypeDiagnostics.invalidNegationOperand(operand));
        return ReLangType.UnknownType.INSTANCE;
    }

    @Override
    public ReLangType visitExprNot(ReLangParser.ExprNotContext ctx) {
        var operand = visit(ctx.expr());
        if (operand instanceof ReLangType.UnknownType) return ReLangType.UnknownType.INSTANCE;
        if (!nonCompleting.contains(ctx.expr()) && !booleanOperand(operand)) {
            addError(ctx, TypeDiagnostics.invalidNotOperand(operand));
        }
        return ReLangType.BoolType.INSTANCE;
    }

    // ---- Visitor overrides: Binary ----

    @Override
    public ReLangType visitExprBinary(ReLangParser.ExprBinaryContext ctx) {
        var leftType = visit(ctx.left);
        if (nonCompleting.contains(ctx.left)) {
            visitUnreachable(ctx.right);
            return ReLangType.UnknownType.INSTANCE;
        }
        var op = ctx.op.getText();
        // Equality may compare a saved local to a None-producing expression that reassigns it.
        var rightType = (op.equals("==") || op.equals("!=")) && withoutParens(ctx.left) instanceof ReLangParser.ExprIdContext
                ? visitOperand(ctx.right, OperandExecution.ALWAYS, () -> {}) : visit(ctx.right);

        if (nonCompleting.contains(ctx.right)) return ReLangType.UnknownType.INSTANCE;
        if (op.endsWith("?") && (invalid.contains(ctx.left) || invalid.contains(ctx.right))) {
            return ReLangType.UnknownType.INSTANCE;
        }
        switch (op) {
            case "==", "!=", "<", "<=", ">", ">=" -> {
                if (!invalid.contains(ctx)) checkComparison(op, leftType, rightType, ctx);
                return ReLangType.BoolType.INSTANCE;
            }
        }
        if (!op.endsWith("?") && (partlyOpaque(leftType) || partlyOpaque(rightType))) {
            var result = opaqueArithmetic(op, leftType, rightType);
            if (result != null) return result;
        } else if (leftType instanceof ReLangType.UnknownType || rightType instanceof ReLangType.UnknownType) {
            if (op.endsWith("?")) return checkArithmetic(op, leftType, rightType, ctx);
            return ReLangType.UnknownType.INSTANCE;
        }

        return switch (op) {
            case "+", "-", "*", "/", "%", "+?", "-?", "*?", "/?", "%?" -> checkArithmetic(op, leftType, rightType, ctx);
            default -> {
                addError(ctx, TypeDiagnostics.unknownOperator(op));
                yield ReLangType.UnknownType.INSTANCE;
            }
        };
    }

    // A fallback constrains the known alternative. The runtime checks the successful reply.
    private static ReLangType opaqueArithmetic(String op, ReLangType left, ReLangType right) {
        var results = new LinkedHashSet<ReLangType>();
        for (var signature : ARITHMETIC) {
            if (signature.operators().contains(op) && left.isAssignableTo(signature.left())
                    && right.isAssignableTo(signature.right())) results.add(signature.result());
        }
        var string = ReLangType.StringType.INSTANCE;
        if (op.equals("+") && left.isAssignableTo(string) && right.isAssignableTo(string)) results.add(string);
        if (results.isEmpty()) return null;
        if (results.size() > 1) return ReLangType.UnknownType.SUCCESS;
        return ReLangType.union(List.of(results.getFirst(), ReLangType.UnknownType.SUCCESS));
    }

    private static boolean partlyOpaque(ReLangType type) {
        return type.equals(ReLangType.UnknownType.SUCCESS)
                || type instanceof ReLangType.UnionType union && union.alternatives().stream()
                .anyMatch(t -> t instanceof ReLangType.UnknownType unknown && unknown.candidates().isEmpty());
    }

    private static boolean booleanOperand(ReLangType type) {
        return type instanceof ReLangType.BoolType || type instanceof ReLangType.UnknownType
                || partlyOpaque(type) && type.isAssignableTo(ReLangType.BoolType.INSTANCE);
    }

    private static final ReLangType INT = ReLangType.IntType.INSTANCE;
    private static final ReLangType FLOAT = ReLangType.FloatType.INSTANCE;
    private static final ReLangType DURATION = ReLangType.DurationType.INSTANCE;
    private static final ReLangType TIMESTAMP = ReLangType.TimestampType.INSTANCE;
    private static final List<ReLangType> NEGATABLE = List.of(INT, FLOAT, DURATION);

    private record Arithmetic(String operators, ReLangType left, ReLangType right, ReLangType result) {}
    private static final List<Arithmetic> ARITHMETIC = List.of(
            new Arithmetic("+-*/%", INT, INT, INT),
            new Arithmetic("+-*/", FLOAT, FLOAT, FLOAT),
            new Arithmetic("+-", DURATION, DURATION, DURATION),
            new Arithmetic("*/", DURATION, INT, DURATION),
            new Arithmetic("+-", TIMESTAMP, DURATION, TIMESTAMP),
            new Arithmetic("-", TIMESTAMP, TIMESTAMP, DURATION));

    private static List<Arithmetic> arithmeticSignatures(String op, ReLangType left, ReLangType right) {
        boolean safe = op.endsWith("?");
        return ARITHMETIC.stream().filter(s -> s.operators().indexOf(op.charAt(0)) >= 0)
                .filter(s -> safe ? left.isAssignableTo(optional(s.left())) && right.isAssignableTo(optional(s.right()))
                        : left.equals(s.left()) && right.equals(s.right()))
                .toList();
    }

    /** Project both guards from the same signatures used to infer the result. */
    public record SafeOperands(ReLangType left, ReLangType right) {}

    public static SafeOperands safeOperands(String operator, ReLangType left, ReLangType right) {
        var signatures = arithmeticSignatures(operator, left, right);
        if (signatures.isEmpty()) return null;
        return new SafeOperands(optional(normalizedUnion(signatures.stream().map(Arithmetic::left).toList())),
                optional(normalizedUnion(signatures.stream().map(Arithmetic::right).toList())));
    }

    private ReLangType checkArithmetic(String op, ReLangType left, ReLangType right, ParserRuleContext ctx) {
        boolean safe = op.endsWith("?");
        var results = arithmeticSignatures(op, left, right).stream().map(Arithmetic::result).distinct().toList();
        if (!safe && !results.isEmpty()) return results.getFirst();
        if (results.size() == 1) return optional(results.getFirst());
        if (!results.isEmpty()) {
            if (hasUnknownValue(left) || hasUnknownValue(right)) return optional(new ReLangType.UnknownType(results));
            addError(ctx, TypeDiagnostics.invalidBinaryOperator(op, left, right,
                    "Give an absent operand a concrete optional type to select a result type."));
            return ReLangType.UnknownType.INSTANCE;
        }
        if (safe) {
            var help = op.equals("%?") ? "Use Int or Int? for each operand."
                    : "Use the same numeric type for both operands, or a supported time operation. Either operand may be optional.";
            addError(ctx, TypeDiagnostics.invalidBinaryOperator(op, left, right, help));
            return ReLangType.UnknownType.INSTANCE;
        }
        if (op.equals("%")) {
            addError(ctx, TypeDiagnostics.invalidModuloOperands(left, right));
            return ReLangType.UnknownType.INSTANCE;
        }
        if (op.equals("+") && left instanceof ReLangType.StringType && left.equals(right)) return left;

        String help;
        if (isNumericValue(left) && isNumericValue(right)) {
            help = "Use two Int or two Float operands. Convert an Int with `as Float` before arithmetic.";
        } else {
            help = op.equals("+") ? "Use two numeric operands or two String operands."
                    : "Use numeric operands for `" + op + "`.";
        }
        addError(ctx, TypeDiagnostics.invalidBinaryOperator(op, left, right, help));
        return ReLangType.UnknownType.INSTANCE;
    }

    private void checkComparison(String op, ReLangType left, ReLangType right, ReLangParser.ExprBinaryContext ctx) {
        if (left.isNumeric() && left.equals(right)) return;
        boolean equality = op.equals("==") || op.equals("!=");
        if (equality && (identityComparison(left, right) || identityComparison(right, left))) return;
        // Testing absence does not inspect a payload, even an opaque reply inside a handle.
        if (equality && (left instanceof ReLangType.NoneType && admitsNoneTest(ctx.right, right)
                || right instanceof ReLangType.NoneType && admitsNoneTest(ctx.left, left))) return;
        String help;
        if (hasUnknownValue(left) || hasUnknownValue(right)) {
            help = "Give each operand a checked type before comparing values.";
        } else if (isNumericValue(left) && isNumericValue(right) && !left.equals(right)) {
            help = "Choose one numeric type and convert explicitly. Conversion can change the value.";
        } else if (!equality) {
            help = "Use two Int operands or two Float operands for ordering.";
        } else {
            var leftSlot = bindingType(ctx.left, left);
            var rightSlot = bindingType(ctx.right, right);
            // Keep a valid optional comparison after a preceding presence guard.
            var same = normalizedType(left).equals(normalizedType(right));
            var guarded = admitsAbsence(leftSlot) && leftSlot.equals(rightSlot)
                    && (left.equals(leftSlot) && right.equals(presentType(rightSlot))
                    || right.equals(rightSlot) && left.equals(presentType(leftSlot)));
            if (!same && !guarded) {
                help = "Compare values with the same type. Use a shared declared type for union alternatives.";
            } else {
                help = comparisonProblem(same ? left : leftSlot);
                if (help == null) return;
            }
        }
        addError(ctx, TypeDiagnostics.invalidBinaryOperator(op, left, right, help));
    }

    private boolean identityComparison(ReLangType source, ReLangType other) {
        var direct = awaitableShape(other);
        if (direct == null) return false;
        if (awaitableShape(source) != null) return true;
        // A selection source can also be absent, a group or a list. Only a
        // direct handle alternative can match, without inspecting its payload.
        for (var option : choices(source)) {
            // The same handle can be widened in two ways. Only the success
            // types need to overlap, regardless of source visibility.
            if (option instanceof ReLangType.AwaitableType handle
                    && intersection(handle.inner(), direct.inner()) != null) return true;
        }
        return false;
    }

    private boolean admitsNoneTest(ReLangParser.ExprContext expression, ReLangType actual) {
        return choices(actual).contains(ReLangType.NoneType.INSTANCE)
                || choices(bindingType(expression, actual)).contains(ReLangType.NoneType.INSTANCE);
    }

    /** Follow each nominal declaration once, even through recursive records.
     * An empty collection or inactive alternative still contributes its declared type. */
    private String comparisonProblem(ReLangType type) {
        var pending = new ArrayList<ReLangType>();
        var seen = new HashSet<String>();
        pending.add(type);
        while (!pending.isEmpty()) {
            switch (pending.removeLast()) {
                case ReLangType.AwaitableType ignored -> {
                    return "Compare data that contains no handles, including all fields and alternatives.";
                }
                case ReLangType.UnknownType ignored -> { return "Give each operand a checked type before comparing values."; }
                case ReLangType.UserType nominal -> {
                    if (FailureTypes.reserved(nominal.name()) || !seen.add(nominal.name())) continue;
                    var declaration = userTypes.get(nominal.name());
                    if (declaration == null) return "Declare the record type before comparing its values.";
                    pending.addAll(declaration.fields().values());
                }
                case ReLangType.ListType list -> pending.add(list.element());
                case ReLangType.MapType map -> pending.add(map.value());
                case ReLangType.OptionalType optional -> pending.add(optional.inner());
                case ReLangType.ProductType product -> pending.addAll(product.components());
                case ReLangType.UnionType union -> {
                    var choices = union.alternatives();
                    for (int i = 0; i < choices.size(); i++) {
                        for (int j = 0; j < i; j++) {
                            if (overlap(choices.get(i), choices.get(j)) == Overlap.ERASED) {
                                return "Use distinguishable union alternatives. These alternatives can have the same runtime representation.";
                            }
                        }
                    }
                    pending.addAll(choices);
                }
                default -> {} // Primitive data and Failure have no user-defined payload types.
            }
        }
        return null;
    }

    // A variant retains its nominal tag even within a union. Such
    // values can coincide without losing information. Empty collections cannot
    // distinguish their payload types, unless another component tells them apart.
    private enum Overlap { DISJOINT, SHARED, ERASED }

    private Overlap overlap(ReLangType a, ReLangType b) {
        if (a.equals(b)) return Overlap.SHARED;
        if (a instanceof ReLangType.UnionType || a instanceof ReLangType.OptionalType) {
            return choices(a).stream().map(t -> overlap(t, b)).max(Comparator.naturalOrder()).orElse(Overlap.DISJOINT);
        }
        if (b instanceof ReLangType.UnionType || b instanceof ReLangType.OptionalType) return overlap(b, a);
        if (a instanceof ReLangType.ListType && b instanceof ReLangType.ListType) return Overlap.ERASED;
        if (a instanceof ReLangType.MapType x && b instanceof ReLangType.MapType y) {
            return x.key().equals(y.key()) ? Overlap.ERASED : Overlap.DISJOINT;
        }
        if (a instanceof ReLangType.ProductType x && b instanceof ReLangType.ProductType y) {
            var left = overlap(x.components().getFirst(), y.components().getFirst());
            var right = overlap(x.components().getLast(), y.components().getLast());
            if (left == Overlap.DISJOINT || right == Overlap.DISJOINT) return Overlap.DISJOINT;
            return left == Overlap.ERASED || right == Overlap.ERASED ? Overlap.ERASED : Overlap.SHARED;
        }
        return fitsSlot(a, b) || fitsSlot(b, a) ? Overlap.SHARED : Overlap.DISJOINT;
    }

    private ReLangType bindingType(ReLangParser.ExprContext expression, ReLangType actual) {
        return withoutParens(expression) instanceof ReLangParser.ExprIdContext id
                ? currentScope.lookup(id.ID().getText()) : actual;
    }

    private static boolean presentLiteral(ReLangParser.ExprContext literal) {
        return literal instanceof ReLangParser.ExprIntContext || literal instanceof ReLangParser.ExprFloatContext
                || literal instanceof ReLangParser.ExprTrueContext || literal instanceof ReLangParser.ExprFalseContext
                || literal instanceof ReLangParser.ExprStringContext || literal instanceof ReLangParser.ExprBytesContext
                || literal instanceof ReLangParser.ExprDurationContext || literal instanceof ReLangParser.ExprUnitContext
                || literal instanceof ReLangParser.ExprObjectContext;
    }

    private static boolean admitsAbsence(ReLangType type) {
        return ReLangType.NoneType.INSTANCE.isAssignableTo(type);
    }

    private static ReLangType presentType(ReLangType type) {
        if (type instanceof ReLangType.UnionType union && union.alternatives().contains(ReLangType.NoneType.INSTANCE)) {
            return ReLangType.union(union.alternatives().stream().filter(t -> !(t instanceof ReLangType.NoneType)).toList());
        }
        return type.unwrapOptional();
    }

    @Override
    public ReLangType visitExprCatch(ReLangParser.ExprCatchContext ctx) {
        var left = visit(ctx.left);
        ParserRuleContext fallback = ctx.handler == null ? ctx.right : ctx.handler;
        var successes = new LinkedHashSet<ReLangType>();
        ReLangType.collectAlternatives(left, successes);
        var failures = successes.stream().filter(ReLangTypeChecker::isFailure).toList();
        successes.removeAll(failures);
        // An opaque reply can fail with any variant. Once selected as a success it
        // cannot enter a second handler unless the fallback supplies another failure.
        var opaque = successes.remove(ReLangType.UnknownType.INSTANCE);
        if (opaque) successes.add(ReLangType.UnknownType.SUCCESS);
        var failure = opaque || failures.isEmpty() ? ReLangType.FailureType.INSTANCE : ReLangType.union(failures);
        // Lowering visits both branches even when the left operand always exits.
        if (ctx.handler != null) types.put(ctx.handler, failure);
        if (ctx.propagate != null) types.put(ctx.catchReturnEnd(), failure);
        var unavailable = nonCompleting.contains(ctx.left) || invalid.contains(ctx.left);
        if (unavailable || !opaque && failures.isEmpty()) {
            if (!unavailable) {
                addNameError(ctx, ctx.op, TypeDiagnostics.invalidCatchOperand(left,
                        withoutParens(ctx.left) instanceof ReLangParser.ExprCatchContext prior && prior.propagate != null));
            }
            if (fallback != null) visitUnreachable(fallback);
            return ReLangType.UnknownType.INSTANCE;
        }

        if (ctx.propagate != null) {
            if (checkingFieldDefault) {
                addNameError(ctx, ctx.propagate, TypeDiagnostics.fieldDefaultExit("return"));
            } else if (currentFunctionReturnType != null && !fitsSlot(failure, currentFunctionReturnType)) {
                addNameError(ctx, ctx.propagate, TypeDiagnostics.catchReturnMismatch(currentFunctionReturnType, failure));
            }
            if (!inferring.isEmpty()) inferredReturnFromStatements = inferredReturnFromStatements == null
                    ? failure : unifyTypes(inferredReturnFromStatements, failure);
        } else {
            expectObjects(fallback, bindingType(ctx.left, left));
            var right = visitOperand(fallback, successes.isEmpty() ? OperandExecution.ALWAYS : OperandExecution.CONDITIONAL,
                    () -> refineSubject(ctx.left, ReLangType.FailureType.INSTANCE, true));
            if (!nonCompleting.contains(fallback)) {
                if (successes.isEmpty()) return right;
                var site = ctx.handler == null ? ctx.right : ctx.handler.statement().getLast();
                return joinResults(ctx, List.of(ReLangType.union(List.copyOf(successes)), right),
                        List.of(ctx.left, site), List.of());
            }
        }
        if (successes.isEmpty()) {
            nonCompleting.add(ctx);
            return ReLangType.UnknownType.INSTANCE;
        }
        refineSubject(ctx.left, ReLangType.FailureType.INSTANCE, false);
        return ReLangType.union(List.copyOf(successes));
    }

    @Override
    public ReLangType visitExprCoalesce(ReLangParser.ExprCoalesceContext ctx) {
        var left = visit(ctx.left);
        expectObjects(ctx.right, bindingType(ctx.left, left));
        if (nonCompleting.contains(ctx.left) || !admitsAbsence(left)) {
            visitUnreachable(ctx.right);
            if (left instanceof ReLangType.ListType && !hasUnknownValue(left)) {
                siblingContexts.add(new ListContext(ctx.right, left));
            }
            return left;
        }
        if (left instanceof ReLangType.NoneType) return visit(ctx.right);
        var right = visitOperand(ctx.right, OperandExecution.CONDITIONAL,
                () -> refineSubject(ctx.left, ReLangType.NoneType.INSTANCE, true));
        if (nonCompleting.contains(ctx.right)) {
            // Only a present left operand can continue past a terminating fallback.
            refineSubject(ctx.left, ReLangType.NoneType.INSTANCE, false);
            return presentType(left);
        }
        return joinResults(ctx, List.of(presentType(left), right), List.of(ctx.left, ctx.right), List.of());
    }

    private static boolean isNumericValue(ReLangType type) {
        return type instanceof ReLangType.UnionType union
                ? !union.alternatives().isEmpty() && union.alternatives().stream().allMatch(ReLangTypeChecker::isNumericValue)
                : type.isNumeric();
    }

    // ---- Visitor overrides: Logical ----

    @Override
    public ReLangType visitExprAnd(ReLangParser.ExprAndContext ctx) {
        return visitLogical(ctx, ctx.left, ctx.right, "and");
    }

    @Override
    public ReLangType visitExprOr(ReLangParser.ExprOrContext ctx) {
        return visitLogical(ctx, ctx.left, ctx.right, "or");
    }

    private enum OperandExecution { ALWAYS, CONDITIONAL, NEVER }

    private ReLangType visitOperand(ParserRuleContext expression, OperandExecution execution, Runnable refine) {
        var outer = currentScope;
        var operand = new Scope(outer);
        currentScope = operand;
        refine.run();
        operand.branchWrites = new HashSet<>();
        var type = execution == OperandExecution.NEVER ? visitUnreachable(expression) : visit(expression);
        currentScope = outer;
        var continues = execution != OperandExecution.NEVER && !nonCompleting.contains(expression);
        var changes = continues ? operand.branchWrites : Set.<SourceRange>of();
        writes.put(expression, changes);
        changes.forEach(outer::invalidate);
        // A possible write invalidates an old fact. A new fact requires every continuing path.
        if (continues && execution == OperandExecution.ALWAYS) outer.refinements.putAll(operand.refinements);
        return type;
    }

    private ReLangType visitLogical(ReLangParser.ExprContext ctx, ReLangParser.ExprContext leftExpr,
                                    ReLangParser.ExprContext rightExpr, String operator) {
        var left = visit(leftExpr);
        if (nonCompleting.contains(leftExpr)) {
            visitUnreachable(rightExpr);
            return ReLangType.UnknownType.INSTANCE;
        }
        var a = awaitableShape(left);
        var and = operator.equals("and");
        var execution = switch (withoutParens(leftExpr)) {
            case ReLangParser.ExprTrueContext ignored -> and ? OperandExecution.ALWAYS : OperandExecution.NEVER;
            case ReLangParser.ExprFalseContext ignored -> and ? OperandExecution.NEVER : OperandExecution.ALWAYS;
            default -> a != null ? OperandExecution.ALWAYS : OperandExecution.CONDITIONAL;
        };
        var right = visitOperand(rightExpr, execution, () -> refineCondition(withoutParens(leftExpr), and));
        var b = awaitableShape(right);
        if (a != null && nonCompleting.contains(rightExpr)) return a;
        if (a != null && b != null) {
            return coordinate(ctx, operator, leftExpr, rightExpr, a, b);
        }
        var deferred = partlyOpaque(left) || partlyOpaque(right);
        if (!deferred && (left instanceof ReLangType.UnknownType || right instanceof ReLangType.UnknownType)) {
            return ReLangType.UnknownType.INSTANCE;
        }
        if (!left.isAssignableTo(ReLangType.BoolType.INSTANCE)) {
            addError(ctx, TypeDiagnostics.logicalOperandMustBeBool(operator, left));
        }
        if (!nonCompleting.contains(rightExpr) && !right.isAssignableTo(ReLangType.BoolType.INSTANCE)) {
            addError(ctx, TypeDiagnostics.logicalOperandMustBeBool(operator, right));
        }
        return deferred ? ReLangType.union(List.of(ReLangType.BoolType.INSTANCE, ReLangType.UnknownType.SUCCESS))
                : ReLangType.BoolType.INSTANCE;
    }

    // A concrete destination can supply context after the literal was visited, including
    // through an alias, a function result or a nested list. Follow only value-producing edges.
    private void checkListContexts() {
        if (pendingLists.isEmpty() || !errors.isEmpty()) return;
        applyListContexts(listContexts, false);
        if (!pendingLists.isEmpty()) applyListContexts(siblingContexts, true);
        // An inferred append parameter is evidence only once the receiver's
        // own mixed literals have been justified independently.
        while (!appendContexts.isEmpty() && !pendingLists.isEmpty()) {
            var ready = new ArrayList<ListContext>();
            appendContexts.entrySet().removeIf(entry -> {
                if (dependsOnMixedList(entry.getKey().receiver)) return false;
                ready.addAll(entry.getValue());
                return true;
            });
            if (ready.isEmpty()) break;
            applyListContexts(ready, false);
        }
        pendingLists.values().forEach(site -> addError(site.at(), site.diagnostic()));
    }

    private boolean dependsOnMixedList(ParseTree receiver) {
        var pending = new ArrayList<ParseTree>();
        pending.add(receiver);
        var visited = new HashSet<ParseTree>();
        while (!pending.isEmpty()) {
            var value = pending.removeLast();
            if (!(value instanceof ParserRuleContext node) || !visited.add(node)) continue;
            if (node instanceof ReLangParser.ExprListContext list && !list.expr().isEmpty()
                    && pendingLists.containsKey(list)) return true;
            var projection = projectedReads.get(node);
            if (projection != null) pending.add(projection.source());
            pending.addAll(listSources.getOrDefault(node, List.of()));
            if (node instanceof ReLangParser.ExprCallContext call && callSignatures.containsKey(call)) {
                pending.add(functionDeclarations.get(callSignatures.get(call).name()));
            }
            for (int i = 0; i < node.getChildCount(); i++) pending.add(node.getChild(i));
        }
        return false;
    }

    private void applyListContexts(List<ListContext> contexts, boolean emptyOnly) {
        var pending = new ArrayList<>(contexts);
        var visited = new HashSet<ListContext>();
        while (!pending.isEmpty()) {
            var context = pending.removeLast();
            var value = context.value();
            var expected = context.expected();
            if (expected instanceof ReLangType.UnknownType || !visited.add(context)) continue;
            var projection = projectedReads.get(value);
            if (projection != null) pending.add(projection.context(expected));
            for (var source : listSources.getOrDefault(value, List.of())) pending.add(new ListContext(source, expected));
            switch (value) {
                case ReLangParser.ExprTraversalContext traversal when preservesList(traversal) ->
                        pending.add(new ListContext(traversal.receiver, expected));
                case ReLangParser.ExprHandleMethodContext sorted when sorted.ID().getText().equals("sorted") ->
                        pending.add(new ListContext(sorted.expr(), expected));
                case ReLangParser.ExprTraversalContext map when map.method.getText().equals("map") -> {
                    for (var type : choices(expected)) {
                        if (type instanceof ReLangType.ListType target) {
                            pending.add(new ListContext(map.trailingLambda().statement().getLast(), target.element()));
                        }
                    }
                }
                case ReLangParser.ExprListContext list -> {
                    for (var type : choices(expected)) {
                        if (!(type instanceof ReLangType.ListType target)) continue;
                        // A destination can reach earlier assignments via aliases. It
                        // must actually admit the mixed literal, not just be concrete.
                        if (!hasUnknownValue(target) && (list.expr().isEmpty()
                                || !emptyOnly && pendingLists.containsKey(list) && fitsSlot(types.get(list), target))) {
                            pendingLists.remove(list);
                        }
                        for (var item : list.expr()) pending.add(new ListContext(item, target.element()));
                    }
                }
                case ReLangParser.ExprProductContext pair -> {
                    for (var type : choices(expected)) {
                        if (!(type instanceof ReLangType.ProductType target)) continue;
                        pending.add(new ListContext(pair.left, target.components().getFirst()));
                        pending.add(new ListContext(pair.right, target.components().getLast()));
                    }
                }
                case ReLangParser.ExprCatchContext fallback -> {
                    pending.add(new ListContext(fallback.left, expected));
                    if (fallback.right != null) pending.add(new ListContext(fallback.right, expected));
                    if (fallback.handler != null) pending.add(new ListContext(fallback.handler.statement().getLast(), expected));
                }
                case ReLangParser.ExprCoalesceContext fallback -> {
                    pending.add(new ListContext(fallback.left, expected));
                    pending.add(new ListContext(fallback.right, expected));
                }
                case ReLangParser.BlockContext block when !block.statement().isEmpty() ->
                    pending.add(new ListContext(block.statement().getLast(), expected));
                case ReLangParser.FunctionExprContext function -> pending.add(new ListContext(function.expr(), expected));
                case ReLangParser.FunctionBlockContext function -> pending.add(new ListContext(function.block(), expected));
                case ReLangParser.ExprCallContext call when callSignatures.containsKey(call) -> {
                    var function = functionDeclarations.get(callSignatures.get(call).name());
                    if (function != null) pending.add(new ListContext(function, expected));
                }
                default -> {
                    for (var branch : value.getRuleContexts(ReLangParser.BlockContext.class)) {
                        pending.add(new ListContext(branch, expected));
                    }
                    for (var arm : value.getRuleContexts(ReLangParser.MatchArmContext.class)) {
                        pending.add(new ListContext(matchValue(arm.matchBody()), expected));
                    }
                    if (value instanceof ReLangParser.ExprParenContext group) pending.add(new ListContext(group.expr(), expected));
                    if (value instanceof ReLangParser.StatementExprContext stmt) pending.add(new ListContext(stmt.expr(), expected));
                }
            }
        }
    }

    private void listSource(ParserRuleContext use, ParserRuleContext source) {
        listSources.computeIfAbsent(use, ignored -> new ArrayList<>()).add(source);
    }

    private static List<ReLangType> listElements(ReLangType type) {
        return choices(type).stream().filter(ReLangType.ListType.class::isInstance)
                .map(ReLangType.ListType.class::cast).map(ReLangType.ListType::element).toList();
    }

    /** Select object representations and empty list inputs before evaluating values. Context follows
     * only result positions, never an earlier binding or an unrelated operand. */
    private void expectObjects(ParserRuleContext value, ReLangType expected) {
        if (expected == null) return;
        var target = presentType(expected);
        switch (value) {
            case ReLangParser.ExprObjectContext object -> destinations.putIfAbsent(object, target);
            case ReLangParser.ExprProductContext pair -> {
                var columns = patternColumns(target);
                expectObjects(pair.left, columns.getFirst());
                expectObjects(pair.right, columns.getLast());
            }
            case ReLangParser.ExprTraversalContext traversal when preservesList(traversal) -> {
                if (traversal.method.getText().equals("sortedBy")) destinations.putIfAbsent(traversal, target);
                expectObjects(traversal.receiver, target);
            }
            case ReLangParser.ExprHandleMethodContext sorted when sorted.ID().getText().equals("sorted") -> {
                destinations.putIfAbsent(sorted, target);
                expectObjects(sorted.expr(), target);
            }
            case ReLangParser.ExprTraversalContext reduce when reduce.initial != null ->
                    expectObjects(reduce.initial, target);
            case ReLangParser.ExprTraversalContext map when map.method.getText().equals("map") -> {
                var items = listElements(target);
                if (!items.isEmpty()) expectObjects(map.trailingLambda().statement().getLast(), ReLangType.union(items));
            }
            case ReLangParser.ExprListContext list -> {
                var items = listElements(target);
                if (!items.isEmpty()) {
                    var element = ReLangType.union(items);
                    list.expr().forEach(item -> expectObjects(item, element));
                }
            }
            case ReLangParser.ExprCatchContext fallback -> {
                expectObjects(fallback.left, expected);
                if (fallback.right != null) expectObjects(fallback.right, expected);
                if (fallback.handler != null) expectObjects(fallback.handler, expected);
            }
            case ReLangParser.ExprCoalesceContext fallback -> {
                expectObjects(fallback.left, expected);
                expectObjects(fallback.right, target);
            }
            case ReLangParser.ExprPutContext put -> expectObjects(put.receiver, target);
            case ReLangParser.ExprAppendContext call -> {
                if (call.method.getText().equals("concurrency")) destinations.putIfAbsent(call, target);
                expectObjects(call.receiver, target);
            }
            default -> branchResults(value).forEach(branch -> expectObjects(branch, expected));
        }
    }

    @Override
    public ReLangType visitExprObject(ReLangParser.ExprObjectContext ctx) {
        var target = destinations.get(ctx);
        var candidates = target == null ? List.<ReLangType>of() : choices(target).stream()
                .filter(t -> t instanceof ReLangType.MapType || t instanceof ReLangType.JsonType).toList();
        if (candidates.size() > 1) {
            addError(ctx, TypeDiagnostics.collection("Ambiguous object literal",
                    "Give the object a single Map or Json type before using it here."));
        }
        var map = candidates.size() == 1 && candidates.getFirst() instanceof ReLangType.MapType m ? m : null;
        var keyType = map == null ? ReLangType.StringType.INSTANCE : map.key();
        var seen = new HashSet<String>();
        for (var entry : ctx.entry()) {
            var key = entry.key;
            var actualKey = key.INT() == null ? ReLangType.StringType.INSTANCE : INT;
            types.put(key, actualKey);
            if (!keyType.equals(actualKey)) {
                addError(key, TypeDiagnostics.collection(map == null ? "An integer key needs a map context"
                        : "Expected a " + keyType.displayName() + " map key",
                        map == null ? "Declare a Map<Int, V> destination." : "Use a literal of the declared key type."));
            } else {
                try {
                    var decoded = Literals.canonicalKey(key);
                    if (map != null && !seen.add(decoded)) addError(key, TypeDiagnostics.collection(
                            "Duplicate object key", "Use each decoded key only once."));
                } catch (Literals.InterpolationError error) {
                    addError(key, TypeDiagnostics.collection("Object keys cannot contain interpolation",
                            "Escape the dollar sign or use put with a computed key."));
                }
            }
            var value = entry.expr();
            if (map != null) expectObjects(value, map.value());
            var actual = nonCompleting.contains(ctx) ? visitUnreachable(value) : visit(value);
            if (nonCompleting.contains(value)) nonCompleting.add(ctx);
            if (map != null) {
                listOperandTypes.put(value, List.of(map.value()));
                if (!fitsCheckedSlot(value, actual, map.value())) {
                    addMismatch(value, map.value(), TypeDiagnostics::componentMismatch, List.of());
                }
            } else if (!invalid.contains(value) && !nonCompleting.contains(value)) {
                if (!jsonCompatible(actual)) addError(value, TypeDiagnostics.collection(
                        "Cannot insert " + actual.displayName() + " into Json",
                        "Use a string, number, boolean, none, Json or a list of these values."));
                else if (choices(actual).stream().anyMatch(ReLangType.ListType.class::isInstance)) {
                    listContexts.add(new ListContext(value, jsonContext(actual)));
                }
            }
        }
        return map == null ? ReLangType.JsonType.INSTANCE : map;
    }

    private static boolean jsonCompatible(ReLangType type) {
        return switch (type) {
            case ReLangType.ListType list -> jsonCompatible(list.element());
            case ReLangType.UnionType union -> union.alternatives().stream().allMatch(ReLangTypeChecker::jsonCompatible);
            case ReLangType.OptionalType optional -> jsonCompatible(optional.inner());
            default -> type.isNumeric() || type instanceof ReLangType.BoolType || type instanceof ReLangType.StringType
                    || type instanceof ReLangType.NoneType || type instanceof ReLangType.JsonType
                    || type instanceof ReLangType.UnknownType;
        };
    }

    private static ReLangType jsonContext(ReLangType type) {
        return switch (type) {
            case ReLangType.ListType list -> new ReLangType.ListType(jsonContext(list.element()));
            case ReLangType.UnionType union -> ReLangType.union(union.alternatives().stream()
                    .map(ReLangTypeChecker::jsonContext).toList());
            case ReLangType.OptionalType optional -> optional(jsonContext(optional.inner()));
            case ReLangType.UnknownType ignored -> ReLangType.JsonType.INSTANCE;
            default -> type;
        };
    }

    @Override
    public ReLangType visitExprList(ReLangParser.ExprListContext ctx) {
        ReLangType element = null;
        var entries = new ArrayList<ListEntry>();
        for (var item : ctx.expr()) {
            if (nonCompleting.contains(ctx)) {
                visitUnreachable(item);
                continue;
            }
            var type = visit(item);
            if (nonCompleting.contains(item)) {
                nonCompleting.add(ctx);
                continue;
            }
            entries.add(new ListEntry(entries.size(), type));
            element = element == null ? type : joinListElement(element, type);
        }
        var mismatch = listMismatch(entries);
        if (mismatch != null) {
            var item = ctx.expr(mismatch.actual());
            pendingLists.put(ctx, new TypeErrorSite(item, TypeDiagnostics.listElementMismatch(
                    entries.get(mismatch.expected()).type(), entries.get(mismatch.actual()).type())));
        }
        // An empty literal and a list that exits on its first item both lack an element type.
        if (element == null) {
            if (ctx.expr().isEmpty()) pendingLists.put(ctx, new TypeErrorSite(ctx, TypeDiagnostics.untypedList()));
            contextualEmptyValues.add(ctx);
            element = ReLangType.UnknownType.INSTANCE;
        } else if (hasUnknownValue(element) && ctx.expr().size() > 1 && !nonCompleting.contains(ctx)
                && ctx.expr().stream().anyMatch(item -> contextualEmptyValues.contains(item) || mixedValues.containsKey(item))) {
            var items = ctx.expr();
            element = joinResults(ctx, items.stream().map(types::get).toList(), items, List.of());
        }
        return new ReLangType.ListType(element);
    }

    private record ListEntry(int index, ReLangType type) {
        ListEntry project(ReLangType part) { return new ListEntry(index, part); }
    }

    private record ListMismatch(int expected, int actual) {}

    // Look for context in the original elements. A union synthesized by a pairwise join
    // must not supply its own context or hide the shape of the next row.
    private ListMismatch listMismatch(List<ListEntry> entries) {
        if (entries.size() < 2) return null;
        var present = new ArrayList<ListEntry>();
        for (var entry : entries) {
            var type = presentType(entry.type());
            if (!(type instanceof ReLangType.NoneType || type instanceof ReLangType.UnknownType)) {
                present.add(entry.project(type));
            }
        }
        if (present.size() < 2) return null;
        // Fully polymorphic rows obtain their positions from later assignments in joinResults.
        if (present.stream().allMatch(e -> hasUnknownValue(e.type()))) return null;
        var known = present.stream().filter(e -> !hasUnknownValue(e.type())).toList();
        var candidate = known.getFirst();
        for (var entry : known) {
            if (!fitsSlot(entry.type(), candidate.type())) candidate = entry;
        }
        var target = candidate.type();
        if (present.stream().allMatch(e -> fitsSlot(e.type(), target))) return null;
        if (present.stream().allMatch(e -> isNumericValue(e.type()))
                || present.stream().allMatch(e -> awaitableShape(e.type()) != null)) return null;
        var rows = present.stream().map(e -> e.project(collectionShape(e.type()))).toList();
        if (rows.stream().allMatch(e -> e.type() instanceof ReLangType.ListType)) {
            return listMismatch(rows.stream().map(e -> e.project(((ReLangType.ListType) e.type()).element())).toList());
        }
        if (rows.getFirst().type() instanceof ReLangType.MapType map && rows.stream().allMatch(
                e -> e.type() instanceof ReLangType.MapType other && other.key().equals(map.key()))) {
            return listMismatch(rows.stream().map(e -> e.project(((ReLangType.MapType) e.type()).value())).toList());
        }
        if (present.stream().allMatch(e -> productShape(e.type()) != null)) {
            for (int position = 0; position < 2; position++) {
                int index = position;
                var part = listMismatch(present.stream().map(e ->
                        e.project(productShape(e.type()).components().get(index))).toList());
                if (part != null) return part;
            }
            return null;
        }
        // The entire group failed. Locate the first incompatible pair, applying the
        // same numeric and structural rules and accounting for context later in the list.
        if (present.size() == 2) return new ListMismatch(present.getFirst().index(), present.getLast().index());
        var seen = new LinkedHashMap<ReLangType, ListEntry>();
        for (var entry : present) {
            if (seen.containsKey(entry.type())) continue;
            for (var prior : seen.values()) {
                if (listMismatch(List.of(prior, entry)) == null) continue;
                if (known.stream().anyMatch(e -> fitsSlot(prior.type(), e.type()) && fitsSlot(entry.type(), e.type()))) {
                    continue;
                }
                var expected = prior;
                for (var earlier : seen.values()) {
                    if (!hasUnknownValue(earlier.type()) && fitsSlot(expected.type(), earlier.type())
                            && !fitsSlot(earlier.type(), expected.type())) expected = earlier;
                }
                return new ListMismatch(expected.index(), entry.index());
            }
            seen.put(entry.type(), entry);
        }
        // Pairwise overlaps alone do not provide one common type for the entire group.
        var conflict = present.stream().filter(e -> !fitsSlot(e.type(), target)).findFirst().orElseThrow();
        return new ListMismatch(Math.min(conflict.index(), candidate.index()), Math.max(conflict.index(), candidate.index()));
    }

    // Project only for compatibility. The result type retains the original alternatives.
    private static ReLangType collectionShape(ReLangType type) {
        if (!(type instanceof ReLangType.UnionType union)) return type;
        var arms = union.alternatives();
        if (arms.stream().allMatch(t -> t instanceof ReLangType.ListType)) {
            return new ReLangType.ListType(ReLangType.union(arms.stream()
                    .map(t -> ((ReLangType.ListType) t).element()).toList()));
        }
        if (!arms.isEmpty() && arms.getFirst() instanceof ReLangType.MapType map
                && arms.stream().allMatch(t -> t instanceof ReLangType.MapType other && other.key().equals(map.key()))) {
            return new ReLangType.MapType(map.key(), ReLangType.union(arms.stream()
                    .map(t -> ((ReLangType.MapType) t).value()).toList()));
        }
        return type;
    }

    private ReLangType joinListElement(ReLangType previous, ReLangType next) {
        if (previous instanceof ReLangType.NoneType || next instanceof ReLangType.NoneType) {
            return unifyTypes(previous, next);
        }
        var left = presentType(previous);
        var right = presentType(next);
        ReLangType result;
        if (left instanceof ReLangType.ListType a && right instanceof ReLangType.ListType b) {
            result = TypeExpansionLimit.inferred(new ReLangType.ListType(joinListElement(a.element(), b.element())));
        } else if (awaitableShape(left) != null && awaitableShape(right) != null) {
            result = awaitableShape(ReLangType.union(List.of(left, right)));
        } else if (hasUnknownValue(left) || hasUnknownValue(right)) {
            result = unifyTypes(left, right);
        } else if (fitsSlot(left, right)) {
            result = right;
        } else if (fitsSlot(right, left)) {
            result = left;
        } else {
            // Preserve each whole product or map even when its positions have common types.
            result = unifyTypes(left, right);
        }
        return previous.equals(left) && next.equals(right) ? result : optional(result);
    }

    // Infer only at a projection or a writable slot. Keep empty rows polymorphic on
    // expressions and immutable aliases so a declared destination can supply its own context.
    private static ReLangType contextualizeRows(ReLangType type, EmptyParts origins) {
        if (origins == EmptyParts.Leaf.DYNAMIC || origins == EmptyParts.Leaf.REPEATED || !hasUnknownValue(type)) return type;
        return switch (type) {
            case ReLangType.ListType list -> new ReLangType.ListType(contextualizeRows(list.element(), origins));
            case ReLangType.ProductType product -> new ReLangType.ProductType(List.of(
                    contextualizeRows(product.components().getFirst(), origins.component(0)),
                    contextualizeRows(product.components().getLast(), origins.component(1))));
            case ReLangType.UnionType union -> {
                var rows = union.alternatives().stream().map(t -> contextualizeRows(t, origins)).toList();
                yield TypeExpansionLimit.inferred(ReLangType.union(fillListPositions(rows, origins)));
            }
            default -> type;
        };
    }

    private static List<ReLangType> fillListPositions(List<ReLangType> column, EmptyParts origins) {
        if (origins == EmptyParts.Leaf.DYNAMIC || origins == EmptyParts.Leaf.REPEATED || column.stream().noneMatch(ReLangTypeChecker::hasUnknownValue)) {
            return column;
        }
        // An unrelated outcome (for example a propagated Failure) supplies no
        // evidence for a product or list, and does not hide other matching rows.
        var pairsOnly = column.stream().filter(ReLangType.ProductType.class::isInstance).toList();
        var listsOnly = column.stream().filter(ReLangType.ListType.class::isInstance).toList();
        if (pairsOnly.size() != column.size() && listsOnly.size() != column.size()) {
            var pairs = fillListPositions(pairsOnly, origins).iterator();
            var lists = fillListPositions(listsOnly, origins).iterator();
            var rows = new ArrayList<ReLangType>(column.size());
            for (var type : column) {
                if (type instanceof ReLangType.ProductType) rows.add(pairs.next());
                else if (type instanceof ReLangType.ListType) rows.add(lists.next());
                else rows.add(type);
            }
            return rows;
        }
        if (pairsOnly.size() == column.size()) {
            var pairs = column.stream().map(ReLangType.ProductType.class::cast).toList();
            var left = fillListPositions(pairs.stream().map(p -> p.components().getFirst()).toList(),
                    origins.component(0));
            var right = fillListPositions(pairs.stream().map(p -> p.components().getLast()).toList(),
                    origins.component(1));
            var rows = new ArrayList<ReLangType>();
            for (int i = 0; i < column.size(); i++) {
                rows.add(new ReLangType.ProductType(List.of(left.get(i), right.get(i))));
            }
            return rows;
        }
        var empty = new ReLangType.ListType(ReLangType.UnknownType.INSTANCE);
        if (!column.contains(empty)) {
            var elements = listsOnly.stream().map(ReLangType.ListType.class::cast).map(ReLangType.ListType::element).toList();
            return fillListPositions(elements, origins).stream().<ReLangType>map(ReLangType.ListType::new).toList();
        }
        var candidates = column.stream().filter(t -> !t.equals(empty)).distinct().toList();
        if (candidates.size() != 1 || !(candidates.getFirst() instanceof ReLangType.ListType list)
                || hasUnknownValue(list)) return column;
        return java.util.Collections.nCopies(column.size(), list);
    }

    @Override
    public ReLangType visitExprIndex(ReLangParser.ExprIndexContext ctx) {
        var safe = ctx.op.getText().equals("?[");
        var operands = ctx.expr();
        var selectors = operands.subList(1, operands.size());
        var input = visitCollectionStep(ctx, ctx.receiver, safe, selectors);
        if (input == null && invalid.contains(ctx.receiver)) return ReLangType.UnknownType.INSTANCE;
        if (input instanceof ReLangType.MapType map) {
            if (ctx.range != null) {
                addNameError(ctx, ctx.range, TypeDiagnostics.collection("Maps cannot be sliced",
                        "Use a single key to look up a map entry."));
                return ReLangType.UnknownType.INSTANCE;
            }
            checkMapOperand(ctx.lower, safe ? optional(map.key()) : map.key());
            return optional(map.value());
        }
        var expected = safe ? optional(INT) : INT;
        for (var selector : selectors) {
            listOperandTypes.put(selector, List.of(expected));
            var actual = types.get(selector);
            if (!fitsCheckedSlot(selector, actual, expected)) {
                addError(selector, TypeDiagnostics.invalidSelector(expected, actual));
            }
        }
        if (input == null) return ReLangType.UnknownType.INSTANCE;
        var result = ctx.range == null ? ReLangType.union(choices(input).stream()
                .map(type -> ((ReLangType.ListType) type).element()).toList()) : input;
        return safe ? optional(result) : result;
    }

    @Override
    public ReLangType visitExprPut(ReLangParser.ExprPutContext ctx) {
        var safe = ctx.op.getText().equals("?.");
        var input = visitCollectionStep(ctx, ctx.receiver, safe, List.of(ctx.key, ctx.value));
        if (!(input instanceof ReLangType.MapType map)) return ReLangType.UnknownType.INSTANCE;
        checkMapOperand(ctx.key, map.key());
        checkMapOperand(ctx.value, map.value());
        return safe ? optional(map) : map;
    }

    private void checkMapOperand(ReLangParser.ExprContext operand, ReLangType expected) {
        listOperandTypes.put(operand, List.of(expected));
        if (!fitsCheckedSlot(operand, types.get(operand), expected)) {
            addMismatch(operand, expected, TypeDiagnostics::componentMismatch, List.of());
        }
    }

    @Override
    public ReLangType visitExprAppend(ReLangParser.ExprAppendContext ctx) {
        var safe = ctx.op.getText().equals("?.");
        if (ctx.method.getText().equals("concurrency")) return checkDispatchLimit(ctx, safe);
        var input = visitCollectionStep(ctx, ctx.receiver, safe, List.of(ctx.value));
        if (input == null) return ReLangType.UnknownType.INSTANCE;
        var elements = listElements(input);
        listOperandTypes.put(ctx.value, elements);
        for (var element : elements) {
            if (!hasUnknownValue(element)) {
                appendContexts.computeIfAbsent(ctx, ignored -> new ArrayList<>()).add(new ListContext(ctx.value, element));
            }
            if (!fitsInferredSlot(ctx.value, types.get(ctx.value), element)) {
                addMismatch(ctx.value, element, TypeDiagnostics::componentMismatch, List.of());
                break;
            }
        }
        return safe ? optional(input) : input;
    }

    private ReLangType checkDispatchLimit(ReLangParser.ExprAppendContext ctx, boolean safe) {
        var input = navigationReceiver(ctx.op, ctx.receiver);
        visitCollectionOperands(ctx, ctx.receiver, types.get(ctx.receiver), safe, List.of(ctx.value));
        listOperandTypes.put(ctx.value, List.of(INT));
        if (!fitsCheckedSlot(ctx.value, types.get(ctx.value), INT)) {
            addMismatch(ctx.value, INT, TypeDiagnostics::dispatchLimit, List.of());
        }
        if (nonCompleting.contains(ctx.receiver) || invalid.contains(ctx.receiver)) return ReLangType.UnknownType.INSTANCE;
        if (input instanceof ReLangType.ListType list) {
            var row = contextualListInput(ctx, ctx.receiver, list);
            if (row.element() instanceof ReLangType.UnknownType && contextualEmptyValues.contains(ctx.receiver)) {
                addError(ctx.receiver, TypeDiagnostics.untypedList("*Int"));
                return ReLangType.UnknownType.INSTANCE;
            }
            input = row;
        }
        if (!choices(input).stream().allMatch(row -> row instanceof ReLangType.ListType list
                && awaitableShape(list.element()) != null)) {
            addError(ctx.receiver, TypeDiagnostics.collection("Expected a list of handles, got " + input.displayName(),
                    "Apply concurrency to a list such as `[*Int]` before the first suspension."));
            return ReLangType.UnknownType.INSTANCE;
        }
        listSource(ctx, ctx.receiver);
        return navigationResult(ctx.op, input);
    }

    private static boolean cancellationTarget(ReLangType type) {
        return choices(type).stream().allMatch(row -> row instanceof ReLangType.AwaitableType
                || row instanceof ReLangType.ListType list && awaitableShape(list.element()) != null);
    }

    // The grammar separates zero, one and two arguments. Resolve the name
    // against the receiver before diagnosing a call parsed in another form.
    private static int methodArity(ReLangType receiver, String name) {
        return switch (name) {
            case "cancel" -> cancellationTarget(receiver) ? 0 : -1;
            case "sorted" -> receiver instanceof ReLangType.ListType ? 0 : -1;
            case "put" -> receiver instanceof ReLangType.MapType ? 2 : -1;
            case "append", "concurrency" -> choices(receiver).stream().allMatch(ReLangType.ListType.class::isInstance) ? 1 : -1;
            case "isResolved", "hasSucceeded", "hasFailed", "resolvedAt", "value", "failure" ->
                    receiver instanceof ReLangType.AwaitableType ? 0 : -1;
            default -> -1;
        };
    }

    /** A present receiver evaluates every supplied operand in order, even after an absent lower bound. */
    private ReLangType visitCollectionStep(ReLangParser.ExprContext owner, ReLangParser.ExprContext receiver,
                                     boolean safe, List<ReLangParser.ExprContext> operands) {
        var actual = inferEmptyList(receiver, visit(receiver));
        var present = presentType(actual instanceof ReLangType.NoneType ? bindingType(receiver, actual) : actual);
        // A selector projects a row. Resolve only its empty positions here, leaving
        // the original expression available for a separately declared destination.
        var input = contextualizeRows(safe ? present : actual, emptyParts(receiver));
        var exits = nonCompleting.contains(receiver);
        if (!exits && !invalid.contains(receiver)) {
            var method = switch (owner) {
                case ReLangParser.ExprPutContext put -> put.method;
                case ReLangParser.ExprAppendContext append -> append.method;
                default -> null;
            };
            var arity = method == null ? operands.size() : methodArity(present, method.getText());
            if (method != null && arity != operands.size()) {
                addNameError(owner, method, arity < 0 ? TypeDiagnostics.unknownFieldOnType(method.getText(), input)
                        : TypeDiagnostics.methodArity(method.getText(), arity, operands.size()));
            } else if (present instanceof ReLangType.MapType map) {
                if (!(input instanceof ReLangType.MapType)) {
                    addError(receiver, TypeDiagnostics.collection("Expected a present map, got " + actual.displayName(),
                            "Check the receiver for absence or use optional navigation."));
                }
                if (owner instanceof ReLangParser.ExprPutContext put) expectObjects(put.value, map.value());
            } else if (!choices(input).stream().allMatch(ReLangType.ListType.class::isInstance)) {
                addError(receiver, TypeDiagnostics.invalidListReceiver(actual, safe));
            } else if (hasUnknownValue(input) && contextualEmptyValues.contains(receiver)) {
                addError(receiver, TypeDiagnostics.untypedList());
            } else if (owner instanceof ReLangParser.ExprAppendContext append) {
                // Choose one representation now. visitExprAppend still checks every possible slot.
                expectObjects(append.value, ReLangType.union(listElements(input)));
            }
        }

        visitCollectionOperands(owner, receiver, actual, safe, operands);
        return exits || invalid.contains(receiver) || invalid.contains(owner) ? null : input;
    }

    private void visitCollectionOperands(ReLangParser.ExprContext owner, ReLangParser.ExprContext receiver,
                                         ReLangType actual, boolean safe, List<ReLangParser.ExprContext> operands) {
        var exits = nonCompleting.contains(receiver);
        var skipped = exits || safe && actual instanceof ReLangType.NoneType;
        var conditional = !skipped && safe && admitsAbsence(actual);
        var outer = currentScope;
        if (conditional) {
            currentScope = new Scope(outer);
            currentScope.branchWrites = new HashSet<>();
            refineSubject(receiver, ReLangType.NoneType.INSTANCE, false);
        }
        var terminated = false;
        for (var operand : operands) {
            if (skipped || terminated) visitUnreachable(operand);
            else {
                visit(operand);
                terminated = nonCompleting.contains(operand);
            }
        }
        if (conditional) {
            var changes = currentScope.branchWrites;
            currentScope = outer;
            if (terminated) refineSubject(receiver, ReLangType.NoneType.INSTANCE, true);
            else changes.forEach(outer::invalidate);
        } else if (exits || terminated) nonCompleting.add(owner);
    }

    private ReLangType navigationReceiver(Token operator, ReLangParser.ExprContext receiver) {
        var type = visit(receiver);
        if (!operator.getText().equals("?.")) return type;
        // Even a proven-absent local has a declared member contract to check.
        if (type instanceof ReLangType.NoneType) type = bindingType(receiver, type);
        return presentType(type);
    }

    private static ReLangType navigationResult(Token operator, ReLangType type) {
        return operator.getText().equals("?.") ? optional(type) : type;
    }

    private void memberError(ParserRuleContext ctx, Token operator, Token member, TypeDiagnostics.Spec diagnostic) {
        if (operator.getText().equals("?.")) addNameError(ctx, member, diagnostic);
        else addError(ctx, diagnostic);
    }

    private static boolean preservesList(ReLangParser.ExprTraversalContext ctx) {
        return ctx.method.getText().equals("filter") || ctx.method.getText().equals("sortedBy");
    }

    // Only an empty row can borrow its element type from the destination.
    // A concrete receiver must keep its own element type even in a wider slot.
    private ReLangType.ListType contextualListInput(ReLangParser.ExprContext operation, ReLangParser.ExprContext receiver,
                                          ReLangType.ListType list) {
        if (list.element() instanceof ReLangType.UnknownType && contextualEmptyValues.contains(receiver)
                && emptyParts(receiver) == EmptyParts.Leaf.EMPTY
                && destinations.get(operation) instanceof ReLangType.ListType target) {
            return target;
        }
        return list;
    }

    private void checkSortKey(ParserRuleContext site, ReLangType key) {
        if (!invalid.contains(site) && !nonCompleting.contains(site)
                && !key.isNumeric() && !(key instanceof ReLangType.StringType)) {
            addError(site, TypeDiagnostics.invalidSortKey(key));
        }
    }

    private ReLangType checkAccumulator(ReLangParser.ExprTraversalContext ctx,
                                        ReLangParser.LambdaParameterContext parameter) {
        var declared = parameter.typeRef() == null ? null : resolveType(parameter.typeRef());
        expectObjects(ctx.initial, declared);
        visitCollectionOperands(ctx, ctx.receiver, types.get(ctx.receiver), ctx.op.getText().equals("?."), List.of(ctx.initial));
        var initial = types.get(ctx.initial);
        if (declared == null) {
            // A later iteration reads the accumulator before any destination
            // can supply an element type for a bare empty initializer.
            initial = inferEmptyList(ctx.initial, initial);
            if (hasUnknownValue(initial) && contextualEmptyValues.contains(ctx.initial) && !nonCompleting.contains(ctx.initial)) {
                addError(ctx.initial, TypeDiagnostics.untypedList());
            }
            return initial;
        }
        if (!fitsCheckedSlot(ctx.initial, initial, declared)) {
            addMismatch(ctx.initial, declared, TypeDiagnostics::accumulatorMismatch, List.of());
        }
        return declared;
    }

    @Override
    public ReLangType visitExprTraversal(ReLangParser.ExprTraversalContext ctx) {
        var input = navigationReceiver(ctx.op, ctx.receiver);
        var method = ctx.method.getText();
        if (nonCompleting.contains(ctx.receiver) && !(input instanceof ReLangType.ListType)
                || invalid.contains(ctx.receiver) && input instanceof ReLangType.UnknownType) {
            return ReLangType.UnknownType.INSTANCE;
        }
        if (!(input instanceof ReLangType.ListType list) || !ReLangParser.LIST_TRAVERSALS.contains(method)) {
            if (method.equals("map") || preservesList(ctx) || method.equals("reduce")) {
                addError(ctx.receiver, TypeDiagnostics.invalidListReceiver(input, ctx.op.getText().equals("?.")));
            } else {
                memberError(ctx, ctx.op, ctx.method, TypeDiagnostics.unknownFieldOnType(method, input));
            }
            return ReLangType.UnknownType.INSTANCE;
        }
        var body = ctx.trailingLambda();
        var reduce = method.equals("reduce");
        if (reduce && ctx.initial == null) {
            addNameError(ctx, ctx.method, TypeDiagnostics.missingReducerInitial());
            return ReLangType.UnknownType.INSTANCE;
        }
        var parameters = body.lambdaParameter();
        var arity = reduce ? 2 : 1;
        if (parameters.size() > arity || reduce && parameters.size() != arity) {
            addError(parameters.size() > arity ? parameters.get(arity) : body, TypeDiagnostics.traversalParameterCount(method));
            return ReLangType.UnknownType.INSTANCE;
        }
        var accumulator = reduce ? checkAccumulator(ctx, parameters.getFirst()) : null;
        var parameter = parameters.isEmpty() ? null : parameters.getLast();
        var name = parameter == null ? "it" : parameter.ID().getText();
        var declaration = sourceRangeFromToken(parameter == null ? ctx.method : parameter.ID().getSymbol(), name);
        var element = method.equals("sortedBy") ? contextualListInput(ctx, ctx.receiver, list).element() : list.element();
        if (parameter != null && parameter.typeRef() != null) {
            var declared = resolveType(parameter.typeRef());
            if (!fitsCheckedSlot(ctx.receiver, input, new ReLangType.ListType(declared))) {
                addError(parameter.typeRef(), TypeDiagnostics.listElementMismatch(declared, element));
            }
            element = declared;
        }
        if (parameter != null) types.put(parameter, element);
        var outer = currentScope;
        var savedInsideLoop = insideLoop;
        insideLoop = false;
        currentScope = new Scope(outer);
        if (reduce) {
            var first = parameters.getFirst();
            var id = first.ID().getSymbol();
            if (id.getText().equals(name)) addError(parameter, TypeDiagnostics.duplicateDeclaration("Parameter", name));
            types.put(first, accumulator);
            var accumulatorSite = sourceRangeFromToken(id, id.getText());
            currentScope.defineParameter(id.getText(), accumulator, accumulatorSite);
            var last = body.statement().getLast();
            if (first.typeRef() == null) {
                inheritBindingOrigins(accumulatorSite, ctx.initial);
                // The next iteration reads the previous result. Only literal
                // resets prove that an empty component stays empty.
                if (mixedBindings.containsKey(accumulatorSite)) {
                    var written = branchResults(last).stream().map(this::resetOrigins)
                            .reduce(EmptyParts::common).orElse(EmptyParts.Leaf.REPEATED);
                    mixedBindings.merge(accumulatorSite, written, EmptyParts::common);
                }
            }
            expectObjects(last, accumulator);
        }
        currentScope.defineParameter(name, element, declaration);
        if (hasUnknownValue(element)) {
            projectedBindings.put(declaration, new Projection(ctx.receiver, null, true, null));
            if (contextualEmptyValues.contains(ctx.receiver)) contextualEmptyBindings.add(declaration);
            if (legacyDynamicValues.contains(ctx.receiver)) legacyDynamicBindings.add(declaration);
            if (mixedValues.containsKey(ctx.receiver)) mixedBindings.put(declaration, mixedValues.get(ctx.receiver));
        }
        if (invalid.contains(ctx.receiver)) unresolvedBindings.add(declaration);
        var skipped = nonCompleting.contains(ctx.receiver) || types.get(ctx.receiver) instanceof ReLangType.NoneType
                || reduce && nonCompleting.contains(ctx.initial);
        // A later input sees writes from earlier bodies. A body guard, however,
        // cannot narrow a binding after the traversal because input may be empty.
        if (!skipped) invalidateLoopWrites(body);
        var mapped = skipped ? visitUnreachable(body) : visit(body);
        currentScope = outer;
        insideLoop = savedInsideLoop;
        if (!method.equals("map")) {
            var last = body.statement().getLast();
            var value = last instanceof ReLangParser.StatementExprContext expr ? expr.expr() : last;
            if (reduce) {
                if (!nonCompleting.contains(body) && !nonCompleting.contains(ctx.initial)
                        && !fitsCheckedSlot(value, mapped, accumulator)) {
                    addMismatch(value, accumulator, TypeDiagnostics::accumulatorMismatch, List.of());
                }
                var result = navigationResult(ctx.op, accumulator);
                inheritLegacyDynamic(ctx, result, List.of(ctx.initial, body));
                listSource(ctx, ctx.initial);
                if (!nonCompleting.contains(body)) {
                    listSource(ctx, value);
                    // A concrete body result can fill a component that was
                    // empty in the seed, even when the result has no unknowns.
                    if (mixedValues.containsKey(ctx)) {
                        mixedValues.merge(ctx, assignedContext(accumulator, mapped), EmptyParts::common);
                    }
                }
                return result;
            }
            if (!nonCompleting.contains(body)) {
                if (method.equals("sortedBy")) checkSortKey(value, mapped);
                else checkBoolCondition(mapped, value, method);
            }
            // Filtering and searching preserve the input type and identity, even
            // when the parameter annotation exposes a wider view inside the body.
            var kept = hasUnknownValue(list.element()) && contextualEmptyValues.contains(ctx.receiver)
                    ? element : list.element();
            var result = switch (method) {
                case "filter", "sortedBy" -> navigationResult(ctx.op, new ReLangType.ListType(kept));
                case "find" -> optional(kept);
                default -> navigationResult(ctx.op, ReLangType.BoolType.INSTANCE);
            };
            inheritLegacyDynamic(ctx, result, List.of(ctx.receiver));
            return result;
        }
        // A transformation returning different handles joins their read-only
        // payload and source types just like a list literal (§6.1).
        var handle = awaitableShape(mapped);
        var result = navigationResult(ctx.op, new ReLangType.ListType(handle == null ? mapped : handle));
        inheritLegacyDynamic(ctx, result, List.of(body));
        return result;
    }

    @Override
    public ReLangType visitTrailingLambda(ReLangParser.TrailingLambdaContext ctx) {
        var result = visitStatements(ctx, ctx.statement(), new Scope(currentScope));
        types.put(ctx, result);
        return result;
    }

    private static ReLangType.AwaitableType awaitableShape(ReLangType type) {
        if (type instanceof ReLangType.AwaitableType awaitable) return awaitable;
        if (!(type instanceof ReLangType.UnionType union) || union.alternatives().isEmpty()) return null;
        var results = new LinkedHashSet<ReLangType>();
        var sources = new LinkedHashSet<ReLangType>();
        boolean hidden = false;
        for (var alternative : union.alternatives()) {
            var awaitable = awaitableShape(alternative);
            if (awaitable == null) return null;
            if (awaitable.source() == null) hidden = true;
            else sources.add(awaitable.source());
            if (awaitable.inner() instanceof ReLangType.UnionType payload) results.addAll(payload.alternatives());
            else results.add(awaitable.inner());
        }
        return new ReLangType.AwaitableType(ReLangType.union(List.copyOf(results)),
                hidden ? null : ReLangType.union(List.copyOf(sources)));
    }

    private ReLangType coordinate(ReLangParser.ExprContext ctx, String kind, ReLangParser.ExprContext left,
                                  ReLangParser.ExprContext right, ReLangType.AwaitableType a, ReLangType.AwaitableType b) {
        var children = new ArrayList<ReLangType>();
        appendOperand(children, kind, left, a);
        appendOperand(children, kind, right, b);
        // An or-join can have many direct handles even when all result types normalize to one.
        TypeExpansionLimit.check(children);
        chains.put(ctx, List.copyOf(children));
        var results = children.stream().map(t -> ((ReLangType.AwaitableType) t).inner()).toList();
        var sources = results.stream().map(ReLangType.AwaitableType::new).toList();
        return kind.equals("and")
                ? new ReLangType.AwaitableType(ReLangType.product(results), ReLangType.product(sources))
                : new ReLangType.AwaitableType(ReLangType.union(results), ReLangType.union(sources));
    }

    private void appendOperand(List<ReLangType> children, String kind, ReLangParser.ExprContext operand,
                               ReLangType.AwaitableType type) {
        var direct = chains.get(operand);
        boolean chain = kind.equals("and") ? operand instanceof ReLangParser.ExprAndContext
                : operand instanceof ReLangParser.ExprOrContext;
        if (chain && direct != null) {
            children.addAll(direct);
            flattenedJoins.put(operand, kind);
        } else {
            children.add(type);
            flattenedJoins.remove(operand);
        }
    }

    private String nominalName(String name) {
        return expanded.get(name) instanceof ReLangType.UserType nominal ? nominal.name() : name;
    }

    @Override
    public ReLangType visitExprReceive(ReLangParser.ExprReceiveContext ctx) {
        var name = nominalName(ctx.ID().getText());
        var declaration = userTypes.get(name);
        if (declaration == null || declaration.kind() != DeclarationKind.SIGNAL) {
            addError(ctx, TypeDiagnostics.unknownType(name));
        }
        return ReLangType.AwaitableType.primitive(new ReLangType.UserType(name));
    }

    static boolean isFailure(ReLangType type) {
        return type instanceof ReLangType.FailureType
                || type instanceof ReLangType.UserType nominal && FailureTypes.isVariant(nominal.name());
    }

    @Override
    public ReLangType visitExprUnwrap(ReLangParser.ExprUnwrapContext ctx) {
        var type = visit(ctx.expr());
        if (nonCompleting.contains(ctx.expr()) || invalid.contains(ctx.expr())) return ReLangType.UnknownType.INSTANCE;

        // Only a top-level None alternative is removed. Failure remains ordinary data.
        var alternatives = new LinkedHashSet<ReLangType>();
        ReLangType.collectAlternatives(type, alternatives);
        if (!alternatives.remove(ReLangType.NoneType.INSTANCE)) {
            var fallible = alternatives.stream().anyMatch(ReLangTypeChecker::isFailure)
                    || alternatives.contains(ReLangType.UnknownType.INSTANCE);
            var selecting = ctx.getParent() instanceof ReLangParser.ExprAwaitContext prefix
                    && prefix.op.getText().equals("wait");
            addNameError(ctx, ctx.stop, TypeDiagnostics.invalidUnwrap(type, fallible, selecting));
            return ReLangType.UnknownType.INSTANCE;
        }
        if (alternatives.isEmpty()) {
            addError(ctx, TypeDiagnostics.unwrapNone());
            return ReLangType.UnknownType.INSTANCE;
        }
        return ReLangType.union(List.copyOf(alternatives));
    }

    @Override
    public ReLangType visitExprHandleMethod(ReLangParser.ExprHandleMethodContext ctx) {
        var type = navigationReceiver(ctx.op, ctx.expr());
        var name = ctx.ID().getText();
        var arity = methodArity(presentType(type), name);
        if (arity > 0) {
            addNameError(ctx, ctx.ID().getSymbol(), TypeDiagnostics.methodArity(name, arity, 0));
            return ReLangType.UnknownType.INSTANCE;
        }
        if (name.equals("sorted")) {
            if (type instanceof ReLangType.ListType list) {
                var input = contextualListInput(ctx, ctx.expr(), list);
                checkSortKey(ctx.expr(), input.element());
                return navigationResult(ctx.op, input);
            }
            if (!nonCompleting.contains(ctx.expr()) && !invalid.contains(ctx.expr())) {
                addError(ctx.expr(), TypeDiagnostics.invalidListReceiver(type, ctx.op.getText().equals("?.")));
            }
            return ReLangType.UnknownType.INSTANCE;
        }
        if (name.equals("cancel")) {
            if (cancellationTarget(type)) return navigationResult(ctx.op, ReLangType.UnitType.INSTANCE);
            if (type instanceof ReLangType.ListType list && list.element() instanceof ReLangType.UnknownType
                    && contextualEmptyValues.contains(ctx.expr())) {
                addError(ctx.expr(), TypeDiagnostics.untypedList("*Int"));
            } else {
                memberError(ctx, ctx.op, ctx.ID().getSymbol(), TypeDiagnostics.invalidCancellation(type));
            }
            return ReLangType.UnknownType.INSTANCE;
        }
        var handle = awaitableShape(type);
        if (handle != null) {
            switch (name) {
                case "isResolved", "hasSucceeded", "hasFailed" -> { return navigationResult(ctx.op, ReLangType.BoolType.INSTANCE); }
                case "resolvedAt" -> { return new ReLangType.OptionalType(ReLangType.TimestampType.INSTANCE); }
                case "value" -> { return optional(handle.inner()); }
                case "failure" -> { return new ReLangType.OptionalType(ReLangType.FailureType.INSTANCE); }
                case "awaitables" -> {
                    memberError(ctx, ctx.op, ctx.ID().getSymbol(), TypeDiagnostics.removedAwaitables());
                    return ReLangType.UnknownType.INSTANCE;
                }
            }
        }
        memberError(ctx, ctx.op, ctx.ID().getSymbol(), TypeDiagnostics.unknownFieldOnType(name, type));
        return ReLangType.UnknownType.INSTANCE;
    }

    // ---- Visitor overrides: Product ----

    @Override
    public ReLangType visitExprProduct(ReLangParser.ExprProductContext ctx) {
        var leftType = visit(ctx.left);
        var rightType = nonCompleting.contains(ctx.left) ? visitUnreachable(ctx.right) : visit(ctx.right);
        return new ReLangType.ProductType(List.of(leftType, rightType));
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
        var local = locals.get(declaration);
        boolean readsInitial = readsInitialValue(ctx, declaration);
        if (readsInitial && local != null && local.owner().ID() != null) initialReads.put(ctx, local.owner().expr());
        else initialReads.remove(ctx);
        if (readsInitial && local != null && types.get(local.owner().expr()) instanceof ReLangType.NoneType) {
            absentReads.add(ctx);
        } else {
            absentReads.remove(ctx);
        }
        var projection = projectedBindings.get(declaration);
        if (projection != null && projection.binding() != null) listSource(ctx, projection.binding());
        else if (projection != null) projectedReads.put(ctx, projection);
        else if (local != null) listSource(ctx, local.owner().expr());
        if (unresolvedBindings.contains(declaration)) markInvalid(ctx);
        if (legacyDynamicBindings.contains(declaration)) legacyDynamicValues.add(ctx);
        if (contextualEmptyBindings.contains(declaration)) contextualEmptyValues.add(ctx);
        if (mixedBindings.containsKey(declaration)) mixedValues.put(ctx, mixedBindings.get(declaration));
        var constant = constants.get(declaration);
        if (constant != null && !invalid.contains(constant)) {
            constantReads.put(ctx, constant.expr());
        }
        return readType(declaration, type, readsInitial);
    }

    private boolean readsInitialValue(ParserRuleContext ctx, SourceRange declaration) {
        var firstWrite = firstBindingWrites.get(declaration);
        return firstWrite == null || !repeatedReads.contains(ctx) && ctx.start.getStartIndex() < firstWrite;
    }

    private ReLangType readType(SourceRange declaration, ReLangType slot, boolean readsInitial) {
        var refined = currentScope.refined(declaration);
        if (refined != null) return refined;
        return readsInitial ? initialReadTypes.getOrDefault(declaration, slot) : slot;
    }

    @Override
    public ReLangType visitExprParen(ReLangParser.ExprParenContext ctx) {
        return visit(ctx.expr());
    }

    // ---- Visitor overrides: Function call ----

    private record BoundArgument(ReLangParser.CallArgContext source, ReLangParser.ExprContext expression, int index) {
        boolean positional() {
            return source instanceof ReLangParser.CallArgPositionalContext;
        }
    }

    private record CallProblem(ParserRuleContext source, TypeDiagnostics.Spec diagnostic, List<DiagnosticNote> notes) {}

    private record CallBinding(FunctionSignature signature, List<BoundArgument> arguments,
                               List<Integer> omittedDefaults, List<CallProblem> problems) {}

    private static final FunctionSignature INT_PARSE = new FunctionSignature("Int.parse",
            List.of(new ParamSignature("s", ReLangType.StringType.INSTANCE, null)), 1, optional(INT), null);

    @Override
    public ReLangType visitExprIntParse(ReLangParser.ExprIntParseContext ctx) {
        visitArguments(ctx);
        checkArguments(bindCall(ctx, INT_PARSE));
        return INT_PARSE.returnType();
    }

    private void visitArguments(ReLangParser.ExprContext ctx) {
        for (var argument : argumentExpressions(ctx)) {
            if (nonCompleting.contains(ctx)) {
                visitUnreachable(argument);
            } else {
                visit(argument);
                if (nonCompleting.contains(argument)) nonCompleting.add(ctx);
            }
        }
    }

    private void checkArguments(CallBinding binding) {
        var signature = binding.signature();
        if (signature.declarationRange() == null && binding.problems().isEmpty()
                && (signature.name().equals("boundAction") || signature.name().equals("request")
                || signature.name().equals("dispatch"))) {
            checkActionName(binding);
        }
        boolean constructor = constructors.containsKey(signature.name());
        for (var problem : binding.problems()) {
            if (problem.diagnostic().code().equals(DiagnosticCodes.TYPE_MISSING_FIELD)) {
                var token = problem.source().start;
                // Embedded expressions use absolute token offsets in the enclosing source.
                var spelling = source.getText(Interval.of(token.getStartIndex(), token.getStopIndex()));
                addError(problem.source(), problem.diagnostic(), problem.notes(), spelling, List.of());
            } else addError(problem.source(), problem.diagnostic(), problem.notes());
        }
        for (var argument : binding.arguments()) {
            var parameter = signature.params().get(argument.index());
            var expression = argument.expression();
            var actual = types.get(expression);
            argumentIndices.put(argument.source(), argument.index());
            if (signature.declarationRange() == null && argument.index() == 1
                    && (signature.name().equals("request") || signature.name().equals("dispatch"))
                    && !invalid.contains(expression) && !nonCompleting.contains(expression)
                    && TransferRules.containsHandle(actual, userTypes)) {
                addError(expression, TypeDiagnostics.notTransferable(actual));
            }
            if (!fitsCheckedSlot(expression, actual, parameter.type())) {
                var label = argument.source() instanceof ReLangParser.CallArgNamedContext named
                        ? "'" + named.ID().getText() + "'" : Integer.toString(argument.index() + 1);
                addMismatch(expression, parameter.type(),
                        (expected, observed) -> constructor
                                ? TypeDiagnostics.fieldTypeMismatch(parameter.name(), expected, observed)
                                : TypeDiagnostics.argumentTypeMismatch(signature.name(), label, expected, observed),
                        declarationNote(constructor ? "Field declared here" : "Parameter declared here", parameter.declarationRange()));
            }
        }
    }

    private void checkActionName(CallBinding binding) {
        var argument = binding.arguments().stream().filter(a -> a.index() == 0)
                .map(BoundArgument::expression).findFirst().orElse(null);
        if (argument == null) return;
        var adapters = boundActionSignatures();
        var expression = argument;
        if (!adapters.owns(binding.signature())) {
            while (expression instanceof ReLangParser.ExprParenContext group) expression = group.expr();
            if (expression instanceof ReLangParser.ExprIdContext id) expression = constantReads.get(id);
        }
        var parts = expression instanceof ReLangParser.ExprStringContext string ? templates.get(string) : null;
        var name = parts != null && parts.size() == 1 && parts.getFirst() instanceof Literals.Text literal
                ? literal.value() : null;
        if (!adapters.owns(binding.signature())) {
            if (PaymentBinding.supports(name) || HttpBinding.supports(name)) {
                addError(argument, TypeDiagnostics.reservedAction(name));
            }
            return;
        }
        var expected = adapters.action(binding.signature());
        if (linker == null || !linker.inModule(argument.start, expected.substring(0, expected.indexOf('.')))) {
            addError(argument, TypeDiagnostics.reservedAction(expected));
        } else if (!expected.equals(name)) {
            addError(argument, TypeDiagnostics.boundAction(expected));
        } else {
            var incompatible = adapters.incompatibleRecord(expected, userTypes);
            if (incompatible != null) addError(argument, TypeDiagnostics.bindingRecord(expected, incompatible));
        }
    }

    @Override
    public ReLangType visitExprCall(ReLangParser.ExprCallContext ctx) {
        var name = ctx.ID().getText();
        if (ctx.SPAWN() != null && !functionDeclarations.containsKey(name)) {
            addNameError(ctx, ctx.ID().getSymbol(), TypeDiagnostics.invalidSpawnTarget());
            return ReLangType.UnknownType.INSTANCE;
        }
        if (FailureTypes.reserved(nominalName(name)) || expanded.get(name) instanceof ReLangType.FailureType) {
            addNameError(ctx, ctx.ID().getSymbol(), TypeDiagnostics.runtimeConstructor(name));
            return ReLangType.UnknownType.INSTANCE;
        }
        var signature = constructors.get(nominalName(name));
        if (signature == null) signature = functionSignatures.get(name);
        if (signature == null) {
            addError(ctx, aliases.containsKey(name)
                    ? TypeDiagnostics.aliasWithoutConstructor(name, expanded.get(name) instanceof ReLangType.UnionType)
                    : TypeDiagnostics.unknownFunction(name));
            return ReLangType.UnknownType.INSTANCE;
        }
        if (signature.returnType() == null) {
            if (inferring.contains(name)) {
                addError(ctx, TypeDiagnostics.recursiveReturnTypeInference(name));
                return ReLangType.UnknownType.INSTANCE;
            }
            inferReturnTypeIfNeeded(name);
            signature = functionSignatures.get(name);
        }

        var overloads = runtimeOverloads.get(name);
        var binding = overloads == null ? bindCall(ctx, signature) : null;
        if (binding != null) {
            for (var argument : binding.arguments()) {
                expectObjects(argument.expression(), signature.params().get(argument.index()).type());
            }
        }
        visitArguments(ctx);
        if (overloads != null) binding = selectOverload(ctx, overloads);
        if (binding == null) return ReLangType.UnknownType.INSTANCE;

        signature = binding.signature();
        var body = inferredBodies.get(name);
        var inferred = body != null && binding.problems().isEmpty()
                ? resultWithDefaults(name, body, binding.omittedDefaults(), true) : body;
        var result = inferred == null ? signature.returnType() : inferred.type();
        checkArguments(binding);
        if (signature.declarationRange() != null && unresolvedBindings.contains(signature.declarationRange())) {
            markInvalid(ctx);
        }
        if (hasUnknownValue(result)) {
            if (signature.declarationRange() == null || inferred != null && inferred.provenance() == ReturnProvenance.DEFERRED_CHECK) {
                legacyDynamicValues.add(ctx);
            }
            if (inferred != null && inferred.provenance() == ReturnProvenance.CONTEXTUAL_EMPTY) contextualEmptyValues.add(ctx);
        }
        callSignatures.put(ctx, signature);
        if (inferring.isEmpty()) warningCalls.add(ctx);
        if (ctx.SPAWN() != null) {
            if (inferring.isEmpty() && !invalid.contains(ctx)) checkSpawn(ctx, binding);
            return ReLangType.AwaitableType.primitive(result);
        }
        return result;
    }

    private void checkSpawn(ReLangParser.ExprCallContext call, CallBinding binding) {
        var target = binding.signature();
        var token = call.ID().getSymbol();
        for (var parameter : target.params()) {
            if (!TransferRules.transferable(parameter.type(), userTypes)) {
                addNameError(call, token, TypeDiagnostics.notTransferable(parameter.type()));
                return;
            }
        }
        if (!TransferRules.transferable(target.returnType(), userTypes)) {
            addNameError(call, token, hasUnknownValue(target.returnType())
                    ? TypeDiagnostics.unknownSpawnResult() : TypeDiagnostics.notTransferable(target.returnType()));
            return;
        }
        // A nonlocal exit from a default could return a raw value where the
        // parent expects a handle. Explicitly supplied parameters skip that default.
        var params = functionDeclarations.get(target.name()).getRuleContext(ReLangParser.TypedParametersContext.class, 0);
        for (var index : binding.omittedDefaults()) {
            if (containsEarlyExit(params.typedParam(index).expr())) {
                addNameError(call, token, TypeDiagnostics.spawnDefaultExit(target.params().get(index).name()));
                return;
            }
        }
    }

    private CallBinding selectOverload(ReLangParser.ExprCallContext ctx, List<FunctionSignature> signatures) {
        var bound = signatures.stream().map(signature -> bindCall(ctx, signature))
                .filter(binding -> binding.problems().isEmpty()).toList();
        if (invalid.contains(ctx)) return null;
        var matching = bound.stream().filter(binding -> binding.arguments().stream().allMatch(argument -> {
            var actual = types.get(argument.expression());
            var expected = binding.signature().params().get(argument.index()).type();
            return (!hasUnknownValue(actual) || hasUnknownValue(expected) || contextualEmptyValues.contains(argument.expression()))
                    && !invalid.contains(argument.expression())
                    && fitsSlot(actual, expected);
        })).toList();
        if (matching.size() == 1) return matching.getFirst();
        if (bound.size() == 1 && bound.getFirst().arguments().stream()
                .noneMatch(argument -> hasUnknownValue(types.get(argument.expression())))) {
            return bound.getFirst(); // Preserve a located argument type mismatch for a unique named or arity match.
        }
        addError(ctx, TypeDiagnostics.overloadResolution(ctx.ID().getText(),
                signatures.stream().map(ReLangTypeChecker::signatureFor).toList(), matching.size() > 1));
        return null;
    }

    private static List<ReLangParser.CallArgContext> callArguments(ReLangParser.ExprContext ctx) {
        var args = ctx.getRuleContext(ReLangParser.CallArgumentsContext.class, 0);
        return args == null ? List.of() : args.callArg();
    }

    private static List<ReLangParser.ExprContext> argumentExpressions(ReLangParser.ExprContext call) {
        return callArguments(call).stream().map(arg -> arg.getRuleContext(ReLangParser.ExprContext.class, 0)).toList();
    }

    private CallBinding bindCall(ReLangParser.ExprContext ctx, FunctionSignature signature) {
        var problems = new ArrayList<CallProblem>();
        var arguments = new ArrayList<BoundArgument>();
        var supplied = callArguments(ctx);
        var name = signature.name();
        var expectedSignature = signatureFor(signature);
        boolean constructor = constructors.containsKey(name);
        var declaredHere = declarationNote(constructor ? "Type declared here" : "Function declared here",
                signature.declarationRange());
        var assigned = new boolean[signature.params().size()];
        if (supplied.size() > assigned.length && (!constructor || supplied.stream()
                .allMatch(ReLangParser.CallArgPositionalContext.class::isInstance))) {
            problems.add(new CallProblem(ctx, TypeDiagnostics.arityAtMost(
                    name, assigned.length, supplied.size(), expectedSignature), declaredHere));
        }
        var seenNamed = false;
        int nextPosition = 0;
        for (var arg : supplied) {
            var index = -1;
            if (arg instanceof ReLangParser.CallArgNamedContext named) {
                seenNamed = true;
                var label = named.ID().getText();
                index = findParameterIndex(signature, label);
                if (index < 0) {
                    problems.add(new CallProblem(arg, constructor ? TypeDiagnostics.unknownFieldInConstruction(label, name)
                            : TypeDiagnostics.unknownNamedArgument(name, label, expectedSignature), declaredHere));
                } else if (assigned[index]) {
                    problems.add(new CallProblem(arg, TypeDiagnostics.duplicateNamedArgument(
                            name, label, expectedSignature), declarationNote("Parameter declared here",
                            signature.params().get(index).declarationRange())));
                    index = -1;
                }
            } else if (seenNamed) {
                problems.add(new CallProblem(arg, TypeDiagnostics.positionalAfterNamedArgument(
                        name, expectedSignature), List.of()));
            } else if (nextPosition < assigned.length) {
                index = nextPosition++;
            }
            if (index >= 0) {
                assigned[index] = true;
                arguments.add(new BoundArgument(arg, arg.getRuleContext(ReLangParser.ExprContext.class, 0), index));
            }
        }
        var omittedDefaults = new ArrayList<Integer>();
        if (problems.isEmpty()) {
            var missing = new ArrayList<String>();
            for (var i = 0; i < assigned.length; i++) {
                if (assigned[i]) continue;
                var param = signature.params().get(i);
                if (param.hasDefault()) omittedDefaults.add(i);
                else missing.add(param.name());
            }
            if (!missing.isEmpty()) {
                var diagnostic = constructor ? TypeDiagnostics.missingField(missing.getFirst(), name)
                        : TypeDiagnostics.missingArguments(name, signature.requiredCount(), supplied.size(), expectedSignature, missing);
                problems.add(new CallProblem(ctx, diagnostic, declaredHere));
            }
        }
        return new CallBinding(signature, arguments, omittedDefaults, problems);
    }

    private void warnRepeatedPositionalTypes(ReLangParser.ExprCallContext call) {
        var positional = callArguments(call).stream().takeWhile(ReLangParser.CallArgPositionalContext.class::isInstance)
                .map(ReLangParser.CallArgPositionalContext.class::cast).toList();
        if (positional.size() < 2) return;
        var parameters = callSignatures.get(call).params();
        var normalized = new ArrayList<ReLangType>();
        var seen = new HashSet<ReLangType>();
        var repeated = new HashSet<ReLangType>();
        var mismatched = new HashSet<ReLangType>();
        for (var argument : positional) {
            var parameter = parameters.get(argumentIndices.get(argument));
            var type = normalizedType(parameter.type());
            normalized.add(type);
            if (type instanceof ReLangType.UnknownType) continue;
            if (!seen.add(type)) repeated.add(type);
            // Inspect the parse node so parentheses and member access never qualify.
            if (!(argument.expr() instanceof ReLangParser.ExprIdContext id)
                    || !snippet(id).equals(parameter.name())) {
                mismatched.add(type);
            }
        }
        repeated.retainAll(mismatched);
        if (repeated.isEmpty()) return;

        var notes = new ArrayList<DiagnosticNote>();
        var labels = new ArrayList<String>();
        boolean canLabel = true;
        for (int i = 0; i < positional.size(); i++) {
            var argument = positional.get(i);
            var name = parameters.get(argumentIndices.get(argument)).name();
            var type = normalized.get(i);
            boolean named = name != null && !name.isBlank();
            if (repeated.contains(type)) {
                var target = named ? "'" + name + "'" : "an unnamed parameter";
                notes.add(new DiagnosticNote("Argument " + (i + 1) + " binds to " + target
                        + " (" + type.displayName() + ")", rangeOf(argument.expr())));
            }
            // After the first label, every remaining positional argument needs one.
            if (!notes.isEmpty()) {
                canLabel &= named;
                if (named) labels.add(name + ": " + snippet(argument.expr()));
            }
        }
        var help = canLabel ? "Use labels in source order: " + String.join(", ", labels) + "."
                : "Check the positional argument order. Some parameter names are unavailable.";
        warn(new ReLangDiagnostic(DiagnosticCodes.TYPE_REPEATED_POSITIONAL_TYPES, DiagnosticSeverity.WARNING,
                "Repeated positional parameter types in call to '" + call.ID().getText() + "'",
                rangeOf(call), notes, help, List.of()));
    }

    private static ReLangType normalizedType(ReLangType type) {
        return switch (type) {
            case ReLangType.OptionalType optional ->
                    normalizedUnion(List.of(optional.inner(), ReLangType.NoneType.INSTANCE));
            case ReLangType.UnionType union -> normalizedUnion(union.alternatives());
            case ReLangType.ProductType product -> new ReLangType.ProductType(
                    product.components().stream().map(ReLangTypeChecker::normalizedType).toList());
            case ReLangType.ListType list -> new ReLangType.ListType(normalizedType(list.element()));
            case ReLangType.MapType map -> new ReLangType.MapType(map.key(), normalizedType(map.value()));
            case ReLangType.AwaitableType awaitable -> new ReLangType.AwaitableType(normalizedType(awaitable.inner()),
                    awaitable.source() == null ? null : normalizedType(awaitable.source()));
            default -> type;
        };
    }

    private static ReLangType normalizedUnion(List<ReLangType> alternatives) {
        var flattened = alternatives.stream().map(ReLangTypeChecker::normalizedType)
                .flatMap(type -> type instanceof ReLangType.UnionType union ? union.alternatives().stream() : Stream.of(type))
                .distinct().sorted(Comparator.comparing(ReLangType::displayName)).toList();
        return flattened.size() == 1 ? flattened.getFirst() : ReLangType.union(flattened);
    }

    // ---- Visitor overrides: Await ----

    @Override
    public ReLangType visitExprAwait(ReLangParser.ExprAwaitContext ctx) {
        var inner = visit(ctx.expr());
        var prefix = ctx.op.getText();
        boolean select = prefix.equals("wait");
        if (nonCompleting.contains(ctx.expr()) || invalid.contains(ctx.expr())) return ReLangType.UnknownType.INSTANCE;
        if (inner instanceof ReLangType.UnknownType) {
            if (select) addError(ctx, TypeDiagnostics.unknownSelection());
            return ReLangType.UnknownType.INSTANCE;
        }
        var results = new LinkedHashSet<ReLangType>();
        boolean hasHandle = false;
        for (var alternative : choices(inner)) {
            if (alternative instanceof ReLangType.AwaitableType handle) {
                hasHandle = true;
                if (select && handle.source() == null) {
                    addError(ctx, TypeDiagnostics.hiddenSource());
                    return ReLangType.UnknownType.INSTANCE;
                }
                results.add(select ? handle.source() : handle.inner());
                results.add(ReLangType.FailureType.INSTANCE);
            } else if (!select && alternative instanceof ReLangType.ListType list) {
                var handle = awaitableShape(list.element());
                if (handle == null) {
                    if (contextualEmptyValues.contains(ctx.expr())) {
                        addError(ctx.expr(), TypeDiagnostics.untypedList("*Int"));
                    } else {
                        addError(ctx, TypeDiagnostics.invalidAwaitList(list));
                    }
                    return ReLangType.UnknownType.INSTANCE;
                }
                hasHandle = true;
                var outcome = handle.inner() instanceof ReLangType.UnknownType ? ReLangType.UnknownType.INSTANCE
                        : ReLangType.union(List.of(handle.inner(), ReLangType.FailureType.INSTANCE));
                results.add(new ReLangType.ListType(outcome));
            } else if (isFailure(alternative) || alternative instanceof ReLangType.NoneType) {
                results.add(alternative);
            } else {
                addError(ctx, TypeDiagnostics.invalidAwaitOperand(prefix, inner));
                return ReLangType.UnknownType.INSTANCE;
            }
        }
        if (!hasHandle) {
            addError(ctx, TypeDiagnostics.invalidAwaitOperand(prefix, inner));
            return ReLangType.UnknownType.INSTANCE;
        }
        // An opaque reply includes failure. Keep any known alternatives from
        // other handles or explicit absence for the destination type check.
        if (results.size() == 2 && results.contains(ReLangType.UnknownType.INSTANCE)
                && results.contains(ReLangType.FailureType.INSTANCE)) return ReLangType.UnknownType.INSTANCE;
        return ReLangType.union(List.copyOf(results));
    }

    // ---- Visitor overrides: Field access and construction ----

    @Override
    public ReLangType visitExprFieldAccess(ReLangParser.ExprFieldAccessContext ctx) {
        return navigationResult(ctx.op, fieldType(ctx));
    }

    private Map<String, ReLangType> recordFields(ReLangType type) {
        if (!(type instanceof ReLangType.UserType nominal)) return null;
        if (FailureTypes.reserved(nominal.name())) return FailureTypes.fields(nominal.name());
        var declaration = userTypes.get(nominal.name());
        return declaration == null ? null : declaration.fields();
    }

    private ReLangType fieldType(ReLangParser.ExprFieldAccessContext ctx) {
        var fieldName = ctx.ID().getText();
        // self is contextual. An ordinary local binding or linked module name takes precedence.
        if (ctx.expr() instanceof ReLangParser.ExprIdContext id && id.ID().getText().equals("self")
                && !currentScope.isDefined("self")) {
            executionFields.add(ctx);
            return switch (fieldName) {
                case "id" -> ReLangType.StringType.INSTANCE;
                case "parentId" -> OPTIONAL_STRING;
                case "createdAt" -> ReLangType.TimestampType.INSTANCE;
                default -> {
                    memberError(ctx, ctx.op, ctx.ID().getSymbol(), TypeDiagnostics.unknownExecutionField(fieldName));
                    yield ReLangType.UnknownType.INSTANCE;
                }
            };
        }
        var receiverType = navigationReceiver(ctx.op, ctx.expr());
        if (nonCompleting.contains(ctx.expr())) return ReLangType.UnknownType.INSTANCE;

        if (awaitableShape(receiverType) != null) {
            if (fieldName.equals("id")) return ReLangType.StringType.INSTANCE;
            if (fieldName.equals("createdAt")) return ReLangType.TimestampType.INSTANCE;
        }
        var fields = new ArrayList<ReLangType>();
        var alternatives = choices(receiverType);
        for (var alternative : alternatives) {
            if (alternative instanceof ReLangType.UnknownType unknown && unknown.candidates().isEmpty()) {
                fields.add(ReLangType.UnknownType.INSTANCE);
                continue;
            }
            var members = alternative instanceof ReLangType.FailureType
                    ? FailureTypes.fields("Failure") : recordFields(alternative);
            if (members == null || !members.containsKey(fieldName)) break;
            fields.add(members.get(fieldName));
        }
        if (fields.size() == alternatives.size() && !fields.isEmpty()) {
            return fields.stream().reduce(this::unifyTypes).orElseThrow();
        }
        if (receiverType instanceof ReLangType.UserType ut) {
            var typeInfo = userTypes.get(ut.name());
            var diagnostic = TypeDiagnostics.unknownFieldInType(fieldName, ut.name());
            if (ctx.op.getText().equals("?.")) addNameError(ctx, ctx.ID().getSymbol(), diagnostic);
            else addError(ctx, diagnostic,
                    declarationNote("Type declared here", typeInfo != null ? typeInfo.declarationRange() : null));
            return ReLangType.UnknownType.INSTANCE;
        }
        if (receiverType instanceof ReLangType.UnknownType) return ReLangType.UnknownType.INSTANCE;

        memberError(ctx, ctx.op, ctx.ID().getSymbol(), TypeDiagnostics.unknownFieldOnType(fieldName, receiverType));
        return ReLangType.UnknownType.INSTANCE;
    }

    @Override
    public ReLangType visitExprTrailingLambda(ReLangParser.ExprTrailingLambdaContext ctx) {
        var name = ctx.ID().getText();
        addError(ctx.trailingLambda(), TypeDiagnostics.trailingLambda(name, constructors.containsKey(nominalName(name))));
        return ReLangType.UnknownType.INSTANCE;
    }

    // ---- Visitor overrides: Statements ----

    /** Distribute a projection over a union only when every alternative is a product. */
    private static ReLangType.ProductType productShape(ReLangType type) {
        if (type instanceof ReLangType.ProductType product) return product;
        if (!(type instanceof ReLangType.UnionType union)) return null;
        var left = new ArrayList<ReLangType>();
        var right = new ArrayList<ReLangType>();
        for (var alternative : union.alternatives()) {
            if (!(alternative instanceof ReLangType.ProductType pair)) return null;
            left.add(pair.components().getFirst());
            right.add(pair.components().getLast());
        }
        return new ReLangType.ProductType(List.of(ReLangType.union(left), ReLangType.union(right)));
    }

    // A list of unknown elements is still definitely a list. Only an opaque value
    // at this position can become a product by supplying the missing annotation.
    private static boolean unknownProductShape(ReLangType type) {
        if (type instanceof ReLangType.UnknownType unknown) return unknown.candidates().isEmpty();
        return type instanceof ReLangType.UnionType union && union.alternatives().stream()
                .allMatch(t -> t instanceof ReLangType.ProductType || unknownProductShape(t));
    }

    private void bindRecord(ReLangParser.RecordBindingContext binding, ReLangType value, Scope scope,
                            ReLangParser.ExprContext source, Set<String> names) {
        types.put(binding, value);
        var record = recordFields(value);
        if (record == null && !invalid.contains(source) && !nonCompleting.contains(source)) {
            addError(binding, TypeDiagnostics.recordBindingMismatch(value));
        }
        for (var field : binding.fields) {
            var label = field.getText();
            var type = record == null ? null : record.get(label);
            if (!names.add(label)) {
                addNameError(binding, field, TypeDiagnostics.duplicateDeclaration("Binding", label));
            } else if (type == null && record != null) {
                addNameError(binding, field, TypeDiagnostics.unknownFieldInType(label, value.displayName()));
            }
            var range = sourceRangeFromToken(field, label);
            scope.define(label, type == null ? ReLangType.UnknownType.INSTANCE : type, range);
            if (type == null || invalid.contains(source)) unresolvedBindings.add(range);
        }
    }

    private static ReLangType projectedAlternative(ReLangType type, ProductPath path) {
        if (path == null) return type;
        var parent = productShape(projectedAlternative(type, path.parent()));
        return parent == null ? null : parent.components().get(path.index());
    }

    /** Peel a left-associated chain from the right, descending only at explicit subpatterns. */
    private void bindProduct(ReLangParser.ProductBindingContext group, ReLangType type, Scope scope,
                             ReLangParser.ExprContext source, boolean loop, Set<String> names, ProductPath path) {
        types.put(group, type);
        var parts = group.binding();
        var components = new ReLangType[parts.size()];
        var paths = new ProductPath[parts.size()];
        var remaining = type;
        for (int i = parts.size() - 1; i > 0; i--) {
            var product = productShape(remaining);
            if (product != null) {
                components[i] = product.components().getLast();
                remaining = product.components().getFirst();
            } else {
                if (!invalid.contains(source) && !nonCompleting.contains(source) && !invalid.contains(group)) {
                    addError(group, unknownProductShape(remaining)
                            ? TypeDiagnostics.unknownProductBinding(loop) : TypeDiagnostics.invalidProductBinding(type));
                }
                components[i] = remaining = ReLangType.UnknownType.INSTANCE;
            }
            paths[i] = new ProductPath(path, 1);
            path = new ProductPath(path, 0);
        }
        components[0] = remaining;
        paths[0] = path;
        boolean invalidShape = invalid.contains(group);
        for (int i = 0; i < parts.size(); i++) {
            var item = parts.get(i);
            var position = paths[i];
            var component = components[i];
            if (item.recordBinding() != null) {
                types.put(item, component);
                bindRecord(item.recordBinding(), component, scope, source, names);
                continue;
            }
            if (item.productBinding() != null) {
                types.put(item, component);
                // A failed outer split provided placeholder component types for error recovery.
                if (invalidShape) invalid.add(item.productBinding());
                bindProduct(item.productBinding(), component, scope, source, loop, names, position);
                continue;
            }
            var name = item.ID().getText();
            if (!names.add(name)) addError(item, TypeDiagnostics.duplicateDeclaration("Binding", name));
            var range = sourceRangeFromToken(item.start, name);
            var origins = emptyParts(source).at(position);
            // Fill the projected lists, leaving whole rows available for a later declared destination.
            if (component instanceof ReLangType.UnionType union
                    && union.alternatives().stream().allMatch(ReLangType.ListType.class::isInstance)) {
                component = ReLangType.union(fillListPositions(union.alternatives(), origins));
            }
            var initial = component;
            if (!loop && firstBindingWrites.containsKey(range) && !nonCompleting.contains(source)
                    && source.getParent() instanceof ReLangParser.StatementLetContext local && local.typeRef() == null) {
                var actual = types.get(source);
                var inferred = inferredBindingType(source, actual, true);
                if (!inferred.equals(actual)) {
                    var projection = projectedAlternative(inferred, position);
                    if (projection != null) {
                        // Merge the projected alternatives as for an ordinary variable, including
                        // list element types. Never merge the rows themselves component by component.
                        component = addBindingAlternative(component, projection, false);
                    }
                }
                component = writableSlot(range, initial, component, origins);
            }
            types.put(item, component);
            scope.define(name, component, range);
            var projection = new Projection(source, position, loop, item);
            projectedBindings.put(range, projection);
            projectedReads.put(item, projection);
            if (!hasUnknownValue(component)) siblingContexts.add(projection.context(component));
            if (hasUnknownValue(initial) || hasUnknownValue(component)) {
                if (!origins.hasDynamic()) {
                    contextualEmptyBindings.add(range);
                    if (origins != EmptyParts.Leaf.EMPTY) mixedBindings.put(range, origins);
                } else if (legacyDynamicValues.contains(source)) {
                    legacyDynamicBindings.add(range);
                    if (origins != EmptyParts.Leaf.DYNAMIC) mixedBindings.put(range, origins);
                }
            }
            if (invalid.contains(source)) unresolvedBindings.add(range);
        }
    }

    private ReLangType writableSlot(SourceRange range, ReLangType actual, ReLangType inferred, EmptyParts origins) {
        var slot = TypeExpansionLimit.inferred(contextualizeRows(inferred, origins));
        // Earlier reads can still use their declared destination to supply the empty row's context.
        boolean knownInitialShape = !(actual instanceof ReLangType.ListType)
                && (!hasUnknownValue(actual) || origins == EmptyParts.Leaf.EMPTY);
        if (!slot.equals(actual) && (!slot.equals(inferred) || knownInitialShape)) {
            initialReadTypes.put(range, actual);
        }
        return slot;
    }

    @Override
    public ReLangType visitStatementLet(ReLangParser.StatementLetContext ctx) {
        var declaredType = ctx.typeRef() == null ? null : resolveType(ctx.typeRef());
        expectObjects(ctx.expr(), declaredType);
        var rhsType = visit(ctx.expr());
        if (ctx.productBinding() != null || ctx.recordBinding() != null) {
            var target = declaredType == null ? rhsType : declaredType;
            if (ctx.typeRef() != null && !fitsCheckedSlot(ctx.expr(), rhsType, target)) {
                addMismatch(ctx.expr(), target, TypeDiagnostics::declaredAssignmentMismatch,
                        declarationNote("Declared type " + target.displayName(), rangeOf(ctx.typeRef())));
            }
            types.put(ctx, target);
            if (ctx.recordBinding() != null) bindRecord(ctx.recordBinding(), target, currentScope, ctx.expr(), new HashSet<>());
            else bindProduct(ctx.productBinding(), target, currentScope, ctx.expr(), false, new HashSet<>(), null);
            return ReLangType.UnitType.INSTANCE;
        }
        var varName = ctx.ID().getText();

        if (ctx.typeRef() != null) {
            if (!fitsCheckedSlot(ctx.expr(), rhsType, declaredType)) {
                addMismatch(ctx.expr(), declaredType, TypeDiagnostics::declaredAssignmentMismatch,
                        declarationNote("Declared type " + declaredType.displayName(), rangeOf(ctx.typeRef())));
            }
            types.put(ctx, declaredType);
            currentScope.define(varName, declaredType, sourceRangeFromToken(ctx.ID().getSymbol(), varName));
        } else {
            var range = sourceRangeFromToken(ctx.ID().getSymbol(), varName);
            rhsType = inferEmptyList(ctx.expr(), rhsType);
            var bindingType = firstBindingWrites.containsKey(range) && !nonCompleting.contains(ctx.expr())
                    ? writableSlot(range, rhsType, inferredBindingType(ctx.expr(), rhsType, false), emptyParts(ctx.expr()))
                    : rhsType;
            types.put(ctx, bindingType);
            currentScope.define(varName, bindingType, range);
        }
        var declaration = currentScope.lookupDeclaration(varName);
        inheritBindingOrigins(declaration, ctx.expr());
        if (ctx.typeRef() != null && invalid.contains(ctx.typeRef())) unresolvedBindings.add(declaration);
        return ReLangType.UnitType.INSTANCE;
    }

    private void inheritBindingOrigins(SourceRange declaration, ReLangParser.ExprContext source) {
        if (legacyDynamicValues.contains(source)) legacyDynamicBindings.add(declaration);
        if (contextualEmptyValues.contains(source)) contextualEmptyBindings.add(declaration);
        if (mixedValues.containsKey(source)) mixedBindings.put(declaration, mixedValues.get(source));
        if (invalid.contains(source)) unresolvedBindings.add(declaration);
    }

    private ReLangType compoundResult(ReLangParser.AssignmentContext assign, SourceRange declaration, ReLangType right) {
        var operator = assign.assignmentOperator();
        var left = types.get(assign);
        var op = operator.getText().substring(0, 1);
        if (invalid.contains(assign.expr()) || unresolvedBindings.contains(declaration)) {
            markInvalid(operator);
        } else if (nonCompleting.contains(assign.expr())) {
            nonCompleting.add(operator);
        } else if (partlyOpaque(left) || partlyOpaque(right)) {
            var result = opaqueArithmetic(op, left, right);
            if (result == null) return checkArithmetic(op, left, right, operator);
            inheritLegacyDynamic(operator, result, List.of(assign, assign.expr()));
            return result;
        } else if (left instanceof ReLangType.UnknownType || right instanceof ReLangType.UnknownType) {
            inheritLegacyDynamic(operator, ReLangType.UnknownType.INSTANCE, List.of(assign, assign.expr()));
        } else {
            return checkArithmetic(op, left, right, operator);
        }
        return ReLangType.UnknownType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementAssignment(ReLangParser.StatementAssignmentContext ctx) {
        var assign = ctx.assignment();
        var varName = assign.ID().getText();
        var existingType = currentScope.lookup(varName);
        var declarationRange = currentScope.lookupDeclaration(varName);
        var operator = assign.assignmentOperator();
        boolean compound = !operator.getText().equals("=");
        if (compound && existingType != null) {
            // Capture the read before the operand can invalidate a guard or write the same slot.
            types.put(assign, readType(declarationRange, existingType, readsInitialValue(assign, declarationRange)));
            if (legacyDynamicBindings.contains(declarationRange)) legacyDynamicValues.add(assign);
        } else if (!compound) {
            expectObjects(assign.expr(), existingType);
        }
        var rhsType = visit(assign.expr());

        if (existingType == null) {
            addUndefinedOrOutOfScopeError(ctx, varName);
        } else {
            if (constants.containsKey(declarationRange)) {
                var target = assign.ID().getSymbol();
                var spelling = source.getText(Interval.of(target.getStartIndex(), target.getStopIndex()));
                addError(ctx, TypeDiagnostics.immutableConstant(spelling),
                        declarationNote("Constant declared here", declarationRange), spelling, List.of());
                return ReLangType.UnitType.INSTANCE;
            }
            // The assignment checks the operator result, not the right operand (e.g. Duration *= Int).
            ParserRuleContext value = compound ? operator : assign.expr();
            if (compound) {
                rhsType = compoundResult(assign, declarationRange, rhsType);
                types.put(operator, rhsType);
            }
            currentScope.invalidate(declarationRange);
            var binding = locals.get(declarationRange);
            var local = binding == null ? null : binding.owner();
            var compatible = local != null && local.typeRef() != null
                    ? fitsCheckedSlot(value, rhsType, existingType)
                    : fitsInferredSlot(value, rhsType, existingType);
            if (binding != null && hasUnknownValue(existingType)) {
                var projection = projectedBindings.get(declarationRange);
                var origin = projection == null ? binding.owner().expr() : projection.binding();
                listSource(origin, value);
                siblingContexts.add(new ListContext(origin, rhsType));
            }
            if (currentScope.isParameter(varName)) {
                addError(ctx, TypeDiagnostics.immutableParameterReassignment(varName),
                        declarationNote("Parameter declared here", declarationRange), varName, List.of());
            } else if (patternBindings.contains(declarationRange)) {
                addError(ctx, TypeDiagnostics.immutableBinding(varName, false),
                        declarationNote("Pattern binding declared here", declarationRange), varName, List.of());
            } else if (local == null || local.start.getText().equals("let")) {
                var fixes = List.<DiagnosticFix>of();
                if (local != null && compatible && !invalid.contains(value) && !invalid.contains(local)) {
                    fixes = bindingFix(local, "var");
                }
                addError(ctx, TypeDiagnostics.immutableBinding(varName, local == null),
                        declarationNote(local == null ? "Loop variable declared here" : "Binding declared here",
                                declarationRange), varName, fixes);
            }
            if (!compatible) {
                addMismatch(value, existingType, TypeDiagnostics::assignmentMismatch,
                        declarationNote("Variable declared here", declarationRange));
            }
            if (hasUnknownValue(existingType) && hasUnknownValue(rhsType)
                    && !legacyDynamicValues.contains(value) && !contextualEmptyValues.contains(value)) {
                legacyDynamicBindings.remove(declarationRange);
            }
            if (contextualEmptyBindings.contains(declarationRange) || mixedBindings.containsKey(declarationRange)) {
                var previous = mixedBindings.getOrDefault(declarationRange, EmptyParts.Leaf.EMPTY);
                // A dynamic component and a concrete element in another row can
                // independently fill different positions of the same product.
                var filled = assignedContext(existingType, rhsType);
                var origins = previous.common(filled).common(emptyParts(value));
                // A possible write on the back edge limits source inference.
                // Only an actual fill can end untyped-list diagnostics here.
                if (origins.hasDynamic() && contextualEmptyBindings.remove(declarationRange)) {
                    // The declared element type stays unknown, so validate actual contents at typed uses.
                    legacyDynamicBindings.add(declarationRange);
                }
                if (origins instanceof EmptyParts.Pair || origins == EmptyParts.Leaf.REPEATED) {
                    mixedBindings.put(declarationRange, origins);
                } else {
                    mixedBindings.remove(declarationRange);
                }
            }
        }
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementIf(ReLangParser.StatementIfContext ctx) {
        var condType = visit(ctx.expr());
        checkBoolCondition(condType, ctx.expr(), "if");
        return visitBranches(ctx, ctx.expr(), ctx.block());
    }

    @Override
    public ReLangType visitStatementIfNoParens(ReLangParser.StatementIfNoParensContext ctx) {
        var condType = visit(ctx.expr());
        checkBoolCondition(condType, ctx.expr(), "if");
        return visitBranches(ctx, ctx.expr(), ctx.block());
    }

    @Override
    public ReLangType visitStatementWhile(ReLangParser.StatementWhileContext ctx) {
        return visitWhile(ctx, ctx.expr(), ctx.block());
    }

    @Override
    public ReLangType visitStatementWhileNoParens(ReLangParser.StatementWhileNoParensContext ctx) {
        return visitWhile(ctx, ctx.expr(), ctx.block());
    }

    // A literal reset cannot populate a list, even when a sibling changes.
    private EmptyParts resetOrigins(ReLangParser.ExprContext value) {
        return switch (withoutParens(value)) {
            case ReLangParser.ExprListContext list when list.expr().isEmpty() -> EmptyParts.Leaf.EMPTY;
            case ReLangParser.ExprProductContext pair -> EmptyParts.pair(resetOrigins(pair.left), resetOrigins(pair.right));
            default -> branchResults(withoutParens(value)).stream().map(this::resetOrigins)
                    .reduce(EmptyParts::common).orElse(EmptyParts.Leaf.REPEATED);
        };
    }

    private void invalidateLoopWrites(ParserRuleContext body) {
        // Keep the untyped-list diagnostics for append and iteration. Only
        // revoke proof of emptiness where a previous iteration can fill a slot.
        loopOrigins.getOrDefault(body, Map.of()).forEach((declaration, assigned) -> {
            currentScope.invalidate(declaration);
            if (contextualEmptyBindings.contains(declaration) || mixedBindings.containsKey(declaration)) {
                mixedBindings.merge(declaration, assigned, EmptyParts::common);
            }
        });
    }

    private ReLangType visitWhile(ParserRuleContext owner, ReLangParser.ExprContext condition,
                                 ReLangParser.BlockContext body) {
        invalidateLoopWrites(body);
        checkBoolCondition(visit(condition), condition, "while");
        var savedInsideLoop = insideLoop;
        var outer = currentScope;
        currentScope = new Scope(outer);
        refineCondition(withoutParens(condition), true);
        insideLoop = true;
        if (nonCompleting.contains(condition) || withoutParens(condition) instanceof ReLangParser.ExprFalseContext) {
            visitUnreachable(body);
        } else {
            visitBlock(body);
        }
        currentScope = outer;
        insideLoop = savedInsideLoop;
        // A break can bypass the next header evaluation after changing a
        // binding that the condition had proved present.
        boolean exitsByBreak = !nonCompleting.contains(condition)
                && !(withoutParens(condition) instanceof ReLangParser.ExprFalseContext) && containsBreak(body);
        if (exitsByBreak) invalidateLoopWrites(body);
        if (nonCompleting.contains(condition) || isLiteralTrue(condition) && !exitsByBreak) {
            nonCompleting.add(owner);
        }
        return ReLangType.UnitType.INSTANCE;
    }

    private boolean containsBreak(ParseTree node) {
        if (node instanceof ReLangParser.StatementBreakContext) return true;
        if (node instanceof ReLangParser.BlockContext block) return containsBreakInSequence(block.statement());
        if (node instanceof ReLangParser.ExprCallContext call) return containsBreakInSequence(argumentExpressions(call));
        if (node instanceof ReLangParser.ExprIntParseContext parse) return containsBreakInSequence(argumentExpressions(parse));
        if (node instanceof ReLangParser.ExprIndexContext index && types.get(index.receiver) instanceof ReLangType.NoneType) {
            return containsBreak(index.receiver);
        }
        if (node instanceof ReLangParser.ExprTraversalContext traversal) {
            return containsBreak(traversal.receiver) || traversal.initial != null && !nonCompleting.contains(traversal.receiver)
                    && !(types.get(traversal.receiver) instanceof ReLangType.NoneType) && containsBreak(traversal.initial);
        }
        if (node instanceof ReLangParser.ExprAppendContext append && types.get(append.receiver) instanceof ReLangType.NoneType) {
            return containsBreak(append.receiver);
        }
        if (node instanceof ReLangParser.ExprPutContext put && types.get(put.receiver) instanceof ReLangType.NoneType) {
            return containsBreak(put.receiver);
        }
        if (node instanceof ReLangParser.ExprObjectContext object) {
            return containsBreakInSequence(object.entry().stream().map(ReLangParser.EntryContext::expr).toList());
        }
        if (node instanceof ReLangParser.ExprCoalesceContext coalesce) {
            return containsBreak(coalesce.left) || !nonCompleting.contains(coalesce.left)
                    && admitsAbsence(types.get(coalesce.left)) && containsBreak(coalesce.right);
        }
        if (node instanceof ReLangParser.ExprAndContext and) {
            return !(withoutParens(and.left) instanceof ReLangParser.ExprFalseContext)
                    && containsBreakInSequence(List.of(and.left, and.right));
        }
        if (node instanceof ReLangParser.ExprOrContext or) {
            return !isLiteralTrue(or.left) && containsBreakInSequence(List.of(or.left, or.right));
        }
        if (node instanceof ReLangParser.ExprStringContext string) {
            var expressions = templates.getOrDefault(string, List.of()).stream()
                    .filter(Literals.Embedded.class::isInstance).map(Literals.Embedded.class::cast)
                    .map(Literals.Embedded::expression).toList();
            return containsBreakInSequence(expressions);
        }
        if (node instanceof ReLangParser.ExprMatchSubjectContext match) {
            return containsMatchBreak(match.expr(), match.matchArm());
        }
        if (node instanceof ReLangParser.ExprMatchSubjectlessContext match) {
            return containsMatchBreak(null, match.matchArm());
        }
        if (node instanceof ParserRuleContext branch && (node instanceof ReLangParser.StatementIfContext
                || node instanceof ReLangParser.StatementIfNoParensContext || node instanceof ReLangParser.ExprIfElseContext)) {
            var condition = branch.getRuleContext(ReLangParser.ExprContext.class, 0);
            if (containsBreak(condition)) return true;
            if (nonCompleting.contains(condition)) return false;
            var blocks = branch.getRuleContexts(ReLangParser.BlockContext.class);
            return switch (withoutParens(condition)) {
                case ReLangParser.ExprTrueContext ignored -> containsBreak(blocks.getFirst());
                case ReLangParser.ExprFalseContext ignored -> blocks.size() > 1 && containsBreak(blocks.getLast());
                default -> blocks.stream().anyMatch(this::containsBreak);
            };
        }
        if (node instanceof ParserRuleContext loop && (node instanceof ReLangParser.StatementWhileContext
                || node instanceof ReLangParser.StatementWhileNoParensContext
                || node instanceof ReLangParser.StatementForRangeContext
                || node instanceof ReLangParser.StatementForRangeInclusiveContext
                || node instanceof ReLangParser.StatementForListContext)) {
            // The nested loop only takes ownership of breaks in its body.
            return containsBreakInSequence(loop.getRuleContexts(ReLangParser.ExprContext.class));
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            var child = node.getChild(i);
            if (containsBreak(child)) return true;
            if (nonCompleting.contains(child)) return false;
        }
        return false;
    }

    private boolean containsBreakInSequence(List<? extends ParseTree> sequence) {
        for (var node : sequence) {
            if (containsBreak(node)) return true;
            if (nonCompleting.contains(node)) return false;
        }
        return false;
    }

    private boolean containsMatchBreak(ReLangParser.ExprContext subject, List<ReLangParser.MatchArmContext> arms) {
        if (subject != null) {
            if (containsBreak(subject)) return true;
            if (nonCompleting.contains(subject)) return false;
        }
        for (var arm : arms) {
            var flow = matchFlows.getOrDefault(arm, MatchFlow.CONDITIONAL);
            if (flow.breaks() || flow.selects() && containsBreak(arm.matchBody())) return true;
            if (!flow.fallsThrough()) return false;
        }
        return false;
    }

    private static boolean isLiteralTrue(ReLangParser.ExprContext condition) {
        return withoutParens(condition) instanceof ReLangParser.ExprTrueContext;
    }

    private static ReLangParser.ExprContext withoutParens(ReLangParser.ExprContext condition) {
        while (condition instanceof ReLangParser.ExprParenContext group) condition = group.expr();
        return condition;
    }

    @Override
    public ReLangType visitStatementForRange(ReLangParser.StatementForRangeContext ctx) {
        return visitRange(ctx, ctx.ID().getSymbol(), ctx.expr(0), ctx.expr(1), ctx.block());
    }

    @Override
    public ReLangType visitStatementForRangeInclusive(ReLangParser.StatementForRangeInclusiveContext ctx) {
        return visitRange(ctx, ctx.ID().getSymbol(), ctx.expr(0), ctx.expr(1), ctx.block());
    }

    private ReLangType visitRange(ParserRuleContext owner, Token variable, ReLangParser.ExprContext start,
                                  ReLangParser.ExprContext end, ReLangParser.BlockContext body) {
        var startType = visit(start);
        var endType = nonCompleting.contains(start) ? visitUnreachable(end) : visit(end);
        checkIntBound(startType, start, "for-range start");
        checkIntBound(endType, end, "for-range end");

        return visitForBody(owner, variable, ReLangType.IntType.INSTANCE, body,
                nonCompleting.contains(start) || nonCompleting.contains(end));
    }

    @Override
    public ReLangType visitStatementForList(ReLangParser.StatementForListContext ctx) {
        var input = visit(ctx.expr());
        var exits = nonCompleting.contains(ctx.expr());
        var variable = ctx.ID() == null ? null : ctx.ID().getSymbol();
        var declaration = variable == null ? null : sourceRangeFromToken(variable, variable.getText());
        ReLangType element = ReLangType.UnknownType.INSTANCE;
        if (input instanceof ReLangType.ListType list) {
            element = list.element();
            if (variable != null && hasUnknownValue(element)) projectedBindings.put(declaration, new Projection(ctx.expr(), null, true, null));
            if (variable != null && hasUnknownValue(element) && legacyDynamicValues.contains(ctx.expr())) {
                legacyDynamicBindings.add(declaration);
                if (mixedValues.containsKey(ctx.expr())) mixedBindings.put(declaration, mixedValues.get(ctx.expr()));
            }
            if (!exits && hasUnknownValue(element) && contextualEmptyValues.contains(ctx.expr())) {
                // Check that the rows provide context, but let each read use the original row.
                // A destructured loop instead resolves each list at its own projection.
                if (variable != null && !hasUnknownValue(contextualizeRows(element, emptyParts(ctx.expr())))) {
                    contextualEmptyBindings.add(declaration);
                    siblingContexts.add(new ListContext(ctx.expr(), new ReLangType.ListType(contextualizeRows(element, emptyParts(ctx.expr())))));
                } else if (variable != null || productShape(element) == null) {
                    addError(ctx.expr(), TypeDiagnostics.untypedLoopList());
                }
            }
        } else if (!exits && !invalid.contains(ctx.expr())) {
            addError(ctx.expr(), TypeDiagnostics.invalidLoopList(input));
        }
        if (variable != null && invalid.contains(ctx.expr())) unresolvedBindings.add(declaration);
        return visitForBody(ctx, variable, element, ctx.block(), exits);
    }

    private ReLangType visitForBody(ParserRuleContext owner, Token variable, ReLangType element,
                                    ReLangParser.BlockContext body, boolean exits) {
        invalidateLoopWrites(body);
        var loopScope = new Scope(currentScope);
        if (owner instanceof ReLangParser.StatementForListContext loop && loop.recordBinding() != null) {
            bindRecord(loop.recordBinding(), element, loopScope, loop.expr(), new HashSet<>());
        } else if (owner instanceof ReLangParser.StatementForListContext loop && loop.productBinding() != null) {
            bindProduct(loop.productBinding(), element, loopScope, loop.expr(), true, new HashSet<>(), null);
        } else {
            loopScope.define(variable.getText(), element, sourceRangeFromToken(variable, variable.getText()));
        }
        var savedScope = currentScope;
        var savedInsideLoop = insideLoop;
        currentScope = loopScope;
        insideLoop = true;
        if (exits) {
            nonCompleting.add(owner);
            visitUnreachable(body);
        } else {
            visitBlock(body);
        }
        currentScope = savedScope;
        insideLoop = savedInsideLoop;
        registerOutOfScopeDeclarations(loopScope);
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementReturn(ReLangParser.StatementReturnContext ctx) {
        if (checkingFieldDefault) addError(ctx, TypeDiagnostics.fieldDefaultExit("return"));
        if (ctx.expr() != null && !currentReturnInferred) expectObjects(ctx.expr(), currentFunctionReturnType);
        var exprType = ctx.expr() == null ? ReLangType.UnitType.INSTANCE : visit(ctx.expr());
        if (ctx.expr() != null && currentReturnInferred) {
            for (var parent = ctx.getParent(); parent != null; parent = parent.getParent()) {
                if (parent instanceof ReLangParser.FunctionContext function) {
                    listSource(function, ctx.expr());
                    break;
                }
            }
        }
        if (ctx.expr() == null) types.put(ctx, exprType);
        if (!nonCompleting.contains(ctx.expr())) {
            if (currentFunctionReturnType != null) {
                checkReturnType(exprType, currentFunctionReturnType, ctx.expr() == null ? ctx : ctx.expr());
            }
            if (currentResults != null && ctx.expr() != null) currentResults.add(ctx.expr());
            if (!inferring.isEmpty()) inferredReturnFromStatements = inferredReturnFromStatements == null
                    ? exprType : unifyTypes(inferredReturnFromStatements, exprType);
        }
        nonCompleting.add(ctx);
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementBreak(ReLangParser.StatementBreakContext ctx) {
        if (!insideLoop) {
            addError(ctx, TypeDiagnostics.breakOutsideLoop());
        } else {
            nonCompleting.add(ctx);
        }
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementContinue(ReLangParser.StatementContinueContext ctx) {
        if (!insideLoop) {
            addError(ctx, TypeDiagnostics.continueOutsideLoop());
        } else {
            nonCompleting.add(ctx);
        }
        return ReLangType.UnitType.INSTANCE;
    }

    @Override
    public ReLangType visitStatementExpr(ReLangParser.StatementExprContext ctx) {
        return visit(ctx.expr());
    }

    // ---- Visitor overrides: Block ----

    @Override
    public ReLangType visitBlock(ReLangParser.BlockContext ctx) {
        var result = visitStatements(ctx, ctx.statement(), new Scope(currentScope));
        types.put(ctx, result);
        return result;
    }

    @Override
    public ReLangType visitCatchHandler(ReLangParser.CatchHandlerContext ctx) {
        var scope = new Scope(currentScope);
        var name = ctx.ID().getText();
        var range = sourceRangeFromToken(ctx.ID().getSymbol(), name);
        scope.define(name, types.get(ctx), range);
        patternBindings.add(range);
        return visitStatements(ctx, ctx.statement(), scope);
    }

    private ReLangType visitStatements(ParserRuleContext ctx, List<ReLangParser.StatementContext> statements,
                                       Scope blockScope) {
        var savedScope = currentScope;
        currentScope = blockScope;

        ReLangType lastType = ReLangType.UnitType.INSTANCE;
        for (var stmt : statements) {
            if (nonCompleting.contains(ctx)) {
                visitUnreachable(stmt);
            } else {
                lastType = visit(stmt);
                if (nonCompleting.contains(stmt)) nonCompleting.add(ctx);
            }
        }

        currentScope = savedScope;
        if (!nonCompleting.contains(ctx) && !blockScope.refinements.isEmpty()) {
            // A guard inside a continuing block may narrow an outer variable. A declaration
            // local to the block, even one shadowing that variable, ends here.
            blockScope.localDeclarations().values().forEach(blockScope.refinements::remove);
            currentScope.refinements.putAll(blockScope.refinements);
        }
        registerOutOfScopeDeclarations(blockScope);
        if (!statements.isEmpty()) inheritLegacyDynamic(ctx, lastType, List.of(statements.getLast()));
        return lastType;
    }

    private ReLangType visitUnreachable(ParseTree tree) {
        var previousReturns = inferredReturnFromStatements;
        var previousCount = currentResults == null ? 0 : currentResults.size();
        // Only a declared contract constrains exits excluded from inference.
        var savedReturn = currentFunctionReturnType;
        if (currentReturnInferred) currentFunctionReturnType = null;
        // A skipped expression is checked for diagnostics, but its writes never reach the caller.
        var outer = currentScope;
        if (tree instanceof ReLangParser.ExprContext || tree instanceof ReLangParser.CatchHandlerContext
                || tree instanceof ReLangParser.TrailingLambdaContext) {
            currentScope = new Scope(outer);
            currentScope.branchWrites = new HashSet<>();
        }
        var type = visit(tree);
        currentScope = outer;
        currentFunctionReturnType = savedReturn;
        inferredReturnFromStatements = previousReturns;
        if (currentResults != null) currentResults.subList(previousCount, currentResults.size()).clear();
        return type;
    }

    // ---- Visitor overrides: If-else expression ----

    @Override
    public ReLangType visitExprIfElse(ReLangParser.ExprIfElseContext ctx) {
        var condType = visit(ctx.expr());
        checkBoolCondition(condType, ctx.expr(), "if");
        return visitBranches(ctx, ctx.expr(), ctx.block());
    }

    private ReLangType visitBranches(ParserRuleContext owner, ReLangParser.ExprContext condition,
                                     List<ReLangParser.BlockContext> branches) {
        var results = new ArrayList<ReLangType>();
        var unreachableHints = new ArrayList<ReLangType>();
        var resultBranches = new ArrayList<ReLangParser.BlockContext>();
        ReLangType bindingAlternatives = null;
        var test = withoutParens(condition);
        var writesAtJoin = new HashSet<SourceRange>();
        Map<SourceRange, ReLangType> survivingFacts = Map.of();
        for (int i = 0; i < branches.size(); i++) {
            var branch = branches.get(i);
            var reachable = !nonCompleting.contains(condition) && !(test instanceof ReLangParser.ExprTrueContext && i != 0)
                    && !(test instanceof ReLangParser.ExprFalseContext && i == 0);
            var outer = currentScope;
            currentScope = new Scope(outer);
            refineCondition(test, i == 0);
            currentScope.branchWrites = new HashSet<>();
            var type = reachable ? visitBlock(branch) : visitUnreachable(branch);
            if (reachable && !nonCompleting.contains(branch)) {
                writesAtJoin.addAll(currentScope.branchWrites);
                survivingFacts = currentScope.refinements;
            }
            currentScope = outer;
            if (!nonCompleting.contains(branch)) {
                bindingAlternatives = addBindingAlternative(bindingAlternatives, inferredBindingType(branch, type, true), true);
                if (reachable) {
                    results.add(type);
                    resultBranches.add(branch);
                } else {
                    unreachableHints.add(type);
                }
            }
            if (!reachable) nonCompleting.add(branch);
        }
        writesAtJoin.forEach(currentScope::invalidate);
        if (branches.size() == 1) {
            if (results.isEmpty() && !nonCompleting.contains(condition)) {
                if (test instanceof ReLangParser.ExprTrueContext) nonCompleting.add(owner);
                else refineCondition(test, false); // Only the implicit else reaches the next statement.
            }
            return ReLangType.UnitType.INSTANCE;
        }
        if (results.size() == 1) currentScope.refinements.putAll(survivingFacts);
        var type = joinResults(owner, results, resultBranches, unreachableHints);
        rememberInferredBindingType(owner, type, bindingAlternatives);
        inheritLegacyDynamic(owner, type, resultBranches);
        return type;
    }

    // ---- Visitor overrides: Match expressions ----

    @Override
    public ReLangType visitExprMatchSubject(ReLangParser.ExprMatchSubjectContext ctx) {
        visit(ctx.expr());
        return visitMatch(ctx, ctx.expr(), ctx.matchArm());
    }

    @Override
    public ReLangType visitExprMatchSubjectless(ReLangParser.ExprMatchSubjectlessContext ctx) {
        return visitMatch(ctx, null, ctx.matchArm());
    }

    // A component may fail before a later one exits. In that case the arm body
    // is unreachable but the next arm is still reachable.
    private record MatchFlow(boolean selects, boolean fallsThrough, boolean breaks) {
        static final MatchFlow ALWAYS = new MatchFlow(true, false, false);
        static final MatchFlow NEVER = new MatchFlow(false, true, false);
        static final MatchFlow CONDITIONAL = new MatchFlow(true, true, false);

        MatchFlow then(MatchFlow next) {
            if (!selects) return this;
            return new MatchFlow(next.selects, fallsThrough || next.fallsThrough, breaks || next.breaks);
        }
    }

    private final Map<ReLangParser.MatchArmContext, MatchFlow> matchFlows = new IdentityHashMap<>();

    private MatchFlow expressionFlow(ReLangParser.ExprContext expr, MatchFlow completed) {
        boolean exits = nonCompleting.contains(expr);
        return new MatchFlow(!exits && completed.selects(), !exits && completed.fallsThrough(),
                insideLoop && containsBreak(expr));
    }

    private MatchFlow typeFlow(ReLangType input, ReLangType target) {
        if (hasUnknownValue(input) || hasUnknownValue(target)) return MatchFlow.CONDITIONAL;
        if (fitsTypeTest(input, target)) return MatchFlow.ALWAYS;
        return intersection(input, target) == null ? MatchFlow.NEVER : MatchFlow.CONDITIONAL;
    }

    // Lowering checks the entire left-associated spine before testing its components.
    private static MatchFlow productFlow(ReLangType input, int count) {
        if (count == 1) return MatchFlow.ALWAYS;
        boolean accepts = false;
        boolean rejects = false;
        for (var option : choices(input)) {
            if (option instanceof ReLangType.UnknownType) return MatchFlow.CONDITIONAL;
            if (option instanceof ReLangType.ProductType product) {
                var prefix = productFlow(product.components().getFirst(), count - 1);
                accepts |= prefix.selects();
                rejects |= prefix.fallsThrough();
            } else rejects = true;
        }
        return new MatchFlow(accepts, rejects, false);
    }

    @Override
    public ReLangType visitExprIs(ReLangParser.ExprIsContext ctx) {
        var input = visit(ctx.expr());
        testType(ctx.typeRefAtom(), input);
        return ReLangType.BoolType.INSTANCE;
    }

    private ReLangType testType(ReLangParser.TypeRefAtomContext atom, ReLangType input) {
        var target = TypeExpansionLimit.inferred(ReLangType.resolveAtom(atom, this::resolveName));
        types.put(atom, target);
        if (ambiguousTypeTest(input, target)) addError(atom, TypeDiagnostics.ambiguousTypeTest());
        return target;
    }

    private static List<ReLangType> choices(ReLangType type) {
        var result = new LinkedHashSet<ReLangType>();
        ReLangType.collectAlternatives(type, result);
        return List.copyOf(result);
    }

    private static ReLangType payloadType(ReLangType type) {
        return type instanceof ReLangType.ListType list ? list.element() : ((ReLangType.AwaitableType) type).inner();
    }

    /** Empty collections and pending handles require a comparison of static payload types. */
    public static boolean fitsTypeTest(ReLangType input, ReLangType target) {
        return new TypeTest().fits(input, target);
    }

    private static final class TypeTest {
        private final Map<ReLangType, Map<ReLangType, Boolean>> handles = new IdentityHashMap<>();

        private MatchCoverage coverage;

        boolean fits(ReLangType input, ReLangType target) {
            // Assignment can widen handle results. A type test cannot discover
            // that widened payload by inspecting a pending handle.
            if (input.equals(target)) return true;
            if (input instanceof ReLangType.OptionalType || input instanceof ReLangType.UnionType) {
                return choices(input).stream().allMatch(item -> fits(item, target));
            }
            if (input instanceof ReLangType.ListType list) {
                return choices(target).stream().anyMatch(option -> option instanceof ReLangType.ListType candidate
                        && fits(list.element(), candidate.element()));
            }
            if (input instanceof ReLangType.MapType map) {
                return choices(target).stream().anyMatch(option -> option instanceof ReLangType.MapType candidate
                        && map.key().equals(candidate.key()) && fits(map.value(), candidate.value()));
            }
            if (input instanceof ReLangType.ProductType product) {
                var products = choices(target).stream().filter(ReLangType.ProductType.class::isInstance)
                        .map(ReLangType.ProductType.class::cast).toList();
                if (products.isEmpty()) return false;
                if (products.size() == 1) {
                    var candidate = products.getFirst();
                    return fits(product.components().getFirst(), candidate.components().getFirst())
                            && fits(product.components().getLast(), candidate.components().getLast());
                }
                if (coverage == null) {
                    coverage = new MatchCoverage(Map.of(), this::fits);
                }
                return coverage.coversProduct(product, target);
            }
            if (input instanceof ReLangType.AwaitableType handle) {
                return choices(target).stream().anyMatch(option -> option instanceof ReLangType.AwaitableType candidate
                        && (candidate.source() == null || handle.source() != null
                            && fits(handle.source(), candidate.source()))
                        && equivalent(handle.inner(), candidate.inner()));
            }
            return input.isAssignableTo(target);
        }

        // Cache both directions to avoid doubling the work at each nested handle.
        private boolean equivalent(ReLangType a, ReLangType b) {
            var known = handles.computeIfAbsent(a, ignored -> new IdentityHashMap<>());
            var found = known.get(b);
            if (found != null) return found;
            boolean same = !hasUnknownValue(a) && !hasUnknownValue(b) && fits(a, b) && fits(b, a);
            known.put(b, same);
            handles.computeIfAbsent(b, ignored -> new IdentityHashMap<>()).put(a, same);
            return same;
        }
    }

    private boolean ambiguousTypeTest(ReLangType input, ReLangType target) {
        var sources = choices(input);
        var targets = choices(target);
        // Whole-union tests need no runtime distinction between member payloads.
        if (!hasUnknownValue(input) && fitsTypeTest(input, target)) return false;
        // A pending handle and an empty list have no observable payload. Reject a test
        // that would have to distinguish two possible static types of the same kind.
        for (var kind : List.of(ReLangType.AwaitableType.class, ReLangType.ListType.class)) {
            if (targets.stream().noneMatch(kind::isInstance)) continue;
            var inputs = sources.stream().filter(kind::isInstance).toList();
            if (kind == ReLangType.AwaitableType.class && (sources.stream().anyMatch(ReLangType.UnknownType.class::isInstance)
                    || inputs.stream().anyMatch(ReLangTypeChecker::hasUnknownValue))) return true;
            long accepted = inputs.stream().filter(value -> fitsTypeTest(value, target)).count();
            if (accepted > 0 && accepted < inputs.size()) return true;
            if (accepted == 0) {
                for (var source : inputs) {
                    var payload = payloadType(source);
                    if (hasUnknownValue(payload)) continue;
                    for (var candidate : targets) {
                        if (kind.isInstance(candidate) && intersection(payload, payloadType(candidate)) != null) {
                            return true;
                        }
                    }
                }
            }
        }
        for (var option : targets) {
            if (option instanceof ReLangType.ProductType product) {
                var columns = patternColumns(input);
                for (int i = 0; i < 2; i++) {
                    if (ambiguousTypeTest(columns.get(i), product.components().get(i))) return true;
                }
            } else if (option instanceof ReLangType.MapType map) {
                // Even an empty map retains its key kind, but no runtime value type.
                var maps = sources.stream().filter(ReLangType.MapType.class::isInstance)
                        .map(ReLangType.MapType.class::cast).filter(m -> m.key().equals(map.key())).toList();
                var accepted = maps.stream().filter(m -> fitsTypeTest(m, target)).count();
                if (accepted > 0 && accepted < maps.size()) return true;
                if (accepted == 0 && maps.stream().anyMatch(m -> intersection(m.value(), map.value()) != null)) return true;
                var values = maps.isEmpty() ? ReLangType.UnknownType.INSTANCE
                        : ReLangType.union(maps.stream().map(ReLangType.MapType::value).toList());
                if (ambiguousTypeTest(values, map.value())) return true;
            } else if (option instanceof ReLangType.ListType list) {
                var elements = sources.stream().filter(ReLangType.ListType.class::isInstance)
                        .map(value -> ((ReLangType.ListType) value).element()).toList();
                var element = elements.isEmpty() ? ReLangType.UnknownType.INSTANCE : ReLangType.union(elements);
                if (ambiguousTypeTest(element, list.element())) return true;
            }
        }
        return false;
    }

    private void refineCondition(ReLangParser.ExprContext condition, boolean positive) {
        if (invalid.contains(condition)) return;
        switch (withoutParens(condition)) {
            case ReLangParser.ExprIsContext test ->
                    refineSubject(test.expr(), types.get(test.typeRefAtom()), positive == (test.negated == null));
            case ReLangParser.ExprBinaryContext test when test.op.getText().equals("==") || test.op.getText().equals("!=") -> {
                var absent = positive == test.op.getText().equals("==");
                if (types.get(test.left) instanceof ReLangType.NoneType) {
                    refineSubject(test.right, ReLangType.NoneType.INSTANCE, absent);
                } else if (types.get(test.right) instanceof ReLangType.NoneType
                        && withoutParens(test.left) instanceof ReLangParser.ExprIdContext id
                        && !writes.getOrDefault(test.right, Set.of()).contains(currentScope.lookupDeclaration(id.ID().getText()))) {
                    refineSubject(test.left, ReLangType.NoneType.INSTANCE, absent);
                }
            }
            case ReLangParser.ExprNotContext not -> refineCondition(not.expr(), !positive);
            case ReLangParser.ExprAndContext and when positive -> refineBoth(and.left, and.right, true);
            case ReLangParser.ExprOrContext or when !positive -> refineBoth(or.left, or.right, false);
            default -> {}
        }
    }

    private void refineBoth(ReLangParser.ExprContext left, ReLangParser.ExprContext right, boolean positive) {
        refineCondition(left, positive);
        // A later operand can change a tested local, including through interpolation.
        writes.getOrDefault(right, Set.of()).forEach(currentScope.refinements::remove);
        refineCondition(right, positive);
    }

    /** The overlap of two checked types, or null when their alternatives are disjoint. */
    private ReLangType intersection(ReLangType input, ReLangType target) {
        if (input.equals(target)) return input;
        if (input instanceof ReLangType.UnknownType) return target;
        if (target instanceof ReLangType.UnknownType) return input;
        if (!hasUnknownValue(input) && fitsSlot(input, target)) return input;
        if (!hasUnknownValue(target) && fitsSlot(target, input)) return target;
        if (input instanceof ReLangType.OptionalType || input instanceof ReLangType.UnionType
                || target instanceof ReLangType.OptionalType || target instanceof ReLangType.UnionType) {
            var common = new LinkedHashSet<ReLangType>();
            var targets = choices(target);
            for (var option : choices(input)) {
                for (var candidate : targets) {
                    var overlap = intersection(option, candidate);
                    if (overlap != null) common.add(overlap);
                    if (common.size() > TypeExpansionLimit.MAX_NODES) throw new TypeExpansionLimit();
                }
            }
            if (common.isEmpty()) return null;
            var alternatives = List.copyOf(common);
            TypeExpansionLimit.check(alternatives);
            return ReLangType.union(alternatives);
        }
        if (input instanceof ReLangType.AwaitableType && target instanceof ReLangType.AwaitableType) {
            return fitsTypeTest(input, target) ? input : null;
        }
        if (input instanceof ReLangType.ListType list && target instanceof ReLangType.ListType pattern) {
            var element = intersection(list.element(), pattern.element());
            return element == null ? null : TypeExpansionLimit.inferred(new ReLangType.ListType(element));
        }
        if (input instanceof ReLangType.MapType map && target instanceof ReLangType.MapType pattern
                && map.key().equals(pattern.key())) {
            var value = intersection(map.value(), pattern.value());
            return value == null ? null : TypeExpansionLimit.inferred(new ReLangType.MapType(map.key(), value));
        }
        if (input instanceof ReLangType.ProductType row && target instanceof ReLangType.ProductType pattern) {
            var left = intersection(row.components().getFirst(), pattern.components().getFirst());
            if (left == null) return null;
            var right = intersection(row.components().getLast(), pattern.components().getLast());
            return right == null ? null : TypeExpansionLimit.inferred(ReLangType.product(List.of(left, right)));
        }
        return null;
    }

    private void refineSubject(ReLangParser.ExprContext subject, ReLangType target, boolean positive) {
        if (!(withoutParens(subject) instanceof ReLangParser.ExprIdContext id) || invalid.contains(id)) return;
        var declaration = currentScope.lookupDeclaration(id.ID().getText());
        if (declaration == null) return;
        var input = types.get(id);
        if (positive) {
            var refined = intersection(input, target);
            if (refined != null) currentScope.refinements.put(declaration, refined);
            return;
        }
        var remaining = remainingAlternatives(input, target);
        if (!remaining.isEmpty()) currentScope.refinements.put(declaration, ReLangType.union(remaining));
    }

    private static List<ReLangType> patternColumns(ReLangType source) {
        var rows = choices(source);
        var products = rows.stream().filter(ReLangType.ProductType.class::isInstance).toList();
        if (products.isEmpty() || rows.stream().anyMatch(ReLangType.UnknownType.class::isInstance)) {
            return List.of(ReLangType.UnknownType.INSTANCE, ReLangType.UnknownType.INSTANCE);
        }
        return productShape(ReLangType.union(products)).components();
    }

    private static ReLangType[] patternParts(ReLangType source, int count) {
        var values = new ReLangType[count];
        values[0] = source;
        for (int i = count - 1; i > 0; i--) {
            var pair = patternColumns(values[0]);
            values[0] = pair.getFirst();
            values[i] = pair.getLast();
        }
        return values;
    }

    // Narrow only reads in the body. An earlier binding still needs its full storage
    // type while later components of the pattern are being tested.
    private void refineProductBindings(ReLangParser.PatternProductContext group, ReLangType input) {
        var rows = choices(input);
        if (rows.size() > 1 && rows.stream().noneMatch(ReLangType.UnknownType.class::isInstance)) {
            var possible = new MatchCoverage(types, ReLangTypeChecker::fitsTypeTest).possibleRows(rows, group);
            if (possible.isEmpty()) return;
            input = ReLangType.union(possible);
        }
        var parts = group.matchPattern();
        var values = patternParts(input, parts.size());
        for (int i = 0; i < parts.size(); i++) {
            var part = parts.get(i);
            if (part instanceof ReLangParser.PatternProductContext nested) refineProductBindings(nested, values[i]);
            else if (part instanceof ReLangParser.PatternBindingContext binding && binding.typeRefAtom() == null) {
                currentScope.refinements.put(currentScope.lookupDeclaration(binding.ID().getText()), values[i]);
            }
        }
    }

    // Keep storage and test metadata tied to the original subject. Only reachability
    // uses the alternatives that earlier type tests have not already consumed.
    private ReLangType remainingAfterTest(ReLangType input, ReLangParser.MatchPatternContext pattern) {
        if (!(pattern instanceof ReLangParser.PatternIsContext || pattern instanceof ReLangParser.PatternNoneContext
                || pattern instanceof ReLangParser.PatternBindingContext binding && binding.typeRefAtom() != null)) {
            return input;
        }
        var remaining = remainingAlternatives(input, types.get(pattern));
        return remaining.isEmpty() ? input : ReLangType.union(remaining);
    }

    private List<ReLangType> remainingAlternatives(ReLangType input, ReLangType target) {
        var remaining = new LinkedHashSet<ReLangType>();
        boolean removed = false;
        for (var item : choices(input)) {
            if (item instanceof ReLangType.FailureType && !hasUnknownValue(target)
                    && !fitsTypeTest(item, target) && choices(target).stream().anyMatch(t ->
                        t instanceof ReLangType.UserType u && FailureTypes.isVariant(u.name()))) {
                FailureTypes.variants().stream().filter(v -> !fitsTypeTest(v, target)).forEach(remaining::add);
                removed = true;
            } else if (hasUnknownValue(item) || !fitsTypeTest(item, target)) remaining.add(item);
            else removed = true;
        }
        if (!removed) return List.of(input);
        var alternatives = List.copyOf(remaining);
        TypeExpansionLimit.check(alternatives);
        return alternatives;
    }

    private MatchFlow checkPattern(ReLangParser.MatchPatternContext pattern, ReLangType source,
                                   ReLangType remaining, Set<String> names, boolean reachable) {
        patternSources.put(pattern, source);
        ReLangType type = source;
        var flow = MatchFlow.ALWAYS;
        switch (pattern) {
            case ReLangParser.PatternBindingContext binding -> {
                if (binding.typeRefAtom() != null) {
                    type = testType(binding.typeRefAtom(), source);
                    flow = typeFlow(remaining, type);
                }
                var token = binding.ID().getSymbol();
                var name = token.getText();
                if (!names.add(name)) addNameError(binding, token, TypeDiagnostics.duplicateDeclaration("Binding", name));
                var range = sourceRangeFromToken(token, name);
                currentScope.define(name, type, range);
                patternBindings.add(range);
                if (invalid.contains(binding)) unresolvedBindings.add(range);
            }
            case ReLangParser.PatternIsContext test -> {
                type = testType(test.typeRefAtom(), source);
                flow = typeFlow(remaining, type);
            }
            case ReLangParser.PatternNoneContext ignored -> {
                type = ReLangType.NoneType.INSTANCE;
                flow = typeFlow(remaining, type);
            }
            case ReLangParser.PatternProductContext group -> {
                var parts = group.matchPattern();
                var values = patternParts(source, parts.size());
                var pending = remaining == source ? values : patternParts(remaining, parts.size());
                flow = productFlow(remaining, parts.size());
                for (int i = 0; i < parts.size(); i++) {
                    var child = checkPattern(parts.get(i), values[i], pending[i], names, reachable && flow.selects());
                    flow = flow.then(child);
                }
            }
            case ReLangParser.PatternExprContext expression -> {
                var literal = expression.expr();
                if (presentLiteral(literal)) {
                    type = reachable ? visit(literal) : visitUnreachable(literal);
                    var comparison = typeFlow(remaining, type);
                    if (comparison == MatchFlow.ALWAYS && !(type instanceof ReLangType.UnitType)) {
                        comparison = MatchFlow.CONDITIONAL;
                    }
                    flow = expressionFlow(literal, comparison);
                } else addError(pattern, TypeDiagnostics.invalidPattern());
            }
            default -> {}
        }
        types.put(pattern, type);
        return flow;
    }

    private static boolean onlyBindings(ReLangParser.MatchPatternContext pattern, List<String> names) {
        return switch (pattern) {
            case ReLangParser.PatternWildcardContext ignored -> true;
            case ReLangParser.PatternBindingContext binding when binding.typeRefAtom() == null ->
                    names.add(binding.ID().getText());
            case ReLangParser.PatternProductContext product ->
                    product.matchPattern().stream().allMatch(part -> onlyBindings(part, names));
            default -> false;
        };
    }

    private void warnCatchAllBinding(ReLangParser.MatchArmContext arm, ReLangType subject) {
        var pattern = arm.matchPattern();
        var names = new ArrayList<String>();
        if (!onlyBindings(pattern, names) || names.isEmpty()) return;
        // A pair of bindings still rejects non-pairs and differently grouped products.
        if (pattern instanceof ReLangParser.PatternProductContext
                && !new MatchCoverage(types, ReLangTypeChecker::fitsTypeTest).missing(subject, List.of(arm)).isEmpty()) return;
        // A binding keeps its local spelling even when an imported type is renamed.
        var tests = names.stream().map(name -> "'is " + name + "'").toList();
        var help = "Move this arm last. If the names denote types, write " + String.join(" and ", tests) + ".";
        warn(new ReLangDiagnostic(DiagnosticCodes.TYPE_CATCH_ALL_BINDING, DiagnosticSeverity.WARNING,
                "This pattern binds every value and hides the following arms",
                rangeOf(pattern), List.of(), help, List.of()));
    }

    private ReLangType visitMatch(ParserRuleContext owner, ReLangParser.ExprContext subject,
                                  List<ReLangParser.MatchArmContext> arms) {
        var results = new ArrayList<ReLangType>();
        var unreachableHints = new ArrayList<ReLangType>();
        var resultBodies = new ArrayList<ReLangParser.MatchBodyContext>();
        ReLangType bindingAlternatives = null;
        var writesAtJoin = new HashSet<SourceRange>();
        var canReach = subject == null || !nonCompleting.contains(subject);
        var remaining = subject == null ? null : types.get(subject);
        // The match retains its initial value even if an interpolated literal changes the local.
        var subjectBinding = subject != null && withoutParens(subject) instanceof ReLangParser.ExprIdContext id
                ? currentScope.lookupDeclaration(id.ID().getText()) : null;
        for (var arm : arms) {
            var outer = currentScope;
            currentScope = new Scope(outer);
            currentScope.branchWrites = new HashSet<>();
            var pattern = arm.matchPattern();
            if (pattern instanceof ReLangParser.PatternWildcardContext && arm != arms.getLast()) {
                addError(pattern, TypeDiagnostics.misplacedWildcard());
            }
            var flow = MatchFlow.ALWAYS;
            if (subject != null) {
                flow = checkPattern(pattern, types.get(subject), remaining, new HashSet<>(), canReach);
                if (arm != arms.getLast() && inferring.isEmpty() && !invalid.contains(pattern)) {
                    warnCatchAllBinding(arm, types.get(subject));
                }
                if (subjectBinding != null && currentScope.branchWrites.contains(subjectBinding)) {
                    subjectBinding = null;
                }
                if (pattern instanceof ReLangParser.PatternProductContext product && !invalid.contains(pattern)) {
                    refineProductBindings(product, types.get(subject));
                }
                if (subjectBinding != null && pattern instanceof ReLangParser.PatternIsContext && !invalid.contains(pattern)) {
                    refineSubject(subject, types.get(pattern), true);
                }
            } else if (pattern instanceof ReLangParser.PatternExprContext expression) {
                var test = expression.expr();
                var type = canReach ? visit(test) : visitUnreachable(test);
                if (!nonCompleting.contains(test)
                        && !booleanOperand(type)) {
                    addError(pattern, TypeDiagnostics.invalidSubjectlessMatchPattern(type));
                }
                flow = expressionFlow(test, switch (withoutParens(test)) {
                    case ReLangParser.ExprTrueContext ignored -> MatchFlow.ALWAYS;
                    case ReLangParser.ExprFalseContext ignored -> MatchFlow.NEVER;
                    default -> MatchFlow.CONDITIONAL;
                });
                refineCondition(withoutParens(test), true);
            }
            if (invalid.contains(pattern)) {
                // In particular, fields from a rejected record pattern are not independent undefined names.
                currentScope = outer;
                continue;
            }
            matchFlows.put(arm, flow);
            var body = arm.matchBody();
            var reachable = canReach && flow.selects();
            // The next arm can observe a failed pattern's writes, but never its body's writes.
            if (canReach && flow.fallsThrough()) currentScope.branchWrites.forEach(outer::invalidate);
            var type = reachable ? visit(body) : visitUnreachable(body);
            if (reachable && !nonCompleting.contains(body)) writesAtJoin.addAll(currentScope.branchWrites);
            registerOutOfScopeDeclarations(currentScope);
            currentScope = outer;
            if (!nonCompleting.contains(body)) {
                bindingAlternatives = addBindingAlternative(bindingAlternatives, inferredBindingType(body, type, true), true);
                if (reachable) {
                    results.add(type);
                    resultBodies.add(body);
                } else {
                    unreachableHints.add(type);
                }
            }
            if (!reachable) nonCompleting.add(body);
            canReach &= flow.fallsThrough();
            if (canReach && subject != null) remaining = remainingAfterTest(remaining, pattern);
        }
        writesAtJoin.forEach(currentScope::invalidate);
        if (!(arms.getLast().matchPattern() instanceof ReLangParser.PatternWildcardContext)
                && !invalid.contains(subject) && !nonCompleting.contains(subject)
                && arms.stream().noneMatch(arm -> invalid.contains(arm.matchPattern()))) {
            var missing = subject == null ? List.<String>of()
                    : new MatchCoverage(types, ReLangTypeChecker::fitsTypeTest).missing(types.get(subject), arms);
            if (subject == null || !missing.isEmpty()) {
                addNameError(owner, owner.start, TypeDiagnostics.incompleteMatch(missing));
            }
        }
        var type = joinResults(owner, results, resultBodies, unreachableHints);
        rememberInferredBindingType(owner, type, bindingAlternatives);
        inheritLegacyDynamic(owner, type, resultBodies);
        return type;
    }

    private void rememberInferredBindingType(ParserRuleContext owner, ReLangType type, ReLangType alternatives) {
        if (alternatives == null || nonCompleting.contains(owner)) return;
        if (!alternatives.equals(type)) bindingAlternativesBySource.put(owner, alternatives);
    }

    private ReLangType addBindingAlternative(ReLangType inferred, ReLangType alternative, boolean beforeProjection) {
        if (alternative instanceof ReLangType.UnionType union) {
            for (var option : union.alternatives()) inferred = addBindingAlternative(inferred, option, beforeProjection);
            return inferred;
        }
        // Keep partially known rows until projection. A skipped opaque leaf cannot
        // open a dynamic slot, but it does not invalidate its known siblings.
        if (hasUnknownValue(alternative) && !(beforeProjection && alternative instanceof ReLangType.ProductType)) {
            return inferred;
        }
        return inferred == null ? alternative : unifyTypes(inferred, alternative);
    }

    // A skipped branch is a last-resort hint for inference, never a constraint on an explicit destination.
    private ReLangType inferEmptyList(ParserRuleContext source, ReLangType actual) {
        if (actual instanceof ReLangType.ListType && contextualEmptyValues.contains(source)) {
            return inferredBindingType(source, actual, false);
        }
        return actual;
    }

    private ReLangType inferredBindingType(ParserRuleContext source, ReLangType actual, boolean beforeProjection) {
        return switch (source) {
            case ReLangParser.ExprParenContext group -> inferredBindingType(group.expr(), actual, beforeProjection);
            case ReLangParser.BlockContext block when !block.statement().isEmpty() ->
                    inferredBindingType(block.statement().getLast(), actual, beforeProjection);
            case ReLangParser.StatementExprContext statement -> inferredBindingType(statement.expr(), actual, beforeProjection);
            case ReLangParser.MatchBodyContext body ->
                    inferredBindingType(matchValue(body), actual, beforeProjection);
            case ReLangParser.ExprProductContext pair when actual instanceof ReLangType.ProductType product ->
                    TypeExpansionLimit.inferred(new ReLangType.ProductType(List.of(
                            inferredBindingType(pair.left, product.components().getFirst(), beforeProjection),
                            inferredBindingType(pair.right, product.components().getLast(), beforeProjection))));
            case ReLangParser.ExprListContext list when actual instanceof ReLangType.ListType type -> {
                var element = type.element();
                for (var item : list.expr()) {
                    if (nonCompleting.contains(item)) break;
                    var itemType = types.get(item);
                    var alternative = inferredBindingType(item, itemType, false);
                    if (!alternative.equals(itemType)) element = addBindingAlternative(element, alternative, false);
                }
                yield element.equals(type.element()) ? actual : new ReLangType.ListType(element);
            }
            default -> {
                var alternatives = bindingAlternativesBySource.get(source);
                if (alternatives instanceof ReLangType.ListType && actual instanceof ReLangType.ListType
                        && contextualEmptyValues.contains(source)) {
                    yield emptyParts(source) == EmptyParts.Leaf.EMPTY ? fillEmptyLists(actual, alternatives) : actual;
                }
                yield alternatives == null ? actual : addBindingAlternative(actual, alternatives, beforeProjection);
            }
        };
    }

    private ReLangType joinResults(ParserRuleContext owner, List<ReLangType> results,
                                   List<? extends ParserRuleContext> sites, List<ReLangType> unreachableHints) {
        if (results.isEmpty()) {
            nonCompleting.add(owner);
            // Keep operand typing metadata for the compiler without treating dead branches as results.
            return unreachableHints.stream().reduce(this::unifyTypes).orElse(ReLangType.UnitType.INSTANCE);
        }
        if (results.stream().anyMatch(ReLangTypeChecker::hasUnknownValue)
                || unreachableHints.stream().anyMatch(ReLangTypeChecker::hasUnknownValue)) {
            var alternatives = TypeExpansionLimit.inferred(ReLangType.union(results));
            // Siblings can type an empty literal, but cannot authorize a heterogeneous list.
            if (owner != null) {
                var context = unreachableHints.isEmpty() ? alternatives
                        : TypeExpansionLimit.inferred(ReLangType.union(List.of(alternatives, ReLangType.union(unreachableHints))));
                if (owner instanceof ReLangParser.ExprListContext) context = new ReLangType.ListType(context);
                siblingContexts.add(new ListContext(owner, context));
            } else {
                // Capture the individual return alternatives before unifying list
                // elements. A dynamic sibling can hide a concrete one in the signature.
                for (var site : sites) inferredReturnContexts.add(new ListContext(site, alternatives));
            }
            results = new ArrayList<>(results);
            for (int i = 0; i < results.size(); i++) {
                if (contextualEmptyValues.contains(sites.get(i)) && emptyParts(sites.get(i)) == EmptyParts.Leaf.EMPTY) {
                    results.set(i, fillEmptyLists(results.get(i), alternatives));
                }
            }
        }
        return results.stream().reduce(this::unifyTypes).orElseThrow();
    }

    // Only descend along the same list path. Product rows keep their correlation
    // until a projection or an inferred return can supply a destination.
    private ReLangType fillEmptyLists(ReLangType value, ReLangType alternatives) {
        if (!hasUnknownValue(value)) return value;
        if (value instanceof ReLangType.UnionType || value instanceof ReLangType.OptionalType) {
            return TypeExpansionLimit.inferred(ReLangType.union(choices(value).stream()
                    .map(t -> fillEmptyLists(t, alternatives)).toList()));
        }
        if (!(value instanceof ReLangType.ListType list)) return value;
        var elements = choices(alternatives).stream().filter(ReLangType.ListType.class::isInstance)
                .map(ReLangType.ListType.class::cast).map(ReLangType.ListType::element).toList();
        if (elements.isEmpty()) return value;
        var element = list.element() instanceof ReLangType.UnknownType
                ? elements.stream().filter(t -> !hasUnknownValue(t)).reduce(this::unifyTypes).orElse(list.element())
                : fillEmptyLists(list.element(), ReLangType.union(elements));
        return TypeExpansionLimit.inferred(new ReLangType.ListType(element));
    }

    private static ParserRuleContext matchValue(ReLangParser.MatchBodyContext body) {
        if (body.block() != null) return body.block();
        return body.statement() != null ? body.statement() : body.expr();
    }

    @Override
    public ReLangType visitMatchBody(ReLangParser.MatchBodyContext ctx) {
        var value = matchValue(ctx);
        var result = visit(value);
        if (nonCompleting.contains(value)) nonCompleting.add(ctx);
        types.put(ctx, result);
        inheritLegacyDynamic(ctx, result, List.of(value));
        return result;
    }

    // ---- Helpers ----

    private static int findParameterIndex(FunctionSignature signature, String parameterName) {
        for (var i = 0; i < signature.params().size(); i++) {
            if (parameterName.equals(signature.params().get(i).name())) {
                return i;
            }
        }
        return -1;
    }

    private static String signatureFor(FunctionSignature signature) {
        var params = new ArrayList<String>(signature.params().size());
        for (var i = 0; i < signature.params().size(); i++) {
            var parameter = signature.params().get(i);
            var suffix = parameter.hasDefault() ? " = ..." : "";
            params.add(parameter.name() + ": " + parameter.type().displayName() + suffix);
        }
        var returnType = signature.returnType() == null ? "Unknown" : signature.returnType().displayName();
        return signature.name() + "(" + String.join(", ", params) + "): " + returnType;
    }

    private static List<DiagnosticFix> bindingFix(ReLangParser.StatementLetContext local, String replacement) {
        var keyword = local.start.getText();
        var edit = new DiagnosticTextEdit(sourceRangeFromToken(local.start, keyword), replacement);
        return List.of(new DiagnosticFix("Change '" + keyword + "' to '" + replacement + "'", List.of(edit)));
    }

    private void addUndefinedOrOutOfScopeError(ParserRuleContext ctx, String name) {
        var declarationRange = outOfScopeDeclarations.get(name);
        if (declarationRange == null) {
            var needsVar = ctx instanceof ReLangParser.StatementAssignmentContext || selfReads.contains(ctx);
            addError(ctx, TypeDiagnostics.undefinedVariable(name, needsVar));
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
        if (!nonCompleting.contains(ctx) && !booleanOperand(condType)) {
            addError(ctx, TypeDiagnostics.invalidCondition(keyword, condType));
        }
    }

    private void checkIntBound(ReLangType boundType, org.antlr.v4.runtime.ParserRuleContext ctx, String label) {
        if (nonCompleting.contains(ctx) || boundType instanceof ReLangType.UnknownType) return;
        if (partlyOpaque(boundType) && boundType.isAssignableTo(INT)) return;
        if (!(boundType instanceof ReLangType.IntType)) {
            addError(ctx, TypeDiagnostics.invalidRangeBound(label, boundType));
        }
    }

    /** Join branch values without erasing any of the concrete alternatives. */
    private ReLangType unifyTypes(ReLangType a, ReLangType b) {
        if (a.equals(b)) return a;
        if (a instanceof ReLangType.ListType left && b instanceof ReLangType.ListType right) {
            return TypeExpansionLimit.inferred(new ReLangType.ListType(unifyTypes(left.element(), right.element())));
        }
        // Preserve distinct payload alternatives for ordinary branches. If the
        // result types agree, an erased arm hides the common source contract.
        if (a instanceof ReLangType.AwaitableType left && b instanceof ReLangType.AwaitableType right
                && left.inner().equals(right.inner()) && (left.source() == null || right.source() == null)) {
            return new ReLangType.AwaitableType(left.inner());
        }
        // A choice of products retains the correlation between its positions.
        return TypeExpansionLimit.inferred(ReLangType.union(List.of(a, b)));
    }

    private static ReLangType optional(ReLangType type) {
        return ReLangType.union(List.of(type, ReLangType.NoneType.INSTANCE));
    }

    private String snippet(ParserRuleContext ctx) {
        return source.getText(Interval.of(ctx.start.getStartIndex(), ctx.stop.getStopIndex()));
    }

    private SourceRange rangeOf(ParserRuleContext ctx) {
        return sourceRangeFromToken(ctx.start, snippet(ctx));
    }

    private void addNameError(ParserRuleContext ctx, Token token, TypeDiagnostics.Spec diagnostic) {
        markInvalid(ctx);
        var key = new DiagnosticKey(diagnostic.code().value(), token.getLine(), token.getCharPositionInLine());
        if (emittedDiagnostics.add(key)) {
            errors.add(new TypeError(diagnostic.code(), key.line(), key.column(), diagnostic.message(),
                    (source == null ? token.getInputStream() : source)
                            .getText(Interval.of(token.getStartIndex(), token.getStopIndex())), diagnostic.help()));
        }
    }

    private void addError(ParserRuleContext ctx, TypeDiagnostics.Spec diagnostic) {
        addError(ctx, diagnostic, List.of());
    }

    private void markInvalid(ParserRuleContext node) {
        while (node != null && invalid.add(node)) node = node.getParent();
    }

    private void addError(ParserRuleContext ctx, TypeDiagnostics.Spec diagnostic, List<DiagnosticNote> notes) {
        addError(ctx, diagnostic, notes, snippet(ctx), List.of());
    }

    private void addError(ParserRuleContext ctx, TypeDiagnostics.Spec diagnostic, List<DiagnosticNote> notes,
                          String text, List<DiagnosticFix> fixes) {
        markInvalid(ctx);
        int line = ctx.start.getLine();
        int col = ctx.start.getCharPositionInLine();
        var key = new DiagnosticKey(diagnostic.code().value(), line, col);
        if (!emittedDiagnostics.add(key)) return;
        errors.add(new TypeError(key.code(), line, col, diagnostic.message(), text, diagnostic.help(),
                notes, diagnostic.expected(), diagnostic.actual(), fixes));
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
        // Qualified token text is internal. Keep diagnostics on the spelling in the file.
        if (token.getType() == ReLangParser.ID && snippet.equals(token.getText()) && snippet.contains(".")) {
            snippet = token.getInputStream().getText(Interval.of(token.getStartIndex(), token.getStopIndex()));
        }
        return SourceRange.fromSnippet(token.getLine(), token.getCharPositionInLine(), snippet);
    }
}
