package com.relang.bytecode;

import com.relang.bytecode.BytecodePlan.*;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangParser.*;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.TypeError;
import org.antlr.v4.runtime.ParserRuleContext;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Validate and lower the entire checked source before building any Truffle roots. */
final class BytecodeLowering {
    private static final Set<String> OPERATORS = Set.of("+", "-", "*", "<", "<=", ">", ">=", "==", "!=");
    private static final Set<String> BUILTINS = Set.of("pending", "resolved");

    private final CheckedSource checked;
    private final List<Op> body = new ArrayList<>();
    private final List<Slot> slots = new ArrayList<>();
    private final Map<String, Slot> variables = new LinkedHashMap<>();
    // Values evaluated before a nested call or await, including arguments and loop bounds.
    private final List<Slot> operands = new ArrayList<>();
    private int nextLabel;

    private BytecodeLowering(CheckedSource checked) {
        this.checked = checked;
    }

    static BytecodePlan lower(CheckedSource checked) {
        var tree = checked.tree();
        var entry = new BytecodeLowering(checked);
        if (!tree.typeDecl().isEmpty()) throw entry.unsupported(tree.typeDecl(0));
        var functions = new ArrayList<Function>();
        var names = new HashSet<String>();
        for (var declaration : tree.function()) {
            if (!(declaration instanceof FunctionBlockContext fn)) throw entry.unsupported(declaration);
            var name = fn.ID().getText();
            if (!names.add(name) || BUILTINS.contains(name)) throw entry.unsupported(fn);
            functions.add(new BytecodeLowering(checked).function(fn));
        }
        var commands = tree.command().stream().map(CommandContext::statement).toList();
        if (commands.isEmpty()) {
            // The AST also supplies an empty top-level body that returns zero.
            entry.body.add(new Return(entry.constant(0L)));
        } else {
            entry.statements(commands, true);
        }
        functions.add(entry.finish(BytecodePlan.ENTRY, 0));
        return new BytecodePlan(List.copyOf(functions));
    }

    private Function function(FunctionBlockContext fn) {
        var signature = checked.functions().get(fn.ID().getText());
        requireSupportedType(signature.returnType(), fn);
        for (int i = 0; i < signature.params().size(); i++) {
            var param = signature.params().get(i);
            var declaration = fn.typedParameters().typedParam(i);
            if (declaration.expr() != null) throw unsupported(declaration);
            declare(param.name(), param.type(), declaration);
        }
        statements(fn.block().statement(), true);
        return finish(signature.name(), signature.params().size());
    }

    private Function finish(String name, int parameterCount) {
        return new Function(name, parameterCount, List.copyOf(slots), List.copyOf(body));
    }

    private void statements(List<StatementContext> statements, boolean returnLast) {
        for (var statement : statements) {
            var tail = returnLast && statement == statements.getLast();
            switch (statement) {
                case StatementLetContext s -> {
                    var value = expression(s.expr());
                    var target = declare(s.ID().getText(), checked.typeOf(s), s);
                    body.add(new Copy(target, value));
                    if (tail) body.add(new Return(target));
                }
                case StatementAssignmentContext s -> {
                    var target = variables.get(s.assignment().ID().getText());
                    body.add(new Copy(target, expression(s.assignment().expr())));
                    if (tail) body.add(new Return(target));
                }
                case StatementReturnContext s -> body.add(new Return(expression(s.expr())));
                case StatementExprContext s -> {
                    var result = expression(s.expr());
                    if (tail) body.add(new Return(result));
                }
                case StatementWhileContext s -> loop(s, s.expr(), s.block());
                case StatementWhileNoParensContext s -> loop(s, s.expr(), s.block());
                case StatementForRangeContext s -> range(s, s.ID().getText(), s.expr(), s.block(), false);
                case StatementForRangeInclusiveContext s -> range(s, s.ID().getText(), s.expr(), s.block(), true);
                case StatementIfContext s -> branch(s.expr(), s.block(), tail);
                case StatementIfNoParensContext s -> branch(s.expr(), s.block(), tail);
                default -> throw unsupported(statement);
            }
        }
    }

    private void block(BlockContext block, boolean tail) {
        var outer = new LinkedHashMap<>(variables);
        statements(block.statement(), tail);
        variables.clear();
        variables.putAll(outer);
    }

    private void branch(ExprContext condition, List<BlockContext> blocks, boolean tail) {
        var otherwise = new Label(++nextLabel);
        body.add(new BranchUnless(expression(condition), otherwise, span(condition)));
        block(blocks.getFirst(), tail);
        if (blocks.size() == 1) {
            body.add(otherwise);
        } else {
            var end = new Label(++nextLabel);
            body.add(new Jump(end));
            body.add(otherwise);
            block(blocks.getLast(), tail);
            body.add(end);
        }
    }

    private void loop(StatementContext statement, ExprContext condition, BlockContext block) {
        var header = new Label(-id(statement));
        var exit = new Label(++nextLabel);
        body.add(header);
        body.add(new BranchUnless(expression(condition), exit, span(condition)));
        block(block, false);
        body.add(new Jump(header));
        body.add(exit);
    }

    private void range(StatementContext statement, String name, List<ExprContext> bounds,
                       BlockContext block, boolean inclusive) {
        var counter = temporary(ReLangType.IntType.INSTANCE);
        body.add(new Copy(counter, expression(bounds.getFirst())));
        operands.add(counter);
        var limit = temporary(ReLangType.IntType.INSTANCE);
        body.add(new Copy(limit, expression(bounds.getLast())));
        operands.add(limit);
        var variable = declare(name, ReLangType.IntType.INSTANCE, statement);
        var header = new Label(-id(statement));
        var exit = new Label(++nextLabel);
        var test = temporary(ReLangType.BoolType.INSTANCE);
        body.add(header);
        body.add(new Binary(test, inclusive ? "<=" : "<", counter, limit));
        body.add(new BranchUnless(test, exit, span(statement)));
        body.add(new Copy(variable, counter));
        block(block, false);
        if (inclusive) {
            // Stop before incrementing the last value, even when it is Long.MAX_VALUE.
            body.add(new Binary(test, "<", counter, limit));
            body.add(new BranchUnless(test, exit, span(statement)));
        }
        body.add(new Binary(counter, "+", counter, constant(1L)));
        body.add(new Jump(header));
        body.add(exit);
        variables.remove(name);
        operands.removeLast();
        operands.removeLast();
    }

    private Slot expression(ExprContext expr) {
        if (expr instanceof ExprParenContext paren) return expression(paren.expr());
        if (expr instanceof ExprIdContext name) return variables.get(name.ID().getText());
        var type = checked.typeOf(expr);
        requireSupportedType(type, expr);
        var result = temporary(type);
        switch (expr) {
            case ExprIntContext n -> {
                try {
                    body.add(new Constant(result, Long.parseLong(n.getText().replace("_", ""))));
                } catch (NumberFormatException e) {
                    throw unsupported(n);
                }
            }
            case ExprTrueContext ignored -> body.add(new Constant(result, true));
            case ExprFalseContext ignored -> body.add(new Constant(result, false));
            case ExprBinaryContext binary -> {
                var operator = binary.op.getText();
                if (!OPERATORS.contains(operator)) throw unsupported(binary);
                var left = expression(binary.left);
                operands.add(left);
                var right = expression(binary.right);
                operands.removeLast();
                if (!integer(left) || !integer(right)) throw unsupported(binary);
                body.add(new Binary(result, operator, left, right));
            }
            case ExprAwaitContext await -> {
                var handle = expression(await.expr());
                if (!(handle.type() instanceof ReLangType.AwaitableType)) throw unsupported(await);
                body.add(new Await(result, handle, site(await)));
            }
            case ExprCallContext call -> invoke(call, result);
            default -> throw unsupported(expr);
        }
        return result;
    }

    private void invoke(ExprCallContext call, Slot result) {
        var function = checked.functions().get(call.ID().getText());
        if (function.declarationRange() == null && !BUILTINS.contains(function.name())) throw unsupported(call);
        int base = operands.size();
        if (call.callArguments() != null) {
            for (var arg : call.callArguments().callArg()) {
                if (!(arg instanceof CallArgPositionalContext positional)) throw unsupported(arg);
                operands.add(expression(positional.expr()));
            }
        }
        var args = operands.subList(base, operands.size());
        var arguments = List.copyOf(args);
        args.clear();
        body.add(new Invoke(result, function, arguments, site(call)));
    }

    private Site site(ExprContext expr) {
        var saved = new LinkedHashSet<>(variables.values());
        saved.addAll(operands);
        return new Site(id(expr), span(expr), List.copyOf(saved));
    }

    private Slot constant(long value) {
        var slot = temporary(ReLangType.IntType.INSTANCE);
        body.add(new Constant(slot, value));
        return slot;
    }

    private Slot temporary(ReLangType type) {
        var slot = new Slot(slots.size(), null, type);
        slots.add(slot);
        return slot;
    }

    private Slot declare(String name, ReLangType type, ParserRuleContext ctx) {
        requireSupportedType(type, ctx);
        if (variables.containsKey(name)) throw unsupported(ctx);
        var slot = new Slot(slots.size(), name, type);
        slots.add(slot);
        variables.put(name, slot);
        return slot;
    }

    private static boolean integer(Slot slot) {
        // pending() and resolved() have an unknown payload in the production checker.
        return slot.type() instanceof ReLangType.IntType || slot.type() instanceof ReLangType.UnknownType;
    }

    private void requireSupportedType(ReLangType type, ParserRuleContext ctx) {
        if (!(type instanceof ReLangType.IntType || type instanceof ReLangType.BoolType
                || type instanceof ReLangType.UnitType || type instanceof ReLangType.AwaitableType
                || type instanceof ReLangType.UnknownType)) {
            throw unsupported(ctx);
        }
    }

    private static int id(ParserRuleContext ctx) {
        return ctx.start.getTokenIndex() + 1;
    }

    private static SourceRange span(ParserRuleContext ctx) {
        return new SourceRange(ctx.start.getLine(), ctx.start.getCharPositionInLine(),
                ctx.stop.getLine(), ctx.stop.getCharPositionInLine() + ctx.stop.getText().length());
    }

    private ReLangTypeCheckException unsupported(ParserRuleContext ctx) {
        var token = ctx.start;
        var error = new TypeError(DiagnosticCodes.UNSUPPORTED_BACKEND, token.getLine(), token.getCharPositionInLine(),
                "The bytecode backend does not support this construct", token.getText(),
                "Use the default AST backend for this program.");
        var source = checked.source();
        return new ReLangTypeCheckException(List.of(error), source.getName(), source.getCharacters().toString());
    }
}
