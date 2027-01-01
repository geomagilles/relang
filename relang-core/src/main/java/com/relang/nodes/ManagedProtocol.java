package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.*;
import com.relang.module.ModuleLaunch;
import com.relang.proto.ResumableStateProtos.AwaitableHandleProto;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Projects a single worker call using its validated snapshots. The worker remains responsible
 * for admission, scheduling and durable commits. This adapter does no I/O or guest evaluation.
 */
public final class ManagedProtocol {
    private ManagedProtocol() {}

    /** A named root is admitted separately from its first Resume. Scripts start immediately. */
    public static Start start(ResumableStateProto initial) {
        var header = initial.getHeader();
        if (header.hasChildFunction()) {
            return new Start(header.getExecutionId(), header.getChildArgumentsList(), header.getHostBlockersList(), true);
        }
        var arguments = header.hasStartArguments()
                ? IntegerLimits.evaluate(header.getIntegerProfile(), () -> ModuleLaunch.arguments(header.getStartArguments())
                        .stream().map(StateValueCodec::toProto).toList())
                : List.<LocalValue>of();
        return new Start(header.getExecutionId(), arguments, header.getHostBlockersList(), header.hasStartEntry());
    }

    /** Check ownership and the observable creation times before assigning command keys. */
    public static Result<ResumableStateProto> project(ResumableStateProto before, Envelope input, ResumableStateProto after) {
        if (!after.getHeader().getExecutionId().equals(input.executionId())) {
            return new Rejected<>("Event belongs to another execution");
        }
        if (before == null && after.getHeader().getCreatedAt() != input.timestamp()) {
            return new Rejected<>("Root creation time differs from Start emission time");
        }
        for (var handle : after.getAwaitablesMap().values()) {
            if (before != null && before.containsAwaitables(handle.getId())) continue;
            if (handle.getCreatedAt() != input.timestamp()) {
                return new Rejected<>("New handle creation time differs from event emission time");
            }
        }
        return project(before, input.event(), after);
    }

    /** Compare states on either side of one event, excluding the separate provider send. */
    public static Result<ResumableStateProto> project(ResumableStateProto before, Event event, ResumableStateProto after) {
        if (before == null) {
            if (!(event instanceof Start) || after.getHeader().getStateVersion() != 1 || !start(after).equals(event)) {
                return new Rejected<>("Expected an admitted start");
            }
        } else if (event instanceof Start || !sameExecution(before, after) || !matches(before, event, after)) {
            return new Rejected<>("Event does not match the worker transition");
        }
        return new Applied<>(after, commands(before, after));
    }

    public static Result<ResumableStateProto> guestError(ResumableStateProto before, Envelope input,
                                                       ResumableStateProto after, String diagnostic) {
        if (!after.getHeader().getExecutionId().equals(input.executionId())) {
            return new Rejected<>("Event belongs to another execution");
        }
        return guestError(before, input.event(), after, diagnostic);
    }

    /** Consume input on guest error only for a verified verdict or sender proof of non-invocation. */
    public static Result<ResumableStateProto> guestError(ResumableStateProto before, Event event,
                                                       ResumableStateProto after, String diagnostic) {
        if (before != null && sameExecution(before, after)
                && (event instanceof ChildReported || event instanceof Confirmed || event instanceof Invalidated || event instanceof Withdrawn)
                && after.getHeader().getStateVersion() > before.getHeader().getStateVersion()
                && before.getHeader().getContinuationHash().equals(after.getHeader().getContinuationHash())
                && before.getAwaitablesMap().keySet().equals(after.getAwaitablesMap().keySet())
                && matches(before, event, after)) {
            return new EvidenceCommitted<>(after, diagnostic, commands(before, after));
        }
        return new Rejected<>(diagnostic);
    }

    private static boolean sameExecution(ResumableStateProto before, ResumableStateProto after) {
        var previous = before.getHeader();
        var next = after.getHeader();
        return (!previous.hasPanic() || previous.getPanic().equals(next.getPanic()))
                && previous.getExecutionId().equals(next.getExecutionId())
                && previous.getParentExecutionId().equals(next.getParentExecutionId())
                && previous.getChildFunction().equals(next.getChildFunction())
                && previous.getChildArgumentsList().equals(next.getChildArgumentsList())
                && previous.getChildOrdinal() == next.getChildOrdinal()
                && previous.getCodeVersion().equals(next.getCodeVersion())
                && previous.getIntegerProfile().equals(next.getIntegerProfile())
                && (before.equals(after) || next.getStateVersion() == previous.getStateVersion() + 1);
    }

    private static boolean matches(ResumableStateProto before, Event event, ResumableStateProto after) {
        var prior = before.getAwaitablesMap();
        var unchanged = before.getHeader().getStateVersion() == after.getHeader().getStateVersion();
        var handles = after.getAwaitablesMap();
        var wasCanceled = before.getHeader().getLifecycle().equals("CANCELED");
        var canceled = after.getHeader().getLifecycle().equals("CANCELED");
        return switch (event) {
            case Tick ignored -> false;
            case NoEffect ignored -> false;
            case Start ignored -> false;
            case Resume ignored -> unchanged || !canceled && !before.hasTerminalResult()
                    && before.getHeader().getHostBlockersCount() == 0 && after.getHeader().getHostBlockersCount() == 0
                    && (!before.hasAwaitedHandleId() || prior.get(before.getAwaitedHandleId()).hasResult())
                    && before.getSignalsList().equals(after.getSignalsList())
                    && prior.values().stream().allMatch(h -> {
                        var next = handles.get(h.getId());
                        return next != null && h.getOperation().getAttemptsList().equals(next.getOperation().getAttemptsList())
                                && (h.hasResult() == next.hasResult() || next.getCancellationRequested()
                                    || settledByChildren(h, next, after));
                    });
            case Cancel ignored -> unchanged ? canceled || after.hasTerminalResult() || after.getHeader().hasPanic() : canceled && !wasCanceled;
            case SetBlockers e -> after.getHeader().getHostBlockersList().equals(e.blockers())
                    && (unchanged || before.getHeader().getLifecycle().equals(after.getHeader().getLifecycle())
                    && !before.getHeader().getHostBlockersList().equals(e.blockers()));
            case Completion e -> {
                var h = handles.get(e.operationId());
                yield pendingOrDuplicate(before, h, unchanged) && h.getOperation().getKind().equals("LOCAL")
                        && h.getResult().equals(e.value());
            }
            case ChildReported e -> {
                var h = handles.get(e.operationId());
                if (!pendingOrDuplicate(before, h, unchanged) || !h.getOperation().getKind().equals("SPAWN")) yield false;
                if (unchanged && h.getResult().getFailure().getTypeName().equals("FunctionTimedOut")) yield true;
                var outcome = SpawnSupport.outcome(after.getHeader().getExecutionId(),
                        after.getHeader().hasParentExecutionId() ? after.getHeader().getParentExecutionId() : null,
                        h.getOperation().getName(), h.getResolvedAt(), e);
                yield h.getResult().equals(StateValueCodec.toProto(outcome));
            }
            case TimerFired e -> {
                var h = handles.get(e.operationId());
                if (!pendingOrDuplicate(before, h, unchanged)) yield false;
                var op = h.getOperation();
                if (e.firedAt() < op.getDeadline()) yield false;
                yield switch (Operation.Kind.valueOf(op.getKind())) {
                    case SPAWN -> op.hasTimeoutMillis() && prior.get(h.getId()).getOperation().equals(op)
                            && (unchanged || h.getCancellationRequested() && h.getResolvedAt() == e.firedAt()
                            && h.getResult().equals(StateValueCodec.toProto(SpawnSupport.timeoutFailure(
                                    after.getHeader().getExecutionId(),
                                    after.getHeader().hasParentExecutionId() ? after.getHeader().getParentExecutionId() : null,
                                    h.getId(), op.getName(), e.firedAt(), op.getTimeoutMillis()))));
                    case TIMER -> h.getResult().hasTimestampMillis() && h.getResult().getTimestampMillis() == e.firedAt();
                    case REQUEST -> h.getResult().getFailure().getTypeName().equals("ActionTimedOut")
                            && failureTime(h) == e.firedAt()
                            && op.getAttemptsList().stream().allMatch(a -> a.getOutcome().equals("INVALIDATED"))
                            && prior.get(h.getId()).getOperation().getAttemptsList().equals(op.getAttemptsList());
                    default -> false;
                };
            }
            case SignalAccepted e -> (unchanged || after.getSignalsCount() == before.getSignalsCount() + 1
                    && after.getSignalsList().getLast().getId().equals(e.id()))
                    && after.getSignalsList().stream().anyMatch(s ->
                    s.getId().equals(e.id()) && s.getType().equals(e.type()) && sameSignalValue(s.getValue(), e.value()));
            case SignalMatched e -> pendingOrDuplicate(before, handles.get(e.operationId()), unchanged)
                    && after.getSignalsList().stream().anyMatch(s ->
                    s.getId().equals(e.signalId()) && s.getConsumedBy().equals(e.operationId()));
            case Confirmed e -> {
                var h = handles.get(e.operationId());
                yield (unchanged || verdict(prior.get(e.operationId()), e.attemptId(), "UNKNOWN", ""))
                        && verdict(h, e.attemptId(), "CONFIRMED", e.receipt()) && h.getResult().equals(e.value());
            }
            case Withdrawn e -> withdrawn(before, e, after);
            case Invalidated e -> e.noEffect() && e.fenced()
                    && (unchanged || verdict(prior.get(e.operationId()), e.attemptId(), "UNKNOWN", ""))
                    && verdict(handles.get(e.operationId()), e.attemptId(), "INVALIDATED", e.evidence());
        };
    }

    // A resumed expression may withdraw inputs shared with an older composite.
    // The composite then settles by propagation without a new external completion.
    private static boolean settledByChildren(AwaitableHandleProto prior, AwaitableHandleProto next,
                                             ResumableStateProto after) {
        if (prior.hasResult() || !next.hasResult()) return false;
        var children = prior.getOperation().getChildrenList().stream().map(after::getAwaitablesOrThrow);
        return switch (prior.getOperation().getKind()) {
            case "OR" -> next.getResult().getFailure().getTypeName().equals("OrFailed")
                    && children.allMatch(child -> child.getResult().hasFailure());
            case "AND" -> next.getResult().getFailure().getTypeName().equals("AndFailed")
                    && children.anyMatch(child -> child.getId().equals(next.getOperation().getWinner())
                            && child.getResult().hasFailure());
            default -> false;
        };
    }

    private static boolean sameSignalValue(LocalValue saved, LocalValue incoming) {
        if (saved.equals(incoming)) return true;
        // Worker equality ignores record field order. Reject lossy decoding, e.g. repeated field names.
        try {
            var value = StateValueCodec.fromProto(incoming, null);
            return value instanceof ReLangRecord && StateValueCodec.toProto(value).equals(incoming)
                    && value.equals(StateValueCodec.fromProto(saved, null));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            // An unset LocalValue decodes to null, which list elements cannot contain.
            return false;
        }
    }

    // Only the original sender knows that it never invoked the provider. The durable change
    // removes exactly its provisional attempt while preserving the previous attempt budget.
    private static boolean withdrawn(ResumableStateProto before, Withdrawn event, ResumableStateProto after) {
        var old = before.getAwaitablesMap().get(event.operationId());
        var next = after.getAwaitablesMap().get(event.operationId());
        if (!verdict(old, event.attemptId(), "UNKNOWN", "") || old.getCancellationRequested()
                || next == null) return false;
        var operation = old.getOperation();
        if (!operation.toBuilder().removeAttempts(operation.getAttemptsCount() - 1).build().equals(next.getOperation())) {
            return false;
        }
        if (!next.hasResult()) return true;
        // Removing the final unknown attempt can wake a continuation that withdraws this same request.
        var time = after.getHeader().getCapturedAt();
        return next.getStatus().equals("FAILED") && next.getResolvedAt() == time
                && next.getCancellationRequested() && next.getCancellationReason().equals("requested")
                && next.getResult().equals(StateValueCodec.toProto(AwaitableHandle.canceledFailure(
                        after.getHeader().getExecutionId(), event.operationId(), time, ActionBinding.family(operation.getName(), "host"), operation.getName(), "requested")
                        .withParent(after.getHeader().hasParentExecutionId() ? after.getHeader().getParentExecutionId() : null)));
    }

    private static long failureTime(AwaitableHandleProto handle) {
        var failure = (ReLangFailure) StateValueCodec.fromProto(handle.getResult(), null);
        var meta = (ReLangRecord) failure.detail().getField("meta");
        return ((ReLangTimestamp) meta.getField("failedAt")).toEpochMillis();
    }

    private static boolean pendingOrDuplicate(ResumableStateProto before, AwaitableHandleProto handle, boolean unchanged) {
        if (handle == null || !handle.hasResult()) return false;
        var prior = before.getAwaitablesMap().get(handle.getId());
        return prior != null && (unchanged || !prior.hasResult());
    }

    private static boolean verdict(AwaitableHandleProto handle, String id, String outcome, String evidence) {
        if (handle == null || handle.getOperation().getAttemptsCount() == 0) return false;
        var last = handle.getOperation().getAttemptsList().getLast();
        return last.getId().equals(id) && last.getOutcome().equals(outcome) && last.getEvidence().equals(evidence);
    }

    private static List<Command> commands(ResumableStateProto before, ResumableStateProto after) {
        var commands = new ArrayList<Command>();
        // The serialized protobuf map has no ordering contract. The sequence survives both codecs.
        var handles = after.getAwaitablesMap().values().stream()
                .sorted(Comparator.comparingLong(AwaitableHandleProto::getSequence)).toList();
        for (var h : handles) {
            var id = h.getId();
            var old = before == null ? null : before.getAwaitablesMap().get(id);
            var op = h.getOperation();
            var kind = Operation.Kind.valueOf(op.getKind());
            if (old == null && !h.hasResult() && !h.getCancellationRequested()) {
                switch (kind) {
                    case SPAWN -> commands.add(new Spawn(id, op.getName(), op.getArgument(), op.getSpawnProfile(),
                            op.hasTimeoutMillis() ? op.getTimeoutMillis() : null,
                            op.hasTimeoutMillis() ? op.getDeadline() : null));
                    case REQUEST -> commands.add(new Dispatch(id, op.getName(), op.getArgument(),
                            new Managed(after.getHeader().getBindingVersion(), op.getMaxAttempts(), op.getDeadline())));
                    case TIMER -> commands.add(new RegisterTimer(id, op.getDeadline()));
                    case RECEIVE -> commands.add(new RegisterReceive(id, op.getName()));
                    case LOCAL, AND, OR -> { }
                }
            } else if (h.getCancellationRequested()
                    && (old == null ? kind == Operation.Kind.SPAWN : !old.getCancellationRequested())) {
                switch (kind) {
                    case REQUEST, SPAWN -> commands.add(new RequestCancellation(id));
                    case TIMER, RECEIVE -> commands.add(new Release(id));
                    case LOCAL, AND, OR -> { }
                }
            }
        }
        return commands;
    }
}
