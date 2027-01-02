package com.relang.bytecode;

import com.google.protobuf.ByteString;
import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.InvalidProtocolBufferException;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.module.EntryContract;
import com.relang.module.ModuleBundle;
import com.relang.parser.ModuleLinker;
import com.relang.nodes.GuestPanic;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.SpawnSupport;
import com.relang.nodes.PanicRecords;
import com.relang.nodes.PaymentBinding;
import com.relang.nodes.ActionBinding;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.ReLangDuration;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangList;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.ReLangTimestamp;
import com.relang.nodes.ResumableState;
import com.relang.nodes.StateValueCodec;
import com.relang.nodes.TransitionEngine;
import com.relang.nodes.ValueTypeCheck;
import com.relang.nodes.TransitionEngine.Trigger;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import com.relang.parser.ReLangTypeChecker.ParamSignature;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.OperationProto;
import com.relang.proto.ResumableStateProtos.PanicRecord;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.StepProtos.ActionTimeout;
import com.relang.proto.StepProtos.PolicyError;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StartRecord;
import com.relang.proto.StepProtos.StepOperation;
import com.relang.proto.StepProtos.StepJoin;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import com.relang.proto.StepProtos.StepTimer;
import com.relang.proto.StepProtos.StepReceive;
import com.relang.proto.StepProtos.SignalMatched;
import com.relang.proto.StepProtos.TimerFired;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static com.relang.bytecode.StepException.Kind.*;

/**
 * An immutable loaded module. All mutable workflow data travels in the request and response.
 * The host must commit state and commands together before performing any external work.
 */
public final class StepProgram {
    // A request carries the whole state and one reply. The difference between the limits
    // guarantees that every live state can still receive a reply of nearly 16 MiB.
    // A closed ledger projection can use the full request budget but cannot enter guest code.
    public static final int MAX_STATE_BYTES = 16 * 1024 * 1024;
    public static final int MAX_REQUEST_BYTES = 2 * MAX_STATE_BYTES;
    private static final List<String> HOST_BLOCKERS = List.of("ResourceLimit", "InvalidPolicy");

    private final ModuleFile module;
    private final ValueTypeCheck transfer;
    private final int panicLocationBytes;

    private StepProgram(ModuleFile module) {
        this.module = module;
        transfer = new ValueTypeCheck(module.program().declarations(), false);
        // Reserve the largest RFC 010 record, including the bounded cast detail and longest module identity.
        panicLocationBytes = module.sources().keySet().stream().mapToInt(path -> PanicRecord.newBuilder()
                .setCode("INVALID_RECORD_CAST").setModule(path)
                .setStartUtf16(Integer.MAX_VALUE).setEndUtf16(Integer.MAX_VALUE).build().getSerializedSize())
                .max().orElseThrow() + fieldSize(PanicRecord.RECORD_ERROR_FIELD_NUMBER, PanicRecords.MAX_RECORD_ERROR_BYTES);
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
                        new ParamSignature("argument", unknown, null)), 2, ReLangType.AwaitableType.primitive(unknown), null),
                new FunctionSignature("bodySize", List.of(
                        new ParamSignature("body", new ReLangType.BytesType(), null)), 1, new ReLangType.IntType(), null));
        var linked = bundle == null ? null : ModuleLinker.link(bundle.module(), bundle.sources(), builtins);
        var checked = linked == null
                ? ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", source, "module.re").build(), builtins)
                : linked.checked();
        var contract = linked == null ? null : EntryContract.select(linked, bundle.module(), entry);
        checked.warnings().forEach(warnings);
        var plan = BytecodeLowering.lower(checked, bundle);
        var scriptResult = StepValidator.validate(plan);
        var resultType = contract == null ? scriptResult : checked.functions().get(contract.function()).returnType();
        var files = new java.util.TreeMap<String, String>();
        if (bundle == null) files.put("module.re", source);
        else bundle.sources().forEach((name, text) -> files.put(ModuleBundle.path(name), text));
        return ModuleFile.encode(files, BytecodeCompiler.compile(null, plan), contract, resultType, SpawnContract.forSource(checked),
                com.relang.nodes.NumericRequirements.of(checked, bundle));
    }

    /** Load trusted compiler output once per deployment or after eviction. */
    public static StepProgram load(byte[] bytes) throws IOException {
        return new StepProgram(ModuleFile.decode(bytes));
    }

    public String id() {
        return module.id();
    }

    /** JVM and native callers share the same RLS3 framing and validation. */
    public byte[] step(byte[] request) {
        return StepWire.step(this, request);
    }

    /** Check a saved position without supplying an event, entering guest code or creating commands. */
    public void validate(byte[] bytes) {
        checkRequestSize(bytes.length);
        try {
            var state = StepState.parseFrom(bytes);
            if (!Arrays.equals(bytes, state.toByteArray())) {
                throw new StepException(INVALID_REQUEST, "Noncanonical step state");
            }
            validate(state);
        } catch (InvalidProtocolBufferException e) {
            checkStateSize(bytes.length);
            throw new StepException(INVALID_REQUEST, "Malformed step state", e);
        }
    }

    public void validate(StepState saved) {
        restore(saved, false);
    }

    /** Throws {@link StepException} without a new state when the request cannot be applied. */
    public StepResponse step(StepRequest request) {
        checkRequestSize(request.getSerializedSize());
        var profile = request.hasIntegerProfile() ? request.getIntegerProfile()
                : request.hasState() ? request.getState().getIntegerProfile() : IntegerLimits.defaults();
        try {
            validateProfile(profile);
            if (request.hasState() && !request.getState().getIntegerProfile().equals(profile)) {
                throw new StepException(INVALID_REQUEST, "Mismatched execution profile");
            }
            if (request.hasStart()) {
                module.requirements().validate(profile);
                for (int i = 0; i < request.getArgumentsCount(); i++) {
                    IntegerLimits.checkValue(request.getArguments(i), profile, "arguments[" + i + "]", "reject");
                }
            }
            return IntegerLimits.evaluate(profile, () -> transition(request, profile));
        } catch (InvalidPolicy invalid) {
            var family = invalid.action.equals("payments") || invalid.action.equals("http") ? invalid.action : family(invalid.action);
            return StepResponse.newBuilder().setInvalidPolicy(PolicyError.newBuilder()
                    .setFamily(invalid.child ? "spawn" : family)
                    .setOperation(invalid.action).setSetting(invalid.setting)).build();
        } catch (IntegerLimits.Breach breach) {
            return StepResponse.newBuilder().setResourceLimit(breach.diagnostic()).build();
        } catch (IllegalArgumentException invalid) {
            throw new StepException(INVALID_REQUEST, describe(invalid), invalid);
        }
    }

    private static void validateProfile(IntegerProfile profile) {
        IntegerLimits.validate(profile);
        if (profile.getSnapshotBytes() > MAX_STATE_BYTES) {
            throw new IllegalArgumentException("Unsupported step snapshot bound");
        }
    }

    StepState startRecord(StepRequest request, IntegerProfile profile) {
        var initial = StepState.newBuilder().setRandomCounter(0).setIntegerProfile(profile).setModuleId(id()).setExecutionId(request.getStart())
                .setCreatedAt(request.getNowMillis()).addAllBlockers(request.getBlockersList())
                .setStart(StartRecord.newBuilder().addAllArguments(request.getArgumentsList()));
        if (request.hasChild()) initial.setChild(request.getChild());
        return initial.build();
    }

    private StepResponse transition(StepRequest request, IntegerProfile profile) {
        var start = request.hasStart();
        if (start == request.hasState() || request.getEventCase() == StepRequest.EventCase.EVENT_NOT_SET) {
            throw new StepException(INVALID_REQUEST, "Expected a start without state or an event with state");
        }
        if (!start && (request.hasChild() || request.getArgumentsCount() != 0 || request.getBlockersCount() != 0 || request.getDeferStart())) {
            throw new StepException(INVALID_REQUEST, "Arguments, initial blockers and deferral require a start");
        }
        if (!request.getUnknownFields().asMap().isEmpty() || !request.getCancel().getUnknownFields().asMap().isEmpty()
                || !request.getResume().getUnknownFields().asMap().isEmpty()
                || !request.getSetBlockers().getUnknownFields().asMap().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Unsupported step request fields");
        }
        if (request.getCanceledByParent() && (!request.hasCancel() || !request.getState().hasChild())) {
            throw new StepException(INVALID_REQUEST, "Parent cancellation requires a child");
        }
        if (request.hasSetBlockers()) checkBlockers(request.getSetBlockers().getBlockersList());
        if (!request.getTick().getUnknownFields().asMap().isEmpty()
                || !request.getNoEffect().getUnknownFields().asMap().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Unsupported resolution fields");
        }
        var previous = start ? startRecord(request, profile) : request.getState();
        var position = restore(previous, start);
        var restored = position.continuation();
        var timeouts = new HashMap<String, ActionTimeout>();
        for (var override : request.getActionTimeoutsList()) {
            if (!override.getUnknownFields().asMap().isEmpty()) {
                throw new StepException(INVALID_REQUEST, "Unsupported action timeout fields");
            }
            if (restored == null) continue; // Only future dispatches use deployment overrides.
            var name = override.getActionName();
            if (name.isBlank() || timeouts.putIfAbsent(name, override) != null) {
                throw new InvalidPolicy(name, "deadline");
            }
            if ((override.hasMaxAttempts() || override.hasDelayMillis())
                    && !ActionBinding.policyKey(name)) {
                throw new InvalidPolicy(name, "binding");
            }
        }
        if (restored != null) restored.actions().timeouts = timeouts;
        for (var policy : request.getChildTimeoutsList()) {
            if (!policy.getUnknownFields().asMap().isEmpty()) throw new StepException(INVALID_REQUEST, "Invalid child policy");
            if (restored == null) continue;
            var target = policy.getFunction();
            if (target.isBlank() || restored.actions().deadlines.putIfAbsent(target, policy.getTimeoutMillis()) != null) {
                throw new InvalidPolicy(target, "deadline", true);
            }
        }
        var canceled = checkedIds(previous, request.getControl().getCanceledOperationIdsList());
        var control = request.getControl();
        if ((previous.getReconciliationReady() || control.getUncertainOperationIdsCount() != 0)
                && !request.hasCancel() && !request.hasSetBlockers()
                && (control.getGeneration() == 0 || control.getRevision() == 0
                    || !control.getLifecycle().equals("Running") || control.hasFaultCode()
                    || control.getBlockerIdsCount() != 0 || !control.getUnknownFields().asMap().isEmpty())) {
            throw new StepException(INVALID_REQUEST, "Reconciliation requires the current control projection");
        }
        var uncertain = uncertainIds(request);
        var withdrawable = checkedIds(previous, request.getControl().getWithdrawableOperationIdsList());
        if (!withdrawable.isEmpty() && (!previous.hasCheckpoint() || request.getValidateOnly()
                || request.hasCancel() || request.hasSetBlockers() || request.getControl().getRevision() == 0
                || request.getControl().getGeneration() == 0 || !request.getControl().getLifecycle().equals("Running"))) {
            throw new StepException(INVALID_REQUEST, "Withdrawal proof requires a live step");
        }
        if (request.getValidateOnly()) {
            if (!start || request.getDeferStart()) throw new StepException(INVALID_REQUEST, "Expected admission start");
            return StepResponse.newBuilder().setValidated(true).build();
        }
        var next = previous.toBuilder();
        // Closed positions have no continuation. Their ledger still accepts late replies.
        var closed = isClosed(previous);
        if (request.hasSignalAccepted()) {
            var accepted = StepSignals.accept(previous, request.getSignalAccepted(), transfer, position.origins()::validate);
            if (accepted.getState().getSignalsCount() > previous.getSignalsCount()) {
                // A withdrawal can redirect this message to another pending receive on the same channel.
                var signal = request.getSignalAccepted();
                long ahead = previous.getSignalsList().stream().filter(message -> message.getConsumedBy().isEmpty()
                        && message.getType().equals(signal.getType())).count();
                int reserve = 0;
                for (var receive : previous.getReceivesList()) {
                    if (receive.getResolutionOrder() == 0 && receive.getType().equals(signal.getType())) {
                        if (ahead > 0) {
                            ahead--;
                            continue;
                        }
                        reserve = Math.max(reserve, position.origins().joinDepths().getOrDefault(receive.getOperationId(), 0));
                    }
                }
                checkValueDepth(signal.getValue(), HANDLE_VALUE_DEPTH + reserve);
                if (accepted.getSerializedSize() + 8L > profile.getSnapshotBytes()
                        || reservedStateSize(accepted.getState()) > MAX_STATE_BYTES) {
                    throw new IntegerLimits.Breach(IntegerLimits.diagnostic("snapshot", profile.getSnapshotBytes(), "signal", "reject"));
                }
            }
            return accepted;
        }
        if (request.hasCancel() && !closed) {
            requestCancellation(next, request.getCanceledByParent() ? "parent" : "owner");
            return response(previous, next.clearReconciliationReady().clearBlockers().setCanceled(Continue.getDefaultInstance()), List.of());
        }
        if (request.hasSetBlockers() && !closed) {
            var blockers = request.getSetBlockers().getBlockersList();
            if (previous.getBlockersList().contains("ResourceLimit") && !blockers.contains("ResourceLimit")) {
                throw new StepException(INVALID_REQUEST, "ResourceLimit requires a compatible profile migration");
            }
            return response(previous, next.clearBlockers().addAllBlockers(blockers), List.of());
        }
        var settlements = settle(request, next, canceled, uncertain, position.origins());
        for (var operation : next.getOperationsList()) {
            var id = operation.getCommand().getOperationId();
            if (withdrawable.contains(id) && (operation.getQueued() || operation.getCancellationRequested() || canceled.contains(id)
                    || !operation.getReplyDigest().isEmpty())) {
                throw new StepException(INVALID_REQUEST, "Conflicting withdrawal proof");
            }
        }
        boolean firing = request.hasTimerFired() && StepTimers.due(previous, request.getTimerFired());
        boolean matching = request.hasSignalMatched() && StepSignals.eligible(previous, request.getSignalMatched());
        boolean resolving = matching || firing || !settlements.isEmpty();
        if (previous.getBlockersCount() != 0 && resolving) {
            throw new StepException(INVALID_REQUEST, "Keep the completion queued while suspended by the host");
        }
        var handles = closed ? null : restored.state().getAwaitableTable();
        if (!closed) {
            var resolutionTime = request.hasTick() ? request.getTick().getFiredAt() : request.getNowMillis();
            propagate(previous, next, handles, settlements, resolutionTime);
            if (matching) StepSignals.match(next, handles, request.getSignalMatched());
            if (firing) fireTimer(next, handles, request.getTimerFired());
            if (request.hasTick()) handles.beginStep(previous.getExecutionId(), request.getNowMillis(), previous.getNextOperation());
            handles.withdrawableDispatches(withdrawable);
            // Queued commands have never escaped to the host. A caller may
            // withdraw them before this event's replacement admissions.
            for (var operation : next.getOperationsList()) {
                if (operation.getQueued()) handles.withdrawableDispatches(Set.of(operation.getCommand().getOperationId()));
            }
        }
        var trigger = switch (request.getEventCase()) {
            case START -> request.getDeferStart() ? Trigger.DEFER : Trigger.START;
            case RESUME -> Trigger.RESUME;
            case COMPLETION, CHILD_REPORTED, TICK, NO_EFFECT, TIMER_FIRED, SIGNAL_MATCHED -> resolving ? Trigger.RESOLUTION : Trigger.DEFER;
            default -> Trigger.DEFER;
        };
        var awaited = closed ? null : restored.state().getAwaitedHandleId();
        // The journal describes the locked revision before this event. A verified verdict
        // clears its own operation only. Other resolutions still propagate through the graph.
        var blocked = previous.getBlockersCount() != 0 || next.getOperationsList().stream()
                .anyMatch(op -> op.getReplyDigest().isEmpty() && uncertain.contains(op.getCommand().getOperationId()));
        var result = TransitionEngine.advance(handles, awaited, closed, blocked, trigger,
                () -> evaluate(restored, previous, next),
                () -> {
                    if (closed) {
                        // Closure fences the checkpoint. Ledger compaction can grow even for a tiny reply.
                        StepDispatchLimits.refill(next);
                        var state = next.build();
                        var response = StepResponse.newBuilder().setState(state);
                        // A limited batch needs the updated host ledger even when the outcome
                        // fills S. Its digests and reservations are outside the frozen guest
                        // snapshot. Returning the previous queue would reject the next reply.
                        if (state.getDispatchLimitsCount() == 0
                                && response.build().getSerializedSize() + 8L > profile.getSnapshotBytes()) {
                            response.setState(previous);
                        }
                        return response.addAllCommands(newCommands(previous, state)).build();
                    }
                    if (!resolving) return response(previous, next, List.of());
                    // Preserve early resolutions and aliases without touching the saved continuation.
                    next.setReconciliationReady(awaited != null && !handles.get(awaited).isPending());
                    next.setCheckpoint(snapshot(restored.state(), handles));
                    return response(previous, next, restored.actions());
                });
        // Settlements are committed by the host separately. Charge only the checkpoint projection to S.
        if (matching && result.hasTerminalPanic()) {
            return result.toBuilder().setSettledSignal(request.getSignalMatched().toBuilder()
                    .setMatchedAt(request.getNowMillis())).build();
        }
        if (firing && result.hasTerminalPanic()) return result.toBuilder().setSettledTimer(request.getTimerFired()).build();
        if (settlements.isEmpty()) return result;
        var response = result.toBuilder().addAllSettledActions(settlements);
        if (result.hasTerminalPanic() && previous.getJoinsCount() != 0) {
            response.setJoinResolutionTime(request.hasTick() ? request.getTick().getFiredAt() : request.getNowMillis());
        }
        return response.build();
    }

    /** Select one pair from a committed state. Never reuse this selection after another transition. */
    public static SignalMatched nextSignal(StepState state) {
        return StepSignals.next(state);
    }

    private static void fireTimer(StepState.Builder next, AwaitableTable handles, TimerFired event) {
        if (!handles.fireTimerAt(event.getOperationId(), event.getFiredAt())) {
            throw new StepException(INVALID_REQUEST, "Expected a pending timer");
        }
        // Capture the input settlement before guest evaluation, including any decisive joins.
        StepTimers.capture(next, handles);
        StepJoins.capture(next, handles);
    }

    private static void propagate(StepState previous, StepState.Builder next, AwaitableTable handles,
                                  List<Completion> settlements, long resolutionTime) {
        handles.beginStep(previous.getExecutionId(), resolutionTime, previous.getNextOperation());
        handles.createdAt(previous.getCreatedAt());
        if (previous.hasChild()) handles.parentId(previous.getChild().getParentId());
        handles.restoreRandomCounter(previous.getRandomCounter());
        handles.restoreStepCounters(previous.getNextOperation(), previous.getResolutionCount());
        for (var reply : settlements) {
            var handle = handles.get(reply.getOperationId());
            if (childTimedOut(reply)) handle.requestCancellation("requested");
            TransitionEngine.resolve(handle, StateValueCodec.fromProto(reply.getValue(), null));
        }
        // Propagation can decide joins between two timeouts in the same tick.
        if (!settlements.isEmpty() && previous.getJoinsCount() != 0) {
            for (int i = 0; i < next.getOperationsCount(); i++) {
                var op = next.getOperations(i);
                if (op.getResolutionOrder() > previous.getResolutionCount()) {
                    var handle = handles.get(op.getCommand().getOperationId());
                    next.getOperationsBuilder(i).setResolutionOrder(handle.resolutionOrder());
                }
            }
            StepJoins.capture(next, handles);
        }
    }

    private StepResponse evaluate(Prepared restored, StepState previous, StepState.Builder next) {
        var state = restored.state();
        var run = restored.run();
        next.clearReconciliationReady();
        var handles = state.getAwaitableTable();
        try {
            var result = next.hasStart() ? run.start(restored.arguments()) : run.resume(state);
            if (result instanceof ContinuationResult) {
                run.capture(result, state);
                next.setCheckpoint(snapshot(state, handles));
            } else {
                SnapshotHandles.checkDepth(result, 2);
                checkResult(previous, result, PROGRAM_FAILED);
                next.setResult(external(StateValueCodec.toProto(result), PROGRAM_FAILED));
            }
        } catch (GuestPanic panic) {
            // next contains only the pre-evaluation ledger and the verified input resolution.
            // New operations in restored.actions() have never been committed.
            requestCancellation(next);
            next.clearBlockers().setPanic(panic.panic(next.getExecutionId()));
            return response(previous, next, List.of());
        } catch (StepException | IntegerLimits.Breach | InvalidPolicy e) {
            throw e;
        } catch (RuntimeException e) {
            throw new StepException(PROGRAM_FAILED, describe(e), e);
        }
        return response(previous, next, restored.actions());
    }

    private void checkResult(StepState state, Object result, StepException.Kind kind) {
        var type = state.hasChild() ? child(state.getChild().getFunction()).resultType() : module.resultType();
        if (!transfer.acceptsPayload(type, result)) {
            throw new StepException(kind, "Result does not match the compiled transfer contract");
        }
    }

    private static void checkBlockers(List<String> blockers) {
        if (blockers.isEmpty()) return;
        if (new HashSet<>(blockers).size() != blockers.size()
                || !HOST_BLOCKERS.containsAll(blockers)) {
            throw new StepException(INVALID_REQUEST, "Unknown or duplicate host blocker");
        }
    }

    private SpawnContract child(String function) {
        var contract = module.children().get(function);
        if (contract == null) throw new IllegalArgumentException("Unknown spawn target");
        return contract;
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

    private Prepared prepare(ResumableState state, List<Object> arguments, String function) {
        var actions = new Actions(state.getAwaitableTable(), transfer);
        return new Prepared(state, actions, new BytecodeProgram(module, actions, function), arguments);
    }

    private void checkSavedValues(StepState saved) {
        var profile = saved.getIntegerProfile();
        module.requirements().validate(profile);
        for (var argument : saved.getStart().getArgumentsList()) {
            IntegerLimits.checkValue(argument, profile, "start.arguments", "reject");
        }
        if (saved.hasResult()) IntegerLimits.checkValue(saved.getResult(), profile, "result", "reject");
        for (var operation : saved.getOperationsList()) {
            if (operation.getCommand().hasArgument()) {
                IntegerLimits.checkValue(operation.getCommand().getArgument(), profile, "command.argument", "reject");
            }
        }
        for (var handle : saved.getCheckpoint().getAwaitablesMap().values()) {
            if (handle.hasResult()) IntegerLimits.checkValue(handle.getResult(), profile, "awaitable.result", "reject");
        }
        for (var frame : saved.getCheckpoint().getFramesList()) {
            for (var local : frame.getLocalsMap().entrySet()) {
                // Only synthetic list indices and lengths are metadata. Other temporaries hold guest values.
                var key = local.getKey();
                if (key.equals(BytecodePlan.POSITION) || key.startsWith(BytecodePlan.PREDICATE_CURSOR)
                        || key.startsWith("$") && key.matches("[$](cursor|size)[0-9]+")) {
                    var value = local.getValue();
                    if (!value.hasLongValue() || value.getLongValue() < 0 || value.getLongValue() > Integer.MAX_VALUE) {
                        throw new IllegalArgumentException("Invalid list metadata");
                    }
                    continue;
                }
                IntegerLimits.checkValue(local.getValue(), profile, "locals." + key, "reject");
            }
        }
    }

    private record Position(Prepared continuation, Origins origins) {}

    // Only the step protocol can restore this state. Managed worker envelopes use a separate reader.
    private Position restore(StepState saved, boolean admission) {
        checkStoredSize(saved);
        if (saved.getReconciliationReady() && (!saved.hasCheckpoint()
                || !saved.getCheckpoint().hasAwaitedHandleId()
                || saved.getOperationsList().stream().noneMatch(op -> !op.getQueued() && op.getReplyDigest().isEmpty()))) {
            throw new StepException(INVALID_REQUEST, "Expected a parked wait and an outstanding operation");
        }
        var joinDepths = checkStateDepth(saved, false);
        if (!id().equals(saved.getModuleId())) {
            throw new StepException(WRONG_MODULE, "State belongs to a different module");
        }
        if (saved.getExecutionId().isBlank() || saved.getNextOperation() < 0
                || !saved.hasRandomCounter() || saved.getRandomCounter() < 0
                || !saved.hasCreatedAt() || !saved.getUnknownFields().asMap().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Invalid step state header");
        }
        try {
            validateProfile(saved.getIntegerProfile());
            // Fresh starts already checked module requirements and arguments before admission.
            if (!admission) checkSavedValues(saved);
            checkBlockers(saved.getBlockersList());
            var origins = checkOperations(saved, joinDepths);
            String function = null;
            if (saved.hasChild()) {
                var origin = saved.getChild();
                if (origin.getParentId().isBlank() || origin.getOrdinal() < 0 || !origin.getUnknownFields().asMap().isEmpty()
                        || !saved.getExecutionId().equals(AwaitableTable.stepOperationId(origin.getParentId(), origin.getOrdinal()))) {
                    throw new IllegalArgumentException("Invalid child identity");
                }
                function = origin.getFunction();
                child(function);
            }
            if (saved.hasStart()) {
                if (saved.getNextOperation() != 0 || saved.getRandomCounter() != 0
                        || !saved.getStart().getUnknownFields().asMap().isEmpty()) {
                    throw new IllegalArgumentException("Invalid start record");
                }
                var arguments = function == null ? entryArguments(saved.getStart()) : child(function).bind(
                        saved.getStart().getArgumentsList().stream().map(StepProgram::checkExternalValue).toList());
                origins.validate(new ReLangList(arguments));
                var initial = ResumableState.fromProto(ResumableStateProto.getDefaultInstance());
                return new Position(prepare(initial, arguments, function), origins);
            }
            if (isClosed(saved)) {
                if (saved.getBlockersCount() != 0 || !saved.getCanceled().getUnknownFields().asMap().isEmpty()) {
                    throw new IllegalArgumentException("Invalid terminal state");
                }
                if (saved.hasResult()) {
                    var value = checkExternalValue(saved.getResult());
                    checkResult(saved, value, INVALID_REQUEST);
                    origins.validate(value);
                }
                if (saved.hasPanic()) PanicRecords.validate(saved.getPanic(), saved.getExecutionId(), module.sources());
                return new Position(null, origins); // A closed execution has no continuation to prepare.
            }
            if (!saved.hasCheckpoint()) throw new IllegalArgumentException("Missing checkpoint");
            var checkpoint = saved.getCheckpoint();
            checkHandles(checkpoint, saved.getNextOperation(), saved.getReconciliationReady());
            var state = ResumableState.fromProto(checkpoint);
            origins.validateLocals(state);
            // Reject unknown fields and lossy or ambiguous values anywhere in the wire graph.
            if (!state.toProto().equals(checkpoint)) throw new IllegalArgumentException("Unsupported checkpoint data");
            var restored = prepare(state, List.of(), function);
            restored.run().validateStack(state);
            return new Position(restored, origins);
        } catch (StepException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new StepException(INVALID_REQUEST, describe(e), e);
        }
    }

    private static void requestCancellation(StepState.Builder next) {
        requestCancellation(next, "owner");
    }

    private static void requestCancellation(StepState.Builder next, String reason) {
        for (int i = 0; i < next.getOperationsCount(); i++) {
            var op = next.getOperations(i);
            if (op.getReplyDigest().isEmpty() && !op.getCancellationRequested()) {
                next.getOperationsBuilder(i).setCancellationRequested(true).setCancellationReason(reason);
            }
        }
    }

    /** Local failure data must agree with the compacted ledger even after the guest drops its handles. */
    private record Origins(String execution, String parent, Map<String, StepOperation> operations,
                           Map<String, StepTimer> timers, Map<String, StepReceive> receives,
                           Map<String, StepJoin> joins, Map<String, Integer> joinDepths,
                           Map<String, ReLangFailure> identities) {
        void validateLocals(ResumableState state) {
            for (var frame : state.framesInnermostFirst()) frame.getLocals().values().forEach(this::validate);
        }

        void validate(Object value) {
            ReLangFailure.forEach(value, failure -> validate(failure, false));
        }

        void validate(ReLangFailure failure, boolean settling) {
            var previous = identities.putIfAbsent(failure.id(), failure);
            if (previous != null && !previous.equals(failure)) {
                throw new IllegalArgumentException("Conflicting failure identity");
            }
            if (!execution.equals(failure.executionId())) return;
            failure.requireParent(parent);
            if (settling) return;
            var join = joins.get(failure.sourceId());
            if (join != null) {
                StepJoins.validateFailure(join, failure);
                return;
            }
            var receive = receives.get(failure.sourceId());
            if (receive != null) {
                if (!receive.hasCanceledAt() || !StepSignals.cancellation(execution, parent, receive).detail().equals(failure.detail())) {
                    throw new IllegalArgumentException("Unconfirmed receive cancellation");
                }
                return;
            }
            var timer = timers.get(failure.sourceId());
            if (timer != null) {
                if (!timer.hasCanceledAt() || !StepTimers.cancellation(execution, parent, timer).equals(failure)) {
                    throw new IllegalArgumentException("Unconfirmed timer cancellation");
                }
                return;
            }
            var source = operations.get(failure.sourceId());
            if (source == null || !source.getFailed()
                    || !source.getReplyDigest().equals(replyDigest(StateValueCodec.toProto(failure)))) {
                throw new IllegalArgumentException("Unconfirmed local failure origin");
            }
            if (failure.getMessage().equals("FunctionTimedOut") && !source.hasChildTimeoutAt()) {
                throw new IllegalArgumentException("Unconfirmed child deadline");
            }
            checkDispatch(failure, execution, source.getCommand());
            checkCancellation(failure, source, true);
        }
    }

    private static boolean validCancellation(StepOperation operation, boolean canceling, StepState state) {
        return switch (operation.getCancellationReason()) {
            case "" -> !operation.getCancellationRequested();
            case "requested" -> operation.getCancellationRequested();
            case "owner" -> operation.getCancellationRequested() && canceling;
            case "parent" -> operation.getCancellationRequested() && state.hasChild() && state.hasCanceled();
            default -> false;
        };
    }

    private Origins checkOperations(StepState state, Map<String, Integer> joinDepths) {
        if (state.getNextOperation() != (long) state.getOperationsCount() + state.getTimersCount()
                + state.getReceivesCount() + state.getJoinsCount()) {
            throw new IllegalArgumentException("Incomplete operation history");
        }
        var live = state.getCheckpoint().getAwaitablesMap();
        var canceling = TransitionEngine.cancelExternal(state.hasCanceled() || state.hasPanic(), state.getResult());
        var operations = new HashMap<String, StepOperation>();
        var orders = new HashSet<Long>();
        long previous = -1;
        for (var operation : state.getOperationsList()) {
            var command = operation.getCommand();
            var id = command.getOperationId();
            var ordinal = operation.getOrdinal();
            if (ordinal <= previous || ordinal >= state.getNextOperation()
                    || !id.equals(AwaitableTable.stepOperationId(state.getExecutionId(), ordinal))
                    || operations.put(id, operation) != null || command.getAction().isBlank()
                    || !validCancellation(operation, canceling, state)
                    || !operation.getUnknownFields().asMap().isEmpty() || !command.getUnknownFields().asMap().isEmpty()) {
                throw new IllegalArgumentException("Invalid step operation");
            }
            previous = ordinal;
            if (command.getIsSpawn()) {
                var contract = child(command.getAction());
                validateProfile(command.getSpawnProfile());
                if (command.hasTimeoutMillis() && !contract.deadlineSafe()) {
                    throw new IllegalArgumentException("Unsafe child deadline");
                }
            }
            if (command.getIsSpawn() != command.hasSpawnProfile() || !validBinding(command)
                    || command.hasDeadlineMillis() != command.hasTimeoutMillis()
                    || command.hasTimeoutMillis() && (command.getTimeoutMillis() <= 0
                    || operation.getCreatedAt() > Long.MAX_VALUE - command.getTimeoutMillis()
                    || command.getDeadlineMillis() != operation.getCreatedAt() + command.getTimeoutMillis())) {
                throw new IllegalArgumentException("Invalid dispatch deadline or binding");
            }
            if (operation.hasChildTimeoutAt()) {
                var fired = operation.getChildTimeoutAt();
                if (!command.getIsSpawn() || !command.hasTimeoutMillis() || fired < command.getDeadlineMillis()
                        || !operation.getFailed() || !operation.getCancellationRequested()
                        || !operation.getReplyDigest().equals(replyDigest(StateValueCodec.toProto(SpawnSupport.timeoutFailure(
                                state.getExecutionId(), parentId(state), id, command.getAction(), fired, command.getTimeoutMillis()))))) {
                    throw new IllegalArgumentException("Invalid child timeout");
                }
            }
            var order = operation.getResolutionOrder();
            if (operation.getReplyDigest().isEmpty()) {
                if (canceling && !operation.getCancellationRequested()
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
        StepDispatchLimits.validate(state);
        var timers = StepTimers.validate(state, operations, orders);
        var receives = StepSignals.validate(state, operations.keySet(), timers.keySet(), orders, transfer);
        var joins = StepJoins.validate(state, operations, orders);
        if (state.getResolutionCount() != orders.size()) {
            throw new IllegalArgumentException("Invalid resolution count");
        }
        var origins = new Origins(state.getExecutionId(), parentId(state), operations, timers, receives, joins, joinDepths, new HashMap<>());
        for (var message : state.getSignalsList()) origins.validate(checkExternalValue(message.getValue()));
        for (var operation : operations.values()) {
            if (!operation.getReplyDigest().isEmpty()) continue;
            var argument = checkExternalValue(operation.getCommand().getArgument());
            checkTransfer(argument);
            var action = operation.getCommand().getAction();
            if (operation.getCommand().getIsSpawn()) {
                if (!(argument instanceof ReLangList list)) throw new IllegalArgumentException("Expected child arguments");
                child(action).bind(list.elements());
                IntegerLimits.checkValue(operation.getCommand().getArgument(), operation.getCommand().getSpawnProfile(),
                        "spawn.arguments", "reject");
            } else if (ActionBinding.supports(action)) {
                ActionBinding.checkArgument(action, argument);
                if (ActionBinding.invalidUrl(action, argument)) throw new IllegalArgumentException("Invalid URL");
            }
            origins.validate(argument);
        }
        for (var handle : live.values()) {
            if (timers.containsKey(handle.getId()) || receives.containsKey(handle.getId())) continue;
            var join = joins.get(handle.getId());
            if (join != null) {
                if (handle.getStatus().equals("FAILED")) {
                    var failure = (ReLangFailure) checkExternalValue(handle.getResult());
                    failure.requireOrigin(state.getExecutionId(), join.getId());
                    origins.validate(failure);
                }
                continue;
            }
            var operation = operations.get(handle.getId());
            var order = handle.getResolutionOrder();
            if (operation == null || handle.getSequence() != operation.getOrdinal() + 1
                    || handle.getCreatedAt() != operation.getCreatedAt() || order != operation.getResolutionOrder()
                    || handle.getCancellationRequested() != operation.getCancellationRequested()
                    || !handle.getCancellationReason().equals(operation.getCancellationReason())
                    || handle.getStatus().equals("FAILED") != operation.getFailed()
                    || handle.hasResult() && !operation.getReplyDigest().equals(replyDigest(handle.getResult()))) {
                throw new IllegalArgumentException("Operation does not match live handle");
            }
            var command = operation.getCommand();
            if (handle.hasResult()) {
                var value = checkExternalValue(handle.getResult());
                checkTransfer(value);
                checkDispatch(value, state.getExecutionId(), command);
                origins.validate(value);
            }
            var expected = OperationProto.newBuilder().setKind("REQUEST").setName(command.getAction());
            if (command.getIsSpawn()) {
                var argument = handle.getOperation().getArgument();
                if (command.hasArgument() ? !command.getArgument().equals(argument)
                        : !operation.getArgumentDigest().equals(replyDigest(argument))) {
                    throw new IllegalArgumentException("Spawn arguments changed");
                }
                expected.setKind("SPAWN").setArgument(argument).setSpawnProfile(command.getSpawnProfile());
                if (handle.hasResult()) checkChildResult(command, checkExternalValue(handle.getResult()));
            }
            if (command.hasTimeoutMillis()) {
                expected.setDeadline(command.getDeadlineMillis()).setTimeoutMillis(command.getTimeoutMillis());
            }
            if (!handle.getOperation().equals(expected.build())) {
                throw new IllegalArgumentException("Live operation does not match dispatch");
            }
        }
        return origins;
    }

    private static void checkHandles(ResumableStateProto checkpoint, long next, boolean ready) {
        if (checkpoint.hasHeader() || checkpoint.hasSourceHash() || checkpoint.hasTerminalResult() || checkpoint.hasDispatchLimits()
                || checkpoint.getSignalsCount() != 0 || !checkpoint.getChecksum().isEmpty()) {
            throw new IllegalArgumentException("Unexpected worker state in step checkpoint");
        }
        var handles = checkpoint.getAwaitablesMap();
        if (checkpoint.hasAwaitedHandleId()) {
            var awaited = handles.get(checkpoint.getAwaitedHandleId());
            if (awaited == null || ready == awaited.getStatus().equals("PENDING")) {
                throw new IllegalArgumentException("Inconsistent wait readiness");
            }
        }
        var sequences = new HashSet<Long>();
        // The ledger validates shared success orders and distinct failure orders.
        // Each pending handle still occupies a creation slot.
        var maxOrder = next - handles.values().stream().filter(h -> h.getStatus().equals("PENDING")).count();
        for (var handle : handles.values()) {
            var pending = handle.getStatus().equals("PENDING");
            var failed = handle.getResult().hasFailure();
            if (handle.getId().isBlank()
                    || handle.getSequence() <= 0 || handle.getSequence() > next || !sequences.add(handle.getSequence())
                    || handle.getObservations() < 0
                    || pending && (handle.getObservations() != 0 || handle.getResolutionOrder() != 0)
                    || !pending && (handle.getResolutionOrder() <= 0 || handle.getResolutionOrder() > maxOrder)
                    || pending == handle.hasResult() || pending == handle.hasResolvedAt()
                    || handle.getStatus().equals("FAILED") != failed) {
                throw new IllegalArgumentException("Invalid step handle");
            }
        }
    }

    private int reservedStateSize(StepState state) {
        int size = state.getSerializedSize();
        // Any live position must still be able to record both blockers. Cancellation drops the
        // checkpoint, freeing more than each pending operation's flag in its required live handle.
        if (state.hasStart() || state.hasCheckpoint()) {
            for (var blocker : HOST_BLOCKERS) {
                if (!state.getBlockersList().contains(blocker)) {
                    size += CodedOutputStream.computeStringSize(StepState.BLOCKERS_FIELD_NUMBER, blocker);
                }
            }
            // The control record is outside S, but the host must still reopen the combined
            // terminal state. Include "p1." and unpadded base64url without allocating the ID.
            int idBytes = 3 + (4 * state.getExecutionIdBytes().size() + 2) / 3;
            int recordBytes = panicLocationBytes + fieldSize(PanicRecord.PANIC_ID_FIELD_NUMBER, idBytes);
            int panicBytes = fieldSize(StepState.PANIC_FIELD_NUMBER, recordBytes);
            if (size + panicBytes > MAX_STATE_BYTES) {
                // Frames and start arguments disappear on panic. A later settlement can only
                // shrink this projection after the host ledger fields are removed on restore.
                var terminal = state.toBuilder().clearPosition().clearBlockers();
                requestCancellation(terminal);
                StepTimers.close(terminal);
                StepSignals.close(terminal);
                size = Math.max(size, terminal.build().getSerializedSize() + panicBytes);
            }
        }
        return size;
    }

    private static int fieldSize(int field, int length) {
        return CodedOutputStream.computeTagSize(field) + CodedOutputStream.computeUInt32SizeNoTag(length) + length;
    }

    private void checkStoredSize(StepState state) {
        int size = reservedStateSize(state);
        if (size > MAX_STATE_BYTES && isClosed(state)) {
            checkRequestSize(size);
            // Only ledger fields may grow after closure. Keep charging the full outcome,
            // dispatch identities, deadlines and any arguments still awaiting a reply.
            var image = state.toBuilder().clearResolutionCount();
            for (var operation : image.getOperationsBuilderList()) {
                if (operation.hasChildTimeoutAt()) {
                    operation.clearChildTimeoutAt().clearCancellationRequested().clearCancellationReason();
                }
                if (!operation.getReplyDigest().isEmpty()) {
                    operation.clearReplyDigest().clearArgumentDigest().clearFailed().clearResolutionOrder();
                }
            }
            size = image.build().getSerializedSize();
        }
        checkStateSize(size);
    }

    // The protobuf reader allows 100 nested messages. Count from the request or response,
    // including the map entry enclosing a frame local or an awaitable result.
    static final int HANDLE_VALUE_DEPTH = 5;
    static final int MAX_JOIN_PAIRS = (100 - HANDLE_VALUE_DEPTH) / 2;

    private static Map<String, Integer> checkStateDepth(StepState state, boolean publishing) {
        for (var message : state.getSignalsList()) checkValueDepth(message.getValue(), HANDLE_VALUE_DEPTH);
        if (state.hasResult()) checkValueDepth(state.getResult(), 2);
        for (var argument : state.getStart().getArgumentsList()) checkValueDepth(argument, 3);
        for (var operation : state.getOperationsList()) {
            if (operation.getCommand().hasArgument()) checkValueDepth(operation.getCommand().getArgument(), 4);
        }
        for (var frame : state.getCheckpoint().getFramesList()) {
            for (var local : frame.getLocalsMap().values()) checkValueDepth(local, 5);
        }
        var depths = StepJoins.pendingDepths(state);
        for (var handle : state.getCheckpoint().getAwaitablesMap().values()) {
            if (handle.getOperation().hasArgument()) checkValueDepth(handle.getOperation().getArgument(), 6);
            if (handle.hasResult()) {
                // A receipt admitted before a join formed can sit in the queue.
                // Parking it must not charge for a product that may never be saved.
                // A failed race operand cannot contribute to a later success product.
                int reserve = publishing && !handle.getResult().hasFailure()
                        ? depths.getOrDefault(handle.getId(), 0) : 0;
                checkValueDepth(handle.getResult(), HANDLE_VALUE_DEPTH + reserve);
            }
        }
        return depths;
    }

    private static void checkValueDepth(LocalValue value, int depth) {
        if (depth > 100) throw new StepException(TOO_LARGE, "Value exceeds protobuf nesting limit");
        switch (value.getValueCase()) {
            case MAP_VALUE -> {
                if (depth == 100) throw new StepException(TOO_LARGE, "Map exceeds protobuf nesting limit");
                for (var entry : value.getMapValue().getEntriesList()) {
                    checkValueDepth(entry.getKey(), depth + 3);
                    checkValueDepth(entry.getValue(), depth + 3);
                }
            }
            case PRODUCT_VALUE, LIST_VALUE -> {
                var items = value.hasProductValue() ? value.getProductValue().getComponentsList()
                        : value.getListValue().getElementsList();
                if (depth == 100) throw new StepException(TOO_LARGE, "Collection exceeds protobuf nesting limit");
                for (var item : items) checkValueDepth(item, depth + 2);
            }
            case RECORD_VALUE, FAILURE -> {
                var record = value.hasFailure() ? value.getFailure() : value.getRecordValue();
                if (depth == 100) throw new StepException(TOO_LARGE, "Record exceeds protobuf nesting limit");
                for (var field : record.getFieldsList()) checkValueDepth(field.getValue(), depth + 3);
            }
            default -> { }
        }
    }

    private static void checkStateSize(int size) {
        if (size > MAX_STATE_BYTES) {
            throw new StepException(TOO_LARGE, "Workflow state exceeds " + MAX_STATE_BYTES + " bytes");
        }
    }

    private StepResponse response(StepState previous, StepState.Builder next, Actions actions) {
        int existing = next.getOperationsCount();
        next.setRandomCounter(actions.handles.randomCounter());
        next.setNextOperation(actions.handles.nextOperation()).addAllOperations(actions.operations);
        // The continuation may no longer retain a canceled alias. Use the evaluation table,
        // including new dispatches, to commit each withdrawal in guest resolution order.
        StepTimers.capture(next, actions.handles);
        StepSignals.capture(next, actions.handles);
        StepJoins.capture(next, actions.handles);
        for (int i = 0; i < next.getOperationsCount(); i++) {
            var op = next.getOperations(i);
            if (!op.getReplyDigest().isEmpty() || op.getCancellationRequested()) continue;
            var handle = actions.handles.get(op.getCommand().getOperationId());
            if (!handle.cancellationRequested()) continue;
            next.getOperationsBuilder(i).setCancellationRequested(true).setCancellationReason(handle.cancellationReason());
            if (!handle.isPending()) {
                compact(next.getOperationsBuilder(i), StateValueCodec.toProto(handle.getResult()), handle.resolutionOrder());
            }
        }
        if (TransitionEngine.cancelExternal(false, next.getResult())) requestCancellation(next);
        StepDispatchLimits.capture(next, existing, actions.handles.newDispatchLimits());
        StepDispatchLimits.refill(next);
        return response(previous, next, newCommands(previous, next.build()));
    }

    /** Derive the admission delta from two successive committed positions, including late refills. */
    public static List<Dispatch> newCommands(StepState previous, StepState next) {
        var commands = new ArrayList<Dispatch>();
        for (int i = 0; i < next.getOperationsCount(); i++) {
            var op = next.getOperations(i);
            if ((i >= previous.getOperationsCount() || previous.getOperations(i).getQueued())
                    && !op.getQueued() && op.getReplyDigest().isEmpty()) {
                commands.add(op.getCommand());
            }
        }
        return commands;
    }

    private StepResponse response(StepState previous, StepState.Builder next, List<Dispatch> created) {
        if (next.hasPanic() || next.hasCanceled() || next.hasResult()) {
            StepTimers.close(next);
            StepSignals.close(next);
        }
        var state = next.build();
        // Fail while the host still holds a state that it can submit again.
        var response = StepResponse.newBuilder().setState(state);
        StepTimers.commands(previous, response);
        checkStateDepth(state, !created.isEmpty() || response.getTimersCount() != 0);
        response.addAllCommands(created);
        var result = response.build();
        var bound = state.getIntegerProfile().getSnapshotBytes();
        if (result.getSerializedSize() + 8L > bound || reservedStateSize(state) > MAX_STATE_BYTES) {
            if (state.hasPanic()) return StepResponse.newBuilder().setTerminalPanic(state.getPanic()).build();
            throw new IntegerLimits.Breach(IntegerLimits.diagnostic("snapshot", bound, null, "suspend"));
        }
        return result;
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
        if (operation.getQueued()) return false;
        if (operation.getReplyDigest().isEmpty()) return operation.getCommand().equals(original);
        if (!operation.getCommand().equals(original.toBuilder().clearArgument().build())) return false;
        try {
            checkExternalValue(original.getArgument());
            return operation.getArgumentDigest().equals(replyDigest(original.getArgument()));
        } catch (StepException invalid) {
            return false;
        }
    }

    /** Validate a reply against its originating command before durable admission, including late replies. */
    public void validateReply(Completion reply, StepState state, Dispatch command) {
        var origins = restore(state, false).origins();
        validateReply(reply, origins, command, false);
        var depth = origins.joinDepths().get(reply.getOperationId());
        // Failures decide the join without entering its success product.
        if (depth != null && !reply.getValue().hasFailure()) {
            var operation = origins.operations().get(reply.getOperationId());
            if (operation != null && !operation.getReplyDigest().isEmpty()
                    && operation.getReplyDigest().equals(replyDigest(reply.getValue()))) return;
            checkValueDepth(reply.getValue(), HANDLE_VALUE_DEPTH + depth);
        }
    }

    /** Recheck a durable receipt. Later joins cannot retroactively change its admission budget.
     * Delivery checks the actual resulting checkpoint before publishing any commands. */
    public void validateQueuedReply(Completion reply, StepState state, Dispatch command) {
        validateReply(reply, restore(state, false).origins(), command, false);
    }

    private static void checkCancellation(Object value, StepOperation operation, boolean hostVerdict) {
        if (!(value instanceof ReLangFailure failure) || !failure.getMessage().equals("ActionCanceled")) return;
        // A fenced NoEffect can rely on a host request outside the saved guest position.
        // Its settled projection has the same proof, but an ordinary Completion does not.
        var expected = operation != null && operation.getCancellationRequested()
                ? operation.getCancellationReason() : hostVerdict ? "requested" : null;
        if (expected == null || !expected.equals(((ReLangRecord) failure.member("reason")).getField("code"))) {
            throw new IllegalArgumentException("Unconfirmed cancellation verdict");
        }
    }

    private void validateReply(Completion reply, Origins origins, Dispatch command, boolean hostVerdict) {
        var operation = origins.operations().get(reply.getOperationId());
        if (operation == null || !command.getOperationId().equals(reply.getOperationId())
                || !operation.getCommand().equals(command) && !matchesCommand(operation, command)) {
            throw new StepException(INVALID_REQUEST, "Mismatched command");
        }
        if (operation.getQueued() && !(hostVerdict && reply.getValue().getFailure().getTypeName().equals("ActionTimedOut"))) {
            throw new StepException(REJECTED_COMPLETION, "Action has not been admitted");
        }
        if (command.getIsSpawn() && !hostVerdict) throw new StepException(INVALID_REQUEST, "Expected child report");
        var value = decodeCompletion(reply);
        checkTransfer(value);
        if (command.getIsSpawn()) checkChildResult(command, value);
        try {
            ReLangFailure.requireExternal(value);
            checkDispatch(value, origins.execution(), command);
            if (!hostVerdict) TransitionEngine.checkProviderVerdict(value);
            checkCancellation(value, operation, hostVerdict);
            // Only the top-level failure can introduce a new local origin. Its identity must still be unique.
            ReLangFailure.forEach(value, failure -> origins.validate(failure, failure == value));
        } catch (IllegalArgumentException invalid) {
            throw new StepException(INVALID_REQUEST, describe(invalid), invalid);
        }
    }

    private static boolean validBinding(Dispatch command) {
        if (!command.getIsSpawn() && ActionBinding.supports(command.getAction())) {
            return command.getBindingVersion().equals(ActionBinding.version(command.getAction())) && command.hasTimeoutMillis()
                    && command.hasMaxAttempts() && command.getMaxAttempts() > 0
                    && command.hasDelayMillis() && validDelay(command.getMaxAttempts(), command.getDelayMillis());
        }
        return command.getBindingVersion().isEmpty() && !command.hasMaxAttempts() && !command.hasDelayMillis();
    }

    /** A nonzero delay is expanded into one entry per retry in the durable host manifest. */
    public static boolean validDelay(int attempts, long delay) {
        return delay == 0 || delay > 0 && attempts > 1 && attempts <= 1024;
    }

    private static String family(String action) {
        return ActionBinding.family(action, "dispatch");
    }

    private void checkChildResult(Dispatch command, Object value) {
        if (!(value instanceof ReLangFailure) && !transfer.acceptsPayload(child(command.getAction()).resultType(), value)) {
            throw new StepException(INVALID_REQUEST, "Unexpected child result type");
        }
    }

    private static void checkDispatch(Object value, String execution, Dispatch command) {
        var action = command.getAction();
        if (command.getIsSpawn()) {
            if (value instanceof ReLangFailure failure) {
                SpawnSupport.checkFailure(execution, command.getOperationId(), action, failure,
                        command.hasTimeoutMillis() ? command.getTimeoutMillis() : null);
            }
            return;
        }
        TransitionEngine.checkAction(value, execution, command.getOperationId(), family(action), action,
                command.hasTimeoutMillis() ? command.getTimeoutMillis() : null);
        if (ActionBinding.supports(action)) {
            ActionBinding.checkReply(action, command.hasArgument() ? checkExternalValue(command.getArgument()) : null, value);
        }
    }

    private void checkTransfer(Object value) {
        if (!transfer.transferableValue(value)) {
            throw new StepException(INVALID_REQUEST, "Invalid external value for this module");
        }
    }

    /** Wire-only validation for callers that already checked the module contract. */
    public static void validateCompletion(Completion reply) {
        decodeCompletion(reply);
    }

    private static Object decodeCompletion(Completion reply) {
        if (reply.getOperationId().isBlank() || !reply.getUnknownFields().asMap().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Invalid completion");
        }
        checkValueDepth(reply.getValue(), 2);
        return checkExternalValue(reply.getValue());
    }

    static Object checkExternalValue(LocalValue value) {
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

    private static Set<String> checkedIds(StepState previous, List<String> ids) {
        if (ids.isEmpty()) return Set.of();
        var remaining = new HashSet<String>();
        for (var operation : previous.getOperationsList()) remaining.add(operation.getCommand().getOperationId());
        String prior = "";
        for (var id : ids) {
            if (prior.compareTo(id) >= 0 || !remaining.remove(id)) {
                throw new StepException(INVALID_REQUEST, "Expected sorted, unique operation IDs from this execution");
            }
            prior = id;
        }
        return Set.copyOf(ids);
    }

    static Set<String> uncertainIds(StepRequest request) {
        var control = request.getControl();
        if (control.getUncertainOperationIdsCount() == 0) return Set.of();
        var ids = checkedIds(request.getState(), control.getUncertainOperationIdsList());
        if (control.getRevision() == 0 || control.getGeneration() == 0
                || control.getWithdrawableOperationIdsList().stream().anyMatch(ids::contains)
                || request.getState().getOperationsList().stream().anyMatch(op ->
                        (op.getQueued() || !op.getReplyDigest().isEmpty()) && ids.contains(op.getCommand().getOperationId()))) {
            throw new StepException(INVALID_REQUEST, "Expected uncertain pending operations at a committed revision");
        }
        return ids;
    }

    private List<Completion> settle(StepRequest request, StepState.Builder next, Set<String> canceled,
                                    Set<String> uncertain, Origins origins) {
        if (request.hasTick()) {
            var tick = request.getTick();
            var excluded = checkedIds(request.getState(), tick.getExcludedOperationIdsList());
            var settled = new ArrayList<Completion>();
            if (TransitionEngine.cancelExternal(next.hasCanceled() || next.hasPanic(), next.getResult())) {
                return List.of();
            }
            // A tick resolves the complete eligible batch in creation order before resuming the guest.
            for (int i = 0; i < next.getOperationsCount(); i++) {
                var operation = next.getOperations(i);
                var action = operation.getCommand();
                var id = action.getOperationId();
                if (!operation.getReplyDigest().isEmpty() || excluded.contains(id) || !action.hasDeadlineMillis()
                        || tick.getFiredAt() < action.getDeadlineMillis()) continue;
                // A cancellation request can still lose to a child deadline until absence or an outcome is proven.
                if (!action.getIsSpawn() && (operation.getCancellationRequested() || canceled.contains(id)
                        || uncertain.contains(id))) continue;
                var failure = action.getIsSpawn()
                        ? SpawnSupport.timeoutFailure(next.getExecutionId(), origins.parent(), id, action.getAction(),
                                tick.getFiredAt(), action.getTimeoutMillis())
                        : timeout(next.getExecutionId(), action, tick.getFiredAt()).withParent(origins.parent());
                try {
                    origins.validate(failure, true);
                } catch (IllegalArgumentException invalid) {
                    throw new StepException(INVALID_REQUEST, describe(invalid), invalid);
                }
                var reply = Completion.newBuilder().setOperationId(id).setValue(StateValueCodec.toProto(failure)).build();
                recordCompletion(next, i, reply);
                settled.add(reply);
            }
            return settled;
        }
        if (request.hasChildReported()) {
            var report = StepProtocol.childReport(request.getChildReported());
            for (int i = 0; i < next.getOperationsCount(); i++) {
                var operation = next.getOperations(i);
                var command = operation.getCommand();
                if (!command.getIsSpawn() || !command.getOperationId().equals(report.operationId())) continue;
                if (!operation.getReplyDigest().isEmpty()) return List.of();
                if (report.value() != null) {
                    checkValueDepth(report.value(), report.value().hasFailure() ? HANDLE_VALUE_DEPTH + 3 : HANDLE_VALUE_DEPTH);
                    checkTransfer(checkExternalValue(report.value()));
                }
                var value = SpawnSupport.outcome(next.getExecutionId(), origins.parent(), command.getAction(), request.getNowMillis(), report);
                var reply = Completion.newBuilder().setOperationId(report.operationId())
                        .setValue(StateValueCodec.toProto(value)).build();
                validateReply(reply, origins, command, true);
                IntegerLimits.checkValue(reply.getValue(), next.getIntegerProfile(), "child.result", "retain");
                recordCompletion(next, i, reply);
                return List.of(reply);
            }
            throw new StepException(REJECTED_COMPLETION, "Unknown child");
        }
        if (!request.hasCompletion() && !request.hasNoEffect()) return List.of();
        var reply = request.hasCompletion() ? request.getCompletion() : Completion.newBuilder()
                .setOperationId(request.getNoEffect().getOperationId()).setValue(request.getNoEffect().getFailure()).build();
        for (int i = 0; i < next.getOperationsCount(); i++) {
            var operation = next.getOperations(i);
            if (!operation.getCommand().getOperationId().equals(reply.getOperationId())) continue;
            if (operation.getCommand().getIsSpawn()) throw new StepException(INVALID_REQUEST, "Expected child report");
            if (operation.getQueued()) throw new StepException(REJECTED_COMPLETION, "Action has not been admitted");
            // Only a valid provider outcome can require retention. A malformed host verdict is refused.
            if (request.hasNoEffect()) validateProof(request, operation, canceled.contains(reply.getOperationId()));
            validateReply(reply, origins, operation.getCommand(), request.hasNoEffect());
            if (operation.getReplyDigest().isEmpty()) {
                IntegerLimits.checkValue(reply.getValue(), next.getIntegerProfile(),
                        request.hasCompletion() ? "completion.value" : "no_effect.failure", "retain");
            }
            if (!operation.getReplyDigest().isEmpty()) {
                if (operation.getReplyDigest().equals(replyDigest(reply.getValue()))) return List.of();
                throw new StepException(REJECTED_COMPLETION, "Conflicting completion");
            }
            recordCompletion(next, i, reply);
            return List.of(reply);
        }
        throw new StepException(REJECTED_COMPLETION, "Unknown operation");
    }

    private static ReLangFailure timeout(String execution, Dispatch action, long time) {
        return ReLangFailure.create("ActionTimedOut", execution, action.getOperationId(), time, Map.of(
                "actionType", family(action.getAction()), "actionName", action.getAction(),
                "timeout", new ReLangDuration(action.getTimeoutMillis())));
    }

    private static void validateProof(StepRequest request, StepOperation operation, boolean canceled) {
        var state = request.getState();
        var proof = request.getNoEffect();
        if (proof.getReservedBeforeClosure()) {
            var reason = operation.getCancellationReason();
            if (!state.hasCanceled() || !(reason.equals("owner") || state.hasChild() && reason.equals("parent"))) {
                throw new StepException(INVALID_REQUEST, "Expected prior reservation before owner cancellation");
            }
            operation = operation.toBuilder().clearCancellationRequested().clearCancellationReason().build();
        } else if (canceled && !operation.getCancellationRequested()) {
            operation = operation.toBuilder().setCancellationRequested(true).setCancellationReason("requested").build();
        }
        var supplied = checkExternalValue(proof.getFailure());
        if (!(supplied instanceof ReLangFailure failure)
                || !noEffectFailure(state, operation, request.getNowMillis(), failure).equals(failure)) {
            throw new StepException(INVALID_REQUEST, "Mismatched no-effect verdict");
        }
    }

    static String parentId(StepState state) {
        return state.hasChild() ? state.getChild().getParentId() : null;
    }

    public static ReLangFailure noEffectFailure(StepState state, StepOperation operation, long time, ReLangFailure failure) {
        return noEffectFailure(state.getExecutionId(), operation, time, failure).withParent(parentId(state));
    }

    /** Project an already fenced terminal verdict using the policy captured by the operation. */
    public static ReLangFailure noEffectFailure(String execution, StepOperation operation, long time, ReLangFailure failure) {
        var action = operation.getCommand();
        ReLangFailure expected;
        if (operation.getCancellationRequested()) {
            var reason = operation.getCancellationReason();
            expected = ReLangFailure.create("ActionCanceled", execution, action.getOperationId(), time, Map.of(
                    "actionType", family(action.getAction()), "actionName", action.getAction(), "canceledAt", new ReLangTimestamp(time),
                    "reason", new ReLangRecord("CancellationReason", Map.of("code", reason))));
        } else if (action.hasDeadlineMillis() && action.getDeadlineMillis() <= time) {
            expected = timeout(execution, action, time);
        } else if (ActionBinding.supports(action.getAction())) {
            if (failure == null || !failure.getMessage().equals("ActionFailed")
                    || !family(action.getAction()).equals(failure.member("actionType"))) {
                throw new StepException(INVALID_REQUEST, "Expected verified action error evidence");
            }
            expected = ReLangFailure.create("ActionFailed", execution, action.getOperationId(), time, Map.of(
                    "actionType", family(action.getAction()), "actionName", action.getAction(),
                    "actionError", failure.member("actionError")));
        } else {
            expected = ReLangFailure.dispatch(execution, action.getOperationId(), time, action.getAction(),
                    "Dispatch attempts exhausted");
        }
        return expected;
    }

    /**
     * Reconstruct the terminal ledger when the panic is stored outside the snapshot budget.
     */
    public StepState closePanic(StepState previous, StepResponse terminal) {
        if ((!previous.hasCheckpoint() && !previous.hasStart()) || !terminal.hasTerminalPanic()
                || terminal.hasJoinResolutionTime() != (previous.getJoinsCount() != 0 && terminal.getSettledActionsCount() != 0)
                || terminal.hasSettledTimer() && terminal.getSettledActionsCount() != 0
                || terminal.hasSettledSignal() && (!terminal.getSettledSignal().hasMatchedAt()
                    || terminal.hasSettledTimer() || terminal.getSettledActionsCount() != 0)
                || !terminal.toBuilder().clearSettledSignal().clearTerminalPanic().clearSettledTimer().clearSettledActions().clearJoinResolutionTime().build()
                        .equals(StepResponse.getDefaultInstance())) {
            throw new StepException(INVALID_REQUEST, "Expected an exclusive terminal panic and a live position");
        }
        var position = restore(previous, false);
        try {
            PanicRecords.validate(terminal.getTerminalPanic(), previous.getExecutionId(), module.sources());
        } catch (IllegalArgumentException invalid) {
            throw new StepException(INVALID_REQUEST, describe(invalid), invalid);
        }
        var next = applySettlements(previous, terminal, position.origins());
        if (terminal.hasJoinResolutionTime()) {
            propagate(previous, next, position.continuation().state().getAwaitableTable(),
                    terminal.getSettledActionsList(), terminal.getJoinResolutionTime());
        }
        if (terminal.hasSettledSignal()) {
            var event = terminal.getSettledSignal().toBuilder().clearMatchedAt().build();
            if (!StepSignals.eligible(previous, event)) throw new StepException(INVALID_REQUEST, "Repeated match");
            var handles = position.continuation().state().getAwaitableTable();
            propagate(previous, next, handles, List.of(), terminal.getSettledSignal().getMatchedAt());
            StepSignals.match(next, handles, event);
        }
        if (terminal.hasSettledTimer()) {
            var event = terminal.getSettledTimer();
            if (!StepTimers.due(previous, event)) throw new StepException(INVALID_REQUEST, "Repeated timer settlement");
            var handles = position.continuation().state().getAwaitableTable();
            propagate(previous, next, handles, List.of(), event.getFiredAt());
            fireTimer(next, handles, event);
        }
        requestCancellation(next);
        StepTimers.close(next);
        StepSignals.close(next);
        return next.clearReconciliationReady().clearBlockers().setPanic(terminal.getTerminalPanic()).build();
    }

    /**
     * Materialize the host ledger over an immutable, previously validated closed position.
     * The host may also retire a prevalidated oversized receipt after archiving the diagnostic.
     * Only digests go into this projection. No value enters the guest or replaces its outcome.
     */
    public StepState settleClosed(StepState previous, StepResponse response) {
        if (!isClosed(previous) || !response.hasState()
                || !response.toBuilder().clearState().clearSettledActions().clearCommands().build()
                        .equals(StepResponse.getDefaultInstance())) {
            throw new StepException(INVALID_REQUEST, "Expected a closed position and a ledger response");
        }
        var origins = restore(previous, false).origins();
        var next = applySettlements(previous, response, origins);
        StepDispatchLimits.refill(next);
        var projected = next.build();
        // Archived receipts can supply evidence alone. Their host reconstructs
        // new commands from the previous and returned positions.
        var archive = response.getState().equals(previous) && response.getCommandsCount() == 0;
        if (!archive && (!response.getState().equals(previous) && !response.getState().equals(projected)
                || !response.getCommandsList().equals(newCommands(previous, projected)))) {
            throw new StepException(INVALID_REQUEST, "Closed position changed outside its ledger");
        }
        return projected;
    }

    static boolean isClosed(StepState state) {
        return state.hasResult() || state.hasCanceled() || state.hasPanic();
    }

    private StepState.Builder applySettlements(StepState previous, StepResponse response, Origins origins) {
        var pending = new HashMap<String, Integer>();
        for (int i = 0; i < previous.getOperationsCount(); i++) {
            var operation = previous.getOperations(i);
            if (operation.getReplyDigest().isEmpty()) pending.put(operation.getCommand().getOperationId(), i);
        }
        var next = previous.toBuilder();
        for (var reply : response.getSettledActionsList()) {
            var index = pending.remove(reply.getOperationId());
            if (index == null) throw new StepException(INVALID_REQUEST, "Unknown or repeated settlement");
            if (childTimedOut(reply) && TransitionEngine.cancelExternal(previous.hasCanceled() || previous.hasPanic(),
                    previous.getResult())) throw new StepException(INVALID_REQUEST, "Inactive child deadline");
            validateReply(reply, origins, previous.getOperations(index).getCommand(), true);
            if (response.hasTerminalPanic()) {
                IntegerLimits.checkValue(reply.getValue(), previous.getIntegerProfile(), "settled_actions.value", "retain");
            }
            recordCompletion(next, index, reply);
        }
        return next;
    }

    private static boolean childTimedOut(Completion reply) {
        return reply.getValue().getFailure().getTypeName().equals("FunctionTimedOut");
    }

    private static void recordCompletion(StepState.Builder next, int index, Completion reply) {
        if (childTimedOut(reply)) {
            var operation = next.getOperationsBuilder(index);
            var failure = (ReLangFailure) StateValueCodec.fromProto(reply.getValue(), null);
            var meta = (ReLangRecord) failure.member("meta");
            var fired = ((ReLangTimestamp) meta.getField("failedAt")).toEpochMillis();
            if (!operation.getCommand().getIsSpawn() || !operation.getCommand().hasDeadlineMillis()
                    || fired < operation.getCommand().getDeadlineMillis()) {
                throw new StepException(INVALID_REQUEST, "Premature child timeout");
            }
            operation.setChildTimeoutAt(fired);
            if (!operation.getCancellationRequested()) operation.setCancellationRequested(true).setCancellationReason("requested");
        }
        var order = next.getResolutionCount() + 1;
        next.setResolutionCount(order);
        compact(next.getOperationsBuilder(index), reply.getValue(), order);
    }

    private static void compact(StepOperation.Builder operation, LocalValue value, long order) {
        var command = operation.getCommand();
        operation.clearQueued().setArgumentDigest(replyDigest(command.getArgument()))
                .setCommand(command.toBuilder().clearArgument())
                .setReplyDigest(replyDigest(value))
                .setResolutionOrder(order).setFailed(value.hasFailure());
    }

    // External values must be self-contained even inside nested products and records.
    private static LocalValue external(LocalValue value, StepException.Kind kind) {
        switch (value.getValueCase()) {
            case VALUE_NOT_SET, AWAITABLE_REF -> throw new StepException(kind, "Expected a self-contained value");
            case LIST_VALUE -> value.getListValue().getElementsList().forEach(v -> external(v, kind));
            case MAP_VALUE -> {
                for (var entry : value.getMapValue().getEntriesList()) {
                    external(entry.getKey(), kind);
                    external(entry.getValue(), kind);
                }
            }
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
        if (state.getAwaitedHandleId() != null) graph.include(handles.get(state.getAwaitedHandleId()));
        for (var handle : handles.getAll().values()) {
            if (handle.isPending()) graph.include(handle);
        }
        state.setAwaitableTable(graph.finish());
        return state.toProto();
    }

    private static final class InvalidPolicy extends RuntimeException {
        private final String action;
        private final String setting;
        private final boolean child;
        InvalidPolicy(String action, String setting) {
            this(action, setting, false);
        }
        InvalidPolicy(String action, String setting, boolean child) {
            this.child = child;
            this.action = action;
            this.setting = setting;
        }
    }

    /** Lives for a single call, including all nested guest functions. */
    static final class Actions {
        final AwaitableTable handles;
        private final List<StepOperation> operations = new ArrayList<>();
        private final Map<String, Long> deadlines = new HashMap<>();
        private Map<String, ActionTimeout> timeouts = Map.of();

        private final ValueTypeCheck transfer;

        Actions(AwaitableTable handles, ValueTypeCheck transfer) {
            this.handles = handles;
            this.transfer = transfer;
        }

        Long childTimeout(String function, boolean safe) {
            var timeout = deadlines.get(function);
            if (timeout != null && (!safe || invalidTimeout(timeout))) throw new InvalidPolicy(function, "deadline", true);
            return timeout;
        }

        AwaitableHandle spawn(String function, ReLangList arguments, boolean safe) {
            SnapshotHandles.checkDepth(arguments, 6);
            if (!transfer.transferableValue(arguments)) throw new StepException(PROGRAM_FAILED, "Invalid child arguments");
            var ordinal = handles.nextOperation();
            var timeout = childTimeout(function, safe);
            var handle = handles.spawn(function, arguments, timeout);
            var command = Dispatch.newBuilder().setOperationId(handle.getId()).setAction(function)
                    .setIsSpawn(true).setSpawnProfile(IntegerLimits.current())
                    .setArgument(external(StateValueCodec.toProto(arguments), PROGRAM_FAILED));
            if (timeout != null) command.setTimeoutMillis(timeout).setDeadlineMillis(handle.operation().deadline());
            operations.add(StepOperation.newBuilder().setCommand(command).setOrdinal(ordinal)
                    .setCreatedAt(handle.getCreatedAt()).build());
            return handle;
        }

        AwaitableHandle dispatch(String name, Object argument) {
            if (name.isBlank()) throw new StepException(PROGRAM_FAILED, "Missing action name");
            if (ActionBinding.supports(name)) throw new StepException(PROGRAM_FAILED, "Expected a linked action");
            return create(name, argument, null);
        }

        AwaitableHandle boundAction(String name, Object argument, ReLangDuration deadline) {
            ActionBinding.checkArgument(name, argument);
            return create(name, argument, deadline);
        }

        private AwaitableHandle create(String name, Object argument, ReLangDuration deadline) {
            SnapshotHandles.checkDepth(argument, 4);
            if (!transfer.transferableValue(argument)) {
                throw new StepException(PROGRAM_FAILED, "Action argument is not transferable");
            }
            var ordinal = handles.nextOperation();
            var bound = ActionBinding.supports(name);
            var policy = timeouts.getOrDefault(name, bound ? timeouts.get(family(name)) : null);
            if (policy == null) policy = ActionTimeout.getDefaultInstance();
            Long timeout = policy.hasTimeoutMillis() ? policy.getTimeoutMillis() : null;
            if (bound && timeout == null) timeout = PaymentBinding.DEFAULT.timeoutMillis();
            var attempts = policy.hasMaxAttempts() ? policy.getMaxAttempts() : PaymentBinding.DEFAULT.maxAttempts();
            var delay = policy.getDelayMillis();
            if (attempts <= 0) throw new InvalidPolicy(name, "maxAttempts");
            if (!validDelay(attempts, delay)) throw new InvalidPolicy(name, "delayMillis");
            if (timeout != null && invalidTimeout(timeout)) throw new InvalidPolicy(name, "deadline");
            var invalid = ActionBinding.invalidUrl(name, argument) || deadline != null && invalidTimeout(deadline.toMillis());
            if (!invalid && deadline != null && (timeout == null || deadline.toMillis() < timeout)) {
                timeout = deadline.toMillis();
            }
            var handle = handles.dispatch(name, timeout);
            var command = Dispatch.newBuilder().setOperationId(handle.getId()).setAction(name)
                    .setArgument(external(StateValueCodec.toProto(argument), PROGRAM_FAILED));
            if (bound) command.setBindingVersion(ActionBinding.version(name)).setMaxAttempts(attempts).setDelayMillis(delay);
            if (timeout != null) command.setTimeoutMillis(timeout).setDeadlineMillis(handle.operation().deadline());
            var operation = StepOperation.newBuilder().setCommand(command).setOrdinal(ordinal)
                    .setCreatedAt(handle.getCreatedAt());
            if (invalid) {
                // Preserve origin and allocation order, without ever publishing an intent.
                var failure = ActionBinding.invalid(handles.executionId(), handle.getId(), handle.getCreatedAt(), name, argument).withParent(handles.parentId());
                TransitionEngine.resolve(handle, failure);
                compact(operation, StateValueCodec.toProto(failure), handle.resolutionOrder());
            }
            operations.add(operation.build());
            return handle;
        }

        private boolean invalidTimeout(long millis) {
            return millis <= 0 || handles.now() > Long.MAX_VALUE - millis;
        }
    }
}
