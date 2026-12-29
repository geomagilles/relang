package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.*;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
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

    public record Request(String operationId, String attemptId, String name, Object argument, long deadline) {}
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
        var execution = UUID.randomUUID().toString();
        var event = new Start(execution, ModuleLaunch.arguments(argsJson).stream().map(StateValueCodec::toProto).toList(),
                Arrays.stream(blockers).map(Enum::name).distinct().toList(), true);
        var input = new Envelope(execution, "start", clock.getAsLong(), event);
        var root = ResumableState.fromProto(ManagedTransition.admit(launch, entry, argsJson, bindings, input));
        return store.commit(null, root).executionId();
    }

    /** Rebind only to the same module closure. The caller cannot replace the entry or its arguments. */
    public static DurableWorker open(CheckpointStore store, ModuleBundle bundle) throws IOException {
        return open(store, bundle, ResumableState.DEFAULT_BINDINGS, System::currentTimeMillis);
    }

    public static DurableWorker open(CheckpointStore store, ModuleBundle bundle, String bindings,
                                     LongSupplier clock) throws IOException {
        var current = store.read();
        var header = current.state().header();
        if (!header.hasStartEntry()) throw new IllegalArgumentException("Expected a named root");
        var launch = ModuleLaunch.resumeSource(bundle, header.getStartEntry(), header.getStartArguments());
        var worker = new DurableWorker(store, launch, bindings, Objects.requireNonNull(clock), ignored -> {});
        worker.verify(current);
        return worker;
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
        return verify(store.read());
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

    /** Start, resume an explicit checkpoint or consume one eligible local event. */
    public Loaded run(Loaded previous, Context.Builder builder) throws IOException {
        var current = store.checkCurrent(previous);
        if (previous == null) {
            var id = UUID.randomUUID().toString();
            return submit(null, new Envelope(id, "start", clock.getAsLong(), new Start(id, List.of(), List.of(), false)), builder);
        }
        verify(previous);
        var state = verify(current).state();
        var time = clock.getAsLong();
        Event event = new Resume();
        // The convenience runner schedules one buffered signal or due timer before manual resume.
        if (!state.closed() && !state.hostBlocked() && state.getAwaitedHandleId() != null
                && state.getAwaitableTable().get(state.getAwaitedHandleId()).isPending()) {
            var match = ManagedTransition.nextMatch(state.getAwaitableTable());
            var due = match == null ? dueTimer(state, time) : null;
            if (match != null) event = match;
            else if (due != null) event = due;
        }
        return submit(current, envelope(current, event, time), builder);
    }

    private static Envelope envelope(Loaded loaded, Event event, long time) {
        return new Envelope(loaded.revision().executionId(), UUID.randomUUID().toString(), time, event);
    }

    private Loaded submit(Loaded loaded, Event event) throws IOException {
        return submit(loaded, envelope(loaded, event, clock.getAsLong()), contextBuilder());
    }

    private Loaded submit(Loaded loaded, Envelope input, Context.Builder builder) throws IOException {
        var before = loaded == null ? null : loaded.state().toProto();
        var event = input.event();
        boolean resolution = event instanceof Completion || event instanceof Confirmed || event instanceof Invalidated
                || event instanceof Withdrawn || event instanceof SignalMatched || event instanceof TimerFired;
        if (resolution) hook.accept(Boundary.BEFORE_RESOLUTION);
        var decision = ManagedTransition.evaluate(source, bindings, before, input, builder);
        var after = switch (decision.result()) {
            case Applied<ResumableStateProto> applied -> applied.state();
            case EvidenceCommitted<ResumableStateProto> evidence -> evidence.state();
            case Rejected<ResumableStateProto> rejected -> throw new IllegalStateException(rejected.diagnostic());
            case Blocked<ResumableStateProto> blocked -> throw new IllegalStateException(blocked.diagnostic());
        };
        if (after.equals(before)) return loaded;
        var state = ResumableState.fromProto(after);
        Loaded saved;
        if (resolution && !decision.advanced()) {
            saved = new Loaded(store.commit(loaded.revision(), state), state);
        } else if (state.closed()) {
            saved = commit(loaded, state, Boundary.BEFORE_TERMINAL, Boundary.AFTER_TERMINAL);
        } else if (event instanceof SignalAccepted) {
            saved = commit(loaded, state, Boundary.BEFORE_SIGNAL, Boundary.AFTER_SIGNAL);
        } else if (after.getAwaitablesCount() > (before == null ? 0 : before.getAwaitablesCount())) {
            saved = commit(loaded, state, Boundary.BEFORE_CREATION, Boundary.AFTER_CREATION);
        } else {
            saved = commit(loaded, state, Boundary.BEFORE_CONTINUATION, Boundary.AFTER_CONTINUATION);
        }
        if (resolution) hook.accept(Boundary.AFTER_RESOLUTION);
        if (decision.error() != null) throw decision.error();
        return saved;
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

    private static boolean due(ResumableState state, AwaitableHandle h, long time) {
        var op = h.operation();
        return (op.kind() == Operation.Kind.TIMER || op.kind() == Operation.Kind.REQUEST) && h.isPending()
                && !op.uncertain() && op.deadline() <= time && ManagedTransition.eligible(state, h);
    }

    private static TimerFired dueTimer(ResumableState state, long time) {
        for (var h : state.getAwaitableTable().getAll().values()) {
            if (due(state, h, time)) return new TimerFired(h.getId(), time);
        }
        return null;
    }

    /** Deliver the next due timer or request deadline in registration order. */
    public Loaded fireTimers() throws IOException {
        var loaded = load();
        var time = clock.getAsLong();
        var event = dueTimer(loaded.state(), time);
        return event == null ? loaded : submit(loaded, envelope(loaded, event, time), contextBuilder());
    }

    /** The scheduler may explicitly select a firing when several timers are due. */
    public Loaded fireTimer(String id) throws IOException {
        var loaded = load();
        var time = clock.getAsLong();
        var h = ManagedTransition.timer(loaded.state().getAwaitableTable(), id);
        if (!due(loaded.state(), h, time)) return loaded;
        return submit(loaded, envelope(loaded, new TimerFired(id, time), time), contextBuilder());
    }

    public Loaded cancel(String id) throws IOException { return submit(target(id), new Cancel()); }

    public Loaded cancel() throws IOException { return submit(load(), new Cancel()); }

    public Loaded dispatch(String id, Provider provider) throws IOException {
        var loaded = load();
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
        var started = clock.getAsLong();
        table.beginManaged(loaded.revision().executionId(), started, loaded.revision().version());
        var attempt = op.begin(started, UUID.randomUUID().toString());
        state.advanceRevision(false);
        var intent = commit(loaded, state, Boundary.BEFORE_INTENT, Boundary.AFTER_INTENT);
        hook.accept(Boundary.BEFORE_DISPATCH);
        var time = clock.getAsLong();
        // Admit the send only after all host callbacks. Cancellation after this fence is best effort.
        try {
            store.checkCurrent(intent);
        } catch (SnapshotException stale) {
            retireUnsent(load(), id, attempt, time, "Revision changed before provider invocation");
            throw stale;
        }
        if (time >= op.deadline()) {
            return retireUnsent(intent, id, attempt, time, "Expired before provider invocation");
        }
        var result = provider.send(new Request(id, attempt.id(), op.name(), op.argument(), op.deadline()));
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
        var handle = load().state().getAwaitableTable().get(id);
        if (handle == null || handle.isPending() || handle.operation().attempts().isEmpty()
                || handle.operation().attempts().getLast().outcome() != CONFIRMED) {
            throw new IllegalStateException("No committed receipt");
        }
        hook.accept(Boundary.BEFORE_ACK);
        provider.acknowledge(id);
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

    private Loaded commit(Loaded old, ResumableState next, Boundary before, Boundary after) throws IOException {
        hook.accept(before);
        var revision = store.commit(old == null ? null : old.revision(), next);
        hook.accept(after);
        return new Loaded(revision, next);
    }
}
