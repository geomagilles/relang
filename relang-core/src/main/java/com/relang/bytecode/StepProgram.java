package com.relang.bytecode;

import com.google.protobuf.ByteString;
import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.WireFormat;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.module.EntryContract;
import com.relang.module.ModuleBundle;
import com.relang.parser.ModuleLinker;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.ResumableState;
import com.relang.nodes.StateValueCodec;
import com.relang.nodes.TransitionEngine;
import com.relang.nodes.TransitionEngine.Trigger;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import com.relang.parser.ReLangTypeChecker.ParamSignature;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.OperationProto;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StartRecord;
import com.relang.proto.StepProtos.StepOperation;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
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
    private static final List<String> HOST_BLOCKERS = List.of("ResourceLimit", "InvalidPolicy");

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
            // The generated parser merges repeated messages and keeps only the last oneof case.
            // Reject a batch before parsing so two replies can never collapse into a single event.
            var input = CodedInputStream.newInstance(request);
            boolean seen = false;
            for (int tag; (tag = input.readTag()) != 0; ) {
                switch (WireFormat.getTagFieldNumber(tag)) {
                    case StepRequest.START_FIELD_NUMBER, StepRequest.COMPLETION_FIELD_NUMBER,
                            StepRequest.RESUME_FIELD_NUMBER, StepRequest.CANCEL_FIELD_NUMBER,
                            StepRequest.SET_BLOCKERS_FIELD_NUMBER -> {
                        if (seen) throw new StepException(INVALID_REQUEST, "Expected exactly one event");
                        seen = true;
                    }
                    default -> { }
                }
                if (!input.skipField(tag)) throw new StepException(INVALID_REQUEST, "Malformed step request");
            }
            return step(StepRequest.parseFrom(request)).toByteArray();
        } catch (IOException e) {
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
        if (!start && (request.getArgumentsCount() != 0 || request.getBlockersCount() != 0 || request.getDeferStart())) {
            throw new StepException(INVALID_REQUEST, "Arguments, initial blockers and deferral require a start");
        }
        if (!request.getUnknownFields().asMap().isEmpty() || !request.getCancel().getUnknownFields().asMap().isEmpty()
                || !request.getResume().getUnknownFields().asMap().isEmpty()
                || !request.getSetBlockers().getUnknownFields().asMap().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Unsupported step request fields");
        }
        if (request.hasSetBlockers()) checkBlockers(request.getSetBlockers().getBlockersList());
        var previous = start ? StepState.newBuilder().setModuleId(id()).setExecutionId(request.getStart())
                .setCreatedAt(request.getNowMillis()).addAllBlockers(request.getBlockersList())
                .setStart(StartRecord.newBuilder().addAllArguments(request.getArgumentsList())).build() : request.getState();
        var restored = restore(previous);
        var next = previous.toBuilder();
        if (request.hasCompletion() && !recordCompletion(next, request.getCompletion())) {
            return response(next, List.of());
        }
        // Closed positions have no continuation. Their ledger still accepts late replies.
        var closed = previous.hasResult() || previous.hasCanceled();
        if (request.hasCancel() && !closed) {
            requestCancellation(next);
            return response(next.clearBlockers().setCanceled(Continue.getDefaultInstance()), List.of());
        }
        if (request.hasSetBlockers() && !closed) {
            var blockers = request.getSetBlockers().getBlockersList();
            if (previous.getBlockersList().contains("ResourceLimit") && !blockers.contains("ResourceLimit")) {
                throw new StepException(INVALID_REQUEST, "ResourceLimit requires a compatible profile migration");
            }
            return response(next.clearBlockers().addAllBlockers(blockers), List.of());
        }
        if (previous.getBlockersCount() != 0 && request.hasCompletion()) {
            throw new StepException(INVALID_REQUEST, "Keep the completion queued while suspended by the host");
        }
        var handles = closed ? null : restored.state().getAwaitableTable();
        if (!closed) {
            handles.beginStep(previous.getExecutionId(), request.getNowMillis(), previous.getNextOperation());
            handles.createdAt(previous.getCreatedAt());
            handles.restoreStepCounters(previous.getNextOperation(), previous.getResolutionCount());
            if (request.hasCompletion()) {
                var reply = request.getCompletion();
                TransitionEngine.resolve(handles.get(reply.getOperationId()), StateValueCodec.fromProto(reply.getValue(), null));
            }
        }
        var trigger = switch (request.getEventCase()) {
            case START -> request.getDeferStart() ? Trigger.DEFER : Trigger.START;
            case RESUME -> Trigger.RESUME;
            case COMPLETION -> Trigger.RESOLUTION;
            default -> Trigger.DEFER;
        };
        var awaited = closed ? null : restored.state().getAwaitedHandleId();
        return TransitionEngine.advance(handles, awaited, closed, previous.getBlockersCount() != 0, trigger,
                () -> evaluate(restored, next),
                () -> {
                    if (closed || !request.hasCompletion()) return response(next, List.of());
                    // Preserve early resolutions and aliases without touching the saved continuation.
                    next.setCheckpoint(snapshot(restored.state(), handles));
                    return response(next, restored.actions());
                });
    }

    private static StepResponse evaluate(Prepared restored, StepState.Builder next) {
        var state = restored.state();
        var run = restored.run();
        var handles = state.getAwaitableTable();
        try {
            var result = next.hasStart() ? run.start(restored.arguments()) : run.resume(state);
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
        return response(next, restored.actions());
    }

    private static void checkBlockers(List<String> blockers) {
        if (blockers.isEmpty()) return;
        if (new HashSet<>(blockers).size() != blockers.size()
                || !HOST_BLOCKERS.containsAll(blockers)) {
            throw new StepException(INVALID_REQUEST, "Unknown or duplicate host blocker");
        }
    }

    private List<Object> entryArguments(StartRecord record) {
        if (module.entry() == null) {
            if (record.getArgumentsCount() != 0) {
                throw new StepException(INVALID_REQUEST, "Arguments are only valid when starting a named entry");
            }
            return List.of();
        }
        return module.entry().bind(record.getArgumentsList().stream().map(StepProgram::checkExternalValue).toList());
    }

    private static void checkRequestSize(int size) {
        if (size > MAX_REQUEST_BYTES) {
            throw new StepException(TOO_LARGE, "Step request exceeds " + MAX_REQUEST_BYTES + " bytes");
        }
    }

    private static String describe(RuntimeException e) {
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    private record Prepared(ResumableState state, Actions actions, BytecodeProgram run, List<Object> arguments) {}

    private Prepared prepare(ResumableState state, List<Object> arguments) {
        var actions = new Actions(state.getAwaitableTable());
        return new Prepared(state, actions, new BytecodeProgram(module, actions), arguments);
    }

    // Only the step protocol can restore this state. Managed worker envelopes use a separate reader.
    private Prepared restore(StepState saved) {
        checkStateSize(saved);
        if (!id().equals(saved.getModuleId())) {
            throw new StepException(WRONG_MODULE, "State belongs to a different module");
        }
        if (saved.getExecutionId().isBlank() || saved.getNextOperation() < 0
                || !saved.hasCreatedAt() || !saved.getUnknownFields().asMap().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Invalid step state header");
        }
        try {
            checkBlockers(saved.getBlockersList());
            checkOperations(saved);
            if (saved.hasStart()) {
                if (saved.getNextOperation() != 0 || !saved.getStart().getUnknownFields().asMap().isEmpty()) {
                    throw new IllegalArgumentException("Invalid start record");
                }
                var arguments = entryArguments(saved.getStart());
                return prepare(ResumableState.fromProto(ResumableStateProto.getDefaultInstance()), arguments);
            }
            if (saved.hasResult() || saved.hasCanceled()) {
                if (saved.getBlockersCount() != 0 || !saved.getCanceled().getUnknownFields().asMap().isEmpty()) {
                    throw new IllegalArgumentException("Invalid terminal state");
                }
                if (saved.hasResult()) checkExternalValue(saved.getResult());
                return null; // A closed execution has no continuation to prepare.
            }
            if (!saved.hasCheckpoint()) throw new IllegalArgumentException("Missing checkpoint");
            var checkpoint = saved.getCheckpoint();
            checkHandles(checkpoint, saved.getNextOperation());
            var state = ResumableState.fromProto(checkpoint);
            // Reject unknown fields and lossy or ambiguous values anywhere in the wire graph.
            if (!state.toProto().equals(checkpoint)) throw new IllegalArgumentException("Unsupported checkpoint data");
            var restored = prepare(state, List.of());
            restored.run().validateStack(state);
            return restored;
        } catch (StepException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new StepException(INVALID_REQUEST, describe(e), e);
        }
    }

    private static void requestCancellation(StepState.Builder next) {
        for (int i = 0; i < next.getOperationsCount(); i++) {
            if (next.getOperations(i).getReplyDigest().isEmpty()) {
                next.getOperationsBuilder(i).setCancellationRequested(true);
            }
        }
    }

    private static void checkOperations(StepState state) {
        var live = state.getCheckpoint().getAwaitablesMap();
        var canceling = TransitionEngine.cancelExternal(state.hasCanceled(), state.getResult());
        var operations = new HashMap<String, StepOperation>();
        var orders = new HashSet<Long>();
        long previous = -1;
        long pending = 0;
        for (var operation : state.getOperationsList()) {
            var command = operation.getCommand();
            var id = command.getOperationId();
            var ordinal = operation.getOrdinal();
            if (ordinal <= previous || ordinal >= state.getNextOperation()
                    || !id.equals(AwaitableTable.stepOperationId(state.getExecutionId(), ordinal))
                    || operations.put(id, operation) != null || command.getAction().isBlank()
                    || operation.getCancellationRequested() && !canceling
                    || !operation.getUnknownFields().asMap().isEmpty() || !command.getUnknownFields().asMap().isEmpty()) {
                throw new IllegalArgumentException("Invalid step operation");
            }
            previous = ordinal;
            var order = operation.getResolutionOrder();
            if (operation.getReplyDigest().isEmpty()) {
                pending++;
                checkExternalValue(command.getArgument());
                if (operation.getCancellationRequested() != canceling
                        || order != 0 || operation.getFailed() || !operation.getArgumentDigest().isEmpty()
                        || state.hasCheckpoint() && !live.containsKey(id)) {
                    throw new IllegalArgumentException("Invalid pending operation");
                }
            } else if (command.hasArgument() || operation.getArgumentDigest().size() != 32
                    || operation.getReplyDigest().size() != 32 || order <= 0
                    || order > state.getResolutionCount() || !orders.add(order)) {
                throw new IllegalArgumentException("Invalid operation resolution");
            }
        }
        if (state.getResolutionCount() < 0 || state.getResolutionCount() > state.getNextOperation() - pending) {
            throw new IllegalArgumentException("Invalid resolution count");
        }
        for (var handle : live.values()) {
            var operation = operations.get(handle.getId());
            var order = handle.getResolutionOrder();
            if (operation == null) {
                // A local resolved() value is never an external completion target.
                if (order <= 0 || order > state.getResolutionCount() || !orders.add(order)) {
                    throw new IllegalArgumentException("Invalid local resolution");
                }
            } else if (handle.getCreatedAt() != operation.getCreatedAt() || order != operation.getResolutionOrder()
                    || handle.getStatus().equals("FAILED") != operation.getFailed()
                    || handle.hasResult() && !operation.getReplyDigest().equals(replyDigest(handle.getResult()))) {
                throw new IllegalArgumentException("Operation does not match live handle");
            }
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

    private static void checkStateSize(StepState state) {
        int size = state.getSerializedSize();
        checkStateSize(size);
        // Any live position must still be able to record both blockers. Cancellation drops the
        // checkpoint, freeing more than each pending operation's flag in its required live handle.
        if (state.hasStart() || state.hasCheckpoint()) {
            for (var blocker : HOST_BLOCKERS) {
                if (!state.getBlockersList().contains(blocker)) {
                    size += CodedOutputStream.computeStringSize(StepState.BLOCKERS_FIELD_NUMBER, blocker);
                }
            }
            checkStateSize(size);
        }
    }

    private static void checkStateSize(int size) {
        if (size > MAX_STATE_BYTES) {
            throw new StepException(TOO_LARGE, "Workflow state exceeds " + MAX_STATE_BYTES + " bytes");
        }
    }

    private static StepResponse response(StepState.Builder next, Actions actions) {
        next.setNextOperation(actions.handles.nextOperation()).setResolutionCount(actions.handles.resolutionCount());
        next.addAllOperations(actions.operations);
        if (TransitionEngine.cancelExternal(false, next.getResult())) requestCancellation(next);
        return response(next, actions.operations);
    }

    private static StepResponse response(StepState.Builder next, List<StepOperation> created) {
        var state = next.build();
        // Fail while the host still holds a state that it can submit again.
        checkStateSize(state);
        var response = StepResponse.newBuilder().setState(state);
        for (var operation : created) response.addCommands(operation.getCommand());
        return response.build();
    }

    /** Hash the same encoding as saved handles, including canonical NaNs in nested values. */
    public static ByteString replyDigest(LocalValue value) {
        try {
            var canonical = StateValueCodec.toProto(StateValueCodec.fromProto(value, null));
            return ByteString.copyFrom(MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray()));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Match a saved outbox command against a validated operation, even after its argument was compacted. */
    public static boolean matchesCommand(StepOperation operation, Dispatch original) {
        if (operation.getReplyDigest().isEmpty()) return operation.getCommand().equals(original);
        if (!operation.getCommand().equals(original.toBuilder().clearArgument().build())) return false;
        try {
            checkExternalValue(original.getArgument());
            return operation.getArgumentDigest().equals(replyDigest(original.getArgument()));
        } catch (StepException invalid) {
            return false;
        }
    }

    /** Validate before admitting a reply to the durable inbox, including late replies after closure. */
    public static void validateCompletion(Completion reply) {
        if (reply.getOperationId().isBlank() || !reply.getUnknownFields().asMap().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Invalid completion");
        }
        checkExternalValue(reply.getValue());
    }

    private static Object checkExternalValue(LocalValue value) {
        external(value, INVALID_REQUEST);
        try {
            var decoded = StateValueCodec.fromProto(value, null);
            if (!StateValueCodec.toProto(decoded).equals(value)) {
                throw new StepException(INVALID_REQUEST, "Invalid external value");
            }
            return decoded;
        } catch (IllegalArgumentException malformed) {
            throw new StepException(INVALID_REQUEST, describe(malformed), malformed);
        }
    }

    private static boolean recordCompletion(StepState.Builder next, Completion reply) {
        validateCompletion(reply);
        for (int i = 0; i < next.getOperationsCount(); i++) {
            var operation = next.getOperations(i);
            if (!operation.getCommand().getOperationId().equals(reply.getOperationId())) continue;
            var value = reply.getValue();
            var digest = replyDigest(value);
            if (!operation.getReplyDigest().isEmpty()) {
                if (operation.getReplyDigest().equals(digest)) return false;
                throw new StepException(REJECTED_COMPLETION, "Conflicting completion");
            }
            var order = next.getResolutionCount() + 1;
            var command = operation.getCommand();
            next.setResolutionCount(order).setOperations(i, operation.toBuilder()
                    .setArgumentDigest(replyDigest(command.getArgument()))
                    .setCommand(command.toBuilder().clearArgument())
                    .setReplyDigest(digest)
                    .setResolutionOrder(order).setFailed(value.hasFailure() || value.hasFailureMessage()));
            return true;
        }
        throw new StepException(REJECTED_COMPLETION, "Unknown operation");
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
        private final List<StepOperation> operations = new ArrayList<>();

        Actions(AwaitableTable handles) {
            this.handles = handles;
        }

        AwaitableHandle dispatch(String name, Object argument) {
            if (name.isBlank()) throw new StepException(PROGRAM_FAILED, "Missing action name");
            var ordinal = handles.nextOperation();
            var handle = handles.pending();
            var command = Dispatch.newBuilder().setOperationId(handle.getId()).setAction(name)
                    .setArgument(external(StateValueCodec.toProto(argument), PROGRAM_FAILED));
            operations.add(StepOperation.newBuilder().setCommand(command).setOrdinal(ordinal)
                    .setCreatedAt(handle.getCreatedAt()).build());
            return handle;
        }

        AwaitableHandle resolved(Object value) {
            var handle = handles.pending();
            TransitionEngine.resolve(handle, value);
            return handle;
        }
    }
}
