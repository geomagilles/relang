package com.relang.nodes;

import com.relang.execution.ExecutionProtocol;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.nodes.CheckpointStore.Ticket;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.PolyglotException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import static com.relang.nodes.CheckpointStore.Loaded;
import static com.relang.nodes.Operation.Outcome.CONFIRMED;
import static com.relang.nodes.ManagedTransition.contextBuilder;

/** Single-execution worker. Every externally visible transition goes through the same revision fence. */
public final class DurableWorker {
    public enum Boundary {
        BEFORE_CREATION, AFTER_CREATION, BEFORE_INTENT, AFTER_INTENT,
        BEFORE_DISPATCH, AFTER_DISPATCH, BEFORE_RESOLUTION, AFTER_RESOLUTION,
        BEFORE_ACK, AFTER_ACK, BEFORE_CONTINUATION, AFTER_CONTINUATION,
        BEFORE_SIGNAL, AFTER_SIGNAL, BEFORE_TERMINAL, AFTER_TERMINAL
    }

    public record Request(String operationId, String attemptId, String name, Object argument, long deadline, String commandKey) {}
    public interface Provider {
        Object send(Request request) throws IOException;
        default void acknowledge(String operationId) throws IOException {}
    }

    private final CheckpointStore store;
    private final Source source;
    private final String bindings;
    private final LongSupplier clock;
    private final Consumer<Boundary> hook;

    public DurableWorker(CheckpointStore store, Source source, String bindings,
                         LongSupplier clock, Consumer<Boundary> hook) {
        this.store = store;
        this.source = source;
        this.bindings = bindings;
        this.clock = clock;
        this.hook = hook;
        if (bindings.isBlank()) throw new IllegalArgumentException("Binding version required");
    }

    public DurableWorker(CheckpointStore store, Source source) {
        this(store, source, ResumableState.DEFAULT_BINDINGS, System::currentTimeMillis, ignored -> {});
    }

    /** Admit a named root before the first workflow transition. */
    public static String start(CheckpointStore store, ModuleBundle bundle, String entry, String argsJson,
                               HostBlocker... blockers) throws IOException {
        return start(store, bundle, entry, argsJson, ResumableState.DEFAULT_BINDINGS, System::currentTimeMillis, blockers);
    }

    public static String start(CheckpointStore store, ModuleBundle bundle, String entry, String argsJson,
                               String bindings, LongSupplier clock, HostBlocker... blockers) throws IOException {
        if (bindings.isBlank()) throw new IllegalArgumentException("Binding version required");
        // Preserve the exact validated launch envelope used by the CLI and compiled hosts.
        var launch = ModuleLaunch.prepare(bundle, entry, argsJson);
        var build = build(launch, bindings);
        var pending = store.pending(null, build);
        var execution = pending == null ? UUID.randomUUID().toString() : pending.input().executionId();
        var event = new Start(execution, ModuleLaunch.arguments(argsJson).stream().map(StateValueCodec::toProto).toList(),
                Arrays.stream(blockers).map(Enum::name).distinct().toList(), true);
        var time = pending == null ? clock.getAsLong() : pending.input().timestamp();
        var input = new Envelope(execution, "start", time, event);
        var ticket = store.admit(null, new Ticket("start", time, input, build, false));
        var root = ResumableState.fromProto(ManagedTransition.admit(launch, entry, argsJson, bindings, input));
        return store.commit(null, root, ticket, List.of()).executionId();
    }

    /** Rebind only to the same module closure. The caller cannot replace the entry or its arguments. */
    public static DurableWorker open(CheckpointStore store, ModuleBundle bundle) throws IOException {
        return open(store, bundle, ResumableState.DEFAULT_BINDINGS, System::currentTimeMillis);
    }

    public static DurableWorker open(CheckpointStore store, ModuleBundle bundle, String bindings,
                                     LongSupplier clock) throws IOException {
        var current = store.read(saved -> {
            var launch = resumeSource(bundle, saved);
            saved.state().verify(launch.getCharacters().toString(), bindings);
        });
        return new DurableWorker(store, resumeSource(bundle, current), bindings, Objects.requireNonNull(clock), ignored -> {});
    }

    private static Source resumeSource(ModuleBundle bundle, Loaded current) {
        var header = current.state().header();
        if (!header.hasStartEntry()) throw new IllegalArgumentException("Expected a named root");
        return ModuleLaunch.resumeSource(bundle, header.getStartEntry(), header.getStartArguments());
    }

    private Loaded target(String id) throws IOException {
        var current = load();
        if (!current.revision().executionId().equals(id)) throw new IllegalArgumentException("Unknown execution");
        return current;
    }

    public ExecutionDescription describe(String id) throws IOException {
        var current = target(id);
        var version = ResumableState.codeVersion(ModuleLaunch.codeDigest(source), bindings);
        return ExecutionDescription.from(current.state(), version);
    }

    /** Manual Resume does not schedule a timer or signal. A still-pending wait must remain pending. */
    public Loaded resume(String id) throws IOException {
        return submit(target(id), new Resume());
    }

    public enum HostBlocker { ResourceLimit, InvalidPolicy }

    /** Reject a transition before admission, retaining the last committed continuation or start. */
    public Loaded suspend(String id, HostBlocker blocker) throws IOException {
        return setBlocker(target(id), blocker, true);
    }

    /** The host has revalidated the repaired policy. A separate resume is required. */
    public Loaded revalidatePolicy(String id) throws IOException {
        return setBlocker(target(id), HostBlocker.InvalidPolicy, false);
    }

    private Loaded setBlocker(Loaded current, HostBlocker blocker, boolean add) throws IOException {
        var state = current.state();
        var reasons = new ArrayList<>(state.header().getHostBlockersList());
        if (state.closed() || reasons.contains(blocker.name()) == add) return current;
        if (add) reasons.add(blocker.name());
        else reasons.remove(blocker.name());
        return submit(current, new SetBlockers(reasons));
    }

    public Loaded load() throws IOException {
        return store.read(this::verify);
    }

    private Loaded verify(Loaded loaded) {
        var state = loaded.state();
        state.verify(source.getCharacters().toString(), bindings);
        if (!loaded.revision().checksum().equals(state.toProto().getChecksum())) {
            throw new SnapshotException(state.header(), "Uncommitted state mutation");
        }
        return loaded;
    }

    public Loaded run(Loaded previous) throws IOException {
        return run(previous, contextBuilder());
    }

    /** Start, resume a ready execution or consume one eligible local event. */
    public Loaded run(Loaded previous, Context.Builder builder) throws IOException {
        if (previous != null) verify(previous);
        var pending = store.pending(previous == null ? null : previous.revision(), build(source, bindings));
        var current = store.checkCurrent(previous);
        if (pending != null) return replay(current, pending, builder);
        if (previous == null) {
            var id = UUID.randomUUID().toString();
            return submit(null, new Envelope(id, "start", clock.getAsLong(), new Start(id, List.of(), List.of(), false)), builder);
        }
        verify(current);
        return submit(current, nextInput(current), builder);
    }

    /** Evaluate an input-only CLI resume without changing the saved execution or publishing work. */
    public ResumableState preview(Loaded loaded, Context.Builder builder) throws IOException {
        var state = verify(loaded).state();
        if (store.pending(loaded.revision(), state.header().getCodeVersion()) != null) {
            throw new IOException("Pending execution input requires --state-out to resume.");
        }
        if (state.closed() || state.hostBlocked() || state.getAwaitableTable().blocked()) return state;
        var decision = ManagedTransition.evaluate(source, bindings, state.toProto(), nextInput(loaded), builder);
        if (decision.error() != null) throw decision.error();
        if (decision.result() instanceof Applied<ResumableStateProto> applied) {
            return ResumableState.fromProto(applied.state());
        }
        throw new IllegalStateException("Resume requires --state-out");
    }

    private static boolean waitingForEvent(ResumableState state) {
        return !state.closed() && !state.hostBlocked() && state.getAwaitedHandleId() != null
                && state.getAwaitableTable().get(state.getAwaitedHandleId()).isPending();
    }

    private Envelope nextInput(Loaded current) {
        var state = current.state();
        var time = clock.getAsLong();
        Event event = new Resume();
        // A buffered signal or due timer advances one pending wait.
        if (waitingForEvent(state)) {
            var match = ManagedTransition.nextMatch(state.getAwaitableTable());
            var due = match == null ? dueTimer(state, time) : null;
            if (match != null) event = match;
            else if (due != null) event = due;
        }
        return envelope(current, event, time);
    }

    private static Envelope envelope(Loaded loaded, Event event, long time) {
        return new Envelope(loaded.revision().executionId(), UUID.randomUUID().toString(), time, event);
    }

    Loaded submit(Loaded loaded, Event event) throws IOException {
        return submit(loaded, envelope(loaded, event, clock.getAsLong()), contextBuilder());
    }

    private Loaded submit(Loaded loaded, Envelope input, Context.Builder builder) throws IOException {
        var revision = loaded == null ? null : loaded.revision();
        var build = build(source, bindings);
        var pending = store.pending(revision, build);
        if (pending != null && pending.input().event().equals(input.event())) return replay(loaded, pending, builder);
        if (pending == null && loaded != null && input.event() instanceof Resume) {
            var state = loaded.state();
            var table = state.getAwaitableTable();
            if (state.closed() || state.hostBlocked() || table.blocked()
                    || state.getAwaitedHandleId() != null && table.get(state.getAwaitedHandleId()).isPending()) {
                return loaded;
            }
        }
        var ticket = new Ticket("internal/" + input.eventId(), input.timestamp(), input, build, false);
        return evaluate(loaded, ticket, builder, hostChange(input.event(), loaded));
    }

    private static String build(Source source, String bindings) {
        return ResumableState.codeVersion(ResumableState.computeSourceHash(source.getCharacters().toString()), bindings);
    }

    private static boolean hostChange(Event event, Loaded loaded) {
        return event instanceof Cancel || event instanceof SetBlockers
                || loaded != null && loaded.state().closed();
    }

    /** A producer supplies stable identities. Receipt may precede the first emission to core. */
    public Loaded deliver(String sourceId, long acceptedAt, Envelope input) throws IOException {
        var current = target(input.executionId());
        var ticket = new Ticket("external/" + sourceId, acceptedAt, input, build(source, bindings), false);
        if (sourceId.isBlank()) throw new IllegalArgumentException("Missing delivery identity");
        if (store.consumed(current.revision(), ticket)) return current;
        return evaluate(current, ticket, contextBuilder(), hostChange(input.event(), current));
    }

    private Loaded replay(Loaded current, Ticket pending, Context.Builder builder) throws IOException {
        if (pending.parked()) throw new IllegalStateException("Input requires correction or explicit retry");
        return evaluate(current, pending, builder, false);
    }

    public Loaded correctNext(String eventId, Event replacement) throws IOException {
        var current = load();
        var pending = store.pending(current.revision(), build(source, bindings));
        if (pending == null || !pending.parked() || !pending.input().eventId().equals(eventId)) {
            throw new IllegalStateException("No matching rejected event");
        }
        var candidate = CheckpointStore.correction(pending, replacement);
        if (!pending.input().event().equals(replacement)) {
            // A policy change can make the original reply valid again. Only deterministic rejection
            // authorizes substitution. Leave both files intact until the replacement commits.
            try {
                var retry = ManagedTransition.evaluate(source, bindings, current.state().toProto(),
                        pending.input(), contextBuilder());
                if (!(retry.result() instanceof Rejected<?>)) {
                    throw new IllegalStateException("Original event no longer rejected");
                }
            } catch (PolyglotException error) {
                if (!error.isGuestException() || error.isInternalError()) throw error;
            }
        }
        return evaluate(current, candidate, contextBuilder(), false, pending);
    }

    private Loaded evaluate(Loaded loaded, Ticket ticket, Context.Builder builder, boolean control) throws IOException {
        return evaluate(loaded, ticket, builder, control, null);
    }

    private Loaded evaluate(Loaded loaded, Ticket ticket, Context.Builder builder, boolean control, Ticket original)
            throws IOException {
        var revision = loaded == null ? null : loaded.revision();
        var before = loaded == null ? null : loaded.state().toProto();
        var input = ticket.input();
        var event = input.event();
        var evaluation = ManagedTransition.prepare(source, bindings, before, input, builder);
        boolean admit = !control && original == null;
        if (admit) {
            try {
                var admitted = store.admit(revision, ticket);
                if (admitted == null) return loaded;
                if (admitted.parked()) throw new IllegalStateException("Input requires explicit retry");
                if (!ticket.equals(admitted)) return replay(loaded, admitted, builder);
            } catch (CheckpointStore.Occupied occupied) {
                if (!(event instanceof Confirmed || event instanceof Invalidated || event instanceof Withdrawn)) {
                    throw occupied;
                }
                // The verified verdict is a host write. Rebind the existing input at commit without
                // letting this evidence run guest code ahead of it.
                evaluation = ManagedTransition.prepare(source, bindings, before, input, builder, true);
                admit = false;
            }
        }
        boolean resolution = event instanceof Completion || event instanceof Confirmed || event instanceof Invalidated
                || event instanceof Withdrawn || event instanceof SignalMatched || event instanceof TimerFired;
        if (resolution) hook.accept(Boundary.BEFORE_RESOLUTION);
        ManagedTransition.Decision decision;
        try {
            decision = evaluation.get();
        } catch (PolyglotException failure) {
            if (admit && failure.isGuestException() && !failure.isInternalError()) {
                if (revision == null) store.releaseFailedStart(ticket);
                else store.park(revision, ticket);
            }
            throw failure;
        }
        if (admit && !decision.result().consumesInput()) store.park(revision, ticket);
        var after = switch (decision.result()) {
            case Applied<ResumableStateProto> applied -> applied.state();
            case EvidenceCommitted<ResumableStateProto> evidence -> evidence.state();
            case Rejected<ResumableStateProto> rejected -> throw new IllegalStateException(rejected.diagnostic());
            case Blocked<ResumableStateProto> blocked -> throw new IllegalStateException(blocked.diagnostic());
        };
        var state = ResumableState.fromProto(after);
        var commands = ExecutionProtocol.commands(input, decision.result());
        if (after.equals(before)) {
            if (control && ticket.sourceId().startsWith("internal/")) return loaded;
            store.commit(revision, state, ticket, commands, original);
            return loaded;
        }
        var boundary = resolution && !decision.advanced() ? null
                : state.closed() ? Boundary.BEFORE_TERMINAL
                : event instanceof SignalAccepted ? Boundary.BEFORE_SIGNAL
                : after.getAwaitablesCount() > (before == null ? 0 : before.getAwaitablesCount())
                    ? Boundary.BEFORE_CREATION : Boundary.BEFORE_CONTINUATION;
        if (boundary != null) hook.accept(boundary);
        Loaded saved;
        try {
            saved = new Loaded(store.commit(revision, state, ticket, commands, original), state);
        } catch (CheckpointStore.Unpersistable failure) {
            // Cancellation has already fenced every send. Only then can we omit
            // an oversized join without losing a winner that governs future work.
            if (control && loaded != null && loaded.state().header().getLifecycle().equals("CANCELED")
                    && event instanceof Confirmed) {
                var deferred = ManagedTransition.prepare(source, bindings, before, input, builder, true).get();
                if (deferred.result() instanceof Applied<ResumableStateProto> applied) {
                    var terminal = ResumableState.fromProto(applied.state());
                    var retained = ExecutionProtocol.commands(input, deferred.result());
                    var committed = store.commit(revision, terminal, ticket, retained, original);
                    hook.accept(Boundary.AFTER_RESOLUTION);
                    return new Loaded(committed, terminal);
                }
            }
            if (admit) {
                if (revision == null) store.releaseFailedStart(ticket);
                else if (!decision.advanced() || !commitEvidence(loaded, ticket, builder, failure)) {
                    store.park(revision, ticket);
                }
            }
            throw failure;
        }
        if (boundary != null) hook.accept(switch (boundary) {
            case BEFORE_TERMINAL -> Boundary.AFTER_TERMINAL;
            case BEFORE_SIGNAL -> Boundary.AFTER_SIGNAL;
            case BEFORE_CREATION -> Boundary.AFTER_CREATION;
            default -> Boundary.AFTER_CONTINUATION;
        });
        if (resolution) hook.accept(Boundary.AFTER_RESOLUTION);
        if (decision.error() != null) throw decision.error();
        return saved;
    }

    /** Reapply only the verified verdict to the original graph. Never replay speculative guest work. */
    private boolean commitEvidence(Loaded loaded, Ticket ticket, Context.Builder builder,
                                   CheckpointStore.Unpersistable failure) throws IOException {
        var input = ticket.input();
        var event = input.event();
        if (!(event instanceof Confirmed || event instanceof Invalidated || event instanceof Withdrawn)) return false;
        var before = loaded.state().toProto();
        var deferred = ManagedTransition.prepare(source, bindings, before, input, builder, true).get();
        if (!(deferred.result() instanceof Applied<ResumableStateProto> applied)) return false;
        var result = ManagedProtocol.guestError(before, input, applied.state(), failure.getMessage());
        if (!(result instanceof EvidenceCommitted<ResumableStateProto> evidence)) return false;
        try {
            store.commit(loaded.revision(), ResumableState.fromProto(evidence.state()), ticket,
                    ExecutionProtocol.commands(input, evidence));
        } catch (CheckpointStore.Unpersistable nested) {
            // A composite resolution can itself exceed the limit. Keep the original receipt parked.
            failure.addSuppressed(nested);
            return false;
        }
        hook.accept(Boundary.AFTER_RESOLUTION);
        return true;
    }

    public Loaded resolve(String handleId, Object value) throws IOException {
        return submit(load(), new Completion(handleId, StateValueCodec.toProto(value)));
    }

    public Loaded signal(String executionId, String id, String type, Object value) throws IOException {
        return submit(target(executionId), new SignalAccepted(id, type, StateValueCodec.toProto(value)));
    }

    public Loaded signal(String id, String type, Object value) throws IOException {
        return submit(load(), new SignalAccepted(id, type, StateValueCodec.toProto(value)));
    }

    private static boolean scheduled(ResumableState state, AwaitableHandle h) {
        var op = h.operation();
        return (op.kind() == Operation.Kind.TIMER || op.kind() == Operation.Kind.REQUEST) && h.isPending()
                && !op.uncertain() && ManagedTransition.eligible(state, h);
    }

    private static boolean due(ResumableState state, AwaitableHandle h, long time) {
        return scheduled(state, h) && h.operation().deadline() <= time;
    }

    static OptionalLong nextWakeAt(ResumableState state) {
        var table = state.getAwaitableTable();
        if (!state.closed() && !waitingForEvent(state)) return OptionalLong.empty();
        return table.getAll().values().stream().filter(h -> scheduled(state, h))
                .mapToLong(h -> h.operation().deadline()).min();
    }

    private static TimerFired dueTimer(ResumableState state, long time) {
        for (var h : state.getAwaitableTable().getAll().values()) {
            if (due(state, h, time)) return new TimerFired(h.getId(), time);
        }
        return null;
    }

    /** Deliver the next due timer or request deadline in registration order. */
    public Loaded fireTimers() throws IOException {
        return fireTimers(load());
    }

    Loaded fireTimers(Loaded loaded) throws IOException {
        var pending = interruptedTimer(loaded, null);
        if (pending != null) return replay(loaded, pending, contextBuilder());
        var time = clock.getAsLong();
        var event = dueTimer(loaded.state(), time);
        return event == null ? loaded : submit(loaded, envelope(loaded, event, time), contextBuilder());
    }

    /** The scheduler may explicitly select a firing when several timers are due. */
    public Loaded fireTimer(String id) throws IOException {
        var loaded = load();
        var pending = interruptedTimer(loaded, Objects.requireNonNull(id));
        if (pending != null) return replay(loaded, pending, contextBuilder());
        var time = clock.getAsLong();
        var h = ManagedTransition.timer(loaded.state().getAwaitableTable(), id);
        if (!due(loaded.state(), h, time)) return loaded;
        return submit(loaded, envelope(loaded, new TimerFired(id, time), time), contextBuilder());
    }

    private Ticket interruptedTimer(Loaded loaded, String operationId) throws IOException {
        var pending = store.pending(loaded.revision(), loaded.state().header().getCodeVersion());
        if (pending != null && pending.input().event() instanceof TimerFired timer
                && (operationId == null || operationId.equals(timer.operationId()))) return pending;
        return null;
    }

    public Loaded cancel(String id) throws IOException { return submit(target(id), new Cancel()); }

    public Loaded cancel() throws IOException { return submit(load(), new Cancel()); }

    /** Commit the attempt against the caller's exact revision without invoking a provider. */
    Loaded beginPoll(Loaded loaded, String id) throws IOException {
        return beginDispatch(loaded, id, true);
    }

    private Loaded beginDispatch(Loaded loaded, String id, boolean poll) throws IOException {
        var state = loaded.state();
        var table = state.getAwaitableTable();
        var handle = table.get(id);
        if (handle != null && handle.isPending() && !state.closed() && handle.cancellationRequested()) {
            throw new IllegalStateException("Cancellation requested");
        }
        if (handle == null || !handle.isPending() || !ManagedTransition.eligible(state, handle)) {
            throw new IllegalStateException("Operation not pending");
        }
        if (!state.closed() && table.blocked()) throw new IllegalStateException("OutcomeUnknown");
        var op = handle.operation();
        if (op.kind() != Operation.Kind.REQUEST) throw new IllegalStateException("Expected a request");
        var started = clock.getAsLong();
        table.beginManaged(loaded.revision().executionId(), started, loaded.revision().version());
        op.begin(started, UUID.randomUUID().toString());
        state.advanceRevision(false);
        hook.accept(Boundary.BEFORE_INTENT);
        var revision = poll ? store.commitPoll(loaded.revision(), state) : store.commit(loaded.revision(), state);
        hook.accept(Boundary.AFTER_INTENT);
        return new Loaded(revision, state);
    }

    public Loaded dispatch(String id, Provider provider) throws IOException {
        var intent = beginDispatch(load(), id, false);
        var op = intent.state().getAwaitableTable().get(id).operation();
        var attempt = op.attempts().getLast();
        hook.accept(Boundary.BEFORE_DISPATCH);
        var time = clock.getAsLong();
        // Admit the send only after all host callbacks. Cancellation after this fence is best effort.
        final String key;
        try {
            key = store.commandKey(intent.revision(), id);
        } catch (SnapshotException stale) {
            retireUnsent(load(), id, attempt, time, "Revision changed before provider invocation");
            throw stale;
        }
        if (time >= op.deadline()) {
            return retireUnsent(intent, id, attempt, time, "Expired before provider invocation");
        }
        var result = provider.send(new Request(id, attempt.id(), op.name(), op.argument(), op.deadline(), key));
        hook.accept(Boundary.AFTER_DISPATCH);
        var resolved = confirm(id, attempt.id(), result, "provider response");
        acknowledge(id, provider);
        return resolved;
    }

    /** Only this sender can prove the provider was never called. Retry just that verdict across unrelated writes. */
    private Loaded retireUnsent(Loaded current, String id, Operation.Attempt attempt, long time, String reason)
            throws IOException {
        var eventId = UUID.randomUUID().toString();
        while (true) {
            var handle = current.state().getAwaitableTable().get(id);
            if (handle == null || !handle.operation().uncertain()
                    || !handle.operation().attempts().getLast().equals(attempt)) return current;
            try {
                Event event = !handle.cancellationRequested() && time < handle.operation().deadline()
                        ? new Withdrawn(id, attempt.id()) : new Invalidated(id, attempt.id(), reason, true, true);
                return submit(current, new Envelope(current.revision().executionId(), eventId, time, event), contextBuilder());
            } catch (SnapshotException conflict) {
                var latest = load();
                if (latest.revision().equals(current.revision())) throw conflict;
                current = latest;
            }
        }
    }

    /** A lost acknowledgement can be repeated without invoking send again. */
    public void acknowledge(String id, Provider provider) throws IOException {
        var current = load();
        var handle = current.state().getAwaitableTable().get(id);
        if (handle == null || handle.isPending() || handle.operation().attempts().isEmpty()
                || handle.operation().attempts().getLast().outcome() != CONFIRMED) {
            throw new IllegalStateException("No committed receipt");
        }
        hook.accept(Boundary.BEFORE_ACK);
        store.checkCurrent(current);
        provider.acknowledge(id);
        store.acknowledge(current.revision(), id);
        hook.accept(Boundary.AFTER_ACK);
    }

    /** Reconcile a receipt even after cancellation. A closed owner stays closed. */
    public Loaded confirm(String id, String attempt, Object value, String receipt) throws IOException {
        return submit(load(), new Confirmed(id, attempt, StateValueCodec.toProto(value), receipt));
    }

    /** The provider must fence delayed and stale sends as well as prove absence of a prior effect. */
    public record Invalidation(String attemptId, String evidence, boolean noEffect, boolean fenced) {}

    public Loaded invalidate(String id, Invalidation proof) throws IOException {
        return submit(load(), new Invalidated(id, proof.attemptId(), proof.evidence(), proof.noEffect(), proof.fenced()));
    }
}
