package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeLabel;
import com.oracle.truffle.api.bytecode.BytecodeLocal;
import com.oracle.truffle.api.source.Source;
import com.relang.nodes.ReLangUnit;
import com.relang.parser.ReLangParser.*;
import com.relang.parser.ReLangTruffleParser;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Lower a subset of the existing ReLang grammar directly to structured Truffle bytecode. */
final class BytecodeCompiler {
    static final String ENTRY = "<entry>";

    // The innermost frame awaits a handle. Every caller names the function it suspended in.
    record ResumePoint(String function, String callee, int slotCount) {}
    record Program(Map<String, DurableRoot> roots, Map<Integer, ResumePoint> points) {}

    private final DurableRootGen.Builder b;
    private final Program program;
    private final String function;
    private final Map<Integer, BytecodeLabel> labels = new TreeMap<>();
    private final Map<String, BytecodeLocal> variables = new LinkedHashMap<>();
    // Earlier operands, arguments and loop counters that must survive a nested yield.
    private final List<BytecodeLocal> operands = new ArrayList<>();
    private BytecodeLocal pc;
    private BytecodeLabel nextIteration;

    private BytecodeCompiler(DurableRootGen.Builder builder, Program program, String function) {
        this.b = builder;
        this.program = program;
        this.function = function;
    }

    static Program compile(String source) {
        var tree = ReLangTruffleParser.parseAntlr(Source.newBuilder("relang", source, "program.re").build());
        var program = new Program(new HashMap<>(), new HashMap<>());
        if (!tree.typeDecl().isEmpty()) throw unsupported(tree.typeDecl(0));
        for (var fn : tree.function()) {
            if (!(fn instanceof FunctionBlockContext f)) throw unsupported(fn);
            function(program, f.ID().getText(), f.typedParameters(), f.block().statement());
        }
        function(program, ENTRY, null, tree.command().stream().map(CommandContext::statement).toList());
        return program;
    }

    private static void function(Program program, String name, TypedParametersContext parameters,
                                 List<StatementContext> statements) {
        var root = DurableRootGen.create(null, BytecodeConfig.DEFAULT, builder ->
                new BytecodeCompiler(builder, program, name).emitFunction(parameters, statements)).getNode(0);
        if (program.roots().putIfAbsent(name, root) != null) {
            throw new IllegalArgumentException("Duplicate function " + name);
        }
    }

    // PC zero enters normally. Positive IDs resume just after an await or call. Negative IDs
    // are internal loop back edges. All labels share a block so even a nested site is reachable
    // by a forward branch, without executing any preceding statements or testing old conditions.
    private void emitFunction(TypedParametersContext parameters, List<StatementContext> statements) {
        b.beginRoot();
        pc = b.createLocal("pc", null);
        b.beginStoreLocal(pc);
        b.emitLoadArgument(1);
        b.endStoreLocal();
        b.beginWhile();
        b.emitLoadConstant(true);
        b.beginBlock();
        nextIteration = b.createLabel();
        emitDispatcher(statements);
        if (parameters != null) {
            int index = 2;
            for (var param : parameters.typedParam()) {
                if (param.expr() != null) throw unsupported(param);
                b.beginStoreLocal(declare(param.ID().getText()));
                b.emitLoadArgument(index++);
                b.endStoreLocal();
            }
        }
        for (var statement : statements) {
            if (statement == statements.getLast() && statement instanceof StatementExprContext expr) {
                emitReturn(expr.expr());
            } else {
                statement(statement);
            }
        }
        b.beginReturn();
        b.emitLoadConstant(ReLangUnit.SINGLETON);
        b.endReturn();
        b.emitLabel(nextIteration);
        b.endBlock();
        b.endWhile();
        b.endRoot();
    }

    private void emitDispatcher(List<StatementContext> statements) {
        // Check loop headers and normal entry before scanning potentially many resume sites.
        labels.put(0, b.createLabel());
        statements.forEach(this::collectLabels);
        labels.forEach((id, label) -> {
            b.beginIfThen();
            b.beginBinary();
            b.emitLoadConstant("==");
            b.emitLoadLocal(pc);
            b.emitLoadConstant(id.longValue());
            b.endBinary();
            b.emitBranch(label);
            b.endIfThen();
        });
        b.emitLabel(labels.get(0));
    }

    private void collectLabels(ParseTree tree) {
        switch (tree) {
            case ExprAwaitContext await -> labels.put(id(await), b.createLabel());
            case ExprCallContext call -> labels.put(id(call), b.createLabel());
            case StatementContext s when s instanceof StatementWhileContext || s instanceof StatementWhileNoParensContext
                    || s instanceof StatementForRangeContext || s instanceof StatementForRangeInclusiveContext ->
                    labels.put(-id(s), b.createLabel());
            default -> {}
        }
        for (int i = 0; i < tree.getChildCount(); i++) collectLabels(tree.getChild(i));
    }

    private static int id(ParserRuleContext ctx) {
        return ctx.start.getTokenIndex() + 1;
    }

    private void statement(StatementContext statement) {
        switch (statement) {
            case StatementLetContext s -> {
                var value = expression(s.expr());
                store(declare(s.ID().getText()), value);
            }
            case StatementAssignmentContext s ->
                    store(lookup(s.assignment().ID().getText()), expression(s.assignment().expr()));
            case StatementReturnContext s -> emitReturn(s.expr());
            case StatementExprContext s -> expression(s.expr());
            case StatementWhileContext s -> loop(-id(s), s.expr(), s.block());
            case StatementWhileNoParensContext s -> loop(-id(s), s.expr(), s.block());
            case StatementForRangeContext s -> range(-id(s), s.ID().getText(), s.expr(), s.block(), false);
            case StatementForRangeInclusiveContext s -> range(-id(s), s.ID().getText(), s.expr(), s.block(), true);
            case StatementIfContext s -> branch(s.expr(), s.block());
            case StatementIfNoParensContext s -> branch(s.expr(), s.block());
            default -> throw unsupported(statement);
        }
    }

    private void block(BlockContext block) {
        var outer = new LinkedHashMap<>(variables);
        block.statement().forEach(this::statement);
        variables.clear();
        variables.putAll(outer);
    }

    private void loop(int header, ExprContext condition, BlockContext body) {
        b.emitLabel(labels.get(header));
        var exit = branchUnless(expression(condition));
        block(body);
        repeat(header, exit);
    }

    private void repeat(int header, BytecodeLabel exit) {
        b.beginStoreLocal(pc);
        b.emitLoadConstant((long) header);
        b.endStoreLocal();
        b.emitBranch(nextIteration);
        b.emitLabel(exit);
    }

    private void range(int header, String name, List<ExprContext> bounds, BlockContext body, boolean inclusive) {
        var counter = temporary();
        store(counter, expression(bounds.getFirst()));
        operands.add(counter);
        var limit = temporary();
        store(limit, expression(bounds.getLast()));
        operands.add(limit);
        var variable = declare(name);
        b.emitLabel(labels.get(header));
        var test = temporary();
        b.beginStoreLocal(test);
        binary(inclusive ? "<=" : "<", counter, limit);
        b.endStoreLocal();
        var exit = branchUnless(test);
        store(variable, counter);
        block(body);
        b.beginStoreLocal(counter);
        b.beginBinary();
        b.emitLoadConstant("+");
        b.emitLoadLocal(counter);
        b.emitLoadConstant(1L);
        b.endBinary();
        b.endStoreLocal();
        repeat(header, exit);
        variables.remove(name);
        operands.removeLast();
        operands.removeLast();
    }

    private void binary(String op, BytecodeLocal left, BytecodeLocal right) {
        b.beginBinary();
        b.emitLoadConstant(op);
        b.emitLoadLocal(left);
        b.emitLoadLocal(right);
        b.endBinary();
    }

    private BytecodeLabel branchUnless(BytecodeLocal test) {
        var skip = b.createLabel();
        b.beginIfThen();
        b.beginNot();
        b.emitLoadLocal(test);
        b.endNot();
        b.emitBranch(skip);
        b.endIfThen();
        return skip;
    }

    private void branch(ExprContext condition, List<BlockContext> blocks) {
        var otherwise = branchUnless(expression(condition));
        block(blocks.getFirst());
        if (blocks.size() == 1) {
            b.emitLabel(otherwise);
        } else {
            var end = b.createLabel();
            b.emitBranch(end);
            b.emitLabel(otherwise);
            block(blocks.getLast());
            b.emitLabel(end);
        }
    }

    private void emitReturn(ExprContext expr) {
        var result = expression(expr);
        b.beginReturn();
        b.emitLoadLocal(result);
        b.endReturn();
    }

    private BytecodeLocal expression(ExprContext expr) {
        if (expr instanceof ExprParenContext paren) return expression(paren.expr());
        if (expr instanceof ExprIdContext name) return lookup(name.ID().getText());
        var result = temporary();
        switch (expr) {
            case ExprIntContext n -> {
                b.beginStoreLocal(result);
                b.emitLoadConstant(Long.parseLong(n.getText().replace("_", "")));
                b.endStoreLocal();
            }
            case ExprBinaryContext binary -> {
                var left = expression(binary.left);
                operands.add(left);
                var right = expression(binary.right);
                operands.removeLast();
                b.beginStoreLocal(result);
                binary(binary.op.getText(), left, right);
                b.endStoreLocal();
            }
            case ExprAwaitContext await -> {
                var handle = expression(await.expr());
                b.beginStoreLocal(result);
                b.beginAwait();
                b.emitLoadLocal(handle);
                b.endAwait();
                b.endStoreLocal();
                yieldIfSuspended(id(await), null, result);
            }
            case ExprCallContext call -> {
                int base = operands.size();
                if (call.callArguments() != null) {
                    for (var arg : call.callArguments().callArg()) {
                        if (!(arg instanceof CallArgPositionalContext positional)) throw unsupported(arg);
                        operands.add(expression(positional.expr()));
                    }
                }
                var args = operands.subList(base, operands.size());
                b.beginStoreLocal(result);
                b.beginInvoke();
                b.emitLoadArgument(0);
                b.emitLoadConstant(call.ID().getText());
                args.forEach(b::emitLoadLocal);
                b.endInvoke();
                b.endStoreLocal();
                args.clear();
                yieldIfSuspended(id(call), call.ID().getText(), result);
            }
            default -> throw unsupported(expr);
        }
        return result;
    }

    private void yieldIfSuspended(int site, String callee, BytecodeLocal result) {
        // Generate the spill and reload instructions from the very same ordered slot list.
        var slots = new LinkedHashSet<>(variables.values());
        slots.addAll(operands);
        program.points().put(site, new ResumePoint(function, callee, slots.size()));

        b.beginIfThen();
        b.beginSuspended();
        b.emitLoadLocal(result);
        b.endSuspended();
        b.beginStoreLocal(result);
        b.beginYield();
        b.beginSave();
        b.emitLoadConstant(site);
        b.emitLoadLocal(result);
        slots.forEach(b::emitLoadLocal);
        b.endSave();
        b.endYield();
        b.endStoreLocal();
        b.endIfThen();

        // Both normal execution and an in-memory continueWith already have the result.
        var done = b.createLabel();
        b.emitBranch(done);
        b.emitLabel(labels.get(site));
        int index = 2;
        for (var slot : slots) {
            b.beginStoreLocal(slot);
            b.emitLoadArgument(index++);
            b.endStoreLocal();
        }
        b.beginStoreLocal(result);
        b.emitLoadArgument(index);
        b.endStoreLocal();
        b.emitLabel(done);
    }

    private BytecodeLocal temporary() {
        return b.createLocal();
    }

    private BytecodeLocal declare(String name) {
        if (variables.containsKey(name)) throw new IllegalArgumentException("Duplicate variable " + name);
        var local = b.createLocal(name, null);
        variables.put(name, local);
        return local;
    }

    private BytecodeLocal lookup(String name) {
        var local = variables.get(name);
        if (local == null) throw new IllegalArgumentException("Unknown variable " + name);
        return local;
    }

    private void store(BytecodeLocal destination, BytecodeLocal value) {
        b.beginStoreLocal(destination);
        b.emitLoadLocal(value);
        b.endStoreLocal();
    }

    private static IllegalArgumentException unsupported(ParserRuleContext ctx) {
        return new IllegalArgumentException("Unsupported POC syntax at line " + ctx.start.getLine() + ": " + ctx.getText());
    }
}
