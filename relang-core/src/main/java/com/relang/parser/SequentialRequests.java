package com.relang.parser;

import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.TerminalNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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
    private final Map<String, FunctionContext> functions = new HashMap<>();

    private SequentialRequests(SourceContext tree, Map<ExprCallContext, ReLangTypeChecker.FunctionSignature> signatures,
                               Map<CallArgContext, Integer> indices, Map<ExprStringContext, List<Literals.Part>> templates) {
        this.signatures = signatures;
        this.indices = indices;
        this.templates = templates;
        for (var fn : tree.function()) functions.put(fn.getToken(ID, 0).getText(), fn);
    }

    static void check(SourceContext tree, Map<ExprCallContext, ReLangTypeChecker.FunctionSignature> signatures,
                      Map<CallArgContext, Integer> indices, Map<ExprStringContext, List<Literals.Part>> templates,
                      Consumer<ReLangDiagnostic> warn) {
        var analysis = new SequentialRequests(tree, signatures, indices, templates);
        new ReLangBaseVisitor<Void>() {
            @Override public Void visitExprString(ExprStringContext string) {
                for (var part : templates.getOrDefault(string, List.of())) {
                    if (part instanceof Literals.Embedded embedded) visit(embedded.expression());
                }
                return null;
            }

            @Override public Void visitExprMap(ExprMapContext map) {
                if (analysis.waitsForRequest(map.trailingLambda())) {
                    var site = map.method;
                    warn.accept(new ReLangDiagnostic(DiagnosticCodes.TYPE_SEQUENTIAL_REQUEST, DiagnosticSeverity.WARNING,
                            "This map waits for a new request before starting the next item",
                            SourceRange.fromSnippet(site.getLine(), site.getCharPositionInLine(), site.getText()),
                            List.of(), "If requests are independent, create the handles first and await them in a second map.",
                            List.of()));
                }
                return visitChildren(map);
            }
        }.visit(tree);
    }

    // A group retains positions for product bindings and literal list indices.
    // Unknown indices and iteration inspect all possible elements.
    private record Origin(boolean fresh, List<Origin> parts) {
        static final Origin OLD = new Origin(false, List.of());
        static final Origin FRESH = new Origin(true, List.of());

        static Origin group(List<Origin> parts) {
            return parts.stream().anyMatch(Origin::fresh) ? new Origin(true, parts) : OLD;
        }

        Origin join(Origin other) {
            if (!fresh || this == other) return other;
            if (!other.fresh) return this;
            if (parts.isEmpty() || other.parts.isEmpty()) return FRESH;
            var merged = new ArrayList<Origin>();
            for (int i = 0; i < Math.max(parts.size(), other.parts.size()); i++) {
                merged.add(component(i).join(other.component(i)));
            }
            return group(merged);
        }

        Origin component(int index) {
            if (parts.isEmpty()) return this;
            return index < parts.size() ? parts.get(index) : OLD;
        }

        Origin element() {
            return parts.isEmpty() ? this : parts.stream().reduce(OLD, Origin::join);
        }
    }

    private record Invocation(String name, Map<Integer, Origin> supplied) {}
    private record Result(Origin value, boolean waited) {}
    private final Map<Invocation, Result> results = new HashMap<>();
    private final Set<Invocation> visited = new HashSet<>();
    private boolean changed;

    // Recursive calls reuse the previous pass until no new request origins or waits are discovered.
    private boolean waitsForRequest(TrailingLambdaContext lambda) {
        do {
            visited.clear();
            changed = false;
            var body = new Flow();
            body.scan(lambda);
            if (body.waited) return true;
        } while (changed);
        return false;
    }

    private final class Flow {
        private Map<String, Origin> locals = new HashMap<>();
        private Map<String, Origin> shadowed = new HashMap<>();
        private boolean waited;
        private boolean exited;
        private Origin returned = Origin.OLD;

        private void declare(String name, Origin value) {
            shadowed.put(name, locals.get(name));
            locals.put(name, value);
        }

        private Origin scoped(Supplier<Origin> body) {
            var outer = shadowed;
            shadowed = new HashMap<>();
            var result = body.get();
            shadowed.forEach((name, prior) -> {
                if (prior == null) locals.remove(name);
                else locals.put(name, prior);
            });
            shadowed = outer;
            return result;
        }

        private void bind(TerminalNode id, RecordBindingContext record, ProductBindingContext product, Origin value) {
            if (id != null) {
                declare(id.getText(), value);
            } else if (record != null) {
                for (var field : record.fields) declare(field.getText(), value);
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

        private Origin match(ExprContext subject, List<MatchArmContext> arms) {
            var input = scan(subject);
            return alternatives(arms, false, arm -> scoped(() -> {
                if (arm.matchPattern() instanceof PatternBindingContext binding) declare(binding.ID().getText(), input);
                else scan(arm.matchPattern());
                return scan(arm.matchBody());
            }));
        }

        private Origin loop(List<ExprContext> bounds, BlockContext block) {
            bounds.forEach(this::scan);
            alternatives(List.of(block), true, this::scan);
            return Origin.OLD;
        }

        Origin scan(ParserRuleContext node) {
            if (exited) return Origin.OLD;
            return switch (node) {
                case null -> Origin.OLD;
                case ExprIdContext id -> locals.getOrDefault(id.getText(), Origin.OLD);
                case ExprCallContext call -> call(call);
                case ExprStringContext string -> {
                    for (var part : templates.getOrDefault(string, List.of())) {
                        if (part instanceof Literals.Embedded embedded) scan(embedded.expression());
                    }
                    yield Origin.OLD;
                }
                case ExprAwaitContext await -> {
                    var operand = scan(await.expr());
                    waited |= operand.fresh();
                    yield Origin.OLD;
                }
                case ExprProductContext pair -> Origin.group(List.of(scan(pair.left), scan(pair.right)));
                case ExprListContext list -> Origin.group(list.expr().stream().map(this::scan).toList());
                case ExprIndexContext index -> {
                    var input = scan(index.receiver);
                    scan(index.lower);
                    scan(index.upper);
                    if (index.range == null && index.lower instanceof ExprIntContext literal
                            && Literals.integer(literal) instanceof Long i && i <= Integer.MAX_VALUE) {
                        yield input.component(i.intValue());
                    }
                    yield input.element();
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
                case StatementReturnContext exit -> {
                    var value = scan(exit.expr());
                    returned = returned.join(value);
                    exited = true;
                    yield Origin.OLD;
                }
                case BlockContext block -> scoped(() -> children(block));
                case StatementIfContext branch -> branches(branch.expr(), branch.block());
                case StatementIfNoParensContext branch -> branches(branch.expr(), branch.block());
                case ExprIfElseContext branch -> branches(branch.expr(), branch.block());
                case ExprMatchSubjectContext branch -> match(branch.expr(), branch.matchArm());
                case ExprMatchSubjectlessContext branch -> match(null, branch.matchArm());
                case StatementWhileContext loop -> loop(List.of(loop.expr()), loop.block());
                case StatementWhileNoParensContext loop -> loop(List.of(loop.expr()), loop.block());
                case StatementForRangeContext loop -> loop(loop.expr(), loop.block());
                case StatementForRangeInclusiveContext loop -> loop(loop.expr(), loop.block());
                case StatementForListContext loop -> {
                    var items = scan(loop.expr());
                    alternatives(List.of(loop.block()), true, block -> scoped(() -> {
                        bind(loop.ID(), loop.recordBinding(), loop.productBinding(), items.element());
                        return scan(block);
                    }));
                    yield Origin.OLD;
                }
                case ExprMapContext map -> {
                    var input = scan(map.receiver);
                    yield alternatives(List.of(map.trailingLambda()), true, body -> scoped(() -> {
                        var params = body.lambdaParameter();
                        declare(params.isEmpty() ? "it" : params.getFirst().ID().getText(), input.element());
                        return scan(body);
                    }));
                }
                default -> children(node);
            };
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
            if (call.SPAWN() != null) return Origin.OLD;
            var name = signature.name();
            var fn = functions.get(name);
            if (fn == null) {
                if (name.equals("request") || name.equals("boundAction") || name.equals("dispatch")) return Origin.FRESH;
                return Origin.OLD;
            }
            var key = new Invocation(name, supplied);
            var result = results.getOrDefault(key, new Result(Origin.OLD, false));
            if (visited.add(key)) {
                var helper = new Flow();
                var params = fn.getRuleContext(TypedParametersContext.class, 0);
                if (params != null) {
                    var items = params.typedParam();
                    for (int i = 0; i < items.size(); i++) {
                        var param = items.get(i);
                        var value = supplied.containsKey(i) ? supplied.get(i) : helper.scan(param.expr());
                        helper.locals.put(param.ID().getText(), value);
                    }
                }
                var value = helper.scan(fn instanceof FunctionBlockContext block
                        ? block.block() : ((FunctionExprContext) fn).expr());
                var next = new Result(value.join(helper.returned), helper.waited);
                changed |= !next.equals(result);
                results.put(key, next);
                result = next;
            }
            waited |= result.waited();
            return result.value();
        }
    }
}
