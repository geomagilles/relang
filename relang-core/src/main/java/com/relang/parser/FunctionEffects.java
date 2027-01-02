package com.relang.parser;

import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.DiagnosticNote;
import com.relang.diagnostics.SourceRange;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.misc.Interval;
import org.antlr.v4.runtime.tree.TerminalNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.relang.parser.ReLangParser.*;

/** Semantic effects of a checked source, independent of bytecode inlining decisions. */
public final class FunctionEffects {
    public record Summary(boolean maySuspend, boolean pure, boolean readsSnapshot,
                          boolean conditionalSnapshotRead, boolean proven) {}

    private enum Effect { SUSPEND, WORK, EXTERNAL, CANCEL, DISPATCH_LIMIT, CLOCK, RANDOM, UNKNOWN, DYNAMIC_LOGICAL, READ, CONDITIONAL_READ }

    // Keep one finite witness per fact. Prepending a call shares the rest of the path.
    private record Path(Token site, Path next) {}
    private record Use(Node caller, Token site, boolean conditional) {}

    private static final class Node {
        final Map<Effect, Path> facts = new EnumMap<>(Effect.class);
        final List<Use> uses = new ArrayList<>();
        boolean exitsEarly;

        void add(Effect effect, Token site) {
            facts.putIfAbsent(effect, new Path(site, null));
        }

        boolean include(Node callee, Token site, boolean conditional) {
            boolean changed = false;
            for (var entry : callee.facts.entrySet()) {
                var effect = entry.getKey();
                if (conditional && effect == Effect.READ) effect = Effect.CONDITIONAL_READ;
                if (!facts.containsKey(effect)) {
                    var path = entry.getValue();
                    facts.put(effect, site == null || site == path.site() ? path : new Path(site, path));
                    changed = true;
                }
            }
            return changed;
        }

        Summary summary() {
            boolean unknown = facts.containsKey(Effect.UNKNOWN);
            boolean proven = !unknown && !facts.containsKey(Effect.DYNAMIC_LOGICAL);
            boolean suspend = facts.containsKey(Effect.SUSPEND);
            boolean pure = proven && !suspend && !facts.containsKey(Effect.WORK)
                    && !facts.containsKey(Effect.CANCEL) && !facts.containsKey(Effect.DISPATCH_LIMIT)
                    && !facts.containsKey(Effect.CLOCK)
                    && !facts.containsKey(Effect.RANDOM);
            boolean conditional = facts.containsKey(Effect.CONDITIONAL_READ);
            boolean definite = facts.containsKey(Effect.READ);
            return new Summary(suspend || unknown, pure, conditional || definite, conditional && !definite, proven);
        }
    }

    private record Declaration(Node body, Map<Integer, Node> defaults) {}

    private final CheckedSource checked;
    private final Map<String, Declaration> declarations = new LinkedHashMap<>();
    private final Map<ExprCallContext, Node> calls = new LinkedHashMap<>();

    public static FunctionEffects analyze(CheckedSource checked) {
        return new FunctionEffects(checked);
    }

    private FunctionEffects(CheckedSource checked) {
        this.checked = checked;
        var roots = new LinkedHashMap<ParserRuleContext, Node>();
        for (var function : checked.tree().function()) {
            var name = function.getToken(ID, 0).getText();
            var params = function.getRuleContext(TypedParametersContext.class, 0);
            var body = function instanceof FunctionBlockContext block ? block.block() : ((FunctionExprContext) function).expr();
            var declaration = new Declaration(new Node(), new LinkedHashMap<>());
            declarations.put(name, declaration);
            roots.put(body, declaration.body());
            if (params != null) {
                var parameters = params.typedParam();
                for (int i = 0; i < parameters.size(); i++) {
                    addDefault(roots, declaration, i, parameters.get(i).expr());
                }
            }
        }
        for (var type : checked.tree().typeDecl()) {
            if (!(type instanceof DeclTypeContext record)) continue;
            var declaration = new Declaration(new Node(), new LinkedHashMap<>());
            declarations.put(record.ID().getText(), declaration);
            var fields = record.fieldDecl();
            for (int i = 0; i < fields.size(); i++) addDefault(roots, declaration, i, fields.get(i).expr());
        }

        // Separate nodes for default expressions prevent an explicit argument from
        // inheriting effects of a default that will never run at that call site.
        var orderedCalls = new ArrayList<>(checked.callSignatures().keySet());
        orderedCalls.sort(Comparator.comparingInt(call -> call.start.getStartIndex()));
        for (var call : orderedCalls) calls.put(call, new Node());
        roots.forEach((root, node) -> node.exitsEarly = scan(root, node, false, true));
        for (var call : orderedCalls) {
            var signature = checked.callSignatures().get(call);
            var target = calls.get(call);
            var declaration = declarations.get(signature.name());
            if (declaration == null) {
                if (ReLangTypeChecker.isBuiltin(signature)) runtime(target, call.ID().getSymbol(), signature.name());
                else target.add(Effect.UNKNOWN, call.ID().getSymbol());
                continue;
            }
            boolean guarded = false;
            if (!declaration.defaults().isEmpty()) {
                var supplied = new HashSet<Integer>();
                if (call.callArguments() != null) {
                    for (var arg : call.callArguments().callArg()) supplied.add(checked.argumentIndices().get(arg));
                }
                // Omitted defaults run in declaration order. An early return
                // skips later defaults and the body of this invocation.
                for (var entry : declaration.defaults().entrySet()) {
                    if (supplied.contains(entry.getKey())) continue;
                    var value = entry.getValue();
                    value.uses.add(new Use(target, null, guarded));
                    guarded |= value.exitsEarly;
                }
            }
            // Only the argument binder runs in the parent. The child's own waits,
            // reads and calls have no effect on the parent's continuation.
            if (call.SPAWN() != null) {
                target.add(Effect.WORK, call.SPAWN().getSymbol());
                target.add(Effect.EXTERNAL, call.SPAWN().getSymbol());
            } else declaration.body().uses.add(new Use(target, null, guarded));
        }

        // Each node only gains facts. Even recursive edges can enqueue a caller
        // at most once per new fact, with no bound on the length of a call chain.
        var queue = new ArrayDeque<>(roots.values());
        queue.addAll(calls.values());
        while (!queue.isEmpty()) {
            var callee = queue.removeFirst();
            for (var use : callee.uses) {
                if (use.caller().include(callee, use.site(), use.conditional())) queue.addLast(use.caller());
            }
        }
    }

    private static void addDefault(Map<ParserRuleContext, Node> roots, Declaration declaration,
                                   int index, ExprContext expression) {
        if (expression == null) return;
        var node = new Node();
        roots.put(expression, node);
        declaration.defaults().put(index, node);
    }

    /** Until late child effects are supported, even a nested spawn is ineligible.
     * The deployment policy covers every call, including omitted parameter defaults. */
    public boolean deadlineSafe(String function) {
        var target = declarations.get(function);
        return target != null && checked.functions().containsKey(function) && localOnly(target.body())
                && target.defaults().values().stream().allMatch(FunctionEffects::localOnly);
    }

    private static boolean localOnly(Node node) {
        return node.summary().proven() && !node.facts.containsKey(Effect.EXTERNAL);
    }

    /** Declaration summary over all legal ways of supplying arguments. */
    public Summary function(String name) {
        var declaration = declarations.get(name);
        if (declaration == null) return null;
        var result = new Node();
        result.include(declaration.body(), null, declaration.defaults().values().stream().anyMatch(value -> value.exitsEarly));
        for (var value : declaration.defaults().values()) result.include(value, null, true);
        return result.summary();
    }

    /** The invocation itself, including omitted defaults but excluding caller-side argument evaluation. */
    public Summary call(ExprCallContext call) {
        var target = calls.get(call);
        return target == null ? new Summary(true, false, false, false, false) : target.summary();
    }

    /** Validate a restricted expression, including its arguments, against the current snapshot. */
    public void requirePure(ExprContext expression) {
        if (!checked.types().containsKey(expression)) {
            throw new IllegalArgumentException("Expected an expression from this checked source");
        }
        var result = new Node();
        scan(expression, result, false, false);
        for (var effect : List.of(Effect.UNKNOWN, Effect.DYNAMIC_LOGICAL, Effect.SUSPEND, Effect.WORK,
                Effect.CANCEL, Effect.DISPATCH_LIMIT, Effect.CLOCK, Effect.RANDOM)) {
            var path = result.facts.get(effect);
            if (path == null) continue;
            var reason = switch (effect) {
                case UNKNOWN -> "the effects of this call are unknown";
                case DYNAMIC_LOGICAL -> "this operator may create a composite handle";
                case SUSPEND -> "evaluation may suspend";
                case WORK -> "evaluation can create work";
                case DISPATCH_LIMIT -> "evaluation can configure action dispatch";
                case CANCEL -> "evaluation can cancel work";
                case RANDOM -> "evaluation consumes a random draw";
                case CLOCK -> "evaluation reads the clock";
                default -> throw new AssertionError(effect);
            };
            var source = CharStreams.fromString(checked.source().getCharacters().toString());
            var notes = new ArrayList<DiagnosticNote>();
            for (var step = path.next(); step != null; step = step.next()) {
                var token = step.site();
                var name = source.getText(Interval.of(token.getStartIndex(), token.getStopIndex()));
                notes.add(new DiagnosticNote("Effect through " + name,
                        SourceRange.fromSnippet(token.getLine(), token.getCharPositionInLine(), name)));
            }
            var site = path.site();
            var error = new TypeError(DiagnosticCodes.TYPE_INVALID_DECLARATION, site.getLine(),
                    site.getCharPositionInLine(), "Expected a pure expression, but " + reason,
                    source.getText(Interval.of(site.getStartIndex(), site.getStopIndex())),
                    "Compute the value beforehand and pass the recorded result.", notes);
            throw new ReLangTypeCheckException(List.of(error), checked.source().getName(),
                    checked.source().getCharacters().toString());
        }
    }

    private static void runtime(Node node, Token token, String name) {
        switch (name) {
            case "timer" -> node.add(Effect.WORK, token);
            case "request", "boundAction" -> {
                node.add(Effect.WORK, token);
                node.add(Effect.EXTERNAL, token);
            }
            case "random" -> node.add(Effect.RANDOM, token);
            case "now" -> node.add(Effect.CLOCK, token);
            case "json" -> { }
            default -> node.add(Effect.UNKNOWN, token);
        }
    }

    // A nonlocal exit in an earlier operand can skip every following sibling.
    private boolean scan(ParserRuleContext tree, Node node, boolean conditional, boolean building) {
        // A terminating receiver can leave both the seed and the body unchecked.
        if (tree instanceof ExprTraversalContext traversal && !checked.types().containsKey(traversal.trailingLambda())) {
            return scan(traversal.receiver, node, conditional, building);
        }
        boolean exits = false;
        for (int i = 0; i < tree.getChildCount(); i++) {
            if (tree.getChild(i) instanceof ParserRuleContext child) {
                exits |= scan(child, node, conditional || exits || guarded(tree, child), building);
            }
        }
        switch (tree) {
            case ExprCallContext call -> {
                var target = calls.get(call);
                var site = call.ID().getSymbol();
                if (target == null) node.add(Effect.UNKNOWN, site);
                else if (building) target.uses.add(new Use(node, site, conditional || exits));
                else node.include(target, site, conditional || exits);
            }
            case ExprAwaitContext wait -> node.add(Effect.SUSPEND, wait.start);
            case ExprReceiveContext receive -> node.add(Effect.WORK, receive.start);
            case ExprContext expr when expr instanceof ExprAndContext || expr instanceof ExprOrContext -> {
                var operator = ((TerminalNode) tree.getChild(1)).getSymbol();
                // Match the static and dynamic coordination paths in BytecodeLowering.
                switch (checked.typeOf(tree)) {
                    case ReLangType.AwaitableType handle -> node.add(Effect.WORK, operator);
                    case ReLangType.UnknownType unknown -> node.add(Effect.DYNAMIC_LOGICAL, operator);
                    default -> { }
                }
            }
            case ExprAppendContext call when call.method.getText().equals("concurrency") ->
                    node.add(Effect.DISPATCH_LIMIT, call.method);
            case ExprHandleMethodContext method when method.ID().getText().equals("cancel") ->
                    node.add(Effect.CANCEL, method.ID().getSymbol());
            case ExprHandleMethodContext method when !method.ID().getText().equals("sorted") ->
                    node.add(conditional || exits || method.op.getText().equals("?.") ? Effect.CONDITIONAL_READ : Effect.READ,
                            method.ID().getSymbol());
            case ExprFieldAccessContext field when checked.executionFields().contains(field) ->
                    node.add(conditional ? Effect.CONDITIONAL_READ : Effect.READ, field.start);
            case ExprStringContext string -> {
                for (var part : checked.templates().getOrDefault(string, List.of())) {
                    if (part instanceof Literals.Embedded embedded) {
                        exits |= scan(embedded.expression(), node, conditional || exits, building);
                    }
                }
            }
            default -> { }
        }
        return exits || tree instanceof StatementReturnContext
                || tree instanceof ExprCatchContext fallback && fallback.propagate != null;
    }

    private boolean guarded(ParserRuleContext parent, ParserRuleContext child) {
        if (child instanceof BlockContext || child instanceof MatchArmContext) return true;
        return switch (parent) {
            case ExprCatchContext c -> child != c.left;
            case ExprCoalesceContext c -> child == c.right;
            case ExprAndContext c -> child == c.right && !(checked.types().get(c) instanceof ReLangType.AwaitableType);
            case ExprOrContext c -> child == c.right && !(checked.types().get(c) instanceof ReLangType.AwaitableType);
            case ExprTraversalContext c -> child == c.trailingLambda()
                    || child == c.initial && c.op.getText().equals("?.");
            case ExprIndexContext c -> child != c.receiver && c.op.getText().equals("?[");
            case ExprAppendContext c -> child != c.receiver && c.op.getText().equals("?.");
            case ExprPutContext c -> child != c.receiver && c.op.getText().equals("?.");
            default -> false;
        };
    }
}
