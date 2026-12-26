package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeRootNode;
import com.oracle.truffle.api.bytecode.GenerateBytecode;
import com.oracle.truffle.api.bytecode.Operation;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.nodes.RootNode;
import com.relang.ReLang;
import com.relang.nodes.AwaitableHandle;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

@GenerateBytecode(languageClass = ReLang.class, enableYield = true)
public abstract class DurableRoot extends RootNode implements BytecodeRootNode {
    protected DurableRoot(ReLang language, FrameDescriptor descriptor) {
        super(language, descriptor);
    }

    // One suspension site per function. These IDs belong to the program, not Truffle.
    enum Site {
        PAYMENT(30, null), ORDER(20, PAYMENT), MAIN(10, ORDER);

        final int id;
        final Site child;

        Site(int id, Site child) {
            this.id = id;
            this.child = child;
        }
    }

    record Suspension(Site site, Object pending) {}

    // Arguments: effects file, input (or restored local), restoring flag.
    static DurableRoot compile(Site site) {
        return DurableRootGen.create(null, BytecodeConfig.DEFAULT, b -> {
            b.beginRoot();
            var saved = b.createLocal("saved", null);
            b.beginStoreLocal(saved);
            b.beginConditional();
            b.emitLoadArgument(2);
            b.emitLoadArgument(1);
            b.beginBefore();
            b.emitLoadArgument(0);
            b.emitLoadConstant(site);
            b.emitLoadArgument(1);
            b.endBefore();
            b.endConditional();
            b.endStoreLocal();

            // Yield with no live operands below the yielded value. Reload saved after resume.
            b.beginReturn();
            b.beginAfter();
            b.beginYield();
            b.beginConditional();
            b.emitLoadArgument(2);
            b.emitLoadConstant("restored");
            b.beginCallOrAwait();
            b.emitLoadArgument(0);
            b.emitLoadConstant(site);
            b.emitLoadLocal(saved);
            b.endCallOrAwait();
            b.endConditional();
            b.endYield();
            b.emitLoadLocal(saved);
            b.emitLoadArgument(0);
            b.emitLoadConstant(site);
            b.endAfter();
            b.endReturn();
            b.endRoot();
        }).getNode(0);
    }

    @Operation
    public static final class Before {
        @Specialization
        static long run(Path log, Site site, long input) {
            append(log, "before " + site);
            return input + site.id;
        }
    }

    @Operation
    public static final class CallOrAwait {
        @Specialization
        static Suspension run(Path log, Site site, long saved) {
            var pending = site.child == null ? new AwaitableHandle()
                    : compile(site.child).getCallTarget().call(log, saved, false);
            return new Suspension(site, pending);
        }
    }

    @Operation
    public static final class After {
        @Specialization
        static long run(long resumed, long saved, Path log, Site site) {
            long result = resumed * 2 + saved;
            append(log, "after " + site + " " + result);
            return result;
        }
    }

    private static void append(Path log, String event) {
        try {
            Files.writeString(log, event + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
