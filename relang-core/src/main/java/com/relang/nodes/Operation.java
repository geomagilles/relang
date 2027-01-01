package com.relang.nodes;

import com.relang.proto.ResumableStateProtos.IntegerProfile;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** Recovery data belongs to the logical handle. Each physical send has a different attempt ID. */
public final class Operation implements Serializable {
    public enum Kind { LOCAL, REQUEST, SPAWN, TIMER, RECEIVE, AND, OR }
    public enum Outcome { UNKNOWN, INVALIDATED, CONFIRMED }
    public record Attempt(String id, long startedAt, Outcome outcome, String evidence) implements Serializable {}

    private final Kind kind;
    private final String name;
    private final Object argument;
    private final long deadline;
    private Long timeoutMillis;
    private IntegerProfile spawnProfile;
    private final int maxAttempts;
    private final List<String> children;
    private final List<Attempt> attempts = new ArrayList<>();
    // Direct deciding operand for a successful OR or a failed AND.
    private String winner = "";

    Operation(Kind kind, String name, Object argument, long deadline, int maxAttempts, List<String> children) {
        this.kind = kind;
        this.name = name;
        this.argument = argument;
        this.deadline = deadline;
        this.maxAttempts = maxAttempts;
        this.children = List.copyOf(children);
    }

    static Operation local() {
        return new Operation(Kind.LOCAL, "", null, 0, 0, List.of());
    }

    public Kind kind() { return kind; }
    public String name() { return name; }
    public Object argument() { return argument; }
    public long deadline() { return deadline; }
    public Long timeoutMillis() { return timeoutMillis; }
    void timeoutMillis(Long timeout) { timeoutMillis = timeout; }
    public IntegerProfile spawnProfile() { return spawnProfile; }
    void spawnProfile(IntegerProfile profile) {
        if (kind != Kind.SPAWN || spawnProfile != null) throw new IllegalArgumentException("Unexpected spawn profile");
        spawnProfile = IntegerLimits.validate(profile);
    }
    public int maxAttempts() { return maxAttempts; }
    public List<String> children() { return children; }
    public String winner() { return winner; }
    public List<Attempt> attempts() { return List.copyOf(attempts); }
    void winner(String id) { winner = id; }
    void restoreAttempt(Attempt attempt) { attempts.add(attempt); }

    public boolean uncertain() {
        return !attempts.isEmpty() && attempts.getLast().outcome() == Outcome.UNKNOWN;
    }

    Attempt begin(long now, String attemptId) {
        if (attemptId.isBlank() || attempts.stream().anyMatch(a -> a.id().equals(attemptId))) {
            throw new IllegalArgumentException("Missing or repeated attempt ID");
        }
        if (kind != Kind.REQUEST || uncertain() || attempts.size() >= maxAttempts || now >= deadline) {
            throw new IllegalStateException("Request cannot be dispatched");
        }
        var attempt = new Attempt(attemptId, now, Outcome.UNKNOWN, "");
        attempts.add(attempt);
        return attempt;
    }

    void withdrawUnsent(Attempt attempt) {
        if (!uncertain() || !attempts.getLast().equals(attempt)) throw new IllegalStateException("Stale attempt");
        attempts.removeLast();
    }

    void reconcile(String id, Outcome outcome, String evidence) {
        if (!uncertain() || !attempts.getLast().id().equals(id) || evidence.isBlank()) {
            throw new IllegalStateException("Missing evidence or stale attempt");
        }
        attempts.set(attempts.size() - 1, new Attempt(id, attempts.getLast().startedAt(), outcome, evidence));
    }
}
