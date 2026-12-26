package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.FrameState;
import com.relang.nodes.ResumableState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** One run of the test interpreter. Only ResumableState crosses a process boundary. */
final class BytecodeProgram {
    // Negative marker distinguishes this layout from AST paths and the old single yield ordinal.
    private static final int FRAME_VERSION = -1;
    private final String source;
    private final Consumer<Object> effect;
    private final BytecodeCompiler.Program program;
    private AwaitableTable handles = new AwaitableTable();

    BytecodeProgram(String source, Consumer<Object> effect) {
        this.source = source;
        this.effect = effect;
        program = BytecodeCompiler.compile(source);
    }

    Object invoke(String name, Object[] args) {
        return switch (name) {
            case "effect" -> {
                effect.accept(args[2]);
                yield args[2];
            }
            case "pending", "resolved" -> {
                var handle = new AwaitableHandle();
                if (name.equals("resolved")) handle.resolve(args[2]);
                handles.register(handle);
                yield handle;
            }
            default -> program.roots().get(name).getCallTarget().call(args);
        };
    }

    Object start() {
        return program.roots().get(BytecodeCompiler.ENTRY).getCallTarget().call(this, 0L);
    }

    // On a second suspension, keep any callers that have not yet resumed.
    ResumableState capture(Object pending, ResumableState state) {
        state.setSourceHash(ResumableState.computeSourceHash(source));
        state.setAwaitableTable(handles);
        while (pending instanceof ContinuationResult continuation) {
            var saved = (DurableRoot.Suspension) continuation.getResult();
            var locals = new HashMap<String, Object>();
            for (int i = 0; i < saved.slots().length; i++) {
                locals.put(Integer.toString(i), saved.slots()[i]);
            }
            state.pushFrame(new FrameState(locals, List.of(FRAME_VERSION, saved.site())));
            pending = saved.pending();
        }
        state.setAwaitedHandleId(((DurableRoot.Waiting) pending).handle().getId());
        return state;
    }

    Object resume(ResumableState state, long answer) {
        if (state.getSourceHash() == null) throw new IllegalArgumentException("Missing source hash");
        state.verifySourceHash(source);
        validateStack(state);
        handles = state.getAwaitableTable();
        var handle = handles == null ? null : handles.get(state.getAwaitedHandleId());
        if (handle == null || !handle.isPending()) throw new IllegalArgumentException("Expected a pending handle");
        handle.resolve(answer);
        var result = handle.getResult();
        while (!state.isEmpty() && !(result instanceof ContinuationResult)) {
            var saved = state.popFrame();
            int site = saved.popPathIndex();
            var point = program.points().get(site);
            // The generated resume label consumes the slots followed by the returned value.
            var args = new Object[point.slotCount() + 3];
            args[0] = this;
            args[1] = (long) site;
            for (int i = 0; i < point.slotCount(); i++) args[i + 2] = saved.getLocals().get(Integer.toString(i));
            args[args.length - 1] = result;
            result = program.roots().get(point.function()).getCallTarget().call(args);
        }
        return result;
    }

    // Check callers too, before a callee can run effects. Preserve the stack on rejection.
    private void validateStack(ResumableState state) {
        var frames = new ArrayList<FrameState>();
        String callee = null;
        try {
            while (!state.isEmpty()) {
                var frame = state.popFrame();
                frames.add(frame);
                var path = frame.getExecutionPath();
                if (path.size() != 2 || path.getFirst() != FRAME_VERSION) {
                    throw new IllegalArgumentException("Incompatible checkpoint layout");
                }
                var point = program.points().get(path.getLast());
                if (point == null || !Objects.equals(point.callee(), callee)) {
                    throw new IllegalArgumentException("Invalid resume point for suspended call");
                }
                callee = point.function();
                if (point.slotCount() != frame.getLocals().size()) throw new IllegalArgumentException("Invalid slot count");
                for (int i = 0; i < point.slotCount(); i++) {
                    if (frame.getLocals().get(Integer.toString(i)) == null) {
                        throw new IllegalArgumentException("Missing saved slot " + i);
                    }
                }
            }
            if (!BytecodeCompiler.ENTRY.equals(callee)) throw new IllegalArgumentException("Missing entry frame");
        } finally {
            frames.reversed().forEach(state::pushFrame);
        }
    }
}
