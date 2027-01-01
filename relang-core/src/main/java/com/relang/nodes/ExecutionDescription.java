package com.relang.nodes;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/** A payload-free projection of a committed execution, never a view of live guest data. */
public record ExecutionDescription(String executionId, String parentId, long createdAt, String codeVersion,
                                   long revision, String state, List<String> blockers, List<String> waitIds,
                                   List<Decision> decisions, List<Work> outstanding, List<Work> history,
                                   List<String> causeIds, String panicId, List<Blocker> blockerDetails) {
    public record Blocker(String id, String reason, String operationId, String deliveryId,
                          com.relang.proto.StepProtos.ResourceDiagnostic diagnostic) {}
    public record Decision(String id, String kind, List<String> children, String winner, String outcome) {}
    public record Attempt(String id, long startedAt, String outcome) {}
    public record Work(String id, String kind, long ordinal, boolean cancellationRequested, String outcome,
                       long deadline, int maxAttempts, List<Attempt> attempts, List<String> causeIds) {}

    /** The durable reason codes determine the diagnostic. No raw guest or provider text is included. */
    public List<String> diagnostics() {
        return diagnostics(blockers);
    }

    public static List<String> diagnostics(List<String> blockers) {
        return blockers.stream().map(reason -> switch (reason) {
            case "ResourceLimit" -> "A compatible resource profile migration is required.";
            case "InvalidPolicy" -> "Repair the deployment policy and revalidate it before resuming.";
            case "OutcomeUnknown" -> "Reconcile the uncertain provider attempt before resuming.";
            case "Wait" -> "The awaited operation is pending.";
            case "PROGRAM_FAILED", "INTEGRITY_FAULT", "TRANSPORT_LIMIT" ->
                    "The execution is quarantined. Inspect the retained input before cancellation.";
            default -> throw new IllegalStateException("Unknown suspension reason");
        }).toList();
    }

    static ExecutionDescription from(ResumableState saved, String codeVersion) {
        return from(saved, codeVersion, List.of(), java.util.Set.of());
    }

    static ExecutionDescription from(ResumableState saved, String codeVersion, List<Blocker> details,
                                     java.util.Set<String> retained) {
        var header = saved.header();
        var table = saved.getAwaitableTable();
        var reasons = new ArrayList<>(header.getHostBlockersList());
        for (var detail : details) {
            if (!detail.reason().equals("OutcomeUnknown") && !reasons.contains(detail.reason())) reasons.add(detail.reason());
        }
        var waits = new ArrayList<String>();
        if (!saved.closed()) {
            if (table.getAll().values().stream().anyMatch(h -> h.operation().uncertain() && !retained.contains(h.getId()))) {
                reasons.add("OutcomeUnknown");
            }
            var awaited = saved.getAwaitedHandleId();
            if (awaited != null && table.get(awaited).isPending()) {
                reasons.add("Wait");
                waits.add(awaited);
            }
        }
        var state = switch (header.getLifecycle()) {
            case "COMPLETED" -> "Completed";
            case "FAILED" -> "Failed";
            case "CANCELED" -> "Canceled";
            case "PANICKED" -> "Panicked";
            default -> reasons.isEmpty() ? "Running" : "Suspended";
        };
        var decisions = new ArrayList<Decision>();
        var outstanding = new ArrayList<Work>();
        var history = new ArrayList<Work>();
        for (var handle : table.getAll().values()) {
            var op = handle.operation();
            var released = saved.closed() && handle.isPending()
                    && (op.kind() == Operation.Kind.TIMER || op.kind() == Operation.Kind.RECEIVE);
            var canceled = handle.getResult() instanceof ReLangFailure failure && failure.getMessage().equals("ActionCanceled")
                    || saved.closed() && handle.isPending() && handle.cancellationRequested() && op.kind() == Operation.Kind.REQUEST;
            var verified = retained.contains(handle.getId());
            var outcome = released ? "Released" : verified ? "Retained" : op.uncertain() ? "OutcomeUnknown"
                    : canceled ? "ActionCanceled"
                    : op.kind() == Operation.Kind.SPAWN && handle.getResult() instanceof ReLangFailure child
                    ? child.getMessage() : handle.getStatus().name();
            if (!op.children().isEmpty()) {
                if (!handle.isPending()) decisions.add(new Decision(handle.getId(), op.kind().name(),
                        op.children(), op.kind() == Operation.Kind.OR ? op.winner() : "", outcome));
                continue;
            }
            var attempts = op.attempts().stream()
                    .map(a -> new Attempt(a.id(), a.startedAt(),
                            verified && a.outcome() == Operation.Outcome.UNKNOWN ? "CONFIRMED" : a.outcome().name())).toList();
            var work = new Work(handle.getId(), op.kind().name(), handle.sequence(), handle.cancellationRequested(),
                    outcome, op.deadline(), op.maxAttempts(), attempts, causes(handle.getResult()));
            if (handle.isPending() && (!saved.closed() || op.kind() == Operation.Kind.SPAWN
                    || op.kind() == Operation.Kind.REQUEST && (!handle.cancellationRequested() || op.uncertain()))) {
                outstanding.add(work);
            } else {
                history.add(work);
            }
        }
        return new ExecutionDescription(header.getExecutionId(), header.hasParentExecutionId() ? header.getParentExecutionId() : null,
                header.getCreatedAt(), codeVersion, header.getStateVersion(), state, List.copyOf(reasons),
                List.copyOf(waits), List.copyOf(decisions), List.copyOf(outstanding), List.copyOf(history),
                causes(saved.terminalResult()), header.hasPanic() ? header.getPanic().getPanicId() : null, List.copyOf(details));
    }

    /** A redacted projection. No report is persisted or required to restore the execution. */
    public record FailureReport(String failureId, List<Attempt> actionAttempts) {}

    /** A pending action still has a work record. Missing or foreign actions do not. */
    public Optional<Work> sourceOperation(String sourceId) {
        return Stream.concat(outstanding.stream(), history.stream()).filter(work -> work.id().equals(sourceId)).findFirst();
    }

    public Optional<FailureReport> failureReport(ReLangFailure failure) {
        if (!executionId.equals(failure.executionId())) return Optional.empty();
        return sourceOperation(failure.sourceId())
                .filter(work -> "REQUEST".equals(work.kind()) && !work.causeIds().isEmpty()
                        && work.causeIds().getFirst().equals(failure.id()))
                .map(work -> new FailureReport(failure.id(), work.attempts()));
    }

    /** Preserve each edge in source order but expand a shared subtree only once. */
    public static List<String> causes(Object value) {
        if (!(value instanceof ReLangFailure root)) return List.of();
        var ids = new ArrayList<String>();
        var seen = new HashSet<String>();
        var stack = new ArrayDeque<ReLangFailure>();
        stack.push(root);
        while (!stack.isEmpty()) {
            var failure = stack.pop();
            ids.add(failure.id());
            if (!seen.add(failure.id())) continue;
            switch (failure.getMessage()) {
                case "FunctionFailed", "AndFailed" -> stack.push((ReLangFailure) failure.member("cause"));
                case "OrFailed" -> {
                    var causes = (ReLangList) failure.member("causes");
                    for (var item : causes.elements().reversed()) stack.push((ReLangFailure) item);
                }
                case "CompensationFailed" -> {
                    var failures = (ReLangList) failure.member("failures");
                    for (var item : failures.elements().reversed()) {
                        stack.push((ReLangFailure) ((ReLangRecord) item).getField("cause"));
                    }
                    if (failure.member("original") instanceof ReLangFailure original) stack.push(original);
                }
            }
        }
        return List.copyOf(ids);
    }
}
