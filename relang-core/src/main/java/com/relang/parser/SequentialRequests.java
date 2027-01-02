package com.relang.parser;

import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.TerminalNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static com.relang.parser.ReLangParser.*;

/** Track the origin of awaited values separately from unrelated work in the same body. */
final class SequentialRequests {
    private final Map<ExprCallContext, ReLangTypeChecker.FunctionSignature> signatures;
    private final Map<CallArgContext, Integer> indices;
    private final Map<ExprStringContext, List<Literals.Part>> templates;
    private final Map<ParserRuleContext, ReLangType> types;
    private final Set<ExprIdContext> absentReads;
    private final Map<String, FunctionContext> functions = new HashMap<>();
    private final DispatchLimitWarnings limits;

    private SequentialRequests(SourceContext tree, Map<ExprCallContext, ReLangTypeChecker.FunctionSignature> signatures,
                               Map<CallArgContext, Integer> indices, Map<ExprStringContext, List<Literals.Part>> templates,
                               Map<ParserRuleContext, ReLangType> types, Set<ExprIdContext> absentReads,
                               Map<ExprIdContext, ExprContext> initialReads, Consumer<ReLangDiagnostic> warn) {
        this.signatures = signatures;
        this.indices = indices;
        this.templates = templates;
        this.types = types;
        this.absentReads = absentReads;
        for (var fn : tree.function()) functions.put(fn.getToken(ID, 0).getText(), fn);
        limits = new DispatchLimitWarnings(signatures, functions, initialReads, warn);
    }

    static void check(SourceContext tree, Map<ExprCallContext, ReLangTypeChecker.FunctionSignature> signatures,
                      Map<CallArgContext, Integer> indices, Map<ExprStringContext, List<Literals.Part>> templates,
                      Map<ParserRuleContext, ReLangType> types, Set<ExprIdContext> absentReads,
                      Map<ExprIdContext, ExprContext> initialReads, Consumer<ReLangDiagnostic> warn) {
        var analysis = new SequentialRequests(tree, signatures, indices, templates, types, absentReads, initialReads, warn);
        var limits = analysis.limits;
        new ReLangBaseVisitor<Void>() {
            @Override public Void visitExprAppend(ExprAppendContext call) {
                if (call.op.getText().equals("?.") && analysis.absent(call.receiver)) return visit(call.receiver);
                if (call.method.getText().equals("concurrency") && types.containsKey(call)) limits.add(call);
                return visitChildren(call);
            }

            @Override public Void visitExprString(ExprStringContext string) {
                for (var part : templates.getOrDefault(string, List.of())) {
                    if (part instanceof Literals.Embedded embedded) visit(embedded.expression());
                }
                return null;
            }

            @Override public Void visitExprTraversal(ExprTraversalContext traversal) {
                if (!types.containsKey(traversal.trailingLambda()) || analysis.absent(traversal)) return visit(traversal.receiver);
                var body = analysis.analyze(traversal.trailingLambda());
                if (traversal.method.getText().equals("map") && body.result != null && body.result.fresh()) {
                    limits.mapped(traversal, body.suspension);
                }
                if (body.waited) {
                    var site = traversal.method;
                    var detail = site.getText().equals("sortedBy")
                            ? " Each key is computed once in input order." : "";
                    warn.accept(new ReLangDiagnostic(DiagnosticCodes.TYPE_SEQUENTIAL_REQUEST, DiagnosticSeverity.WARNING,
                            "This " + site.getText() + " waits for a new request before starting the next item." + detail,
                            SourceRange.fromSnippet(site.getLine(), site.getCharPositionInLine(), site.getText()),
                            List.of(), "If all requests must run and are independent, create the handles first and await them in a second traversal.",
                            List.of()));
                }
                return visitChildren(traversal);
            }
        }.visit(tree);
        limits.report();
    }

    private boolean absent(ExprTraversalContext traversal) {
        return traversal.op.getText().equals("?.") && absent(traversal.receiver);
    }

    private boolean absent(ExprContext receiver) {
        while (receiver != null) {
            if (types.get(receiver) instanceof ReLangType.NoneType || absentReads.contains(receiver)) return true;
            receiver = switch (receiver) {
                case ExprParenContext group -> group.expr();
                case ExprTraversalContext inner when inner.op.getText().equals("?.") -> inner.receiver;
                case ExprHandleMethodContext method when method.op.getText().equals("?.") -> method.expr();
                case ExprAppendContext method when method.op.getText().equals("?.") -> method.receiver;
                default -> null;
            };
        }
        return false;
    }

    // Numeric keys identify product/list positions. Field names identify record members.
    private record Origin(boolean fresh, Map<String, Origin> parts, int length) {
        Origin(boolean fresh, Map<String, Origin> parts) {
            this(fresh, parts, -1);
        }

        static Origin list(List<Origin> items) {
            var group = group(items);
            return new Origin(group.fresh, group.parts, items.size());
        }

        static Origin mapped(Origin item) {
            return item.fresh ? new Origin(true, Map.of("*", item), UNKNOWN_LENGTH) : UNKNOWN_LIST;
        }

        Origin append(Origin value) {
            if (length < 0) return mapped(element().join(value));
            var items = new HashMap<>(parts);
            if (value.fresh) items.put(Integer.toString(length), value);
            return new Origin(!items.isEmpty(), items, length + 1);
        }

        // Keep unknown-length lists distinct from the identity of a path join.
        static final int UNKNOWN_LENGTH = -2;
        static final Origin UNKNOWN_LIST = new Origin(false, Map.of(), UNKNOWN_LENGTH);
        static final Origin OLD = new Origin(false, Map.of());
        static final Origin ABSENT = new Origin(false, Map.of(), -3);
        static final Origin FRESH = new Origin(true, Map.of());

        static Origin group(List<Origin> parts) {
            var members = new HashMap<String, Origin>();
            for (int i = 0; i < parts.size(); i++) {
                if (parts.get(i).fresh) members.put(Integer.toString(i), parts.get(i));
            }
            return members.isEmpty() ? OLD : new Origin(true, members);
        }

        Origin join(Origin other) {
            if (this == ABSENT) return other;
            if (other == ABSENT) return this;
            if (this == other || this == OLD) return other;
            if (other == OLD) return this;
            if (length != other.length && (length >= 0 || other.length >= 0)) {
                return mapped(element().join(other.element()));
            }
            if (!fresh) return other;
            if (!other.fresh) return this;
            if (parts.isEmpty() || other.parts.isEmpty()) return FRESH;
            var merged = new HashMap<>(parts);
            other.parts.forEach((name, value) -> merged.merge(name, value, Origin::join));
            // An unknown put may affect any key without a subsequent exact overwrite.
            merged.replaceAll((name, value) -> name.startsWith(":")
                    ? lookup(name).join(other.lookup(name)) : value);
            return new Origin(true, merged, length);
        }

        Origin lookup(String key) {
            return parts.getOrDefault(key, member("*"));
        }

        Origin member(String name) {
            return parts.isEmpty() ? this : parts.getOrDefault(name, OLD);
        }

        Origin component(int index) {
            return member(Integer.toString(index)).join(parts.getOrDefault("*", OLD));
        }

        private Integer position(ExprContext bound, int omitted) {
            if (bound == null) return omitted;
            while (bound instanceof ExprParenContext group) bound = group.expr();
            var value = bound instanceof ExprNegateContext minus ? minus.expr() : bound;
            if (!(value instanceof ExprIntContext literal) || !(Literals.integer(literal) instanceof Long n)
                    || n > Integer.MAX_VALUE) return null;
            if (value == bound) return n.intValue();
            return length >= 0 && n > 0 ? length - n.intValue() : null;
        }

        Origin select(ExprIndexContext index) {
            var from = position(index.lower, 0);
            if (index.range == null) return from == null ? element() : component(from);
            var to = position(index.upper, length);
            if (length < 0 || from == null || to == null) return mapped(element());
            if (index.upper != null && index.range.getText().equals("..=") && to < length) to++;
            if (from < 0 || from > to || to > length) return OLD;
            var slice = new ArrayList<Origin>();
            for (int i = from; i < to; i++) slice.add(component(i));
            return list(slice);
        }

        Origin element() {
            if (!fresh) return OLD;
            return parts.isEmpty() ? this : parts.values().stream().reduce(OLD, Origin::join);
        }

        // Recursive records can wrap a prior value indefinitely. Widen deeper paths
        // at back edges so the analysis reaches a fixed point without losing a fresh handle.
        Origin bounded(int depth) {
            // A recursive append must eventually reuse an existing invocation key,
            // even if the growing list contains no fresh handles.
            if (depth <= 0) return fresh ? FRESH : OLD;
            if (length > MAX_TRACKED_LENGTH) return mapped(element().bounded(depth - 1));
            if (parts.isEmpty()) return this;
            var limited = new HashMap<String, Origin>();
            parts.forEach((name, value) -> limited.put(name, value.bounded(depth - 1)));
            return new Origin(true, limited, length);
        }
    }

    private static final int MAX_TRACKED_LENGTH = 8;
    private static final int MAX_ORIGIN_DEPTH = 8;

    // Preserve distinct argument origins through forwarding helpers. A recursive
    // edge joins the inputs of its active site instead of growing the call stack.
    private record Context(ExprCallContext site, Map<Integer, Origin> arguments) {}

    private final class Invocation {
        final Invocation parent;
        final ExprCallContext site;
        final FunctionContext function;
        final Map<Integer, Origin> arguments = new HashMap<>();
        final Set<Invocation> callers = new HashSet<>();
        // Null means that no return path has completed analysis yet. OLD is
        // a real result, so publishing it for the first time must wake callers.
        Origin result;
        boolean waited;
        Token suspension;

        Invocation(Invocation parent, ExprCallContext site, FunctionContext function) {
            this.parent = parent;
            this.site = site;
            this.function = function;
        }

        Invocation target(ExprCallContext call, FunctionContext fn, Map<Integer, Origin> supplied) {
            for (var ancestor = this; ancestor != null; ancestor = ancestor.parent) {
                if (ancestor.site == call) return ancestor;
            }
            return calls.computeIfAbsent(new Context(call, Map.copyOf(supplied)), ignored -> {
                var invocation = new Invocation(this, call, fn);
                pending.add(invocation);
                return invocation;
            });
        }

        void evaluate(TrailingLambdaContext lambda) {
            var flow = new Flow(this);
            if (function == null) {
                // The seed and input handles predate the reduction. A request
                // created by the body can reach a wait in the next iteration.
                if (lambda.getParent() instanceof ExprTraversalContext traversal && traversal.initial != null
                        && lambda.lambdaParameter().size() == 2) {
                    var input = traversal.receiver instanceof ExprListContext list && list.expr().size() == 1
                            ? Origin.list(List.of(Origin.OLD)) : Origin.UNKNOWN_LIST;
                    flow.reduce(lambda, input, Origin.OLD);
                } else {
                    var value = flow.scan(lambda);
                    if (!flow.exited) result = value;
                }
            } else {
                var params = function.getRuleContext(TypedParametersContext.class, 0);
                if (params != null) {
                    var items = params.typedParam();
                    for (int i = 0; i < items.size(); i++) {
                        var param = items.get(i);
                        var value = arguments.containsKey(i) ? arguments.get(i) : flow.scan(param.expr());
                        flow.locals.put(param.ID().getText(), value);
                    }
                }
                var value = flow.scan(function instanceof FunctionBlockContext block
                        ? block.block() : ((FunctionExprContext) function).expr());
                if (!flow.exited) flow.complete(value);
                // A failure alone says nothing about the shape of a pending
                // success value. Prefer its positions before waking callers.
                if (result == null && flow.returned == Origin.OLD && flow.blocked) {
                    deferred.add(this);
                } else if (flow.returned != null) {
                    deferred.remove(this);
                    var next = (result == null ? flow.returned : result.join(flow.returned)).bounded(MAX_ORIGIN_DEPTH);
                    if (!next.equals(result)) pending.addAll(callers);
                    result = next;
                }
                if (flow.waited && !waited) pending.addAll(callers);
            }
            if (suspension == null && flow.suspension != null) {
                suspension = flow.suspension;
                pending.addAll(callers);
            }
            waited |= flow.waited;
        }
    }

    private final Map<Context, Invocation> calls = new HashMap<>();
    private final Set<Invocation> pending = new LinkedHashSet<>();
    private final LinkedHashSet<Invocation> deferred = new LinkedHashSet<>();

    private Invocation analyze(TrailingLambdaContext lambda) {
        calls.clear();
        pending.clear();
        deferred.clear();
        var body = new Invocation(null, null, null);
        pending.add(body);
        while (!pending.isEmpty() || !deferred.isEmpty()) {
            if (pending.isEmpty()) {
                // Recursive calls can depend on their own failure exit. Seed
                // one base case, then exhaust its consequences before the next.
                var base = deferred.removeLast();
                base.result = Origin.OLD;
                pending.addAll(base.callers);
                continue;
            }
            var current = pending.iterator().next();
            pending.remove(current);
            current.evaluate(lambda);
        }
        return body;
    }

    private final class Flow {
        private final Invocation caller;

        Flow(Invocation caller) {
            this.caller = caller;
        }

        private Map<String, Origin> locals = new HashMap<>();
        private final ArrayDeque<Map<String, Origin>> scopes = new ArrayDeque<>(List.of(new HashMap<>()));
        private int loopDepth;
        private Map<String, Origin> breaks;
        private Map<String, Origin> continues;
        private boolean waited;
        private Token suspension;
        private boolean exited;
        private boolean blocked;
        // Bound expansion across nested literal reductions in one analysis pass.
        private int remainingItems = MAX_TRACKED_LENGTH * MAX_TRACKED_LENGTH;
        private Origin returned;

        private void complete(Origin value) {
            returned = returned == null ? value : returned.join(value);
        }

        private void declare(String name, Origin value) {
            scopes.getFirst().put(name, locals.get(name));
            locals.put(name, value);
        }

        private Origin scoped(Supplier<Origin> body) {
            scopes.push(new HashMap<>());
            var result = body.get();
            scopes.pop().forEach((name, prior) -> {
                if (prior == null) locals.remove(name);
                else locals.put(name, prior);
            });
            return result;
        }

        private void bind(TerminalNode id, RecordBindingContext record, ProductBindingContext product, Origin value) {
            if (id != null) {
                declare(id.getText(), value);
            } else if (record != null) {
                for (var field : record.fields) declare(field.getText(), value.member(field.getText()));
            } else {
                // A & B & C is ((A & B) & C).
                var parts = product.binding();
                for (int i = parts.size() - 1; i >= 0; i--) {
                    var item = parts.get(i);
                    bind(item.ID(), item.recordBinding(), item.productBinding(), i == 0 ? value : value.component(1));
                    value = value.component(0);
                }
            }
        }

        // A return contributes to the helper's result but cannot reach subsequent statements.
        private <T> Origin alternatives(List<T> paths, boolean canSkip, Function<T, Origin> visit) {
            if (exited) return Origin.OLD;
            var before = locals;
            var after = canSkip ? new HashMap<>(before) : new HashMap<String, Origin>();
            var value = Origin.OLD;
            boolean continues = canSkip;
            for (var path : paths) {
                locals = new HashMap<>(before);
                exited = false;
                var result = visit.apply(path);
                if (exited) continue;
                continues = true;
                value = value.join(result);
                locals.forEach((name, origin) -> after.merge(name, origin, Origin::join));
            }
            locals = after;
            exited = !continues;
            return value;
        }

        private Origin branches(ExprContext condition, List<BlockContext> blocks) {
            scan(condition);
            return alternatives(blocks, blocks.size() == 1, this::scan);
        }

        private void pattern(MatchPatternContext pattern, Origin value) {
            switch (pattern) {
                case PatternBindingContext binding -> declare(binding.ID().getText(), value);
                case PatternProductContext product -> {
                    var items = product.matchPattern();
                    for (int i = items.size() - 1; i >= 0; i--) {
                        pattern(items.get(i), i == 0 ? value : value.component(1));
                        value = value.component(0);
                    }
                }
                default -> scan(pattern);
            }
        }

        private Origin match(ExprContext subject, List<MatchArmContext> arms) {
            var input = scan(subject);
            return alternatives(arms, false, arm -> scoped(() -> {
                pattern(arm.matchPattern(), input);
                return scan(arm.matchBody());
            }));
        }

        // Include zero iterations and feed assignments back into subsequent iterations.
        private Origin repeat(Supplier<Origin> body) {
            return repeat(null, body);
        }

        private Origin repeat(ExprContext condition, Supplier<Origin> body) {
            if (exited) return Origin.OLD;
            var outerDepth = loopDepth;
            loopDepth = scopes.size();
            var outerBreaks = breaks;
            var outerContinues = continues;
            breaks = new HashMap<>();
            continues = new HashMap<>();
            var result = Origin.OLD;
            Map<String, Origin> before;
            do {
                before = locals;
                var next = alternatives(List.of(body), true, iteration -> {
                    scan(condition);
                    return iteration.get();
                });
                result = result.join(next);
                locals.replaceAll((name, value) -> value.join(continues.getOrDefault(name, Origin.OLD))
                        .bounded(MAX_ORIGIN_DEPTH));
            } while (!locals.equals(before));
            // Only a normal exit tests the condition again. A break skips it.
            scan(condition);
            locals.replaceAll((name, value) -> value.join(breaks.getOrDefault(name, Origin.OLD)));
            loopDepth = outerDepth;
            breaks = outerBreaks;
            continues = outerContinues;
            return result;
        }

        private Origin range(List<ExprContext> bounds, TerminalNode index, BlockContext block) {
            bounds.forEach(this::scan);
            repeat(() -> scoped(() -> {
                declare(index.getText(), Origin.OLD);
                return scan(block);
            }));
            return Origin.OLD;
        }

        private Origin whileLoop(ExprContext condition, BlockContext block) {
            repeat(condition, () -> scan(block));
            return Origin.OLD;
        }

        private Origin logical(ExprContext op, ExprContext left, ExprContext right, boolean and) {
            var test = left;
            while (test instanceof ExprParenContext group) test = group.expr();
            if (test instanceof ExprTrueContext || test instanceof ExprFalseContext) {
                return (test instanceof ExprTrueContext) == and ? scan(right) : Origin.OLD;
            }
            return conditional(left, right, types.get(op) instanceof ReLangType.AwaitableType);
        }

        private Origin conditional(ExprContext left, ExprContext right, boolean eager) {
            var value = scan(left);
            if (exited) return Origin.OLD;
            return value.join(eager ? scan(right) : alternatives(List.of(right), true, this::scan));
        }

        private Origin recover(ExprCatchContext fallback) {
            if (fallback.handler == null && fallback.right != null) {
                return conditional(fallback.left, fallback.right, false);
            }
            var value = scan(fallback.left);
            // A propagated failure can be the only return from a recursive helper.
            if (!exited && fallback.propagate != null) complete(Origin.OLD);
            if (exited || fallback.handler == null) return value;
            return value.join(alternatives(List.of(fallback.handler), true, handler -> scoped(() -> {
                declare(handler.ID().getText(), Origin.OLD);
                return children(handler);
            })));
        }

        Origin scan(ParserRuleContext node) {
            if (exited) return Origin.OLD;
            return switch (node) {
                case null -> Origin.OLD;
                case ExprIdContext id -> locals.getOrDefault(id.getText(), Origin.OLD);
                case ExprNoneContext ignored -> Origin.ABSENT;
                case ExprCallContext call -> call(call);
                case ExprFieldAccessContext field -> scan(field.expr()).member(field.ID().getText());
                case ExprStringContext string -> {
                    for (var part : templates.getOrDefault(string, List.of())) {
                        if (part instanceof Literals.Embedded embedded) scan(embedded.expression());
                    }
                    yield Origin.OLD;
                }
                case ExprCatchContext fallback -> recover(fallback);
                case ExprCoalesceContext coalesce -> conditional(coalesce.left, coalesce.right, false);
                // Coordinating handles evaluates both operands. Boolean operators short-circuit.
                case ExprAndContext and -> logical(and, and.left, and.right, true);
                case ExprOrContext or -> logical(or, or.left, or.right, false);
                case ExprAwaitContext await -> {
                    var operand = scan(await.expr());
                    if (!exited && operand != Origin.ABSENT && operand.length() != 0) {
                        waited |= operand.fresh();
                        if (suspension == null && !limits.canceledTimer(await)) suspension = await.op;
                    }
                    yield Origin.OLD;
                }
                case ExprProductContext pair -> Origin.group(List.of(scan(pair.left), scan(pair.right)));
                case ExprAppendContext call -> {
                    var receiver = scan(call.receiver);
                    if (call.op.getText().equals("?.") && (receiver == Origin.ABSENT || absent(call.receiver))) {
                        yield Origin.ABSENT;
                    }
                    var value = scan(call.value);
                    yield call.method.getText().equals("concurrency") ? receiver : receiver.append(value);
                }
                case ExprObjectContext object -> {
                    var fields = new HashMap<String, Origin>();
                    for (var entry : object.entry()) {
                        var value = scan(entry.expr());
                        if (value.fresh()) fields.put(":" + Literals.canonicalKey(entry.key), value);
                    }
                    yield fields.isEmpty() ? Origin.OLD : new Origin(true, fields);
                }
                case ExprPutContext put -> {
                    var receiver = scan(put.receiver);
                    scan(put.key);
                    var value = scan(put.value);
                    var key = mapKey(put.key);
                    var entries = new HashMap<>(receiver.parts());
                    if (key.equals("*")) {
                        entries.replaceAll((name, previous) -> previous.join(value));
                        entries.putIfAbsent("*", value);
                    } else entries.put(key, value);
                    yield entries.values().stream().anyMatch(Origin::fresh) ? new Origin(true, entries) : Origin.OLD;
                }
                case ExprListContext list -> Origin.list(list.expr().stream().map(this::scan).toList());
                case ExprIndexContext index -> {
                    var input = scan(index.receiver);
                    scan(index.lower);
                    scan(index.upper);
                    if (types.get(index.receiver).unwrapOptional() instanceof ReLangType.MapType) {
                        var key = mapKey(index.lower);
                        yield key.equals("*") ? input.element() : input.lookup(key);
                    }
                    yield input.select(index);
                }
                case StatementLetContext let -> {
                    bind(let.ID(), let.recordBinding(), let.productBinding(), scan(let.expr()));
                    yield Origin.OLD;
                }
                case AssignmentContext assignment -> {
                    var value = scan(assignment.expr());
                    locals.put(assignment.ID().getText(), value);
                    yield Origin.OLD;
                }
                case StatementContext jump when jump instanceof StatementBreakContext
                        || jump instanceof StatementContinueContext -> {
                    var target = jump instanceof StatementBreakContext ? breaks : continues;
                    var visible = new HashMap<>(locals);
                    var depth = scopes.size();
                    for (var scope : scopes) {
                        if (depth-- == loopDepth) break;
                        scope.forEach((name, prior) -> {
                            if (prior == null) visible.remove(name);
                            else visible.put(name, prior);
                        });
                    }
                    visible.forEach((name, value) -> target.merge(name, value, Origin::join));
                    exited = true;
                    yield Origin.OLD;
                }
                case StatementReturnContext exit -> {
                    var value = scan(exit.expr());
                    if (!exited) complete(value);
                    exited = true;
                    yield Origin.OLD;
                }
                case BlockContext block -> scoped(() -> children(block));
                case StatementIfContext branch -> branches(branch.expr(), branch.block());
                case StatementIfNoParensContext branch -> branches(branch.expr(), branch.block());
                case ExprIfElseContext branch -> branches(branch.expr(), branch.block());
                case ExprMatchSubjectContext branch -> match(branch.expr(), branch.matchArm());
                case ExprMatchSubjectlessContext branch -> match(null, branch.matchArm());
                case StatementWhileContext loop -> whileLoop(loop.expr(), loop.block());
                case StatementWhileNoParensContext loop -> whileLoop(loop.expr(), loop.block());
                case StatementForRangeContext loop -> range(loop.expr(), loop.ID(), loop.block());
                case StatementForRangeInclusiveContext loop -> range(loop.expr(), loop.ID(), loop.block());
                case StatementForListContext loop -> {
                    var items = scan(loop.expr());
                    repeat(() -> scoped(() -> {
                        bind(loop.ID(), loop.recordBinding(), loop.productBinding(), items.element());
                        return scan(loop.block());
                    }));
                    yield Origin.OLD;
                }
                case ExprTraversalContext traversal -> {
                    var input = scan(traversal.receiver);
                    var body = traversal.trailingLambda();
                    if (absent(traversal) || input == Origin.ABSENT && traversal.op.getText().equals("?.")) yield Origin.ABSENT;
                    if (!types.containsKey(body)) yield Origin.OLD;
                    var method = traversal.method.getText();
                    if (traversal.initial != null && body.lambdaParameter().size() == 2) {
                        if (traversal.op.getText().equals("?.")) {
                            var receiver = types.get(traversal.receiver);
                            if (receiver instanceof ReLangType.OptionalType) {
                                yield alternatives(List.of(traversal.initial), true,
                                        seed -> reduce(body, input, scan(seed)));
                            }
                        }
                        yield reduce(body, input, scan(traversal.initial));
                    }
                    var predicate = body.last instanceof StatementExprContext last ? last.expr() : null;
                    while (predicate instanceof ExprParenContext group) predicate = group.expr();
                    boolean firstOnly = input.length() == 1 || switch (method) {
                        case "find", "any" -> predicate instanceof ExprTrueContext;
                        case "all" -> predicate instanceof ExprFalseContext;
                        default -> false;
                    };
                    Supplier<Origin> visit = () -> scoped(() -> {
                        var params = body.lambdaParameter();
                        var item = firstOnly ? input.component(0) : input.element();
                        declare(params.isEmpty() ? "it" : params.getFirst().ID().getText(), item);
                        return scan(body);
                    });
                    var result = input.length() == 0 ? Origin.OLD
                            : firstOnly ? alternatives(List.of(visit), input.length() < 0, Supplier::get)
                            : repeat(visit);
                    // A filter keeps the original items, never the predicate result.
                    // A literal predicate also preserves precise input positions.
                    yield switch (method) {
                        case "map" -> Origin.mapped(result);
                        case "sortedBy" -> input.length() == 1 || predicate instanceof ExprIntContext
                                || predicate instanceof ExprFloatContext
                                || predicate instanceof ExprStringContext string && templates.getOrDefault(string, List.of())
                                        .stream().noneMatch(Literals.Embedded.class::isInstance)
                                ? input : Origin.mapped(input.element());
                        case "filter" -> switch (predicate) {
                            case ExprTrueContext ignored -> input;
                            case ExprFalseContext ignored -> Origin.list(List.of());
                            case null, default -> Origin.mapped(input.element());
                        };
                        case "find" -> switch (predicate) {
                            case ExprTrueContext ignored -> input.component(0);
                            case ExprFalseContext ignored -> Origin.OLD;
                            case null, default -> input.element();
                        };
                        default -> Origin.OLD;
                    };
                }
                default -> children(node);
            };
        }

        private Origin reduce(TrailingLambdaContext body, Origin input, Origin seed) {
            if (exited || input.length() == 0) return seed;
            var accumulator = body.lambdaParameter(0).ID().getText();
            var element = body.lambdaParameter(1).ID().getText();
            // The accumulator is local to this reduction. Reuse loop flow
            // analysis for captures and for values carried to the next item.
            return scoped(() -> {
                declare(accumulator, seed);
                Function<Origin, Origin> visit = item -> {
                    var value = scoped(() -> {
                        declare(element, item);
                        return scan(body);
                    });
                    if (!exited) locals.put(accumulator, value);
                    return value;
                };
                if (input.length() > 0 && input.length() <= remainingItems) {
                    remainingItems -= input.length();
                    var result = seed;
                    for (int i = 0; i < input.length() && !exited; i++) result = visit.apply(input.component(i));
                    return result;
                }
                var result = repeat(() -> visit.apply(input.element()));
                return input.length() < 0 ? seed.join(result) : result;
            });
        }

        private String mapKey(ExprContext key) {
            while (key instanceof ExprParenContext group) key = group.expr();
            if (key instanceof ExprStringContext string) {
                var parts = templates.getOrDefault(string, List.of());
                if (parts.isEmpty()) return ":";
                if (parts.size() == 1 && parts.getFirst() instanceof Literals.Text text) return ":" + text.value();
            }
            if (key instanceof ExprIntContext literal) return ":" + Literals.integer(literal);
            if (key instanceof ExprNegateContext minus && minus.expr() instanceof ExprIntContext literal) {
                var magnitude = Literals.integer(literal).toString();
                return magnitude.equals("0") ? ":0" : ":-" + magnitude;
            }
            return "*";
        }

        private Origin children(ParserRuleContext node) {
            var value = Origin.OLD;
            for (int i = 0; !exited && i < node.getChildCount(); i++) {
                if (node.getChild(i) instanceof ParserRuleContext child) {
                    var item = scan(child);
                    value = child instanceof StatementContext ? item : value.join(item);
                }
            }
            return value;
        }

        private Origin call(ExprCallContext call) {
            var signature = signatures.get(call);
            if (signature == null) return children(call);
            var supplied = new HashMap<Integer, Origin>();
            if (call.callArguments() != null) {
                for (var arg : call.callArguments().callArg()) supplied.put(indices.get(arg), scan(arg));
            }
            if (exited || call.SPAWN() != null) return Origin.OLD;
            var name = signature.name();
            var fn = functions.get(name);
            if (fn == null) {
                if (name.equals("request") || name.equals("boundAction") || name.equals("dispatch")) return Origin.FRESH;
                if (signature.returnType() instanceof ReLangType.UserType record && record.name().equals(name)) {
                    var fields = new HashMap<String, Origin>();
                    supplied.forEach((index, value) -> {
                        if (value.fresh()) fields.put(signature.params().get(index).name(), value);
                    });
                    if (!fields.isEmpty()) return new Origin(true, fields);
                }
                return Origin.OLD;
            }
            supplied.replaceAll((index, value) -> value.bounded(MAX_ORIGIN_DEPTH));
            var helper = caller.target(call, fn, supplied);
            helper.callers.add(caller);
            supplied.forEach((index, value) -> {
                var previous = helper.arguments.get(index);
                var next = (previous == null ? value : previous.join(value)).bounded(MAX_ORIGIN_DEPTH);
                if (!next.equals(previous)) {
                    helper.arguments.put(index, next);
                    pending.add(helper);
                }
            });
            waited |= helper.waited;
            if (suspension == null) suspension = helper.suspension;
            if (helper.result != null) return helper.result;
            // Suspend this path only. Other branches can still establish a
            // recursive base case. The caller is queued when the result arrives.
            blocked = true;
            exited = true;
            return Origin.OLD;
        }
    }
}
