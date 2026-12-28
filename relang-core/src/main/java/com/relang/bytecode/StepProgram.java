package com.relang.bytecode;

import com.google.protobuf.InvalidProtocolBufferException;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.module.EntryContract;
import com.relang.module.ModuleBundle;
import com.relang.parser.ModuleLinker;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ResumableState;
import com.relang.nodes.StateValueCodec;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import com.relang.parser.ReLangTypeChecker.ParamSignature;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.OperationProto;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.relang.bytecode.StepException.Kind.*;

/**
 * An immutable loaded module. All mutable workflow data travels in the request and response.
 * The host must commit state and commands together before performing any external work.
 */
public final class StepProgram {
    // A request carries the whole state and one reply. The difference between the limits
    // guarantees that every accepted state can still receive a reply of nearly 16 MiB.
    public static final int MAX_STATE_BYTES = 16 * 1024 * 1024;
    public static final int MAX_REQUEST_BYTES = 2 * MAX_STATE_BYTES;

    // Dispatch, pending and resolved handles all use local operations in the step protocol.
    private static final OperationProto LOCAL = OperationProto.newBuilder().setKind("LOCAL").build();
    private final ModuleFile module;

    private StepProgram(ModuleFile module) {
        this.module = module;
    }

    /** Compile on the JVM once. The same bytes load in Java and Native Image. */
    public static byte[] compile(String source) throws IOException {
        return compile(source, ignored -> {});
    }

    /** Report nonfatal diagnostics to the build host without embedding them in the module. */
    public static byte[] compile(String source, Consumer<ReLangDiagnostic> warnings) throws IOException {
        return compile(null, source, null, warnings);
    }

    /** Bind the public entry and its checked signature into the immutable module digest. */
    public static byte[] compileModule(String module, String source, String entry) throws IOException {
        return compileModule(module, source, entry, ignored -> {});
    }

    /** Report module warnings to the build host, as for script compilation. */
    public static byte[] compileModule(String module, String source, String entry,
                                       Consumer<ReLangDiagnostic> warnings) throws IOException {
        return compileModule(new ModuleBundle(module, Map.of(module, source)), entry, warnings);
    }

    public static byte[] compileModule(ModuleBundle bundle, String entry) throws IOException {
        return compileModule(bundle, entry, ignored -> {});
    }

    public static byte[] compileModule(ModuleBundle bundle, String entry,
                                       Consumer<ReLangDiagnostic> warnings) throws IOException {
        return compile(java.util.Objects.requireNonNull(bundle), null, entry, warnings);
    }

    private static byte[] compile(ModuleBundle bundle, String source, String entry, Consumer<ReLangDiagnostic> warnings)
            throws IOException {
        var unknown = new ReLangType.UnknownType();
        var builtins = List.of(
                new FunctionSignature("dispatch", List.of(
                        new ParamSignature("action", new ReLangType.StringType(), null),
                        new ParamSignature("argument", unknown, null)), 2, new ReLangType.AwaitableType(unknown), null),
                new FunctionSignature("bodySize", List.of(
                        new ParamSignature("body", new ReLangType.BytesType(), null)), 1, new ReLangType.IntType(), null));
        var linked = bundle == null ? null : ModuleLinker.link(bundle.module(), bundle.sources(), builtins);
        var checked = linked == null
                ? ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", source, "module.re").build(), builtins)
                : linked.checked();
        var contract = linked == null ? null : EntryContract.select(linked, bundle.module(), entry);
        checked.warnings().forEach(warnings);
        var plan = BytecodeLowering.lower(checked, bundle);
        StepValidator.validate(checked, plan);
        var files = new java.util.TreeMap<String, String>();
        if (bundle == null) files.put("module.re", source);
        else bundle.sources().forEach((name, text) -> files.put(ModuleBundle.path(name), text));
        return ModuleFile.encode(files, BytecodeCompiler.compile(null, plan), contract);
    }

    /** Load trusted compiler output once per deployment or after eviction. */
    public static StepProgram load(byte[] bytes) throws IOException {
        return new StepProgram(ModuleFile.decode(bytes));
    }

    public String id() {
        return module.id();
    }

    /** Wire entry point used directly by the shared library. */
    public byte[] step(byte[] request) {
        // Match the native boundary even when parsing would discard duplicate fields.
        checkRequestSize(request.length);
        try {
            return step(StepRequest.parseFrom(request)).toByteArray();
        } catch (InvalidProtocolBufferException e) {
            throw new StepException(INVALID_REQUEST, "Malformed step request", e);
        }
    }

    /** Check a saved position without supplying an event, entering guest code or creating commands. */
    public void validate(byte[] bytes) {
        checkStateSize(bytes.length);
        try {
            validate(StepState.parseFrom(bytes));
        } catch (InvalidProtocolBufferException e) {
            throw new StepException(INVALID_REQUEST, "Malformed step state", e);
        }
    }

    public void validate(StepState saved) {
        restore(saved);
    }

    /** Throws {@link StepException} without a new state when the request cannot be applied. */
    public StepResponse step(StepRequest request) {
        checkRequestSize(request.getSerializedSize());
        var start = request.hasStart();
        if (start == request.hasState() || request.getEventCase() == StepRequest.EventCase.EVENT_NOT_SET) {
            throw new StepException(INVALID_REQUEST, "Expected a start without state or an event with state");
        }
        if ((!start || module.entry() == null) && request.getArgumentsCount() != 0) {
            throw new StepException(INVALID_REQUEST, "Arguments are only valid when starting a named entry");
        }
        var arguments = start && module.entry() != null ? entryArguments(request) : List.<Object>of();
        var previous = request.getState();
        var execution = start ? request.getStart() : previous.getExecutionId();
        if (execution.isBlank()) throw new StepException(INVALID_REQUEST, "Missing execution ID");
        var restored = start ? prepare(ResumableState.fromProto(ResumableStateProto.getDefaultInstance())) : restore(previous);
        if (previous.hasResult()) return StepResponse.newBuilder().setState(previous).build();
        var state = restored.state();
        var handles = state.getAwaitableTable();
        handles.beginStep(execution, request.getNowMillis(), previous.getNextOperation());
        var actions = restored.actions();
        var run = restored.run();
        var next = StepState.newBuilder().setExecutionId(execution).setModuleId(id());
        if (request.hasCompletion()) {
            var reply = request.getCompletion();
            if (!complete(handles, reply)) return StepResponse.newBuilder().setState(previous).build();
            if (!reply.getOperationId().equals(state.getAwaitedHandleId())) {
                // A reply arriving early must never advance a different wait or a manual checkpoint.
                next.setCheckpoint(snapshot(state, handles));
                return response(next, actions);
            }
        } else if (request.hasResume() && state.getAwaitedHandleId() != null) {
            throw new StepException(INVALID_REQUEST, "Cannot continue an action wait without its result");
        }

        try {
            var result = start ? run.start(arguments) : run.resume(state);
            if (result instanceof ContinuationResult) {
                run.capture(result, state);
                next.setCheckpoint(snapshot(state, handles));
            } else {
                next.setResult(external(StateValueCodec.toProto(result), PROGRAM_FAILED));
            }
        } catch (StepException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new StepException(PROGRAM_FAILED, describe(e), e);
        }
        return response(next, actions);
    }

    private List<Object> entryArguments(StepRequest request) {
        try {
            var values = new ArrayList<Object>();
            for (var value : request.getArgumentsList()) {
                var decoded = StateValueCodec.fromProto(external(value, INVALID_REQUEST), null);
                values.add(decoded);
            }
            return module.entry().bind(values);
        } catch (IllegalArgumentException e) {
            throw new StepException(INVALID_REQUEST, e.getMessage(), e);
        }
    }

    private static void checkRequestSize(int size) {
        if (size > MAX_REQUEST_BYTES) {
            throw new StepException(TOO_LARGE, "Step request exceeds " + MAX_REQUEST_BYTES + " bytes");
        }
    }

    private static String describe(RuntimeException e) {
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    private record Prepared(ResumableState state, Actions actions, BytecodeProgram run) {}

    private Prepared prepare(ResumableState state) {
        var actions = new Actions(state.getAwaitableTable());
        return new Prepared(state, actions, new BytecodeProgram(module, actions));
    }

    // Only the step protocol can restore this state. Managed worker envelopes use a separate reader.
    private Prepared restore(StepState saved) {
        checkStateSize(saved.getSerializedSize());
        if (!id().equals(saved.getModuleId())) {
            throw new StepException(WRONG_MODULE, "State belongs to a different module");
        }
        if (saved.getExecutionId().isBlank() || saved.getNextOperation() < 0 || !saved.getUnknownFields().asMap().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Invalid step state header");
        }
        try {
            if (saved.hasResult()) {
                var value = external(saved.getResult(), INVALID_REQUEST);
                if (!StateValueCodec.toProto(StateValueCodec.fromProto(value, null)).equals(value)) {
                    throw new IllegalArgumentException("Invalid terminal result");
                }
                return null; // A closed execution has no continuation to prepare.
            }
            if (!saved.hasCheckpoint()) throw new IllegalArgumentException("Missing checkpoint");
            var checkpoint = saved.getCheckpoint();
            checkHandles(checkpoint, saved.getNextOperation());
            var state = ResumableState.fromProto(checkpoint);
            // Reject unknown fields and lossy or ambiguous values anywhere in the wire graph.
            if (!state.toProto().equals(checkpoint)) throw new IllegalArgumentException("Unsupported checkpoint data");
            var restored = prepare(state);
            restored.run().validateStack(state);
            return restored;
        } catch (StepException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new StepException(INVALID_REQUEST, describe(e), e);
        }
    }

    private static void checkHandles(ResumableStateProto checkpoint, long next) {
        if (checkpoint.hasHeader() || checkpoint.hasSourceHash() || checkpoint.hasTerminalResult()
                || checkpoint.getSignalsCount() != 0 || !checkpoint.getChecksum().isEmpty()) {
            throw new IllegalArgumentException("Unexpected worker state in step checkpoint");
        }
        var handles = checkpoint.getAwaitablesMap();
        if (checkpoint.hasAwaitedHandleId()) {
            var awaited = handles.get(checkpoint.getAwaitedHandleId());
            if (awaited == null || !awaited.getStatus().equals("PENDING")) {
                throw new IllegalArgumentException("Missing pending wait");
            }
        }
        var sequences = new HashSet<Long>();
        var resolutions = new HashSet<Long>();
        // Each pending operation still needs a distinct resolution order.
        var maxOrder = next - handles.values().stream().filter(h -> h.getStatus().equals("PENDING")).count();
        for (var handle : handles.values()) {
            var pending = handle.getStatus().equals("PENDING");
            var failed = handle.getResult().hasFailure() || handle.getResult().hasFailureMessage();
            if (handle.getId().isBlank() || !handle.getOperation().equals(LOCAL)
                    || handle.getSequence() <= 0 || handle.getSequence() > next || !sequences.add(handle.getSequence())
                    || handle.getCancellationRequested() || handle.getObservations() < 0
                    || pending && (handle.getObservations() != 0 || handle.getResolutionOrder() != 0)
                    || !pending && (handle.getResolutionOrder() <= 0 || handle.getResolutionOrder() > maxOrder
                            || !resolutions.add(handle.getResolutionOrder()))
                    || pending == handle.hasResult() || pending == handle.hasResolvedAt()
                    || handle.getStatus().equals("FAILED") != failed) {
                throw new IllegalArgumentException("Invalid step handle");
            }
        }
    }

    private static void checkStateSize(int size) {
        if (size > MAX_STATE_BYTES) {
            throw new StepException(TOO_LARGE, "Workflow state exceeds " + MAX_STATE_BYTES + " bytes");
        }
    }

    private static StepResponse response(StepState.Builder next, Actions actions) {
        var state = next.setNextOperation(actions.handles.nextOperation()).build();
        // Fail while the host still holds a state that it can submit again.
        checkStateSize(state.getSerializedSize());
        return StepResponse.newBuilder().setState(state).addAllCommands(actions.commands).build();
    }

    private static boolean complete(AwaitableTable handles, Completion reply) {
        var handle = handles.get(reply.getOperationId());
        if (handle == null) throw new StepException(REJECTED_COMPLETION, "Unknown operation");
        var value = external(reply.getValue(), INVALID_REQUEST);
        if (!handle.isPending()) {
            if (value.equals(StateValueCodec.toProto(handle.getResult()))) return false;
            throw new StepException(REJECTED_COMPLETION, "Conflicting completion");
        }
        var decoded = StateValueCodec.fromProto(value, null);
        if (decoded instanceof ReLangFailure failure) handle.fail(failure);
        else handle.resolve(decoded);
        return true;
    }

    // External values must be self-contained even inside nested products and records.
    private static LocalValue external(LocalValue value, StepException.Kind kind) {
        switch (value.getValueCase()) {
            case VALUE_NOT_SET, AWAITABLE_REF -> throw new StepException(kind, "Expected a self-contained value");
            case LIST_VALUE -> value.getListValue().getElementsList().forEach(v -> external(v, kind));
            case FAILURE, RECORD_VALUE -> {
                var record = value.hasFailure() ? value.getFailure() : value.getRecordValue();
                var names = new HashSet<String>();
                for (var field : record.getFieldsList()) {
                    if (!names.add(field.getName())) throw new StepException(kind, "Duplicate record field " + field.getName());
                    external(field.getValue(), kind);
                }
            }
            case PRODUCT_VALUE -> value.getProductValue().getComponentsList().forEach(v -> external(v, kind));
            default -> {}
        }
        return value;
    }

    private static ResumableStateProto snapshot(ResumableState state, AwaitableTable handles) {
        var graph = new SnapshotHandles();
        for (var frame : state.framesInnermostFirst()) graph.includeFrame(frame);
        for (var handle : handles.getAll().values()) {
            if (handle.isPending()) graph.include(handle);
        }
        state.setAwaitableTable(graph.finish());
        return state.toProto();
    }

    /** Lives for a single call, including all nested guest functions. */
    static final class Actions {
        final AwaitableTable handles;
        private final List<Dispatch> commands = new ArrayList<>();

        Actions(AwaitableTable handles) {
            this.handles = handles;
        }

        AwaitableHandle dispatch(String name, Object argument) {
            if (name.isBlank()) throw new StepException(PROGRAM_FAILED, "Missing action name");
            var handle = handles.pending();
            commands.add(Dispatch.newBuilder().setOperationId(handle.getId()).setAction(name)
                    .setArgument(external(StateValueCodec.toProto(argument), PROGRAM_FAILED)).build());
            return handle;
        }

        AwaitableHandle resolved(Object value) {
            var handle = handles.pending();
            handle.resolve(value);
            return handle;
        }
    }
}
