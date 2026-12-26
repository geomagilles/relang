package com.relang.bytecode;

import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.bytecode.ContinuationRootNode;
import com.oracle.truffle.api.bytecode.Instruction;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.FrameState;
import com.relang.nodes.ResumableState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** One run of the test interpreter. Only ResumableState crosses a process boundary. */
final class BytecodeProgram {
    private final String source;
    private final Consumer<Object> effect;
    private final Map<String, DurableRoot> roots;
    private final List<ContinuationRootNode> sites = new ArrayList<>();
    private AwaitableTable handles = new AwaitableTable();

    BytecodeProgram(String source, Consumer<Object> effect) {
        this.source = source;
        this.effect = effect;
        roots = BytecodeCompiler.compile(source);
        // Truffle 25.6 exposes each yield target as an instruction constant. Assign ordinals
        // in source/function order, independent of byte offsets. Requires the same compiler.
        for (var root : roots.values()) {
            for (var instruction : root.getBytecodeNode().getInstructions()) {
                for (var arg : instruction.getArguments()) {
                    if (arg.getKind() == Instruction.Argument.Kind.CONSTANT
                            && arg.asConstant() instanceof ContinuationRootNode target) {
                        sites.add(target);
                    }
                }
            }
        }
    }

    Object invoke(String name, Object[] args) {
        return switch (name) {
            case "effect" -> {
                effect.accept(args[1]);
                yield args[1];
            }
            case "pending", "resolved" -> {
                var handle = new AwaitableHandle();
                if (name.equals("resolved")) handle.resolve(args[1]);
                handles.register(handle);
                yield handle;
            }
            default -> roots.get(name).getCallTarget().call(args);
        };
    }

    Object start() {
        return roots.get("<entry>").getCallTarget().call(this);
    }

    // On a second suspension, keep any callers that have not yet resumed.
    ResumableState capture(Object pending, ResumableState state) {
        state.setSourceHash(ResumableState.computeSourceHash(source));
        state.setAwaitableTable(handles);
        while (pending instanceof ContinuationResult continuation) {
            var target = continuation.getContinuationRootNode();
            int site = sites.indexOf(target);
            if (site < 0) throw new IllegalStateException("Unregistered yield target");
            var location = target.getLocation();
            var node = location.getBytecodeNode();
            int index = location.getBytecodeIndex();
            var names = node.getLocalNames(index);
            var values = node.getLocalValues(index, continuation.getFrame());
            var locals = new HashMap<String, Object>();
            pending = continuation.getResult();
            for (int i = 0; i < names.length; i++) {
                // The yield's destination is overwritten by the resume value.
                if (values[i] != null && values[i] != pending) locals.put((String) names[i], values[i]);
            }
            state.pushFrame(new FrameState(locals, List.of(site)));
        }
        state.setAwaitedHandleId(((DurableRoot.Waiting) pending).handle().getId());
        return state;
    }

    Object resume(ResumableState state, long answer) {
        state.verifySourceHash(source);
        handles = state.getAwaitableTable();
        var handle = handles.get(state.getAwaitedHandleId());
        handle.resolve(answer);
        var result = handle.getResult();
        while (!state.isEmpty() && !(result instanceof ContinuationResult)) {
            var saved = state.popFrame();
            var target = sites.get(saved.popPathIndex());
            var root = (DurableRoot) target.getSourceRootNode();
            var frame = Truffle.getRuntime().createMaterializedFrame(new Object[]{this}, root.getFrameDescriptor());
            var location = target.getLocation();
            var node = location.getBytecodeNode();
            int index = location.getBytecodeIndex();
            var names = node.getLocalNames(index);
            for (int i = 0; i < names.length; i++) {
                if (saved.getLocals().containsKey(names[i])) {
                    node.setLocalValue(index, frame, i, saved.getLocals().get(names[i]));
                }
            }
            result = target.getCallTarget().call(frame, result);
        }
        return result;
    }
}
