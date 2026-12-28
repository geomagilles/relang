package com.relang.execution;

import com.relang.proto.ResumableStateProtos.LocalValue;

import java.util.List;

import static java.util.Objects.requireNonNull;

/** One logical input and the effect of committing its result. Wire codecs belong to the adapters. */
public final class ExecutionProtocol {
    private ExecutionProtocol() {}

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
    public record Cancel() implements Event {}
    public record SetBlockers(List<String> blockers) implements Event {
        public SetBlockers { blockers = List.copyOf(blockers); }
    }
    public record Completion(String operationId, LocalValue value) implements Event {
        public Completion { requireNonNull(operationId); requireNonNull(value); }
    }
    public record TimerFired(String operationId) implements Event {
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
    public record External() implements Policy {}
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
