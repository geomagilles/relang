package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeLocal;
import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangParser.*;
import com.relang.parser.ReLangTruffleParser;
import org.antlr.v4.runtime.ParserRuleContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Lower a subset of the existing ReLang grammar directly to structured Truffle bytecode. */
final class BytecodeCompiler {
    private final DurableRootGen.Builder b;
    private final Map<String, BytecodeLocal> variables = new HashMap<>();
    private int temporary;

    private BytecodeCompiler(DurableRootGen.Builder builder) {
        b = builder;
    }

    static Map<String, DurableRoot> compile(String source) {
        var tree = ReLangTruffleParser.parseAntlr(Source.newBuilder("relang", source, "program.re").build());
        var roots = new LinkedHashMap<String, DurableRoot>();
        if (!tree.typeDecl().isEmpty()) throw unsupported(tree.typeDecl(0));
        for (var fn : tree.function()) {
            if (!(fn instanceof FunctionBlockContext f)) throw unsupported(fn);
            var root = function(f.typedParameters(), f.block().statement());
            if (roots.putIfAbsent(f.ID().getText(), root) != null) {
                throw new IllegalArgumentException("Duplicate function " + f.ID());
            }
        }
        roots.put("<entry>", function(null, tree.command().stream().map(CommandContext::statement).toList()));
        return roots;
    }

    private static DurableRoot function(TypedParametersContext parameters, List<StatementContext> statements) {
        return DurableRootGen.create(null, BytecodeConfig.DEFAULT, builder -> {
            var compiler = new BytecodeCompiler(builder);
            builder.beginRoot();
            if (parameters != null) {
                int index = 1;
                for (var param : parameters.typedParam()) {
                    if (param.expr() != null) throw unsupported(param);
                    builder.beginStoreLocal(compiler.declare(param.ID().getText()));
                    builder.emitLoadArgument(index++);
                    builder.endStoreLocal();
                }
            }
            for (var statement : statements) {
                if (statement == statements.getLast() && statement instanceof StatementExprContext expr) {
                    compiler.emitReturn(expr.expr());
                } else {
                    compiler.statement(statement);
                }
            }
            builder.endRoot();
        }).getNode(0);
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
            case StatementWhileContext s -> loop(s.expr(), s.block());
            case StatementWhileNoParensContext s -> loop(s.expr(), s.block());
            case StatementForRangeContext s -> range(s.ID().getText(), s.expr(), s.block(), false);
            case StatementForRangeInclusiveContext s -> range(s.ID().getText(), s.expr(), s.block(), true);
            case StatementIfContext s -> branch(s.expr(), s.block());
            case StatementIfNoParensContext s -> branch(s.expr(), s.block());
            default -> throw unsupported(statement);
        }
    }

    private void block(BlockContext block) {
        var outer = new HashMap<>(variables);
        b.beginBlock();
        block.statement().forEach(this::statement);
        b.endBlock();
        variables.clear();
        variables.putAll(outer);
    }

    private void loop(ExprContext condition, BlockContext body) {
        b.beginWhile();
        b.beginBlock();
        b.emitLoadLocal(expression(condition));
        b.endBlock();
        block(body);
        b.endWhile();
    }

    private void range(String name, List<ExprContext> bounds, BlockContext body, boolean inclusive) {
        // Evaluate both bounds once. Keep the counter independent of assignments in the body.
        var start = expression(bounds.getFirst());
        var end = expression(bounds.getLast());
        var counter = temporary();
        var limit = temporary();
        store(counter, start);
        store(limit, end);
        var variable = declare(name);
        b.beginWhile();
        binary(inclusive ? "<=" : "<", counter, limit);
        b.beginBlock();
        store(variable, counter);
        block(body);
        b.beginStoreLocal(counter);
        b.beginBinary();
        b.emitLoadConstant("+");
        b.emitLoadLocal(counter);
        b.emitLoadConstant(1L);
        b.endBinary();
        b.endStoreLocal();
        b.endBlock();
        b.endWhile();
        variables.remove(name);
    }

    private void binary(String op, BytecodeLocal left, BytecodeLocal right) {
        b.beginBinary();
        b.emitLoadConstant(op);
        b.emitLoadLocal(left);
        b.emitLoadLocal(right);
        b.endBinary();
    }

    private void branch(ExprContext condition, List<BlockContext> blocks) {
        var test = expression(condition);
        if (blocks.size() == 1) {
            b.beginIfThen();
            b.emitLoadLocal(test);
            block(blocks.getFirst());
            b.endIfThen();
        } else {
            b.beginIfThenElse();
            b.emitLoadLocal(test);
            block(blocks.getFirst());
            block(blocks.getLast());
            b.endIfThenElse();
        }
    }

    private void emitReturn(ExprContext expr) {
        var result = expression(expr);
        b.beginReturn();
        b.emitLoadLocal(result);
        b.endReturn();
    }

    // Finish each operand before opening its parent operation. Even when a later argument
    // suspends, the earlier values are in named locals and the operand stack is empty.
    private BytecodeLocal expression(ExprContext expr) {
        if (expr instanceof ExprParenContext paren) return expression(paren.expr());
        if (expr instanceof ExprIdContext id) return lookup(id.ID().getText());
        var result = temporary();
        switch (expr) {
            case ExprIntContext n -> {
                b.beginStoreLocal(result);
                b.emitLoadConstant(Long.parseLong(n.getText().replace("_", "")));
                b.endStoreLocal();
            }
            case ExprBinaryContext binary -> {
                var left = expression(binary.left);
                var right = expression(binary.right);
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
                yieldIfSuspended(result);
            }
            case ExprCallContext call -> {
                var args = new ArrayList<BytecodeLocal>();
                if (call.callArguments() != null) {
                    for (var arg : call.callArguments().callArg()) {
                        if (!(arg instanceof CallArgPositionalContext positional)) throw unsupported(arg);
                        args.add(expression(positional.expr()));
                    }
                }
                b.beginStoreLocal(result);
                b.beginInvoke();
                b.emitLoadArgument(0);
                b.emitLoadConstant(call.ID().getText());
                args.forEach(b::emitLoadLocal);
                b.endInvoke();
                b.endStoreLocal();
                yieldIfSuspended(result);
            }
            default -> throw unsupported(expr);
        }
        return result;
    }

    private void yieldIfSuspended(BytecodeLocal result) {
        b.beginIfThen();
        b.beginSuspended();
        b.emitLoadLocal(result);
        b.endSuspended();
        b.beginStoreLocal(result);
        b.beginYield();
        b.emitLoadLocal(result);
        b.endYield();
        b.endStoreLocal();
        b.endIfThen();
    }

    private BytecodeLocal temporary() {
        return b.createLocal("$" + temporary++, null);
    }

    private BytecodeLocal declare(String name) {
        if (variables.containsKey(name)) throw new IllegalArgumentException("Duplicate variable " + name);
        var local = b.createLocal(name + "#" + temporary++, null);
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
