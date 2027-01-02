package com.relang.nodes;

import com.relang.execution.ExecutionProtocol;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.nodes.CheckpointStore.Ticket;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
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
    private final ManagedPayloads payloads;
    private final String bindings;
    private final LongSupplier clock;
    private final Consumer<Boundary> hook;
    private final ExecutionTrace trace;

    public DurableWorker(CheckpointStore store, Source source, String bindings,
                         LongSupplier clock, Consumer<Boundary> hook) {
        this(store, new ManagedPayloads(source), bindings, clock, hook);
    }

    DurableWorker(CheckpointStore store, ManagedPayloads payloads, String bindings,
                  LongSupplier clock, Consumer<Boundary> hook) {
        this(store, payloads, bindings, clock, hook, new ExecutionTrace(null));
    }

    private DurableWorker(CheckpointStore store, ManagedPayloads payloads, String bindings,
                          LongSupplier clock, Consumer<Boundary> hook, ExecutionTrace trace) {
        this.trace = trace;
        this.store = store;
        this.source = payloads.source();
        this.payloads = payloads;
        this.bindings = bindings;
        this.clock = clock;
        this.hook = hook;
        if (bindings.isBlank()) throw new IllegalArgumentException("Binding version required");
    }

    public DurableWorker(CheckpointStore store, Source source) {
        this(store, source, ResumableState.DEFAULT_BINDINGS, System::currentTimeMillis, ignored -> {});
    }

    /** Return a worker emitting best-effort JSON lines to a synchronous, non-reentrant sink. */
    public DurableWorker withTrace(Consumer<String> sink) {
        return new DurableWorker(store, payloads, bindings, clock, hook, new ExecutionTrace(Objects.requireNonNull(sink)));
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
        var launch = IntegerLimits.evaluate(store.profile(), () -> ModuleLaunch.prepare(bundle, entry, argsJson));
        NumericRequirements.check(ModuleLaunch.validate(bundle, entry), bundle, store.profile());
        var build = build(launch, bindings);
        var pending = store.pending(null, build);
        var execution = pending == null ? UUID.randomUUID().toString() : pending.input().executionId();
        var args = IntegerLimits.evaluate(store.profile(), () -> ModuleLaunch.arguments(argsJson));
        var event = new Start(execution, args.stream().map(StateValueCodec::toProto).toList(),
                Arrays.stream(blockers).map(Enum::name).distinct().toList(), true);
        var time = pending == null ? clock.getAsLong() : pending.input().timestamp();
        var input = new Envelope(execution, "start", time, event);
        var text = launch.getCharacters().toString();
        var ticket = store.admit(null, new Ticket("named/" + text.substring(text.lastIndexOf("\n// ") + 4),
                time, input, build, false));
        var root = IntegerLimits.evaluate(store.profile(), () ->
                ResumableState.fromProto(ManagedTransition.admit(launch, entry, argsJson, bindings, input)));
        try {
            return store.commit(null, root, ticket, List.of()).executionId();
        } catch (IntegerLimits.Breach breach) {
            store.retainLimit(null, ticket, breach);
            return execution;
        }
    }

    /** Rebind only to the same module closure. The caller cannot replace the entry or its arguments. */
    public static DurableWorker open(CheckpointStore store, ModuleBundle bundle) throws IOException {
        return open(store, bundle, ResumableState.DEFAULT_BINDINGS, System::currentTimeMillis);
    }

    public static DurableWorker open(CheckpointStore store, ModuleBundle bundle, String bindings,
                                     LongSupplier clock) throws IOException {
        var source = store.launchSource((saved, pending) -> {
            if (saved != null) {
                var launch = resumeSource(bundle, saved);
                saved.state().verify(launch.getCharacters().toString(), bindings);
                return launch;
            }
            var parts = selector(pending);
            var launch = ModuleLaunch.resumeSource(bundle, parts[0], parts[1]);
            if (!pending.build().equals(build(launch, bindings))) throw new SnapshotException(null, "IncompatibleCode");
            return launch;
        });
        return new DurableWorker(store, source, bindings, Objects.requireNonNull(clock), ignored -> {});
    }

    private static String[] selector(Ticket pending) {
        if (pending == null || !pending.sourceId().startsWith("named/")) throw new IllegalArgumentException("Expected a named root");
        var parts = pending.sourceId().substring(6).split(" ", 2);
        if (parts.length != 2) throw new SnapshotException(null, "Invalid named start");
        parts[1] = new String(java.util.Base64.getUrlDecoder().decode(parts[1]), java.nio.charset.StandardCharsets.UTF_8);
        return parts;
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
        var view = store.inspect(build(source, bindings), current -> {
            if (current != null) verify(current);
        });
        var version = ResumableState.codeVersion(ModuleLaunch.codeDigest(source), bindings);
        if (view.loaded() == null) {
            var pending = view.pending();
            if (pending == null || !pending.input().executionId().equals(id)) throw new IllegalArgumentException("Unknown execution");
            var details = ManagedManifest.details(view.blockers());
            var blockers = details.stream().map(ExecutionDescription.Blocker::reason).distinct().toList();
            return new ExecutionDescription(id, null, pending.input().timestamp(), version, 0,
                    blockers.isEmpty() ? "Running" : "Suspended", blockers, List.of(), List.of(),
                    List.of(), List.of(), List.of(), null, details);
        }
        if (!view.loaded().revision().executionId().equals(id)) throw new IllegalArgumentException("Unknown execution");
        return ExecutionDescription.from(view.loaded().state(), version, ManagedManifest.details(view.blockers()), view.verified());
    }

    /** Manual Resume does not schedule a timer or signal. A still-pending wait must remain pending. */
    public Loaded resume(String id) throws IOException {
        var view = store.inspect(build(source, bindings), current -> {
            if (current != null) verify(current);
        });
        if (view.loaded() == null) {
            var pending = view.pending();
            if (pending == null || !pending.input().executionId().equals(id)
                    || !(pending.input().event() instanceof Start start && (start.deferred() || view.policyRetry()))) {
                throw new IllegalArgumentException("Unknown execution");
            }
            return run(null);
        }
        if (!view.loaded().revision().executionId().equals(id)) throw new IllegalArgumentException("Unknown execution");
        if (view.policyRetry() && !view.replayBlocked()) return replay(view.loaded(), view.pending(), contextBuilder());
        if (view.limited()) {
            trace.transition("idle", view.loaded(), view.pending(), List.of(), view);
            return view.loaded();
        }
        return submit(view.loaded(), new Resume());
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
        payloads.validate(state);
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
        var view = store.inspect(build(source, bindings), current -> {
            if (!Objects.equals(previous == null ? null : previous.revision(), current == null ? null : current.revision())) {
                throw new SnapshotException(null, "Stale checkpoint writer");
            }
        });
        var pending = view.pending();
        var current = view.loaded();
        if (view.replayBlocked() && pending != null) {
            if (current != null) return queueTimer(view, null);
            trace.transition("idle", null, pending, List.of(), view);
            throw new IllegalStateException("ResourceLimit: migrate the blocked start profile before resuming");
        }
        if (current == null && pending != null && pending.input().event() instanceof Start start && start.deferred()) {
            var root = IntegerLimits.evaluate(store.profile(), () -> namedRoot(pending));
            try {
                current = commit(null, root, pending, List.of(), null);
            } catch (IntegerLimits.Breach breach) {
                retainLimit(null, pending, breach);
                throw breach;
            }
            return submit(current, envelope(current, new Resume(), clock.getAsLong()), builder);
        }
        if (pending != null) return replay(current, pending, builder);
        if (previous == null) {
            checkStart();
            var id = UUID.randomUUID().toString();
            return submit(null, new Envelope(id, "start", clock.getAsLong(), new Start(id, List.of(), List.of(), false)), builder);
        }
        verify(current);
        return submit(current, nextInput(current), builder);
    }

    private void checkStart() {
        // An ASCII numeric token cannot have more digits than the source,
        // and each decimal digit contributes at most four magnitude bits.
        if ("relang-entry".equals(source.getURI().getScheme())) {
            var decoded = IntegerLimits.evaluate(store.profile(), () -> ModuleLaunch.decode(source.getCharacters().toString()));
            NumericRequirements.check(decoded.checked(), decoded.bundle(), store.profile());
        } else if (source.getLength() > store.profile().getNumericInputBytes()
                || 4L * source.getLength() > store.profile().getMagnitudeBits()) {
            var script = com.oracle.truffle.api.source.Source.newBuilder("relang", source.getCharacters(), "module.re").build();
            NumericRequirements.check(com.relang.parser.ReLangTypeChecker.parseAndCheck(script), store.profile());
        }
    }

    /** Apply only the supplied envelope. Never select an event from the clock, queue or journal. */
    public Loaded runExplicit(Loaded previous, Envelope input, Context.Builder builder) throws IOException {
        if (input.event() instanceof Start start) {
            if (previous != null) throw new IllegalArgumentException("Start requires a new execution");
            checkStart();
            return explicitStart(input, start, builder);
        }
        if (previous == null || !previous.revision().executionId().equals(input.executionId())) {
            throw new IllegalArgumentException("Event requires a matching checkpoint");
        }
        verify(previous);
        var ticket = new Ticket("external/" + input.eventId(), input.timestamp(), input, build(source, bindings), false);
        return deliver(previous, ticket, builder);
    }

    private Loaded explicitStart(Envelope input, Start start, Context.Builder builder) throws IOException {
        var build = build(source, bindings);
        var id = "internal/" + input.eventId();
        if (start.deferred()) {
            if (!"relang-entry".equals(source.getURI().getScheme())) {
                throw new IllegalArgumentException("Deferred Start requires a named module entry");
            }
            var text = source.getCharacters().toString();
            id = "named/" + text.substring(text.lastIndexOf("\n// ") + 4);
            var args = IntegerLimits.evaluate(store.profile(), () ->
                    ModuleLaunch.arguments(ModuleLaunch.decode(text).argumentsJson()));
            start = new Start(input.executionId(), args.stream().map(StateValueCodec::toProto).toList(),
                    start.blockers(), true);
            input = new Envelope(input.executionId(), input.eventId(), input.timestamp(), start);
        }
        var ticket = new Ticket(id, input.timestamp(), input, build, false);
        var view = store.inspect(build, current -> {
            if (current != null) verify(current);
        });
        if (view.loaded() != null) {
            var duplicate = store.consumedAt(view.loaded().revision(), ticket);
            if (duplicate == null) throw new IllegalStateException("Execution already exists");
            trace.transition("duplicate", view.loaded(), ticket, List.of(), duplicate);
            return view.loaded();
        }
        if (view.replayBlocked()) throw new IllegalStateException("ResourceLimit: migrate the blocked start profile before resuming");
        if (!start.deferred()) return evaluate(null, ticket, builder, false);
        var admitted = store.admit(null, ticket);
        var root = IntegerLimits.evaluate(store.profile(), () -> namedRoot(admitted));
        try {
            return commit(null, root, admitted, List.of(), null);
        } catch (IntegerLimits.Breach breach) {
            retainLimit(null, admitted, breach);
            throw breach;
        }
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
        var view = store.inspect(build, current -> {
            if (!Objects.equals(revision, current == null ? null : current.revision())) {
                throw new SnapshotException(null, "Stale checkpoint writer");
            }
        });
        var pending = view.pending();
        if (pending != null && pending.input().event().equals(input.event())) {
            if (!view.replayBlocked()) return replay(loaded, pending, builder);
            var phase = input.event() instanceof Resume ? "idle" : "duplicate";
            trace.transition(phase, loaded, pending, List.of(), view);
            return loaded;
        }
        var ticket = new Ticket("internal/" + input.eventId(), input.timestamp(), input, build, false);
        if (pending == null && loaded != null && input.event() instanceof Resume) {
            var state = loaded.state();
            var table = state.getAwaitableTable();
            if (state.closed() || state.hostBlocked() || table.blocked()
                    || state.getAwaitedHandleId() != null && table.get(state.getAwaitedHandleId()).isPending()) {
                trace.transition("idle", loaded, ticket, List.of(), view);
                return loaded;
            }
        }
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
        return deliver(current, ticket, contextBuilder());
    }

    private Loaded deliver(Loaded current, Ticket ticket, Context.Builder builder) throws IOException {
        var consumed = store.consumedAt(current.revision(), ticket);
        if (consumed != null) {
            trace.transition("duplicate", current, ticket, List.of(), consumed);
            return current;
        }
        return evaluate(current, ticket, builder, hostChange(ticket.input().event(), current));
    }

    private Loaded replay(Loaded current, Ticket pending, Context.Builder builder) throws IOException {
        if (pending.parked()) throw new IllegalStateException("Input requires correction or explicit retry");
        // A surviving request deadline was already admitted before the owner
        // completed. Reuse its ticket as a host event without opening a new claim.
        return evaluate(current, pending, builder, hostChange(pending.input().event(), current));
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
                var retry = ManagedTransition.evaluate(payloads, bindings, current.state().toProto(),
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
        if (event instanceof ChildReported report && (loaded == null
                || !report.equals(childOutcome(loaded, report.operationId(), input.timestamp())))) {
            throw new IllegalArgumentException("Unverified child outcome");
        }
        var evaluation = ManagedTransition.prepare(payloads, bindings, before, input, builder);
        boolean admit = !control && original == null;
        if (admit) {
            try {
                var admission = store.admitEvent(revision, ticket);
                var admitted = admission.ticket();
                if (admission.duplicate() != null) {
                    trace.transition("duplicate", loaded, admitted, List.of(), admission.duplicate());
                    return loaded;
                }
                if (admitted.parked()) throw new IllegalStateException("Input requires explicit retry");
                if (!ticket.equals(admitted)) return replay(loaded, admitted, builder);
            } catch (CheckpointStore.Occupied occupied) {
                if (!(event instanceof Confirmed || event instanceof ChildReported || event instanceof Invalidated || event instanceof Withdrawn
                        || event instanceof SignalAccepted && occupied.awaitingVerdict)) {
                    throw occupied;
                }
                // Evidence and signal buffering can commit without letting a later
                // match or guest instruction overtake the original input.
                evaluation = ManagedTransition.prepare(payloads, bindings, before, input, builder, true);
                admit = false;
            }
        }
        boolean resolution = event instanceof Completion || event instanceof ChildReported || event instanceof Confirmed || event instanceof Invalidated
                || event instanceof Withdrawn || event instanceof SignalMatched || event instanceof TimerFired;
        if (resolution) hook.accept(Boundary.BEFORE_RESOLUTION);
        ManagedTransition.Decision decision;
        try {
            if (event instanceof Confirmed receipt && (loaded == null || !loaded.state().closed())) IntegerLimits.checkValue(receipt.value(), store.profile(), "reply", "retain");
            if (event instanceof ChildReported child && child.value() != null && !loaded.state().closed()
                    && loaded.state().getAwaitableTable().get(child.operationId()).isPending()) {
                IntegerLimits.checkValue(child.value(), store.profile(), "child", "retain");
            }
            if (event instanceof Completion reply) IntegerLimits.checkValue(reply.value(), store.profile(), "reply", "retain");
            decision = IntegerLimits.evaluate(store.profile(), evaluation);
        } catch (PaymentBinding.InvalidPolicy failure) {
            if (admit) {
                var retained = store.retainPolicy(revision, ticket, failure);
                trace.transition("blocked", loaded, ticket, List.of(), retained);
            }
            throw failure;
        } catch (IntegerLimits.Breach breach) {
            if (admit || !control && (event instanceof Confirmed || event instanceof ChildReported)) retainLimit(loaded, ticket, breach);
            throw breach;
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
        if (state.closed() && loaded != null && !loaded.state().closed()) {
            // Closure can consume the head of a migrated queue while other
            // reports are retained. Apply their evidence after the decisive
            // result without reentering the guest or changing its winner.
            var table = state.getAwaitableTable();
            if (state.terminalResult() == null) table.detachComposites();
            for (var delivery : store.verdictEnvelopesAt(revision)) {
                var verdict = delivery.event();
                if (verdict.equals(event) || verdict instanceof Withdrawn) continue;
                table.beginManaged(input.executionId(), delivery.timestamp(), revision.version());
                var handle = table.get(ManagedInbox.evidenceTarget(verdict));
                // Redelivery under a fresh producer identity can itself be
                // interrupted at admission after the original verdict committed.
                if (!handle.operation().uncertain() && ManagedProtocol.project(before, verdict, before) instanceof Applied<?>) continue;
                if (verdict instanceof ChildReported child) {
                    TransitionEngine.resolve(handle, SpawnSupport.outcome(input.executionId(), table.parentId(),
                            handle.operation().name(), delivery.timestamp(), child));
                } else if (verdict instanceof Confirmed receipt) {
                    handle.operation().reconcile(receipt.attemptId(), CONFIRMED, receipt.receipt());
                    TransitionEngine.resolve(handle, ManagedTransition.decode(receipt.value()));
                } else if (verdict instanceof Invalidated proof) {
                    if (!proof.noEffect() || !proof.fenced()) throw new IllegalArgumentException("OutcomeUnknown");
                    handle.operation().reconcile(proof.attemptId(), Operation.Outcome.INVALIDATED, proof.evidence());
                }
            }
            state.settleDispatch();
        }
        var commands = ExecutionProtocol.commands(input, decision.result());
        if (after.equals(before)) {
            if (!control || !ticket.sourceId().startsWith("internal/")) {
                var committed = store.commitEvent(revision, state, ticket, commands, original);
                trace.transition("idle", loaded, ticket, List.of(), committed);
            }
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
            saved = commit(revision, state, ticket, commands, original);
        } catch (IntegerLimits.Breach breach) {
            if (admit || !control && (event instanceof Confirmed || event instanceof ChildReported)) retainLimit(loaded, ticket, breach);
            throw breach;
        } catch (CheckpointStore.Unpersistable failure) {
            // Cancellation has already fenced every send. Only then can we omit
            // an oversized join without losing a winner that governs future work.
            if (control && loaded != null && event instanceof Confirmed
                    && (loaded.state().header().hasPanic() || loaded.state().header().getLifecycle().equals("CANCELED"))) {
                var deferred = ManagedTransition.prepare(payloads, bindings, before, input, builder, true).get();
                if (deferred.result() instanceof Applied<ResumableStateProto> applied) {
                    var terminal = ResumableState.fromProto(applied.state());
                    var retained = ExecutionProtocol.commands(input, deferred.result());
                    var committed = commit(revision, terminal, ticket, retained, original);
                    hook.accept(Boundary.AFTER_RESOLUTION);
                    return committed;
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

    private void retainLimit(Loaded loaded, Ticket ticket, IntegerLimits.Breach breach) throws IOException {
        var retained = store.retainLimit(loaded == null ? null : loaded.revision(), ticket, breach);
        if (retained != null) trace.transition("blocked", loaded, ticket, List.of(), retained);
    }

    private Loaded commit(CheckpointStore.Revision revision, ResumableState state, Ticket ticket,
                          List<Issued> commands, Ticket original) throws IOException {
        var committed = store.commitEvent(revision, state, ticket, commands, original);
        var saved = new Loaded(committed.revision(), state);
        trace.transition("commit", saved, ticket, commands, committed);
        return saved;
    }

    /** Reapply only the verified verdict to the original graph. Never replay speculative guest work. */
    private boolean commitEvidence(Loaded loaded, Ticket ticket, Context.Builder builder,
                                   CheckpointStore.Unpersistable failure) throws IOException {
        var input = ticket.input();
        var event = input.event();
        if (!(event instanceof Confirmed || event instanceof ChildReported || event instanceof Invalidated || event instanceof Withdrawn)) return false;
        var before = loaded.state().toProto();
        var deferred = ManagedTransition.prepare(payloads, bindings, before, input, builder, true).get();
        if (!(deferred.result() instanceof Applied<ResumableStateProto> applied)) return false;
        var result = ManagedProtocol.guestError(before, input, applied.state(), failure.getMessage());
        if (!(result instanceof EvidenceCommitted<ResumableStateProto> evidence)) return false;
        try {
            commit(loaded.revision(), ResumableState.fromProto(evidence.state()), ticket,
                    ExecutionProtocol.commands(input, evidence), null);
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
        return (op.kind() == Operation.Kind.TIMER || op.kind() == Operation.Kind.REQUEST
                || op.kind() == Operation.Kind.SPAWN && op.timeoutMillis() != null) && h.isPending()
                && !op.uncertain() && ManagedTransition.eligible(state, h);
    }

    private static boolean due(ResumableState state, AwaitableHandle h, long time) {
        return scheduled(state, h) && h.operation().deadline() <= time;
    }

    static OptionalLong nextWakeAt(ResumableState state, java.util.Set<String> queued) {
        var table = state.getAwaitableTable();
        if (!state.closed() && !waitingForEvent(state)) return OptionalLong.empty();
        return table.getAll().values().stream().filter(h -> !queued.contains(h.getId()) && scheduled(state, h))
                .mapToLong(h -> h.operation().deadline()).min();
    }

    private static TimerFired dueTimer(ResumableState state, long time) {
        for (var h : state.getAwaitableTable().getAll().values()) {
            if (due(state, h, time)) return new TimerFired(h.getId(), time);
        }
        return null;
    }

    /** Deliver the next due timer, request or child deadline in registration order. */
    public Loaded fireTimers() throws IOException {
        return fireTimers(load());
    }

    Loaded fireTimers(Loaded loaded) throws IOException {
        var pending = interruptedTimer(loaded, null);
        if (pending != null) return pending;
        var time = clock.getAsLong();
        var event = dueTimer(loaded.state(), time);
        return event == null ? loaded : submit(loaded, envelope(loaded, event, time), contextBuilder());
    }

    /** The scheduler may explicitly select a firing when several timers are due. */
    public Loaded fireTimer(String id) throws IOException {
        var loaded = load();
        var pending = interruptedTimer(loaded, Objects.requireNonNull(id));
        if (pending != null) return pending;
        var time = clock.getAsLong();
        var h = ManagedTransition.timer(loaded.state().getAwaitableTable(), id);
        if (!due(loaded.state(), h, time)) return loaded;
        return submit(loaded, envelope(loaded, new TimerFired(id, time), time), contextBuilder());
    }

    private Loaded queueTimer(CheckpointStore.View view, String operationId) throws IOException {
        var loaded = view.loaded();
        var time = clock.getAsLong();
        for (var h : loaded.state().getAwaitableTable().getAll().values()) {
            if (operationId != null && !operationId.equals(h.getId())) continue;
            if (view.queuedTimers().contains(h.getId())) continue;
            // Keep an explicit deadline observation even for a possibly applied request.
            // Eligibility belongs to this ledger position, never the eventual replay.
            boolean excluded = operationId != null && h.operation().uncertain()
                    && h.operation().deadline() <= time;
            if (!excluded && !due(loaded.state(), h, time)) continue;
            var input = envelope(loaded, new TimerFired(h.getId(), time), time);
            var sourceId = excluded ? ManagedInbox.excludedDeadline(input) : "internal/" + input.eventId();
            store.retainTick(loaded.revision(), new Ticket(sourceId, time, input, build(source, bindings), false));
            break;
        }
        trace.transition("idle", loaded, view.pending(), List.of(), view);
        return loaded;
    }

    private Loaded interruptedTimer(Loaded loaded, String operationId) throws IOException {
        var view = store.inspect(build(source, bindings), latest -> {
            if (latest == null || !loaded.revision().equals(latest.revision())) throw new SnapshotException(null, "Stale timer");
        });
        if (view.replayBlocked() && view.pending() != null) return queueTimer(view, operationId);
        var pending = view.pending();
        if (pending != null && pending.input().event() instanceof TimerFired timer
                && (operationId == null || operationId.equals(timer.operationId()))) return replay(loaded, pending, contextBuilder());
        if (pending != null && pending.input().event() instanceof ChildReported report
                && (operationId == null || operationId.equals(report.operationId()))) return loaded;
        return null;
    }

    public Loaded cancel(String id) throws IOException {
        var view = store.inspect(build(source, bindings), current -> {
            if (current != null) verify(current);
        });
        if (view.loaded() != null) {
            if (!view.loaded().revision().executionId().equals(id)) throw new IllegalArgumentException("Unknown execution");
            return submit(view.loaded(), new Cancel());
        }
        var pending = view.pending();
        if (pending == null || !pending.input().executionId().equals(id)) throw new IllegalArgumentException("Unknown execution");
        return cancelStart(pending);
    }

    private ResumableState namedRoot(Ticket pending) {
        var parts = selector(pending);
        return ResumableState.fromProto(ManagedTransition.admit(source, parts[0], parts[1], bindings, pending.input()));
    }

    Loaded cancelStart(Ticket pending) throws IOException {
        var event = pending.input();
        var root = IntegerLimits.evaluate(store.profile(), () -> {
            if (event.event() instanceof Start start && start.deferred()) {
                return namedRoot(pending);
            }
            var table = new AwaitableTable();
            table.beginManaged(event.executionId(), event.timestamp(), 0);
            var result = new ResumableState();
            result.capture(ResumableState.computeSourceHash(source.getCharacters().toString()), bindings, null, table, null);
            return result;
        });
        root.hostBlockers(List.of());
        root.cancelStart();
        return commit(null, root, pending, List.of(), null);
    }

    public Loaded cancel() throws IOException {
        var view = store.inspect(build(source, bindings), current -> {
            if (current != null) verify(current);
        });
        if (view.loaded() != null) return submit(view.loaded(), new Cancel());
        if (view.pending() == null) throw new IOException("Missing start");
        return cancelStart(view.pending());
    }

    /** Admit the committed child without executing its body. A retry opens the original child. */
    public DurableWorker findOrCreateChild(String operationId) throws IOException {
        return findOrCreateChild(operationId, IntegerLimits.defaults());
    }

    /** Capacity describes this worker's placement limit. The captured profile governs admission. */
    public DurableWorker findOrCreateChild(String operationId, IntegerProfile capacity) throws IOException {
        var parent = load();
        hook.accept(Boundary.BEFORE_DISPATCH);
        var child = store.child(parent.revision(), operationId, true, IntegerLimits.validate(capacity), clock.getAsLong());
        hook.accept(Boundary.AFTER_DISPATCH);
        return new DurableWorker(child, payloads, bindings, clock, hook, trace);
    }

    /** Open an existing child. Lookup never admits or advances an execution. */
    public DurableWorker child(String operationId) throws IOException {
        var child = existingChild(load(), operationId);
        if (child == null) throw new IllegalStateException("Child not admitted");
        return child;
    }

    private DurableWorker existingChild(Loaded parent, String id) throws IOException {
        var child = store.child(parent.revision(), id, false, null, 0);
        return child == null ? null : new DurableWorker(child, payloads, bindings, clock, hook, trace);
    }

    public com.google.gson.JsonObject manifest() throws IOException {
        return store.manifest();
    }

    /** Migration fences this instance. Use the returned worker for subsequent calls. */
    public DurableWorker migrateProfile(long generation, IntegerProfile successor) throws IOException {
        store.migrateProfile(load().revision().executionId(), generation, successor);
        return new DurableWorker(store.reopen(successor), payloads, bindings, clock, hook, trace);
    }

    /** Apply one existing cancellation request in the child. Reporting remains a separate event. */
    public Loaded cancelChild(String operationId) throws IOException {
        var parent = load();
        var child = existingChild(parent, operationId);
        if (child == null) throw new IllegalStateException("Child not admitted");
        if (!parent.state().getAwaitableTable().get(operationId).cancellationRequested()) {
            throw new IllegalStateException("No child cancellation requested");
        }
        return child.submit(child.load(), new Cancel(true));
    }

    /** Deliver a committed child outcome, or prove absence under the durable cancellation fence. */
    public Loaded reportChild(String operationId) throws IOException {
        var parent = load();
        var handle = parent.state().getAwaitableTable().get(operationId);
        if (handle == null || handle.operation().kind() != Operation.Kind.SPAWN) {
            throw new IllegalArgumentException("Expected a spawn operation");
        }
        if (!handle.isPending()) return parent;
        var pending = store.pending(parent.revision(), build(source, bindings));
        if (pending != null && pending.input().event() instanceof ChildReported prior
                && prior.operationId().equals(operationId)) return submit(parent, prior);
        if (pending != null && pending.input().event() instanceof TimerFired tick
                && tick.operationId().equals(operationId)) return parent;
        var time = clock.getAsLong();
        return submit(parent, envelope(parent, childOutcome(parent, operationId, time), time), contextBuilder());
    }

    private ChildReported childOutcome(Loaded parent, String id, long time) throws IOException {
        var worker = existingChild(parent, id);
        if (worker == null) {
            if (!parent.state().getAwaitableTable().get(id).cancellationRequested()) {
                throw new IllegalStateException("Child not admitted");
            }
            return new ChildReported(id, null, null, time);
        }
        var state = worker.load().state();
        if (!state.closed()) throw new IllegalStateException("Child still running");
        var header = state.header();
        if (header.hasPanic()) return new ChildReported(id, null, header.getPanic().getPanicId(), null);
        if (header.hasCanceledAt()) return new ChildReported(id, null, null, header.getCanceledAt());
        return new ChildReported(id, state.toProto().getTerminalResult(), null, null);
    }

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
        // A committed sibling can start while an earlier attempt is being reconciled.
        // Once the wait is ready, give the caller the first chance to withdraw work.
        var awaited = state.getAwaitedHandleId();
        if (handle.operation().uncertain() || !state.closed() && table.blocked()
                && awaited != null && !table.get(awaited).isPending()) {
            throw new IllegalStateException("OutcomeUnknown");
        }
        var op = handle.operation();
        if (op.kind() != Operation.Kind.REQUEST) throw new IllegalStateException("Expected a request");
        if (!table.dispatchLimits().admitted(id)) throw new IllegalStateException("Waiting for dispatch capacity");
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
        Objects.requireNonNull(provider, "Missing provider");
        var intent = beginDispatch(load(), id, false);
        var op = intent.state().getAwaitableTable().get(id).operation();
        var attempt = op.attempts().getLast();
        hook.accept(Boundary.BEFORE_DISPATCH);
        var time = clock.getAsLong();
        // Admit the send only after all host callbacks. Cancellation after this fence is best effort.
        final String key;
        try {
            key = store.authorizeSend(intent.revision(), id);
        } catch (SnapshotException stale) {
            retireUnsent(load(), id, attempt, time, "Revision changed before provider invocation");
            throw stale;
        }
        if (time >= op.deadline()) {
            return retireUnsent(intent, id, attempt, time, "Expired before provider invocation");
        }
        final Object result;
        try {
            result = provider.send(new Request(id, attempt.id(), op.name(), op.argument(), op.deadline(), key));
        } finally {
            // Keep trace callbacks outside the final revision fence and provider invocation.
            trace.dispatch(intent.revision(), id, attempt.id(), time);
        }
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
        var current = load();
        var result = value instanceof ReLangFailure failure
                ? failure.withParent(current.state().getAwaitableTable().parentId()) : value;
        return submit(current, new Confirmed(id, attempt, StateValueCodec.toProto(result), receipt));
    }

    /** The provider must fence delayed and stale sends as well as prove absence of a prior effect. */
    public record Invalidation(String attemptId, String evidence, boolean noEffect, boolean fenced) {}

    public Loaded invalidate(String id, Invalidation proof) throws IOException {
        return submit(load(), new Invalidated(id, proof.attemptId(), proof.evidence(), proof.noEffect(), proof.fenced()));
    }
}
