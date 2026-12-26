package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.BytecodeRootNode;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.bytecode.GenerateBytecode;
import com.oracle.truffle.api.bytecode.Operation;
import com.oracle.truffle.api.bytecode.Variadic;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.nodes.RootNode;
import com.relang.ReLang;
import com.relang.nodes.AwaitableHandle;

/** Test-only operations for the source compiler. Each call receives the current run in argument 0. */
@GenerateBytecode(languageClass = ReLang.class, enableYield = true, enableBlockScoping = false)
public abstract class DurableRoot extends RootNode implements BytecodeRootNode {
    protected DurableRoot(ReLang language, FrameDescriptor descriptor) {
        super(language, descriptor);
    }

    record Waiting(AwaitableHandle handle) {}
    record Suspension(int site, Object pending, Object[] slots) {}

    @Operation
    public static final class Save {
        @Specialization
        static Suspension run(int site, Object pending, @Variadic Object[] slots) {
            return new Suspension(site, pending, slots);
        }
    }

    @Operation
    public static final class Not {
        @Specialization
        static boolean run(boolean value) {
            return !value;
        }
    }

    @Operation
    public static final class Await {
        @Specialization
        static Object run(AwaitableHandle handle) {
            return handle.isPending() ? new Waiting(handle) : handle.getResult();
        }
    }

    @Operation
    public static final class Suspended {
        @Specialization
        static boolean run(Object result) {
            return result instanceof Waiting || result instanceof ContinuationResult;
        }
    }

    @Operation
    public static final class Invoke {
        @Specialization
        static Object run(BytecodeProgram program, String name, @Variadic(startOffset = 2) Object[] args) {
            args[0] = program;
            args[1] = 0L;
            return program.invoke(name, args);
        }
    }

    @Operation
    public static final class Binary {
        @Specialization
        static Object run(String op, long a, long b) {
            return switch (op) {
                case "+" -> a + b;
                case "-" -> a - b;
                case "*" -> a * b;
                case "<" -> a < b;
                case "<=" -> a <= b;
                case ">" -> a > b;
                case ">=" -> a >= b;
                case "==" -> a == b;
                case "!=" -> a != b;
                default -> throw new UnsupportedOperationException(op);
            };
        }
    }
}
