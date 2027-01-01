package com.relang.execution;

import com.relang.proto.ResumableStateProtos.IntegerProfile;
import com.relang.proto.ResumableStateProtos.LocalValue;

import java.util.List;
import java.util.stream.IntStream;

import static java.util.Objects.requireNonNull;

/** One logical input and the effect of committing its result. Wire codecs belong to the adapters. */
public final class ExecutionProtocol {
    private ExecutionProtocol() {}

    /** Timestamp is the first emission time, including on replay and correction. */
    public record Envelope(String executionId, String eventId, long timestamp, Event event) {
        public Envelope {
            checkIds(executionId, eventId);
            if (requireNonNull(event) instanceof Start start && !executionId.equals(start.executionId())) {
                throw new IllegalArgumentException("Start belongs to another execution");
            }
        }
    }

    private static void checkIds(String executionId, String eventId) {
        if (executionId.isBlank() || eventId.isBlank()) throw new IllegalArgumentException("Missing execution or event ID");
    }

    /** Stable across physical attempts. The command's operation ID identifies its target. */
    public record CommandId(String executionId, String eventId, int commandIndex) {
        public CommandId {
            checkIds(executionId, eventId);
            if (commandIndex < 0) throw new IllegalArgumentException("Negative command index");
        }
    }

    public record Issued(CommandId id, Command command) {
        public Issued { requireNonNull(id); requireNonNull(command); }
    }

    /** Number the complete batch once, before routing or filtering for individual consumers. */
    public static List<Issued> commands(Envelope input, Result<?> result) {
        requireNonNull(input);
        List<Command> batch = switch (result) {
            case Applied<?> applied -> applied.commands();
            case EvidenceCommitted<?> committed -> committed.cleanup();
            case Blocked<?> ignored -> List.of();
            case Rejected<?> ignored -> List.of();
        };
        return IntStream.range(0, batch.size()).mapToObj(index -> new Issued(
                new CommandId(input.executionId(), input.eventId(), index), batch.get(index))).toList();
    }

    public sealed interface Event {}
    /** Entry selection is pinned by the program. Only Start accepts arguments. */
    public record Start(String executionId, List<LocalValue> arguments, List<String> blockers,
                        boolean deferred) implements Event {
        public Start {
            requireNonNull(executionId);
            arguments = List.copyOf(arguments);
            blockers = List.copyOf(blockers);
        }
    }
    public record Resume() implements Event {}
    public record Cancel(boolean byParent) implements Event {
        public Cancel() { this(false); }
    }

    /** The worker attests a committed child result, panic, effective cancellation or fenced absence. */
    public record ChildReported(String operationId, LocalValue value, String panicId, Long canceledAt) implements Event {
        public ChildReported {
            if (operationId.isBlank() || (value == null ? 0 : 1) + (panicId == null ? 0 : 1)
                    + (canceledAt == null ? 0 : 1) != 1 || panicId != null && panicId.isBlank()) {
                throw new IllegalArgumentException("Expected one terminal child outcome");
            }
        }
    }
    public record SetBlockers(List<String> blockers) implements Event {
        public SetBlockers { blockers = List.copyOf(blockers); }
    }
    public record Completion(String operationId, LocalValue value) implements Event {
        public Completion { requireNonNull(operationId); requireNonNull(value); }
    }
    /** Step host clock observation with the immutable uncertainty/reservation exclusions. */
    public record Tick(long firedAt, List<String> excludedOperationIds) implements Event {
        public Tick { excludedOperationIds = List.copyOf(excludedOperationIds); }
    }
    public record NoEffect(String operationId, LocalValue failure) implements Event {
        public NoEffect { requireNonNull(operationId); requireNonNull(failure); }
    }
    public record TimerFired(String operationId, long firedAt) implements Event {
        public TimerFired { requireNonNull(operationId); }
    }
    public record SignalAccepted(String id, String type, LocalValue value) implements Event {
        public SignalAccepted { requireNonNull(id); requireNonNull(type); requireNonNull(value); }
    }
    public record SignalMatched(String operationId, String signalId) implements Event {
        public SignalMatched { requireNonNull(operationId); requireNonNull(signalId); }
    }
    public record Confirmed(String operationId, String attemptId, LocalValue value, String receipt) implements Event {
        public Confirmed {
            requireNonNull(operationId);
            requireNonNull(attemptId);
            requireNonNull(value);
            requireNonNull(receipt);
        }
    }
    /** The sender proved it never invoked the provider and removed its provisional attempt. */
    public record Withdrawn(String operationId, String attemptId) implements Event {
        public Withdrawn { requireNonNull(operationId); requireNonNull(attemptId); }
    }
    public record Invalidated(String operationId, String attemptId, String evidence,
                              boolean noEffect, boolean fenced) implements Event {
        public Invalidated { requireNonNull(operationId); requireNonNull(attemptId); requireNonNull(evidence); }
    }

    public sealed interface Policy {}
    /** The external host owns the binding and delivery policy for a compiled dispatch. */
    public record External(String binding, int maxAttempts, long delayMillis, Long deadline) implements Policy {
        public External() { this("", 1, 0, null); }
        public External {
            requireNonNull(binding);
            if (maxAttempts < 1 || delayMillis < 0) throw new IllegalArgumentException("Invalid action policy");
        }
    }
    public record Managed(String binding, int maxAttempts, long deadline) implements Policy {
        public Managed { requireNonNull(binding); }
    }

    public sealed interface Command { String operationId(); }
    public record Dispatch(String operationId, String action, LocalValue argument, Policy policy) implements Command {
        public Dispatch {
            requireNonNull(operationId);
            requireNonNull(action);
            requireNonNull(argument);
            requireNonNull(policy);
        }
    }
    public record Spawn(String operationId, String function, LocalValue argument, IntegerProfile profile,
                        Long timeoutMillis, Long deadlineMillis) implements Command {
        public Spawn(String operationId, String function, LocalValue argument, IntegerProfile profile) {
            this(operationId, function, argument, profile, null, null);
        }

        public Spawn {
            if ((timeoutMillis == null) != (deadlineMillis == null) || timeoutMillis != null && timeoutMillis <= 0) {
                throw new IllegalArgumentException("Invalid child deadline");
            }
            if (operationId.isBlank() || function.isBlank() || !argument.hasListValue()) {
                throw new IllegalArgumentException("Invalid child intent");
            }
            requireNonNull(profile);
        }
    }
    public record RegisterTimer(String operationId, long deadline) implements Command {
        public RegisterTimer { requireNonNull(operationId); }
    }
    public record RegisterReceive(String operationId, String type) implements Command {
        public RegisterReceive { requireNonNull(operationId); requireNonNull(type); }
    }
    public record Release(String operationId) implements Command {
        public Release { requireNonNull(operationId); }
    }
    public record RequestCancellation(String operationId) implements Command {
        public RequestCancellation { requireNonNull(operationId); }
    }

    /** S is the immutable snapshot type of the adapter. Only Applied can initiate work. */
    public sealed interface Result<S> {
        boolean consumesInput();
    }
    public record Applied<S>(S state, List<Command> commands) implements Result<S> {
        public Applied { requireNonNull(state); commands = List.copyOf(commands); }
        public boolean consumesInput() { return true; }
    }
    /** Keep the prior revision. In particular a rejected custom reply stays correctable. */
    public record Rejected<S>(String diagnostic) implements Result<S> {
        public Rejected { requireNonNull(diagnostic); }
        public boolean consumesInput() { return false; }
    }
    /** Retain the previous continuation and commit a verified verdict or sender-proven withdrawal before reporting the guest error. */
    public record EvidenceCommitted<S>(S state, String diagnostic, List<Command> cleanup) implements Result<S> {
        public EvidenceCommitted(S state, String diagnostic) { this(state, diagnostic, List.of()); }
        public EvidenceCommitted {
            requireNonNull(state);
            requireNonNull(diagnostic);
            cleanup = List.copyOf(cleanup);
            for (var command : cleanup) {
                if (!(command instanceof Release || command instanceof RequestCancellation)) {
                    throw new IllegalArgumentException("Only committed withdrawals may accompany evidence");
                }
            }
        }
        public boolean consumesInput() { return true; }
    }

    public sealed interface Retry {}
    public record Retain(Event event) implements Retry {
        public Retain {
            if (requireNonNull(event) instanceof Start) {
                throw new IllegalArgumentException("Resume a blocked start from its saved record");
            }
        }
    }
    public record ResumeFromStart() implements Retry {}
    public record Blocked<S>(S state, String diagnostic, Retry retry) implements Result<S> {
        public Blocked { requireNonNull(state); requireNonNull(diagnostic); requireNonNull(retry); }
        public boolean consumesInput() { return retry instanceof ResumeFromStart; }
    }
}
