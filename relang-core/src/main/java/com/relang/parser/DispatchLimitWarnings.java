package com.relang.parser;

import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.DiagnosticNote;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static com.relang.parser.ReLangParser.*;

/** Distinguish an unavoidable earlier commit from a possible suspension in a producing map. */
final class DispatchLimitWarnings {
    private final Map<ExprCallContext, ReLangTypeChecker.FunctionSignature> signatures;
    private final Map<String, FunctionContext> functions;
    private final Map<ExprIdContext, ExprContext> initialReads;
    private final Consumer<ReLangDiagnostic> warn;
    private final List<ExprAppendContext> limits = new ArrayList<>();
    private final Map<ExprTraversalContext, Token> mapped = new HashMap<>();

    DispatchLimitWarnings(Map<ExprCallContext, ReLangTypeChecker.FunctionSignature> signatures,
                          Map<String, FunctionContext> functions, Map<ExprIdContext, ExprContext> initialReads,
                          Consumer<ReLangDiagnostic> warn) {
        this.signatures = signatures;
        this.functions = functions;
        this.initialReads = initialReads;
        this.warn = warn;
    }

    void add(ExprAppendContext limit) {
        limits.add(limit);
    }

    void mapped(ExprTraversalContext map, Token suspension) {
        if (origin(map.receiver) instanceof ExprListContext list) {
            if (list.expr().isEmpty()) return;
            // A wait before constructing the only request cannot commit a
            // previous position. With more inputs the same wait can do so.
            if (list.expr().size() == 1 && suspension != null
                    && map.trailingLambda().last instanceof StatementExprContext last
                    && produced(last.expr(), false) instanceof ExprCallContext call && action(call)) suspension = null;
        }
        mapped.put(map, suspension);
    }

    void report() {
        for (var limit : limits) {
            var batch = batch(limit.receiver);
            if (!batch.action) continue;
            var commit = commitIn(limit.value);
            if (commit == null) commit = priorCommit(limit, batch.latest);
            if (commit != null) {
                warn.accept(new ReLangDiagnostic(DiagnosticCodes.TYPE_LATE_LIMIT, DiagnosticSeverity.WARNING,
                        "This concurrency limit has no effect. All requests have already committed or settled.", range(limit.method),
                        List.of(new DiagnosticNote("This wait leaves no uncommitted requests in the list.", range(commit))),
                        "Apply the limit when constructing the list, before suspension.", List.of()));
            } else if (batch.suspension != null) {
                warn.accept(new ReLangDiagnostic(DiagnosticCodes.TYPE_MAP_COMMIT, DiagnosticSeverity.WARNING,
                        "Mapped requests may be committed before the concurrency limit applies.", range(batch.suspension),
                        List.of(new DiagnosticNote("The limit applies only after map finishes.", range(limit.method))),
                        "Only uncommitted actions acquire this limit. Review when the map body can suspend.", List.of()));
            }
        }
    }

    private static SourceRange range(Token token) {
        return SourceRange.fromSnippet(token.getLine(), token.getCharPositionInLine(), token.getText());
    }

    // Only the initial reads proven by the checker follow an alias. An unknown
    // or reassigned input might contain a later request and blocks a late warning.
    private record Batch(boolean action, int latest, Token suspension) {
        static final Batch NONE = new Batch(false, -1, null);

        Batch combine(Batch other) {
            return new Batch(action || other.action, Math.max(latest, other.latest),
                    suspension != null ? suspension : other.suspension);
        }
    }

    private final Map<ExprContext, Batch> batches = new HashMap<>();

    private ExprContext origin(ExprContext expr) {
        while (true) {
            if (expr instanceof ExprParenContext group) expr = group.expr();
            else if (expr instanceof ExprIdContext id && initialReads.containsKey(id)) expr = initialReads.get(id);
            else if (expr instanceof ExprAppendContext method && method.method.getText().equals("concurrency")) {
                expr = method.receiver;
            } else return expr;
        }
    }

    // A flat sequence of aliases can describe a very deep expression graph.
    // Walk it on an explicit stack and count shared subexpressions once.
    private Batch batch(ExprContext receiver) {
        var pending = new ArrayDeque<ExprContext>();
        var seen = new HashSet<ExprContext>();
        pending.push(receiver);
        var result = Batch.NONE;
        while (!pending.isEmpty()) {
            var expr = origin(pending.pop());
            if (!seen.add(expr)) continue;
            var known = batches.get(expr);
            if (known != null) {
                result = result.combine(known);
                continue;
            }
            switch (expr) {
                case ExprListContext list -> list.expr().reversed().forEach(pending::push);
                case ExprAppendContext method -> {
                    pending.push(method.value);
                    pending.push(method.receiver);
                }
                case ExprTraversalContext traversal when Set.of("filter", "sortedBy").contains(traversal.method.getText()) ->
                        pending.push(traversal.receiver);
                case ExprIndexContext index -> pending.push(index.receiver);
                case ExprAndContext and -> {
                    pending.push(and.right);
                    pending.push(and.left);
                }
                case ExprOrContext or -> {
                    pending.push(or.right);
                    pending.push(or.left);
                }
                case ExprReceiveContext ignored -> { }
                case ExprCallContext call when call.SPAWN() != null || builtin(call, "timer") -> { }
                default -> {
                    var value = produced(expr, true);
                    int end = expr.stop.getStopIndex();
                    if (value instanceof ExprTraversalContext map && mapped.containsKey(map)) {
                        result = result.combine(new Batch(true, end, mapped.get(map)));
                    } else {
                        result = result.combine(new Batch(value instanceof ExprCallContext call && action(call), end, null));
                    }
                }
            }
        }
        batches.put(origin(receiver), result);
        return result;
    }

    private boolean builtin(ExprCallContext call, String name) {
        var signature = signatures.get(call);
        return signature != null && signature.name().equals(name) && !functions.containsKey(name);
    }

    private boolean action(ExprCallContext call) {
        return builtin(call, "request") || builtin(call, "boundAction") || builtin(call, "dispatch");
    }

    // A directly returned call or a local bound immediately before the return
    // creates its result after earlier waits. Do not skip intervening statements.
    private ExprContext immediateProducer(ExprContext value) {
        var read = value;
        while (read instanceof ExprParenContext group) read = group.expr();
        if (!(read instanceof ExprIdContext id) || !initialReads.containsKey(id)) return value;
        var binding = initialReads.get(id);
        var statement = binding.getParent();
        if (!(statement instanceof StatementLetContext) || statement.getParent() == null) return value;
        var statements = statement.getParent().getRuleContexts(StatementContext.class);
        return statements.size() >= 2 && statements.get(statements.size() - 2) == statement
                && statements.getLast().getRuleContext(ExprContext.class, 0) == value ? binding : value;
    }

    private ExprContext produced(ExprContext value, boolean followLocals) {
        var seen = new HashSet<FunctionContext>();
        while (value != null) {
            value = followLocals ? origin(value) : immediateProducer(value);
            while (value instanceof ExprParenContext group) value = group.expr();
            if (!(value instanceof ExprCallContext call) || call.SPAWN() != null) break;
            var signature = signatures.get(call);
            var function = signature == null ? null : functions.get(signature.name());
            if (function == null || !seen.add(function)) break;
            value = switch (function) {
                case FunctionExprContext expr -> expr.expr();
                case FunctionBlockContext block when !block.block().statement().isEmpty() ->
                        block.block().statement().getLast().getRuleContext(ExprContext.class, 0);
                default -> null;
            };
        }
        return value;
    }

    private Token priorCommit(ExprAppendContext limit, int latest) {
        var remaining = primitives(limit.receiver);
        for (ParserRuleContext child = limit; child.getParent() != null; child = child.getParent()) {
            var parent = child.getParent();
            if (parent instanceof FunctionContext) break;
            if (!(parent instanceof BlockContext || parent instanceof SourceContext
                    || parent instanceof TrailingLambdaContext || parent instanceof CatchHandlerContext)) continue;
            for (int i = 0; i < parent.getChildCount(); i++) {
                var sibling = parent.getChild(i);
                if (sibling == child) break;
                if (!(sibling instanceof ParserRuleContext node)) continue;
                var commit = node.start.getStartIndex() > latest ? commitIn(node) : null;
                if (commit != null) return commit;
                if (!remaining.isEmpty() && observation(node) instanceof ExprAwaitContext wait) {
                    remaining.removeAll(primitives(wait.expr()));
                    if (remaining.isEmpty()) return wait.op;
                }
            }
        }
        return null;
    }

    private static ParserRuleContext observation(ParserRuleContext node) {
        return switch (node) {
            case CommandContext command -> observation(command.statement());
            case StatementExprContext expr -> observation(expr.expr());
            case StatementReturnContext exit when exit.expr() != null -> observation(exit.expr());
            case StatementLetContext let -> observation(let.expr());
            case StatementAssignmentContext set -> observation(set.assignment().expr());
            case ExprParenContext group -> observation(group.expr());
            case ExprCatchContext fallback -> observation(fallback.left);
            default -> node;
        };
    }

    // An observed primitive is settled even when its wait ran synchronously.
    // Observing a composite does not prove anything about its pending siblings.
    private Set<ExprContext> primitives(ExprContext receiver) {
        var input = origin(receiver);
        var items = input instanceof ExprListContext list ? list.expr() : List.of(input);
        var result = new HashSet<ExprContext>();
        for (var item : items) {
            var source = origin(item);
            if (source instanceof ExprCallContext call && (call.SPAWN() != null || builtin(call, "timer"))
                    || source instanceof ExprReceiveContext) continue;
            var value = produced(source, true);
            if (value instanceof ExprTraversalContext map && mapped.containsKey(map)
                    && map.trailingLambda().last instanceof StatementExprContext last) {
                value = produced(last.expr(), true);
            }
            if (!(value instanceof ExprCallContext call) || !action(call)) return Set.of();
            result.add(source);
        }
        return result;
    }

    private final Map<FunctionContext, Optional<Token>> commits = new HashMap<>();

    // A direct earlier cancellation of this exact timer makes the wait synchronous.
    boolean canceledTimer(ExprAwaitContext wait) {
        if (!(origin(wait.expr()) instanceof ExprCallContext timer) || !builtin(timer, "timer")) return false;
        for (ParserRuleContext child = wait; child.getParent() != null; child = child.getParent()) {
            var parent = child.getParent();
            if (parent instanceof FunctionContext) break;
            if (!(parent instanceof BlockContext || parent instanceof TrailingLambdaContext
                    || parent instanceof CatchHandlerContext)) continue;
            for (int i = 0; i < parent.getChildCount(); i++) {
                var sibling = parent.getChild(i);
                if (sibling == child) break;
                if (sibling instanceof StatementExprContext statement
                        && observation(statement) instanceof ExprHandleMethodContext method
                        && method.ID().getText().equals("cancel") && origin(method.expr()) == timer) return true;
            }
        }
        return false;
    }

    // Only an unconditional wait on newly created work proves a commit.
    // A helper's first statement is unconditional, unlike a later statement
    // which might be bypassed by an early return.
    private Token commitIn(ParserRuleContext node) {
        var value = observation(node);
        var path = new ArrayList<FunctionContext>();
        while (value instanceof ExprCallContext call && call.SPAWN() == null) {
            var signature = signatures.get(call);
            var function = signature == null ? null : functions.get(signature.name());
            if (function == null) break;
            var known = commits.putIfAbsent(function, Optional.empty());
            if (known != null) {
                for (var item : path) commits.put(item, known);
                return known.orElse(null);
            }
            path.add(function);
            value = switch (function) {
                case FunctionExprContext expr -> observation(expr.expr());
                case FunctionBlockContext block when !block.block().statement().isEmpty() ->
                        observation(block.block().statement().getFirst());
                default -> null;
            };
        }
        // A bound action can settle synchronously during adapter validation.
        var witness = value instanceof ExprAwaitContext wait && observation(wait.expr()) instanceof ExprCallContext call
                && (call.SPAWN() != null || builtin(call, "timer") || builtin(call, "request")
                || builtin(call, "dispatch")) ? wait.op : null;
        if (witness != null) for (var item : path) commits.put(item, Optional.of(witness));
        return witness;
    }
}
