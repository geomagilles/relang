package com.relang.bytecode;

import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.RootNode;
import com.relang.ReLang;
import com.relang.ReLangContext;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.FrameState;
import com.relang.nodes.ReLangUnit;
import com.relang.nodes.ResumableState;
import com.relang.nodes.SuspendedResult;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangType;

import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** One execution. Only the compiled roots and resume metadata are shared across evaluations. */
public final class BytecodeProgram {
    // Negative marker distinguishes this layout from AST paths and the old single yield ordinal.
    private static final int FRAME_VERSION = -1;
    private final String source;
    private final BytecodeCompiler.Program program;
    private final AwaitableTable handles;

    BytecodeProgram(String source, BytecodeCompiler.Program program, AwaitableTable handles) {
        this.source = source;
        this.program = program;
        this.handles = handles;
    }

    public static RootCallTarget compile(ReLang language, CheckedSource checked) {
        var program = BytecodeCompiler.compile(language, BytecodeLowering.lower(checked));
        var source = checked.source().getCharacters().toString();
        return new RootNode(language) {
            @Override
            public Object execute(VirtualFrame frame) {
                var context = ReLangContext.get(this);
                var state = context.getResumptionState();
                var run = new BytecodeProgram(source, program,
                        state == null ? new AwaitableTable() : state.getAwaitableTable());
                var result = state == null ? run.start() : run.resume(state);
                if (result instanceof ContinuationResult) {
                    result = run.capture(result, state == null ? new ResumableState() : state);
                }
                if (result instanceof ResumableState suspended) {
                    return context.getEnv().asGuestValue(new SuspendedResult(suspended));
                }
                return result;
            }
        }.getCallTarget();
    }

    Object invoke(String name, Object[] args) {
        return switch (name) {
            case "pending" -> handles.pending();
            case "resolved" -> handles.resolved(args[2]);
            default -> program.roots().get(name).call(args);
        };
    }

    Object start() {
        return program.roots().get(BytecodePlan.ENTRY).call(this, 0L);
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

    Object resume(ResumableState state) {
        if (state.getSourceHash() == null) throw new IllegalArgumentException("Missing source hash");
        state.verifySourceHash(source);
        validateStack(state);
        var handle = handles == null ? null : handles.get(state.getAwaitedHandleId());
        if (handle == null) throw new IllegalArgumentException("Missing awaited handle");
        if (handle.isPending()) return state;
        if (!handle.isResolved() || !(handle.getResult() instanceof Long)) {
            throw new IllegalArgumentException("Bytecode resume requires a resolved Int handle");
        }
        var result = handle.getResult();
        while (!state.isEmpty() && !(result instanceof ContinuationResult)) {
            var saved = state.popFrame();
            int site = saved.popPathIndex();
            var point = program.points().get(site);
            // The generated resume label consumes the slots followed by the returned value.
            var args = new Object[point.site().saved().size() + 3];
            args[0] = this;
            args[1] = (long) site;
            for (int i = 0; i < args.length - 3; i++) args[i + 2] = saved.getLocals().get(Integer.toString(i));
            args[args.length - 1] = result;
            result = program.roots().get(point.function()).call(args);
        }
        return result;
    }

    // Check callers too, before a callee can run effects. Preserve the stack on rejection.
    private void validateStack(ResumableState state) {
        String callee = null;
        for (var frame : state.framesInnermostFirst()) {
            var path = frame.getExecutionPath();
            if (path.size() != 2 || path.getFirst() != FRAME_VERSION) {
                throw new IllegalArgumentException("Incompatible checkpoint layout");
            }
            var point = program.points().get(path.getLast());
            if (point == null || !Objects.equals(point.callee(), callee)) {
                throw new IllegalArgumentException("Invalid resume point for suspended call");
            }
            callee = point.function();
            validateSlots(point.site(), frame);
        }
        if (!BytecodePlan.ENTRY.equals(callee)) throw new IllegalArgumentException("Missing entry frame");
    }

    private void validateSlots(BytecodePlan.Site site, FrameState frame) {
        var slots = site.saved();
        if (slots.size() != frame.getLocals().size()) throw new IllegalArgumentException("Invalid slot count");
        for (int i = 0; i < slots.size(); i++) {
            var value = frame.getLocals().get(Integer.toString(i));
            var type = slots.get(i).type();
            boolean valid = switch (type) {
                case ReLangType.IntType ignored -> value instanceof Long;
                case ReLangType.BoolType ignored -> value instanceof Boolean;
                case ReLangType.UnitType ignored -> value instanceof ReLangUnit;
                case ReLangType.AwaitableType ignored -> value instanceof AwaitableHandle handle
                        && handles != null && handles.get(handle.getId()) == handle;
                case ReLangType.UnknownType ignored -> value != null;
                default -> false;
            };
            if (!valid) {
                throw new IllegalArgumentException("Invalid saved slot " + i + " at line "
                        + site.span().startLine() + ", expected " + type.displayName());
            }
        }
    }
}
