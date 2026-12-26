package com.relang.bytecode;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.RootNode;
import com.relang.ReLang;
import com.relang.ReLangContext;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.FrameState;
import com.relang.nodes.ReLangBytes;
import com.relang.nodes.ReLangDuration;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangJson;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.ReLangTimestamp;
import com.relang.nodes.ReLangTypeError;
import com.relang.nodes.ReLangUnit;
import com.relang.nodes.ResumableState;
import com.relang.nodes.RuntimeDiagnostics;
import com.relang.nodes.SuspendedResult;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangType;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** One execution. Only the compiled roots and resume metadata are shared across evaluations. */
public final class BytecodeProgram {
    // Version 2 uses named bindings and module-wide site IDs, including manual checkpoints.
    static final int FRAME_VERSION = -2;
    private final ArrayDeque<ContinuationResult> callers = new ArrayDeque<>();
    private String bindings = ResumableState.DEFAULT_BINDINGS;
    private final String sourceHash;
    private final BytecodeCompiler.Program program;
    private final AwaitableTable handles;
    private int maxDepth = ReLang.MAX_CONTINUATION_DEPTH.getDefaultValue();
    private int restoredCallers;
    private int debugDepth;

    BytecodeProgram(String source, BytecodeCompiler.Program program, AwaitableTable handles) {
        this(program, ResumableState.computeSourceHash(source), handles);
    }

    private BytecodeProgram(BytecodeCompiler.Program program, String sourceHash, AwaitableTable handles) {
        this.sourceHash = sourceHash;
        this.program = program;
        this.handles = handles == null ? new AwaitableTable() : handles;
    }

    public static RootCallTarget compile(ReLang language, CheckedSource checked) {
        var program = BytecodeCompiler.compile(language, BytecodeLowering.lower(checked));
        var source = checked.source().getCharacters().toString();
        var sourceHash = ResumableState.computeSourceHash(source);
        return new RootNode(language) {
            // This driver only transfers control between guest roots. It has no
            // source location a debugger can step to when a root yields.
            @Override public boolean isInternal() { return true; }

            @Override
            public Object execute(VirtualFrame frame) {
                return drive();
            }

            // Keep checkpoint I/O and host bindings outside the compiled guest roots.
            @TruffleBoundary
            private Object drive() {
                var context = ReLangContext.get(this);
                var state = context.getResumptionState();
                context.begin(state);
                var run = new BytecodeProgram(program, sourceHash, context.getAwaitableTable());
                run.maxDepth = context.getEnv().getOptions().get(ReLang.MAX_CONTINUATION_DEPTH);
                run.bindings = context.bindings();
                var result = state == null ? run.start() : run.resume(state);
                if (result instanceof ContinuationResult) {
                    result = run.capture(result, state == null ? new ResumableState() : state);
                }
                if (result instanceof ResumableState suspended) {
                    return context.getEnv().asGuestValue(new SuspendedResult(suspended));
                }
                return context.finish(result);
            }
        }.getCallTarget();
    }

    AwaitableTable handles() { return handles; }

    @TruffleBoundary
    Object invoke(String name, Object[] args) {
        return switch (name) {
            case "timer" -> handles.timer(args[2]);
            case "request" -> handles.request((String) args[2], args[3], (long) args[4], (ReLangDuration) args[5]);
            case "pending" -> handles.pending();
            case "resolved" -> handles.resolved(args[2]);
            case "now" -> new ReLangTimestamp(handles.now());
            case "json" -> new ReLangJson(args[2].toString());
            case "Failure" -> new ReLangFailure(args[2].toString());
            default -> invokeResumable(name, args);
        };
    }

    private Object invokeResumable(String name, Object[] args) {
        // A yield looks like a return to the Truffle debugger. Keep an instrumented
        // caller on the stack until the callee actually suspends, so an ordinary
        // step-over skips its body. Deep recursion still uses the heap driver.
        if (restoredCallers + callers.size() + debugDepth < maxDepth && debugDepth < 16
                && program.roots().get(BytecodePlan.ENTRY).getRootNode() instanceof DurableRoot entry
                && entry.getBytecodeNode().getTagTree() != null) {
            debugDepth++;
            try {
                return callDirect(name, args);
            } finally {
                debugDepth--;
            }
        }
        return new DurableRoot.Call(name, args);
    }

    Object callDirect(String name, Object[] args) {
        return program.roots().get(name).call(args);
    }

    Object start() {
        return run(program.roots().get(BytecodePlan.ENTRY).call(this, 0L));
    }

    // Both paths retain one heap continuation per suspended guest activation.
    Object run(Object result) {
        while (true) {
            if (result instanceof ContinuationResult continuation) {
                var saved = (DurableRoot.Suspension) continuation.getResult();
                if (saved.pending() instanceof DurableRoot.Call call) {
                    pushCaller(continuation, saved.site());
                    result = callDirect(call.function(), call.arguments());
                } else if (saved.pending() instanceof ContinuationResult nested) {
                    pushCaller(continuation, saved.site());
                    result = nested;
                } else return continuation;
            } else if (!callers.isEmpty()) {
                result = callers.removeLast().continueWith(result);
            } else {
                return result;
            }
        }
    }

    private void pushCaller(ContinuationResult continuation, int site) {
        if (restoredCallers + callers.size() >= maxDepth) {
            throw depthExceeded(program.points().get(site).site());
        }
        callers.addLast(continuation);
    }

    private ReLangTypeError depthExceeded(BytecodePlan.Site site) {
        return ReLangTypeError.at(site.location(), new RuntimeDiagnostics.Spec(DiagnosticCodes.RUNTIME_GENERIC,
                "Maximum continuation depth of " + maxDepth + " exceeded.",
                "Check for unbounded recursion or raise relang.MaxContinuationDepth."));
    }

    // Any durable callers that have not resumed yet remain below the live stack.
    ResumableState capture(Object pending, ResumableState state) {
        for (var caller : callers) saveFrame(caller, state);
        callers.clear();
        var reason = saveFrame((ContinuationResult) pending, state);
        state.automatic(reason == DurableRoot.Manual.COMMIT);
        state.setAwaitedHandleId(reason instanceof DurableRoot.Waiting wait ? wait.handle().getId() : null);
        state.capture(sourceHash, bindings, state.header(), handles, null);
        return state;
    }

    private Object saveFrame(ContinuationResult continuation, ResumableState state) {
        var saved = (DurableRoot.Suspension) continuation.getResult();
        var site = program.points().get(saved.site()).site();
        var slots = site.saved();
        var locals = new HashMap<String, Object>();
        for (int i = 0; i < slots.size(); i++) locals.put(slots.get(i).key(), saved.slots()[i]);
        var frame = new FrameState(locals, List.of(FRAME_VERSION, saved.site()));
        validateSlots(site, frame);
        state.pushFrame(frame);
        return saved.pending();
    }

    Object resume(ResumableState state) {
        if (state.getSourceHash() == null) throw new IllegalArgumentException("Missing source hash");
        state.verifyModule(sourceHash, bindings);
        validateStack(state);
        state.validate();
        if (state.closed()) throw new IllegalArgumentException("Execution already closed");
        if (handles.blocked()) return state;
        Object result = ReLangUnit.SINGLETON;
        if (state.getAwaitedHandleId() != null) {
            var handle = handles.get(state.getAwaitedHandleId());
            if (handle == null) throw new IllegalArgumentException("Missing awaited handle");
            if (handle.isPending()) return state;
            result = handle.observe();
            if (result == null) throw new IllegalArgumentException("Missing await result");
        }
        while (!state.isEmpty() && !(result instanceof ContinuationResult)) {
            var saved = state.popFrame();
            restoredCallers = state.getFrameCount();
            int site = saved.getExecutionPath().getLast();
            var point = program.points().get(site);
            var slots = point.site().saved();
            var args = new Object[slots.size() + 3];
            args[0] = this;
            args[1] = (long) site;
            for (int i = 0; i < slots.size(); i++) args[i + 2] = saved.getLocals().get(slots.get(i).key());
            args[args.length - 1] = result;
            result = run(program.roots().get(point.function()).call(args));
        }
        return result;
    }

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
            if (callee == null && point.checkpoint() != (state.getAwaitedHandleId() == null)) {
                throw new IllegalArgumentException("Suspension reason does not match resume point");
            }
            if (callee != null && state.getFrameCount() - 1 > maxDepth) throw depthExceeded(point.site());
            callee = point.function();
            validateSlots(point.site(), frame);
        }
        if (!BytecodePlan.ENTRY.equals(callee)) throw new IllegalArgumentException("Missing entry frame");
    }

    private void validateSlots(BytecodePlan.Site site, FrameState frame) {
        var slots = site.saved();
        if (slots.size() != frame.getLocals().size()) throw new IllegalArgumentException("Invalid slot count");
        for (var slot : slots) {
            if (!accepts(slot.type(), frame.getLocals().get(slot.key()))) {
                throw new IllegalArgumentException("Invalid saved slot " + slot.key() + " at line "
                        + site.location().getStartLine() + ", expected " + slot.type().displayName());
            }
        }
    }

    private boolean accepts(ReLangType type, Object value) {
        if (value == null) return false;
        // ReLang permits none in any binding, and Int values widen to Float without conversion.
        if (value instanceof ReLangNone) return true;
        return switch (type) {
            case ReLangType.IntType ignored -> value instanceof Long;
            case ReLangType.FloatType ignored -> value instanceof Double || value instanceof Long;
            case ReLangType.BoolType ignored -> value instanceof Boolean;
            case ReLangType.StringType ignored -> value instanceof String;
            case ReLangType.UnitType ignored -> value instanceof ReLangUnit;
            case ReLangType.NoneType ignored -> false;
            case ReLangType.BytesType ignored -> value instanceof ReLangBytes;
            case ReLangType.DurationType ignored -> value instanceof ReLangDuration;
            case ReLangType.TimestampType ignored -> value instanceof ReLangTimestamp;
            case ReLangType.JsonType ignored -> value instanceof ReLangJson;
            case ReLangType.FailureType ignored -> value instanceof ReLangFailure;
            case ReLangType.AwaitableType ignored -> value instanceof AwaitableHandle handle
                    && handles.get(handle.getId()) == handle;
            case ReLangType.UserType ignored -> value instanceof ReLangRecord;
            case ReLangType.ListType list -> value instanceof com.relang.nodes.ReLangList input
                    && input.elements().stream().allMatch(item -> accepts(list.element(), item));
            case ReLangType.ProductType product -> value instanceof ReLangProduct p && acceptsProduct(product, p);
            case ReLangType.OptionalType optional -> accepts(optional.inner(), value);
            case ReLangType.UnionType union -> union.alternatives().stream().anyMatch(t -> accepts(t, value));
            case ReLangType.UnknownType ignored -> true;
        };
    }

    private boolean acceptsProduct(ReLangType.ProductType type, ReLangProduct value) {
        var components = type.components();
        if (value.size() < components.size()) return false;
        // An await of unknown type may yield a product. The & operator flattens it at runtime.
        if (value.size() > components.size()) {
            return components.stream().anyMatch(ReLangType.UnknownType.class::isInstance);
        }
        for (int i = 0; i < components.size(); i++) {
            if (!accepts(components.get(i), value.get(i))) return false;
        }
        return true;
    }
}
