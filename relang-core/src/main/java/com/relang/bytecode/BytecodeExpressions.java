package com.relang.bytecode;

import com.relang.bytecode.BytecodePlan.*;

import java.util.ArrayDeque;
import java.util.List;

/** Fold adjacent, single-use temporaries into their consumer in evaluation order. */
final class BytecodeExpressions {
    private final Value[] inline;

    BytecodeExpressions(Function function) {
        inline = new Value[function.slots().size()];
        var references = new int[inline.length];
        BytecodePlan.operations(function.body()).forEach(op -> count(references, op));
        fold(function.body(), references);
    }

    Value get(Slot slot) {
        return inline[slot.index()];
    }

    Slot source(Slot slot) {
        return get(slot) instanceof Copy copy ? copy.value() : slot;
    }

    private void fold(List<Op> body, int[] references) {
        var pending = new ArrayDeque<Value>();
        for (var op : body) {
            switch (op) {
                case Copy copy -> consume(copy.value(), pending);
                case Unary unary -> consume(unary.input(), pending);
                case Binary binary -> {
                    // Match producers in reverse order. Emission still evaluates left to right.
                    consume(binary.right(), pending);
                    consume(binary.left(), pending);
                }
                case BranchUnless branch -> consume(branch.condition(), pending);
                case Return ret -> consume(ret.value(), pending);
                case Repeat loop -> fold(loop.body(), references);
                default -> {}
            }
            // The producer and its consumer must be the only two mentions.
            // A second definition, a saved operand or a named binding needs a local.
            if (op instanceof Value value && value.target().name() == null
                    && references[value.target().index()] == 2) {
                pending.push(value);
            } else {
                pending.clear();
            }
        }
    }

    private void consume(Slot slot, ArrayDeque<Value> pending) {
        if (!pending.isEmpty() && pending.peek().target() == slot) {
            inline[slot.index()] = pending.pop();
        }
    }

    private static void count(int[] refs, Op op) {
        switch (op) {
            case ExecutionField field -> refs[field.target().index()]++;
            case Constant c -> refs[c.target().index()]++;
            case Copy c -> {
                refs[c.target().index()]++;
                refs[c.value().index()]++;
            }
            case Unary u -> {
                refs[u.target().index()]++;
                refs[u.input().index()]++;
            }
            case Binary b -> {
                refs[b.target().index()]++;
                refs[b.left().index()]++;
                refs[b.right().index()]++;
            }
            case Coordinate c -> {
                refs[c.target().index()]++;
                c.children().forEach(slot -> refs[slot.index()]++);
            }
            case Construct c -> {
                refs[c.target().index()]++;
                c.fields().forEach(slot -> refs[slot.index()]++);
            }
            case Field f -> {
                refs[f.target().index()]++;
                refs[f.receiver().index()]++;
            }
            case LimitDispatch limit -> {
                refs[limit.target().index()]++;
                refs[limit.receiver().index()]++;
                refs[limit.limit().index()]++;
            }
            case CancelWork cancel -> {
                refs[cancel.target().index()]++;
                refs[cancel.receiver().index()]++;
            }
            case Receive r -> refs[r.target().index()]++;
            case Unwrap p -> {
                refs[p.target().index()]++;
                refs[p.value().index()]++;
            }
            case Invoke call -> {
                refs[call.target().index()]++;
                call.arguments().forEach(slot -> refs[slot.index()]++);
                call.site().saved().forEach(slot -> refs[slot.index()]++);
            }
            case Await a -> {
                refs[a.target().index()]++;
                refs[a.handle().index()]++;
                a.site().saved().forEach(slot -> refs[slot.index()]++);
            }
            case Return ret -> refs[ret.value().index()]++;
            case BranchUnless branch -> refs[branch.condition().index()]++;
            case Statement ignored -> {}
            case Label ignored -> {}
            case Jump ignored -> {}
            case Repeat ignored -> {}
        }
    }
}
