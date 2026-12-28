package com.relang.nodes;

import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import static com.relang.nodes.CheckpointStore.Loaded;
import static com.relang.nodes.Operation.Outcome.*;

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
        var table = new AwaitableTable();
        table.manage(Objects.requireNonNull(clock));
        table.createdAt(table.now());
        var root = new ResumableState();
        root.start(ResumableState.computeSourceHash(launch.getCharacters().toString()), entry, argsJson, bindings, table);
        root.hostBlockers(Arrays.stream(blockers).map(Enum::name).distinct().toList());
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

    /** Manual resume delivers no event. A still-pending wait must remain pending. */
    public Loaded resume(String id) throws IOException {
        var current = target(id);
        var state = current.state();
        if (state.getAwaitedHandleId() != null && state.getAwaitableTable().get(state.getAwaitedHandleId()).isPending()) {
            return current;
        }
        return run(current);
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
        state.hostBlockers(reasons);
        return transition(current, false, Boundary.BEFORE_CONTINUATION, Boundary.AFTER_CONTINUATION);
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
        state.getAwaitableTable().manage(clock);
        return loaded;
    }

    private static Context.Builder contextBuilder() {
        return Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false");
    }

    public Loaded run(Loaded previous) throws IOException {
        return run(previous, contextBuilder());
    }

    /** Start, resume an explicit checkpoint or consume one eligible local event. */
    public Loaded run(Loaded previous, Context.Builder builder) throws IOException {
        var current = store.checkCurrent(previous);
        if (previous != null) {
            verify(previous);
            var old = verify(current).state();
            if (old.closed() || old.hostBlocked()) return current;
            var table = old.getAwaitableTable();
            if (old.getAwaitedHandleId() != null && table.get(old.getAwaitedHandleId()).isPending()) {
                if (!table.matchSignal() && !table.fireDue()) return current;
                return resolved(current, builder);
            }
            if (table.blocked()) return current;
        }
        return execute(current, builder);
    }

    private Loaded execute(Loaded previous, Context.Builder builder) throws IOException {
        var old = previous == null ? null : previous.state();
        var table = old == null ? new AwaitableTable() : old.getAwaitableTable();
        table.manage(clock);
        if (old == null) table.createdAt(table.now());
        int count = table.getAll().size();
        try (var context = builder.allowAllAccess(true).build()) {
            var session = new DurableSession(table, bindings);
            var host = context.getPolyglotBindings();
            host.putMember("durableSession", session);
            if (old != null && !old.starting()) host.putMember("resumeState", new SuspendedResult(old));
            var value = context.eval(source);
            if (session.result() != null) {
                var terminal = new ResumableState();
                terminal.capture(ResumableState.computeSourceHash(source.getCharacters().toString()),
                        bindings, old == null ? null : old.header(), table, session.result());
                table.close(session.result() instanceof ReLangFailure);
                return commit(previous, terminal, Boundary.BEFORE_TERMINAL, Boundary.AFTER_TERMINAL);
            }
            SuspendedResult suspended = value.asHostObject();
            if (old != null && old.starting()) {
                // Initial execution has no resume frames. Attach its new continuation to the durable root.
                suspended.state().capture(old.getSourceHash(), bindings, old.header(), table, null);
            }
            boolean created = count != table.getAll().size();
            return commit(previous, suspended.state(),
                    created ? Boundary.BEFORE_CREATION : Boundary.BEFORE_CONTINUATION,
                    created ? Boundary.AFTER_CREATION : Boundary.AFTER_CONTINUATION);
        }
    }

    private Loaded resolved(Loaded loaded, Context.Builder builder) throws IOException {
        var state = loaded.state();
        var table = state.getAwaitableTable();
        var awaited = state.getAwaitedHandleId();
        if (state.closed() || state.hostBlocked() || awaited == null || table.get(awaited).isPending() || table.blocked()) {
            return transition(loaded, false, Boundary.BEFORE_RESOLUTION, Boundary.AFTER_RESOLUTION);
        }
        // No resolution-only snapshot when the event wakes the continuation.
        hook.accept(Boundary.BEFORE_RESOLUTION);
        var next = execute(loaded, builder);
        hook.accept(Boundary.AFTER_RESOLUTION);
        return next;
    }

    public Loaded resolve(String handleId, Object value) throws IOException {
        var loaded = load();
        var h = pending(loaded, handleId);
        if (h.operation().kind() != Operation.Kind.LOCAL) throw new IllegalArgumentException("Expected a local pending handle");
        h.resolve(value);
        return resolved(loaded, contextBuilder());
    }

    public Loaded signal(String executionId, String id, String type, Object value) throws IOException {
        return signal(target(executionId), id, type, value);
    }

    public Loaded signal(String id, String type, Object value) throws IOException {
        return signal(load(), id, type, value);
    }

    private Loaded signal(Loaded loaded, String id, String type, Object value) throws IOException {
        var table = loaded.state().getAwaitableTable();
        if (loaded.state().closed() && table.signals().stream().noneMatch(s -> s.id().equals(id))) {
            throw new IllegalStateException("Execution closed");
        }
        SignalPayload.validate(source, type, value);
        if (!table.signal(id, type, value)) return loaded;
        return transition(loaded, false, Boundary.BEFORE_SIGNAL, Boundary.AFTER_SIGNAL);
    }

    /** Deliver the next due timer or request deadline in registration order. */
    public Loaded fireTimers() throws IOException {
        var loaded = load();
        var table = loaded.state().getAwaitableTable();
        var time = clock.getAsLong();
        for (var handle : table.getAll().values()) {
            if (eligible(loaded.state(), handle) && table.fireDue(handle, time)) {
                return resolved(loaded, contextBuilder());
            }
        }
        return loaded;
    }

    /** The scheduler may explicitly select a firing when several timers are due. */
    public Loaded fireTimer(String id) throws IOException {
        var loaded = load();
        var table = loaded.state().getAwaitableTable();
        var handle = table.get(id);
        if (handle == null || handle.operation().kind() != Operation.Kind.TIMER
                && handle.operation().kind() != Operation.Kind.REQUEST) {
            throw new IllegalArgumentException("Unknown timer or request deadline");
        }
        if (!eligible(loaded.state(), handle) || !table.fireDue(handle, clock.getAsLong())) return loaded;
        return resolved(loaded, contextBuilder());
    }

    public Loaded cancel(String id) throws IOException { return cancel(target(id)); }

    public Loaded cancel() throws IOException { return cancel(load()); }

    private Loaded cancel(Loaded loaded) throws IOException {
        if (loaded.state().closed()) return loaded;
        loaded.state().getAwaitableTable().close(true);
        return transition(loaded, true, Boundary.BEFORE_TERMINAL, Boundary.AFTER_TERMINAL);
    }

    public Loaded dispatch(String id, Provider provider) throws IOException {
        var loaded = load();
        var handle = pending(loaded, id);
        var op = handle.operation();
        if (!loaded.state().closed() && loaded.state().getAwaitableTable().blocked()) {
            throw new IllegalStateException("OutcomeUnknown");
        }
        if (handle.cancellationRequested()) throw new IllegalStateException("Cancellation requested");
        var attempt = op.begin(clock.getAsLong());
        var intent = transition(loaded, false, Boundary.BEFORE_INTENT, Boundary.AFTER_INTENT);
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
        var proof = new Invalidation(attempt.id(), reason, true, true);
        while (true) {
            var handle = current.state().getAwaitableTable().get(id);
            if (handle == null || !handle.operation().uncertain()
                    || !handle.operation().attempts().getLast().equals(attempt)) return current;
            try {
                if (!handle.cancellationRequested() && time < handle.operation().deadline()) {
                    // A provisional intent that never reached the provider consumes no physical attempt.
                    handle.operation().withdrawUnsent(attempt);
                    return reconciled(current);
                }
                return invalidate(current, id, proof, time);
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
        var loaded = load();
        var handle = Objects.requireNonNull(loaded.state().getAwaitableTable().get(id));
        handle.operation().reconcile(attempt, CONFIRMED, receipt);
        handle.resolve(value);
        return reconciled(loaded);
    }

    private Loaded reconciled(Loaded loaded) throws IOException {
        // Guest evaluation mutates both frames and operations. Preserve the verdict
        // and its resolution without any speculative work if the continuation fails.
        var verdict = loaded.state().toProto();
        try {
            return resolved(loaded, contextBuilder());
        } catch (PolyglotException error) {
            if (!error.isGuestException()) throw error;
            var restored = ResumableState.fromProto(verdict);
            restored.getAwaitableTable().manage(clock);
            restored.advanceRevision(false);
            store.commit(loaded.revision(), restored);
            hook.accept(Boundary.AFTER_RESOLUTION);
            throw error;
        }
    }

    /** The provider must fence delayed and stale sends as well as prove absence of a prior effect. */
    public record Invalidation(String attemptId, String evidence, boolean noEffect, boolean fenced) {}

    public Loaded invalidate(String id, Invalidation proof) throws IOException {
        if (!proof.noEffect() || !proof.fenced()) throw new IllegalArgumentException("OutcomeUnknown");
        return invalidate(load(), id, proof, clock.getAsLong());
    }

    private Loaded invalidate(Loaded loaded, String id, Invalidation proof, long time) throws IOException {
        var table = loaded.state().getAwaitableTable();
        var h = Objects.requireNonNull(table.get(id));
        var op = h.operation();
        op.reconcile(proof.attemptId(), INVALIDATED, proof.evidence());
        if (h.cancellationRequested()) {
            h.fail(ReLangFailure.create("ActionCanceled", table.executionId(), id, time, Map.of(
                    "actionType", "host", "actionName", op.name(), "canceledAt", new ReLangTimestamp(time),
                    "reason", new ReLangRecord("CancellationReason", Map.of("code", loaded.state().closed() ? "owner" : "sibling")))));
        } else if (time >= op.deadline()) {
            table.fireDue(h, time);
        } else if (op.attempts().size() >= op.maxAttempts()) {
            h.fail(ReLangFailure.create("ActionFailed", table.executionId(), id, time,
                    Map.of("actionType", "host", "actionName", op.name(),
                            "actionError", new ReLangRecord("HostError", Map.of("reason", "Retry budget exhausted")))));
        }
        return reconciled(loaded);
    }

    private static boolean eligible(ResumableState state, AwaitableHandle handle) {
        return !state.closed() || state.header().getLifecycle().equals("COMPLETED")
                && handle.operation().kind() == Operation.Kind.REQUEST && !handle.cancellationRequested();
    }

    private AwaitableHandle pending(Loaded loaded, String id) {
        var handle = loaded.state().getAwaitableTable().get(id);
        if (handle == null || !handle.isPending() || !eligible(loaded.state(), handle)) {
            throw new IllegalStateException("Operation not pending");
        }
        return handle;
    }

    private Loaded transition(Loaded old, boolean canceled, Boundary before, Boundary after) throws IOException {
        old.state().advanceRevision(canceled);
        return commit(old, old.state(), before, after);
    }

    private Loaded commit(Loaded old, ResumableState next, Boundary before, Boundary after) throws IOException {
        hook.accept(before);
        var revision = store.commit(old == null ? null : old.revision(), next);
        hook.accept(after);
        return new Loaded(revision, next);
    }
}
