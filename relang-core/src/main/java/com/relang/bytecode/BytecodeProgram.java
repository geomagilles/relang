package com.relang.bytecode;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.ReLang;
import com.relang.ReLangContext;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.FrameState;
import com.relang.nodes.GuestPanic;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.NumericRequirements;
import com.relang.nodes.PaymentBinding;
import com.relang.nodes.ActionBinding;
import com.relang.nodes.ReLangBytes;
import com.relang.nodes.ReLangDuration;
import com.relang.nodes.ReLangJson;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.ReLangList;
import com.relang.nodes.StateValueCodec;
import com.relang.nodes.SpawnSupport;
import com.relang.nodes.ValueTypeCheck;
import com.relang.nodes.ReLangTimestamp;
import com.relang.nodes.ReLangTypeError;
import com.relang.nodes.ResumableState;
import com.relang.nodes.RuntimeDiagnostics;
import com.relang.nodes.SuspendedResult;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangDiagnosticTruffleException;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Objects;

/** One execution. Only the compiled roots and resume metadata are shared across evaluations. */
public final class BytecodeProgram {
    // Version 2 uses named bindings and module-wide site IDs.
    static final int FRAME_VERSION = -2;
    private final ArrayDeque<ContinuationResult> callers = new ArrayDeque<>();
    private String bindings = ResumableState.DEFAULT_BINDINGS;
    private final String sourceHash;
    private final BytecodeCompiler.Program program;
    private final AwaitableTable handles;
    private final StepProgram.Actions actions;
    private int maxDepth = ReLang.MAX_CONTINUATION_DEPTH.getDefaultValue();
    private int restoredCallers;
    private int debugDepth;
    private Map<String, SpawnContract> children = Map.of();
    private String entry = BytecodePlan.ENTRY;

    BytecodeProgram(String source, BytecodeCompiler.Program program, AwaitableTable handles) {
        this(program, ResumableState.computeSourceHash(source), handles);
    }

    private BytecodeProgram(BytecodeCompiler.Program program, String sourceHash, AwaitableTable handles) {
        this.actions = null;
        this.sourceHash = sourceHash;
        this.program = program;
        this.handles = handles == null ? new AwaitableTable() : handles;
    }

    BytecodeProgram(ModuleFile module, StepProgram.Actions actions) {
        this(module, actions, null);
    }

    BytecodeProgram(ModuleFile module, StepProgram.Actions actions, String child) {
        this.actions = actions;
        this.sourceHash = null; // StepState pins the compiled module by digest.
        this.program = module.program();
        this.children = module.children();
        if (child != null) entry = child;
        else if (module.entry() != null) entry = module.entry().function();
        this.handles = actions.handles;
    }

    public static RootCallTarget compile(ReLang language, CheckedSource checked, NumericRequirements requirements) {
        return compile(language, BytecodeLowering.lower(checked), SpawnContract.forSource(checked), BytecodePlan.ENTRY, List.of(), null,
                checked.source().getCharacters().toString(), requirements);
    }

    public static RootCallTarget compile(ReLang language, ModuleLaunch.Prepared launch, String source,
                                         NumericRequirements requirements) {
        return compile(language, BytecodeLowering.lower(launch.checked(), launch.bundle()),
                SpawnContract.forSource(launch.checked()), launch.function(), launch.arguments(), launch.argumentsJson(), source, requirements);
    }

    private static RootCallTarget compile(ReLang language, BytecodePlan plan, Map<String, SpawnContract> children, String entry,
                                          List<Object> arguments, String argumentsJson, String source,
                                          NumericRequirements requirements) {
        var admitted = IntegerLimits.current();
        var program = BytecodeCompiler.compile(language, plan);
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
                // Context.eval can reuse a parsed Source under a different host profile.
                if (!admitted.equals(IntegerLimits.current())) {
                    try {
                        // Recheck the original spelling, which bound values no longer preserve.
                        if (argumentsJson != null) ModuleLaunch.arguments(argumentsJson);
                        requirements.validate(IntegerLimits.current());
                    } catch (IntegerLimits.Breach breach) {
                        throw new ReLangDiagnosticTruffleException(breach.getMessage(), null);
                    }
                }
                var state = context.getResumptionState();
                context.begin(state);
                var run = new BytecodeProgram(program, sourceHash, context.getAwaitableTable());
                run.maxDepth = context.getEnv().getOptions().get(ReLang.MAX_CONTINUATION_DEPTH);
                run.bindings = context.bindings();
                run.entry = entry;
                run.children = children;
                Object result;
                try {
                    var inputs = arguments;
                    if (state != null && state.header().hasParentExecutionId()) {
                        var header = state.header();
                        run.entry = header.getChildFunction();
                        var contract = children.get(run.entry);
                        if (contract == null) throw new IllegalArgumentException("Unknown child entry");
                        inputs = contract.bind(header.getChildArgumentsList().stream()
                                .map(value -> StateValueCodec.fromProto(value, null)).toList());
                        run.handles.parentId(header.getParentExecutionId());
                    }
                    result = state == null ? run.start(inputs) : run.resume(state, inputs);
                } catch (IntegerLimits.Breach breach) {
                    context.breach(breach);
                    throw new ReLangDiagnosticTruffleException(breach.getMessage(), null);
                } catch (PaymentBinding.InvalidPolicy policy) {
                    context.invalidPolicy(policy);
                    throw new ReLangDiagnosticTruffleException(policy.getMessage(), null);
                } catch (GuestPanic panic) {
                    context.panic(BytecodePlan.ENTRY.equals(run.entry) ? panic.forScript() : panic);
                    throw panic;
                }
                if (run.handles.managed() && !(result instanceof ContinuationResult)) checkWorkerDepth(result, 1);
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
    Object invoke(String name, SourceSection location, Object[] args) {
        if (name.startsWith("$checkSpawn:")) {
            var target = name.substring("$checkSpawn:".length());
            boolean safe = children.get(target).deadlineSafe();
            if (actions == null) SpawnSupport.timeout(target, safe, handles.now());
            else actions.childTimeout(target, safe);
            return true;
        }
        if (name.startsWith("$spawn:")) {
            var target = name.substring("$spawn:".length());
            var inputs = new ReLangList(java.util.Arrays.asList(args).subList(2, args.length));
            boolean safe = children.get(target).deadlineSafe();
            if (actions != null) return actions.spawn(target, inputs, safe);
            checkWorkerDepth(inputs, 4);
            return handles.spawn(target, inputs, SpawnSupport.timeout(target, safe, handles.now()));
        }
        if (name.equals("boundAction")) {
            var action = (String) args[2];
            var argument = args[3];
            var deadline = args.length == 5 ? (ReLangDuration) args[4] : null;
            if (actions != null) return actions.boundAction(action, argument, deadline);
            checkWorkerDepth(argument, 4);
            return ActionBinding.create(handles, action, argument, deadline);
        }
        if (actions != null) {
            if (name.equals("dispatch")) return actions.dispatch((String) args[2], args[3]);
            if (name.equals("bodySize")) return com.relang.nodes.IntegerLimits.check((long) ((ReLangBytes) args[2]).length(), location);
        }
        return switch (name) {
            case "timer" -> handles.timer(args[2], location);
            case "request" -> {
                // In ResumableStateProto the argument sits under a map entry, handle and operation.
                // Bound the walk before recursive validation, and reject before creating an intent.
                checkWorkerDepth(args[3], 4);
                if (!new ValueTypeCheck(program.declarations(), false).transferableValue(args[3])) {
                    throw ReLangTypeError.at(location, new RuntimeDiagnostics.Spec(DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                            "Request argument is not transferable.", "Pass data instead of a handle or a function."));
                }
                yield handles.request((String) args[2], args[3], args[4], (ReLangDuration) args[5], location);
            }
            case "random" -> handles.draw();
            case "now" -> new ReLangTimestamp(handles.now());
            case "json" -> new ReLangJson(args[2].toString());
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
        return start(List.of());
    }

    Object start(List<Object> arguments) {
        var frame = new Object[arguments.size() + 2];
        frame[0] = this;
        frame[1] = 0L;
        for (int i = 0; i < arguments.size(); i++) frame[i + 2] = arguments.get(i);
        return run(program.roots().get(entry).call(frame));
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
        state.setAwaitedHandleId(((DurableRoot.Waiting) reason).handle().getId());
        // StepState carries the module identity and StepProgram saves only reachable handles.
        if (actions == null) state.capture(sourceHash, bindings, state.header(), handles, null);
        return state;
    }

    private static void checkWorkerDepth(Object value, int depth) {
        try {
            SnapshotHandles.checkDepth(value, depth);
        } catch (StepException limit) {
            // Route this through the worker's guest-error path so verified receipts
            // survive and speculative commands never reach the journal.
            throw new ReLangDiagnosticTruffleException(limit.getMessage(), null);
        }
    }

    private Object saveFrame(ContinuationResult continuation, ResumableState state) {
        var saved = (DurableRoot.Suspension) continuation.getResult();
        var site = program.points().get(saved.site()).site();
        var slots = site.saved();
        var locals = new HashMap<String, Object>();
        for (int i = 0; i < slots.size(); i++) {
            var value = saved.slots()[i];
            // FrameState validates the object graph recursively before encoding it.
            if (actions != null) SnapshotHandles.checkDepth(value, 5);
            else checkWorkerDepth(value, 3); // frame, locals map entry, value
            locals.put(slots.get(i).key(), value);
        }
        var frame = new FrameState(locals, List.of(FRAME_VERSION, saved.site()));
        validateSlots(site, frame);
        state.pushFrame(frame);
        return saved.pending();
    }

    Object resume(ResumableState state) {
        return resume(state, List.of());
    }

    private Object resume(ResumableState state, List<Object> arguments) {
        if (actions == null) {
            if (state.getSourceHash() == null) throw new IllegalArgumentException("Missing source hash");
            state.verifyModule(sourceHash, bindings);
            if (!state.starting()) validateStack(state);
            state.validate();
            if (state.hostBlocked()) return state;
            // A durable start has no frames. Its checked arguments are pinned by the source envelope.
            if (state.starting()) return start(arguments);
        }
        if (state.closed()) throw new IllegalArgumentException("Execution already closed");
        if (handles.blocked()) return state;
        var handle = handles.get(state.getAwaitedHandleId());
        if (handle == null) throw new IllegalArgumentException("Missing awaited handle");
        if (handle.isPending()) return state;
        Object result = handle.observe();
        if (result == null) throw new IllegalArgumentException("Missing await result");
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

    void validateStack(ResumableState state) {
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
            if (callee == null && state.getAwaitedHandleId() == null) {
                throw new IllegalArgumentException("Suspension reason does not match resume point");
            }
            // A wait must return the operation that actually woke this frame.
            var selection = frame.getLocals().get(BytecodePlan.SELECTION);
            if (selection != null && (!(selection instanceof AwaitableHandle handle)
                    || !handle.getId().equals(state.getAwaitedHandleId()))) {
                throw new IllegalArgumentException("Selection does not match awaited handle");
            }
            frame.validatePositions(state.getAwaitedHandleId());
            if (callee != null && state.getFrameCount() - 1 > maxDepth) throw depthExceeded(point.site());
            callee = point.function();
            validateSlots(point.site(), frame);
        }
        if (!entry.equals(callee)) throw new IllegalArgumentException("Missing entry frame");
    }

    private void validateSlots(BytecodePlan.Site site, FrameState frame) {
        var types = new ValueTypeCheck(program.declarations(), true, true);
        var slots = site.saved();
        if (slots.size() != frame.getLocals().size()) throw new IllegalArgumentException("Invalid slot count");
        for (int i = 0; i < slots.size(); i++) {
            var slot = slots.get(i);
            var value = frame.getLocals().get(slot.key());
            if (slot.key().startsWith(BytecodePlan.MAP_PREFIX) || slot.key().startsWith(BytecodePlan.SORT_KEYS)) {
                validateCompletedPrefix(slots, i, frame.getLocals());
            }
            if (slot.key().startsWith(BytecodePlan.PREDICATE_CURSOR)) validatePredicateProgress(slots, i, frame.getLocals());
            // A missing parameter holds a sentinel while its own or an earlier default is suspended.
            boolean omitted = value == ReLangNone.SINGLETON
                    && Boolean.TRUE.equals(frame.getLocals().get("$omitted" + slot.index()));
            if (!handles.canPersist(value) || !omitted && !types.accepts(slot.type(), value)) {
                throw new IllegalArgumentException("Invalid saved slot " + slot.key() + " at line "
                        + site.location().getStartLine());
            }
        }
    }

    private static void validateCompletedPrefix(List<BytecodePlan.Slot> slots, int start, Map<String, Object> locals) {
        // Consult the module's ordered operands, never the serialized map's iteration order.
        if (start + 3 >= slots.size()
                || !(locals.get(slots.get(start).key()) instanceof ReLangList prefix)
                || !(locals.get(slots.get(start + 1).key()) instanceof ReLangList input)
                || !(locals.get(slots.get(start + 2).key()) instanceof Long cursor)
                || !(locals.get(slots.get(start + 3).key()) instanceof Long size)
                || size != input.elements().size() || cursor != prefix.elements().size() || cursor >= size) {
            throw new IllegalArgumentException("Invalid traversal prefix");
        }
    }

    private static void validatePredicateProgress(List<BytecodePlan.Slot> slots, int i, Map<String, Object> locals) {
        var binding = slots.get(i).key().substring(BytecodePlan.PREDICATE_CURSOR.length());
        if (i == 0 || i + 1 >= slots.size()
                || !(locals.get(slots.get(i - 1).key()) instanceof ReLangList input)
                || !(locals.get(slots.get(i).key()) instanceof Long cursor)
                || !(locals.get(slots.get(i + 1).key()) instanceof Long size)
                || size != input.elements().size() || cursor < 0 || cursor >= size
                || !Objects.equals(locals.get(binding), input.elements().get(cursor.intValue()))) {
            throw new IllegalArgumentException("Invalid predicate progress");
        }
        if (i < 2 || !slots.get(i - 2).key().startsWith(BytecodePlan.FILTER_PREFIX)) return;
        // A filter can drop any completed item but cannot invent, reorder or duplicate one.
        if (!(locals.get(slots.get(i - 2).key()) instanceof ReLangList prefix)) {
            throw new IllegalArgumentException("Invalid filter prefix");
        }
        int next = 0;
        for (var retained : prefix.elements()) {
            while (next < cursor && !Objects.equals(input.elements().get(next), retained)) next++;
            if (next == cursor) throw new IllegalArgumentException("Invalid filter prefix");
            next++;
        }
    }
}
