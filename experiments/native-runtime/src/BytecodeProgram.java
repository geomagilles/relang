package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.FrameState;
import com.relang.nodes.ResumableState;
import com.relang.nodes.ReLangBytes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** One run of the test interpreter. Only ResumableState crosses a process boundary. */
final class BytecodeProgram {
    // Negative marker distinguishes this layout from AST paths and the old single yield ordinal.
    private static final int FRAME_VERSION = -1;
    private final String moduleId;
    private final BytecodeCompiler.Program program;
    private final SnapshotHandles checkpoint = new SnapshotHandles();

    BytecodeProgram(ModuleFile module) {
        moduleId = module.id();
        program = module.program();
    }

    Object invoke(String name, Object[] args) {
        return switch (name) {
            case "bodySize" -> (long) ((ReLangBytes) args[2]).length();
            case "pending", "resolved" -> {
                var handle = new AwaitableHandle();
                if (name.equals("resolved")) handle.resolve(args[2]);
                else checkpoint.include(handle); // Outstanding even if no local refers to it.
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
        state.setSourceHash(moduleId); // The demo reuses this field for the compiled module ID.
        while (pending instanceof ContinuationResult continuation) {
            var saved = (DurableRoot.Suspension) continuation.getResult();
            var locals = new HashMap<String, Object>();
            for (int i = 0; i < saved.slots().length; i++) {
                locals.put(Integer.toString(i), saved.slots()[i]);
            }
            var frame = new FrameState(locals, List.of(FRAME_VERSION, saved.site()));
            checkpoint.includeFrame(frame); // Includes spilled operands and arguments.
            state.pushFrame(frame);
            pending = saved.pending();
        }
        var waiting = ((DurableRoot.Waiting) pending).handle();
        checkpoint.include(waiting);
        state.setAwaitedHandleId(waiting.getId());
        state.setAwaitableTable(checkpoint.finish());
        return state;
    }

    Object resume(ResumableState state, Object answer) {
        if (!moduleId.equals(state.getSourceHash())) throw new IllegalArgumentException("Incompatible module");
        var frames = validateStack(state);
        var handles = state.getAwaitableTable();
        var handle = handles == null ? null : handles.get(state.getAwaitedHandleId());
        if (handle == null || !handle.isPending()) throw new IllegalArgumentException("Expected a pending handle");
        handle.resolve(answer);
        for (var other : handles.getAll().values()) {
            if (other.isPending()) checkpoint.include(other);
        }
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
        // If a callee suspended again, its callers are still on the original stack.
        // Capture will add the newly suspended frames above these.
        for (int i = 0; i < state.getFrameCount(); i++) checkpoint.includeFrame(frames.get(i));
        return result;
    }

    // Check callers too, before a callee can run effects. Preserve the stack on rejection.
    private List<FrameState> validateStack(ResumableState state) {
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
        return frames.reversed(); // Bottom first, just like the saved stack.
    }
}
