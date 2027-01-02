package com.relang.nodes;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import com.relang.RuntimeIdentity;
import com.relang.module.ModuleBundle;
import com.relang.proto.ResumableStateProtos.*;

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

/** Portable continuation and its execution-local event journal. Legacy data is inspection-only. */
public class ResumableState implements Serializable {
    private static final long serialVersionUID = 4L;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();
    static final int SNAPSHOT_VERSION = 9;
    private static final String BACKEND = "bytecode";
    private static final String FRAME_LAYOUT = "named-sites-v2";
    public static final String DEFAULT_BINDINGS = "relang-builtins-v1";
    private final ArrayList<FrameState> frames = new ArrayList<>();
    private String sourceHash;
    private AwaitableTable awaitableTable;
    private String awaitedHandleId;
    private SnapshotHeader header;
    private Object terminalResult;

    public static String computeSourceHash(String sourceCode) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(sourceCode.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public SnapshotHeader header() { return header; }
    public Object terminalResult() { return terminalResult; }
    public boolean closed() {
        return terminalResult != null || header != null && (header.hasPanic() || header.getLifecycle().equals("CANCELED"));
    }
    public String getSourceHash() { return sourceHash; }
    public void setSourceHash(String sourceHash) { this.sourceHash = sourceHash; }
    public AwaitableTable getAwaitableTable() { return awaitableTable; }
    public void setAwaitableTable(AwaitableTable table) { this.awaitableTable = table; }
    public String getAwaitedHandleId() { return awaitedHandleId; }
    public void setAwaitedHandleId(String id) { this.awaitedHandleId = id; }
    public void pushFrame(FrameState frame) { frames.add(frame); }
    public List<FrameState> framesInnermostFirst() { return List.copyOf(frames.reversed()); }
    public FrameState popFrame() { return frames.removeLast(); }
    public FrameState peekFrame() { return frames.isEmpty() ? null : frames.getLast(); }
    public boolean isEmpty() { return frames.isEmpty(); }
    public int getFrameCount() { return frames.size(); }

    private ByteString continuationHash() {
        var builder = ResumableStateProto.newBuilder();
        for (var frame : frames) builder.addFrames(frame.toProto());
        if (awaitedHandleId != null) builder.setAwaitedHandleId(awaitedHandleId);
        return SnapshotCodec.checksum(builder.build());
    }

    static String codeVersion(String sourceDigest, String bindings) {
        return computeSourceHash(RuntimeIdentity.VERSION + ":" + sourceDigest + ":" + bindings);
    }

    public void capture(String sourceDigest, String bindings, SnapshotHeader previous,
                        AwaitableTable table, Object terminal) {
        require(terminal != null || awaitedHandleId != null || isEmpty() && previous == null,
                "Suspension requires an awaited operation");
        sourceHash = sourceDigest;
        terminalResult = terminal;
        awaitableTable = table;
        if (!table.managed() && table.nextOperation() < 0) {
            table.commitDispatchLimits(awaitedHandleId);
        }
        var time = table.now();
        var lifecycle = terminal instanceof ReLangFailure ? "FAILED" : terminal != null ? "COMPLETED"
                : awaitedHandleId == null ? "RUNNING" : "WAITING";
        var builder = previous == null ? SnapshotHeader.newBuilder().setSnapshotVersion(SNAPSHOT_VERSION)
                .setBackend(BACKEND).setFrameLayout(FRAME_LAYOUT).setBindingVersion(bindings)
                .setIntegerProfile(IntegerLimits.current())
                .setCodeVersion(codeVersion(sourceDigest, bindings)).setExecutionId(table.executionId()).setCreatedAt(table.createdAt())
                : previous.toBuilder();
        header = builder.setCapturedAt(time).setStateVersion(Math.incrementExact(builder.getStateVersion()))
                .setRandomCounter(table.randomCounter())
                .setLifecycle(lifecycle).setContinuationHash(continuationHash()).build();
    }

    void start(String sourceDigest, String entry, String arguments, String bindings, AwaitableTable table) {
        capture(sourceDigest, bindings, null, table, null);
        header = header.toBuilder().setLifecycle("RUNNING")
                .setStartEntry(entry).setStartArguments(arguments).build();
    }

    void startChild(ResumableStateProto parent, AwaitableHandleProto handle, AwaitableTable table) {
        var owner = parent.getHeader();
        var operation = handle.getOperation();
        table.parentId(owner.getExecutionId());
        capture(parent.getSourceHash(), owner.getBindingVersion(), null, table, null);
        var child = header.toBuilder().setParentExecutionId(owner.getExecutionId())
                .setChildOrdinal(handle.getSequence() - 1).setChildFunction(operation.getName())
                .addAllChildArguments(operation.getArgument().getListValue().getElementsList());
        if (owner.hasStartEntry()) {
            child.setStartEntry(owner.getStartEntry()).setStartArguments(owner.getStartArguments());
        }
        header = child.build();
    }

    public boolean starting() { return header.getLifecycle().equals("RUNNING"); }
    public boolean hostBlocked() { return header.getHostBlockersCount() != 0; }

    // A ready but parked caller must be allowed to withdraw queued work first.
    private boolean mayRefill() {
        return closed() ? header.getLifecycle().equals("COMPLETED")
                : awaitedHandleId != null && awaitableTable.get(awaitedHandleId).isPending();
    }

    void settleDispatch() {
        awaitableTable.dispatchLimits().settle(mayRefill());
    }

    void hostBlockers(List<String> blockers) {
        header = header.toBuilder().clearHostBlockers().addAllHostBlockers(blockers).build();
    }

    void advanceRevision(boolean canceled) {
        var next = header.toBuilder().setStateVersion(Math.incrementExact(header.getStateVersion()))
                .setCapturedAt(awaitableTable.now());
        if (canceled) next.setLifecycle("CANCELED").setCanceledAt(next.getCapturedAt()).clearHostBlockers();
        header = next.build();
    }

    void migrateProfile(com.relang.proto.ResumableStateProtos.IntegerProfile profile) {
        // The unlinked host hold is a snapshot limit. Input-specific limits
        // live in the delivery ledger and are rechecked separately.
        var previous = header.getIntegerProfile();
        header = header.toBuilder().setIntegerProfile(IntegerLimits.validate(profile)).build();
        if (profile.getSnapshotBytes() > previous.getSnapshotBytes()) {
            hostBlockers(header.getHostBlockersList().stream().filter(reason -> !reason.equals("ResourceLimit")).toList());
        }
        advanceRevision(false);
    }

    void cancelStart() {
        header = header.toBuilder().setLifecycle("CANCELED").setCanceledAt(header.getCapturedAt()).build();
    }

    void panic(PanicRecord record) {
        frames.clear();
        awaitedHandleId = null;
        awaitableTable.close(true);
        awaitableTable.dispatchLimits().settle(false);
        header = header.toBuilder().setLifecycle("PANICKED").setPanic(record)
                .clearHostBlockers().setContinuationHash(continuationHash()).build();
    }

    public void verify(String source, String bindings) {
        verifyModule(computeSourceHash(source), bindings);
        validate();
        if (header.hasPanic()) {
            try {
                Map<String, String> sources;
                if (header.hasStartEntry()) {
                    var pathMap = new HashMap<String, String>();
                    var bundle = ModuleBundle.decode(source.substring(0, source.lastIndexOf("\n// ")));
                    bundle.sources().forEach((module, text) -> pathMap.put(ModuleBundle.path(module), text));
                    sources = pathMap;
                } else {
                    sources = Map.of("module.re", source);
                }
                PanicRecords.validate(header.getPanic(), header.getExecutionId(), sources);
            } catch (IllegalArgumentException | IndexOutOfBoundsException invalid) {
                throw new SnapshotException(header, "Invalid panic location");
            }
        }
    }

    /** Check the identity of the compiled program before interpreting its saved site IDs. */
    public void verifyModule(String expectedSourceHash, String bindings) {
        if (!expectedSourceHash.equals(sourceHash)) {
            throw new StateCodeMismatchException("[RL3006] IncompatibleCode: Source code has changed since suspension. Use the original source.");
        }
        require(header != null, "Legacy snapshot");
        require(header.getBackend().equals(BACKEND) && header.getFrameLayout().equals(FRAME_LAYOUT),
                "Incompatible checkpoint layout");
        require(header.getBindingVersion().equals(bindings), "IncompatibleCode: host bindings changed");
        require(header.getCodeVersion().equals(codeVersion(sourceHash, bindings)), "IncompatibleCode: compiled build changed");
    }

    private void restoreCancellation(AwaitableHandle handle, boolean requested, String reason) {
        require(requested == !reason.isEmpty(), "Mismatched cancellation request and reason");
        if (!requested) return;
        try {
            handle.requestCancellation(reason);
        } catch (IllegalArgumentException invalid) {
            throw new SnapshotException(header, invalid.getMessage());
        }
    }

    private void require(boolean valid, String reason) {
        if (!valid) throw new SnapshotException(header, reason);
    }

    private void validateValue(Object value, FailureGraph graph) {
        graph.accept(value);
        require(StateValueCodec.findUnsupported(value, awaitableTable) == null, "Unsupported value or foreign handle");
    }

    private void requireSupportedVersion() {
        require(header != null, "Unsupported snapshot version");
        if (header.getSnapshotVersion() != SNAPSHOT_VERSION) {
            throw SnapshotException.unsupportedVersion(header, "Unsupported snapshot version");
        }
    }

    private void validateTimer(AwaitableHandle handle) {
        var op = handle.operation();
        require(op.name().isEmpty() && op.maxAttempts() == 0 && op.timeoutMillis() == null
                && op.attempts().isEmpty(), "Unexpected timer policy");
        var matches = switch (op.argument()) {
            case ReLangTimestamp instant -> op.deadline() == instant.toEpochMillis();
            case ReLangDuration delay -> {
                try {
                    yield op.deadline() == Math.addExact(handle.getCreatedAt(), delay.toMillis());
                } catch (ArithmeticException overflow) {
                    yield false;
                }
            }
            case null, default -> false;
        };
        require(matches, "Invalid timer deadline");
        if (handle.isResolved()) {
            require(handle.getResult() instanceof ReLangTimestamp fired
                    && fired.toEpochMillis() == handle.resolvedAt()
                    && handle.resolvedAt() >= op.deadline(), "Invalid timer firing");
        } else if (handle.isFailed()) {
            require(AwaitableHandle.canceledFailure(awaitableTable.executionId(), handle.getId(), handle.resolvedAt(),
                    "timer", ReLangNone.SINGLETON, "requested").withParent(awaitableTable.parentId()).equals(handle.getResult()), "Invalid timer cancellation");
        }
    }

    public void validate() {
        validate(false);
    }

    private void validate(boolean checkpointProjection) {
        requireSupportedVersion();
        require(header.getStateVersion() > 0 && !header.getExecutionId().isBlank() && sourceHash != null
                && header.getCreatedAt() == awaitableTable.createdAt()
                && header.getExecutionId().equals(awaitableTable.executionId()), "Invalid execution identity");
        require(header.hasRandomCounter() && header.getRandomCounter() == awaitableTable.randomCounter()
                && (!starting() || header.getRandomCounter() == 0), "Invalid random counter");
        require(header.getContinuationHash().equals(continuationHash()), "Corrupt continuation");
        require(header.hasStartEntry() == header.hasStartArguments()
                && (!header.hasStartEntry() || !header.getStartEntry().isBlank() && !header.getStartArguments().isBlank()),
                "Invalid root start record");
        require(header.hasParentExecutionId() == header.hasChildFunction()
                && header.hasChildFunction() == header.hasChildOrdinal()
                && (!header.hasChildFunction() ? header.getChildArgumentsCount() == 0
                : !header.getParentExecutionId().isBlank() && !header.getChildFunction().isBlank()
                && header.getParentExecutionId().equals(awaitableTable.parentId()) && header.getChildOrdinal() >= 0
                && header.getExecutionId().equals(AwaitableTable.stepOperationId(
                        header.getParentExecutionId(), header.getChildOrdinal()))), "Invalid child start record");
        var blockers = new HashSet<String>();
        for (var blocker : header.getHostBlockersList()) {
            require(!closed() && blockers.add(blocker) && (blocker.equals("InvalidPolicy") || blocker.equals("ResourceLimit")),
                    "Invalid suspension reason");
        }
        var phase = header.getLifecycle();
        require(header.hasCanceledAt() == phase.equals("CANCELED"), "Invalid cancellation lifecycle");
        require(header.hasPanic() == phase.equals("PANICKED"), "Invalid panic lifecycle");
        try {
            IntegerLimits.validate(header.getIntegerProfile());
            if (header.hasPanic()) PanicRecords.validate(header.getPanic(), header.getExecutionId());
        } catch (IllegalArgumentException invalid) {
            throw new SnapshotException(header, invalid.getMessage());
        }
        require(switch (phase) {
            case "RUNNING" -> (header.hasStartEntry() || header.hasChildFunction()) && awaitedHandleId == null && isEmpty()
                    && awaitableTable.getAll().isEmpty() && !closed();
            case "WAITING" -> awaitedHandleId != null && awaitableTable.get(awaitedHandleId) != null && !isEmpty() && !closed();
            case "CHECKPOINT" -> false; // Reserved by contract 08. Only operation waits can have saved frames.
            case "COMPLETED" -> isEmpty() && terminalResult != null && !(terminalResult instanceof ReLangFailure);
            case "FAILED" -> isEmpty() && terminalResult instanceof ReLangFailure;
            case "CANCELED" -> terminalResult == null;
            case "PANICKED" -> terminalResult == null && awaitedHandleId == null && isEmpty();
            default -> false;
        }, "Invalid lifecycle or awaited handle");
        var graph = new FailureGraph(false);
        for (var argument : header.getChildArgumentsList()) {
            IntegerLimits.checkValue(argument, header.getIntegerProfile(), "child", "reject");
            validateValue(ManagedTransition.decode(argument), graph);
        }
        for (var frame : frames) {
            frame.getLocals().values().forEach(value -> validateValue(value, graph));
            frame.validatePositions(awaitedHandleId);
        }
        validateValue(terminalResult, graph);
        var orders = new HashSet<Long>();
        var resolutionOrders = new HashSet<Long>();
        for (var handle : awaitableTable.getAll().values()) {
            var op = handle.operation();
            if (checkpointProjection) {
                require(!handle.cancellationRequested() && op.attempts().isEmpty(), "Unexpected host evidence in checkpoint");
            }
            validateValue(handle.getResult(), graph);
            validateValue(op.argument(), graph);
            if (op.kind() == Operation.Kind.TIMER) validateTimer(handle);
            require((op.kind() == Operation.Kind.SPAWN) == (op.spawnProfile() != null), "Missing or unexpected spawn profile");
            if (op.kind() == Operation.Kind.SPAWN) {
                var timeout = op.timeoutMillis();
                require(timeout == null ? op.deadline() == 0 : timeout > 0
                        && handle.getCreatedAt() <= Long.MAX_VALUE - timeout
                        && op.deadline() == handle.getCreatedAt() + timeout, "Invalid child deadline");
                if (handle.getResult() instanceof ReLangFailure failed && failed.getMessage().equals("FunctionTimedOut")) {
                    require(timeout != null && handle.resolvedAt() >= op.deadline()
                            && (checkpointProjection || handle.cancellationRequested())
                            && failed.equals(SpawnSupport.timeoutFailure(awaitableTable.executionId(),
                                    awaitableTable.parentId(), handle.getId(), op.name(), handle.resolvedAt(), timeout)),
                            "Invalid child timeout");
                }
                require(op.argument() instanceof ReLangList && !op.name().isBlank()
                        && op.maxAttempts() == 0 && handle.getId().equals(AwaitableTable.stepOperationId(
                        header.getExecutionId(), handle.sequence() - 1)), "Invalid child intent");
                var arguments = StateValueCodec.toProto(op.argument());
                IntegerLimits.checkValue(arguments, op.spawnProfile(), "spawn", "reject");
                ManagedTransition.decode(arguments);
            }
            require(!handle.getId().isBlank() && handle.sequence() > 0 && orders.add(handle.sequence()), "Invalid handle identity");
            require(handle.observations() >= 0 && (!handle.isPending() || handle.observations() == 0), "Invalid read count");
            require(handle.isPending() ? handle.resolutionOrder() == 0 : handle.resolutionOrder() > 0, "Invalid resolution order");
            require(handle.isPending() == (handle.getResult() == null)
                    && handle.isFailed() == (handle.getResult() instanceof ReLangFailure), "Invalid resolution");
            var composite = op.kind() == Operation.Kind.AND || op.kind() == Operation.Kind.OR;
            require(switch (handle.cancellationReason()) {
                case "" -> true;
                case "owner", "parent" -> closed()
                        && (handle.cancellationReason().equals("owner") || header.hasChildFunction() && phase.equals("CANCELED"))
                        && (op.kind() == Operation.Kind.REQUEST || op.kind() == Operation.Kind.SPAWN
                        || handle.isPending() && (op.kind() == Operation.Kind.TIMER || op.kind() == Operation.Kind.RECEIVE));
                case "requested" -> switch (op.kind()) {
                    case SPAWN -> true;
                    case REQUEST -> !handle.isPending() || op.uncertain();
                    case TIMER, RECEIVE -> handle.isFailed();
                    default -> false;
                };
                default -> false;
            }, "Invalid cancellation state");
            require(composite ? op.children().size() >= 2 : op.children().isEmpty(), "Invalid branch count");
            for (var child : op.children()) {
                var branch = awaitableTable.get(child);
                require(branch != null && branch.sequence() < handle.sequence(), "Invalid branch reference");
            }
            // Only a success propagated by a direct child may share that child's position.
            // A composite constructed after its operands settled has a position of its own.
            boolean propagated = false;
            if (op.kind() == Operation.Kind.AND && !handle.isFailed()) {
                var children = op.children().stream().map(awaitableTable::get).toList();
                if (handle.isResolved()) {
                    require(children.stream().allMatch(child -> child.isResolved() && child.getResult() != null
                            && child.resolutionOrder() <= handle.resolutionOrder())
                            && handle.getResult().equals(ReLangProduct.fold(children.stream()
                                    .map(AwaitableHandle::getResult).toList())), "Invalid join result");
                    propagated = children.stream().anyMatch(child -> child.resolutionOrder() == handle.resolutionOrder());
                } else if (!closed()) {
                    // A closed owner may record late evidence without building unused products.
                    require(children.stream().noneMatch(AwaitableHandle::isFailed)
                            && children.stream().anyMatch(AwaitableHandle::isPending), "Missing join decision");
                }
            }
            if (op.kind() == Operation.Kind.OR && !handle.isFailed()) {
                var children = op.children().stream().map(awaitableTable::get).toList();
                var winner = AwaitableTable.firstSuccess(children);
                if (handle.isResolved()) {
                    require(winner != null && winner.getId().equals(op.winner())
                            && winner.resolutionOrder() <= handle.resolutionOrder()
                            && handle.getResult().equals(winner.getResult()), "Invalid race winner");
                    propagated = winner.resolutionOrder() == handle.resolutionOrder();
                } else {
                    // Only canceled or panicked owners may detach an unused graph before recording late evidence.
                    var detached = phase.equals("CANCELED") || phase.equals("PANICKED");
                    require(op.winner().isEmpty() && (detached || winner == null
                            && children.stream().anyMatch(AwaitableHandle::isPending)), "Missing race decision");
                }
            } else if (op.kind() != Operation.Kind.AND || !handle.isFailed()) {
                require(op.winner().isEmpty(), "Unexpected composite decision");
            }
            require(handle.isPending() || propagated || resolutionOrders.add(handle.resolutionOrder()),
                    handle.isFailed() ? "Duplicate failure order" : "Duplicate resolution order");
            if (handle.getResult() instanceof ReLangFailure failure) {
                try {
                    handle.checkFailure(failure, checkpointProjection);
                } catch (IllegalArgumentException invalid) {
                    throw new SnapshotException(header, invalid.getMessage());
                }
            }
            if (op.kind() != Operation.Kind.REQUEST && op.kind() != Operation.Kind.SPAWN) {
                require(op.timeoutMillis() == null, "Unexpected operation timeout");
            }
            if (op.kind() == Operation.Kind.REQUEST) {
                if (ActionBinding.supports(op.name())) {
                    try {
                        ActionBinding.checkArgument(op.name(), op.argument());
                        if (ActionBinding.invalidUrl(op.name(), op.argument())) {
                            var expected = ActionBinding.invalid(header.getExecutionId(), handle.getId(),
                                    handle.getCreatedAt(), op.name(), op.argument()).withParent(awaitableTable.parentId());
                            require(op.attempts().isEmpty() && handle.getResult() instanceof ReLangFailure failed
                                    && expected.detail().equals(failed.detail()), "Invalid URL outcome");
                        }
                        if (!handle.isPending()) ActionBinding.checkReply(op.name(), op.argument(), handle.getResult());
                    } catch (IllegalArgumentException invalid) {
                        throw new SnapshotException(header, invalid.getMessage());
                    }
                }
                var timeout = op.timeoutMillis();
                require(timeout != null && timeout > 0 && handle.getCreatedAt() <= Long.MAX_VALUE - timeout
                        && op.deadline() == handle.getCreatedAt() + timeout, "Invalid request deadline");
                require(op.argument() != null && op.maxAttempts() > 0 && !op.name().isBlank()
                        && op.attempts().size() <= op.maxAttempts(), "Invalid operation policy");
                var attempts = op.attempts();
                var attemptIds = new HashSet<String>();
                for (var attempt : attempts) {
                    require(!attempt.id().isBlank() && attemptIds.add(attempt.id()) && attempt.startedAt() < op.deadline()
                            && (attempt.outcome() == Operation.Outcome.UNKNOWN
                                ? attempt.evidence().isEmpty() : !attempt.evidence().isBlank())
                            && (attempt == attempts.getLast() || attempt.outcome() == Operation.Outcome.INVALIDATED)
                            && (attempt.outcome() != Operation.Outcome.CONFIRMED || !handle.isPending()), "Invalid attempt history");
                }
                require(!op.uncertain() || handle.isPending(), "Uncertain operation already resolved");
            } else require(op.attempts().isEmpty(), "Unexpected attempt");
        }
        // Worker snapshots retain every handle, so no committed position can disappear.
        require(resolutionOrders.size() == awaitableTable.resolutionCount(), "Missing resolution order");
        try {
            awaitableTable.dispatchLimits().validate(mayRefill());
            for (var group : awaitableTable.dispatchLimits().groups()) {
                IntegerLimits.checkValue(StateValueCodec.toProto(group.limit()), header.getIntegerProfile(), "limit", "reject");
            }
        } catch (IllegalArgumentException invalid) {
            throw new SnapshotException(header, invalid.getMessage());
        }
        var deliveries = new HashSet<String>();
        for (var signal : awaitableTable.signals()) {
            validateValue(signal.value(), graph);
            if (signal.consumedBy().isEmpty()) continue;
            var target = awaitableTable.get(signal.consumedBy());
            require(deliveries.add(signal.consumedBy()) && target != null && target.isResolved()
                    && target.operation().kind() == Operation.Kind.RECEIVE
                    && target.operation().name().equals(signal.type()), "Invalid signal consumption");
        }
        graph.checkOrigins(awaitableTable, null);
    }

    private void decoded(ByteString checksum, boolean checkpointProjection) {
        if (header == null) {
            require(checksum.isEmpty(), "Missing snapshot header");
            return;
        }
        if (awaitableTable == null) awaitableTable = new AwaitableTable();
        require(header.getRandomCounter() >= 0, "Invalid random counter");
        awaitableTable.restoreRandomCounter(header.getRandomCounter());
        awaitableTable.executionId(header.getExecutionId());
        if (header.hasParentExecutionId()) awaitableTable.parentId(header.getParentExecutionId());
        awaitableTable.createdAt(header.getCreatedAt());
        awaitableTable.markCommitted(awaitedHandleId);
        validate(checkpointProjection);
        require(!checksum.isEmpty() && checksum.equals(toProto().getChecksum()), "Corrupt checkpoint checksum");
    }

    public String toJson() {
        var root = new JsonObject();
        if (sourceHash != null) root.addProperty("sourceHash", sourceHash);
        if (header != null) {
            root.add("header", SnapshotCodec.header(header));
            root.add("dispatchLimits", SnapshotCodec.dispatchLimits(awaitableTable.dispatchLimits()));
            root.addProperty("checksum", HexFormat.of().formatHex(toProto().getChecksum().toByteArray()));
        }
        var stack = new JsonArray();
        for (var frame : frames) stack.add(frame.toJsonObject());
        root.add("frames", stack);
        if (awaitedHandleId != null) root.addProperty("awaitedHandleId", awaitedHandleId);
        if (terminalResult != null) root.add("terminalResult", StateValueCodec.toJson(terminalResult));
        if (awaitableTable != null && !awaitableTable.isEmpty()) {
            var handles = new JsonObject();
            for (var handle : awaitableTable.getAll().values()) {
                var obj = new JsonObject();
                obj.addProperty("id", handle.getId());
                obj.addProperty("createdAt", handle.getCreatedAt());
                obj.addProperty("sequence", handle.sequence());
                obj.addProperty("observations", handle.observations());
                obj.addProperty("cancellationRequested", handle.cancellationRequested());
                obj.addProperty("cancellationReason", handle.cancellationReason());
                obj.addProperty("status", handle.getStatus().name());
                obj.add("operation", SnapshotCodec.operation(handle.operation()));
                if (!handle.isPending()) {
                    obj.addProperty("resolutionOrder", handle.resolutionOrder());
                    obj.addProperty("resolvedAt", handle.resolvedAt());
                    obj.add("result", StateValueCodec.toJson(handle.getResult()));
                }
                handles.add(handle.getId(), obj);
            }
            root.add("awaitables", handles);
            var events = new JsonArray();
            for (var signal : awaitableTable.signals()) {
                var event = new JsonObject();
                event.addProperty("id", signal.id());
                event.addProperty("type", signal.type());
                event.add("value", StateValueCodec.toJson(signal.value()));
                event.addProperty("consumedBy", signal.consumedBy());
                events.add(event);
            }
            root.add("signals", events);
        }
        return GSON.toJson(root);
    }

    public static ResumableState fromJson(String json) {
        return fromJson(json, false);
    }

    private static ResumableState fromJson(String json, boolean checkpointProjection) {
        var root = JsonParser.parseString(json).getAsJsonObject();
        var state = new ResumableState();
        if (root.has("header")) state.header = SnapshotCodec.header(root.getAsJsonObject("header"));
        if (root.has("sourceHash")) state.sourceHash = root.get("sourceHash").getAsString();
        if (root.has("awaitedHandleId")) state.awaitedHandleId = root.get("awaitedHandleId").getAsString();
        var table = new AwaitableTable();
        if (root.has("awaitables")) {
            var handles = root.getAsJsonObject("awaitables");
            var ordered = handles.entrySet().stream().sorted(Comparator.comparingLong(e ->
                    e.getValue().getAsJsonObject().has("sequence") ? e.getValue().getAsJsonObject().get("sequence").getAsLong() : 0)).toList();
            for (var entry : ordered) {
                var obj = entry.getValue().getAsJsonObject();
                var id = obj.get("id").getAsString();
                state.require(entry.getKey().equals(id), "Mismatched handle ID");
                table.register(new AwaitableHandle(id, obj.get("createdAt").getAsLong(),
                        AwaitableHandle.Status.valueOf(obj.get("status").getAsString()), null));
            }
            for (var entry : ordered) {
                var obj = entry.getValue().getAsJsonObject();
                var h = table.get(entry.getKey());
                if (obj.has("observations")) h.restoreObservations(obj.get("observations").getAsLong());
                state.restoreCancellation(h, obj.has("cancellationRequested") && obj.get("cancellationRequested").getAsBoolean(),
                        obj.has("cancellationReason") ? obj.get("cancellationReason").getAsString() : "");
                if (obj.has("operation")) table.attach(h, obj.get("sequence").getAsLong(),
                        SnapshotCodec.operation(obj.getAsJsonObject("operation"), table));
                if (obj.has("result")) h.restoreResult(StateValueCodec.fromJson(obj.get("result"), table),
                        obj.has("resolvedAt") ? obj.get("resolvedAt").getAsLong() : 0,
                        obj.has("resolutionOrder") ? obj.get("resolutionOrder").getAsLong() : 0);
            }
        }
        if (state.header != null) {
            state.require(root.has("dispatchLimits") && root.get("dispatchLimits").isJsonArray(), "Missing dispatch limits");
            SnapshotCodec.restoreDispatchLimits(table.dispatchLimits(), root.getAsJsonArray("dispatchLimits"));
        }
        if (root.has("signals")) {
            for (var elem : root.getAsJsonArray("signals")) {
                var s = elem.getAsJsonObject();
                table.restoreSignal(new AwaitableTable.Signal(s.get("id").getAsString(), s.get("type").getAsString(),
                        StateValueCodec.fromJson(s.get("value"), table), s.get("consumedBy").getAsString()));
            }
        }
        state.awaitableTable = table;
        for (var elem : root.getAsJsonArray("frames")) state.pushFrame(FrameState.fromJsonObject(elem.getAsJsonObject(), table));
        if (root.has("terminalResult")) state.terminalResult = StateValueCodec.fromJson(root.get("terminalResult"), table);
        state.decoded(root.has("checksum") ? ByteString.copyFrom(HexFormat.of().parseHex(root.get("checksum").getAsString()))
                : ByteString.EMPTY, checkpointProjection);
        if (state.header != null) state.require(json.equals(state.toJson()), "Noncanonical JSON checkpoint");
        return state;
    }

    /** Worker checkpoint bytes exclude host signals, attempts and publication fences. */
    ResumableState checkpointView() {
        var original = toProto();
        var copy = original.toBuilder().clearSignals().clearChecksum();
        for (var entry : original.getAwaitablesMap().entrySet()) {
            var handle = entry.getValue().toBuilder().clearCancellationRequested().clearCancellationReason();
            handle.getOperationBuilder().clearAttempts();
            copy.putAwaitables(entry.getKey(), handle.build());
        }
        copy.setChecksum(SnapshotCodec.checksum(copy.build()));
        return fromProto(copy.build(), true);
    }

    /** Decode only the worker's charged mirror. Recovery always uses the authoritative journal state. */
    static ResumableState readCheckpointView(byte[] bytes, boolean protobuf) throws InvalidProtocolBufferException {
        var image = protobuf ? fromProtoBytes(bytes, true) : fromJson(new String(bytes, StandardCharsets.UTF_8), true);
        image.requireSupportedVersion();
        return image;
    }

    public ResumableStateProto toProto() {
        var builder = ResumableStateProto.newBuilder();
        if (sourceHash != null) builder.setSourceHash(sourceHash);
        if (header != null) {
            builder.setHeader(header);
            builder.setDispatchLimits(SnapshotCodec.proto(awaitableTable.dispatchLimits()));
        }
        if (awaitedHandleId != null) builder.setAwaitedHandleId(awaitedHandleId);
        if (terminalResult != null) builder.setTerminalResult(StateValueCodec.toProto(terminalResult));
        for (var frame : frames) builder.addFrames(frame.toProto());
        if (awaitableTable != null) {
            for (var h : awaitableTable.getAll().values()) {
                var entry = AwaitableHandleProto.newBuilder().setId(h.getId()).setCreatedAt(h.getCreatedAt())
                        .setStatus(h.getStatus().name()).setSequence(h.sequence()).setObservations(h.observations())
                        .setResolutionOrder(h.resolutionOrder()).setCancellationRequested(h.cancellationRequested())
                        .setCancellationReason(h.cancellationReason())
                        .setOperation(SnapshotCodec.proto(h.operation()));
                if (!h.isPending()) entry.setResult(StateValueCodec.toProto(h.getResult())).setResolvedAt(h.resolvedAt());
                builder.putAwaitables(h.getId(), entry.build());
            }
            for (var signal : awaitableTable.signals()) {
                builder.addSignals(SignalProto.newBuilder().setId(signal.id()).setType(signal.type())
                        .setValue(StateValueCodec.toProto(signal.value())).setConsumedBy(signal.consumedBy()));
            }
        }
        if (header != null) builder.setChecksum(SnapshotCodec.checksum(builder.build()));
        return builder.build();
    }

    public static ResumableState fromProto(ResumableStateProto proto) {
        return fromProto(proto, false);
    }

    private static ResumableState fromProto(ResumableStateProto proto, boolean checkpointProjection) {
        var state = new ResumableState();
        if (proto.hasHeader()) {
            state.header = proto.getHeader();
            state.requireSupportedVersion();
        }
        if (proto.hasSourceHash()) state.sourceHash = proto.getSourceHash();
        if (proto.hasAwaitedHandleId()) state.awaitedHandleId = proto.getAwaitedHandleId();
        var table = new AwaitableTable();
        var ordered = proto.getAwaitablesMap().values().stream().sorted(Comparator.comparingLong(AwaitableHandleProto::getSequence)).toList();
        for (var h : ordered) {
            state.require(h.equals(proto.getAwaitablesMap().get(h.getId())), "Mismatched handle ID");
            table.register(new AwaitableHandle(h.getId(), h.getCreatedAt(), AwaitableHandle.Status.valueOf(h.getStatus()), null));
        }
        for (var h : ordered) {
            var handle = table.get(h.getId());
            handle.restoreObservations(h.getObservations());
            state.restoreCancellation(handle, h.getCancellationRequested(), h.getCancellationReason());
            if (h.hasOperation()) table.attach(handle, h.getSequence(), SnapshotCodec.operation(h.getOperation(), table));
            if (h.hasResult()) handle.restoreResult(StateValueCodec.fromProto(h.getResult(), table), h.getResolvedAt(), h.getResolutionOrder());
        }
        state.require(proto.hasHeader() == proto.hasDispatchLimits(), "Missing or unexpected dispatch limits");
        for (var group : proto.getDispatchLimits().getGroupsList()) {
            state.require(group.getLimit().hasLongValue() || group.getLimit().hasBigIntegerValue(), "Invalid dispatch limit");
            table.dispatchLimits().restore(new DispatchLimits.Group(ManagedTransition.decode(group.getLimit()),
                    group.getMembersList(), group.getOccupiedList()));
        }
        state.require(SnapshotCodec.proto(table.dispatchLimits()).equals(proto.getDispatchLimits()), "Invalid dispatch limits");
        for (var s : proto.getSignalsList()) table.restoreSignal(new AwaitableTable.Signal(s.getId(), s.getType(),
                StateValueCodec.fromProto(s.getValue(), table), s.getConsumedBy()));
        state.awaitableTable = table;
        for (var frame : proto.getFramesList()) state.pushFrame(FrameState.fromProto(frame, table));
        if (proto.hasTerminalResult()) state.terminalResult = StateValueCodec.fromProto(proto.getTerminalResult(), table);
        if (proto.hasHeader()) state.require(proto.getChecksum().equals(SnapshotCodec.checksum(proto.toBuilder().clearChecksum().build())),
                "Corrupt checkpoint checksum");
        state.decoded(proto.getChecksum(), checkpointProjection);
        return state;
    }

    public static ResumableState fromProtoBytes(byte[] bytes) throws InvalidProtocolBufferException {
        return fromProtoBytes(bytes, false);
    }

    private static ResumableState fromProtoBytes(byte[] bytes, boolean checkpointProjection) throws InvalidProtocolBufferException {
        var state = fromProto(ResumableStateProto.parseFrom(bytes), checkpointProjection);
        if (state.header != null) state.require(Arrays.equals(bytes, state.toProtoBytes()), "Noncanonical protobuf checkpoint");
        return state;
    }

    public byte[] toProtoBytes() { return SnapshotCodec.canonical(toProto()); }
}
