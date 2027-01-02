package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.*;
import com.relang.module.ModuleLaunch;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;

import java.util.List;
import java.util.function.Supplier;

import static com.relang.nodes.Operation.Outcome.*;
import static com.relang.nodes.TransitionEngine.Trigger;

/** One managed event. Decode a private graph so neither guest execution nor rejection mutates the input. */
public final class ManagedTransition {
    private ManagedTransition() {}

    /** Admit the exact named launch already checked by ModuleLaunch.prepare, without evaluating defaults. */
    static ResumableStateProto admit(Source launch, String entry, String argsJson, String bindings, Envelope input) {
        if (!(input.event() instanceof Start start) || !start.deferred()
                || !ModuleLaunch.arguments(argsJson).stream().map(StateValueCodec::toProto).toList().equals(start.arguments())) {
            throw new IllegalArgumentException("Expected a checked deferred start");
        }
        var table = new AwaitableTable();
        table.beginManaged(input.executionId(), input.timestamp(), 0);
        var root = new ResumableState();
        root.start(ResumableState.computeSourceHash(launch.getCharacters().toString()), entry, argsJson, bindings, table);
        root.hostBlockers(start.blockers());
        root.validate();
        return root.toProto();
    }

    /** A store must fence creators and cancellation under this identity before committing the child. */
    public static ResumableStateProto admitChild(ResumableStateProto parent, String operationId, Envelope input) {
        if (!parent.hasHeader()) throw new IllegalArgumentException("Expected a committed parent");
        var owner = ResumableState.fromProto(parent);
        var intent = handle(owner.getAwaitableTable(), operationId);
        if (intent.operation().kind() != Operation.Kind.SPAWN || !intent.isPending()
                || intent.cancellationRequested() || !eligible(owner, intent) || !input.executionId().equals(operationId)
                || !(input.event() instanceof Start start) || !start.deferred()
                || !parent.getAwaitablesOrThrow(operationId).getOperation().getArgument()
                        .getListValue().getElementsList().equals(start.arguments())) {
            throw new IllegalArgumentException("Expected a committed child intent");
        }
        return IntegerLimits.evaluate(intent.operation().spawnProfile(), () -> {
            var table = new AwaitableTable();
            table.beginManaged(operationId, input.timestamp());
            var child = new ResumableState();
            child.startChild(parent, parent.getAwaitablesOrThrow(operationId), table);
            child.hostBlockers(start.blockers());
            child.validate();
            return child.toProto();
        });
    }

    /** Explicit inputs for deterministic replay. Deferred named roots enter here with Resume. */
    public static Result<ResumableStateProto> apply(Source source, String bindings, ResumableStateProto before,
                                                   Envelope input) {
        try {
            return evaluate(new ManagedPayloads(source), bindings, before, input, contextBuilder()).result();
        } catch (IntegerLimits.Breach breach) {
            if (!breach.diagnostic().getDisposition().equals("reject")) throw breach;
            return new Rejected<>(breach.getMessage() + " (bound " + breach.diagnostic().getBound() + ")");
        } catch (IllegalArgumentException | IllegalStateException | StateCodeMismatchException | PolyglotException error) {
            return new Rejected<>(error.getMessage());
        }
    }

    static Context.Builder contextBuilder() {
        return Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false");
    }

    // Preserve the original language diagnostic for the embedding API, separately from the semantic result.
    record Decision(Result<ResumableStateProto> result, PolyglotException error, boolean advanced) {}

    static Decision evaluate(ManagedPayloads payloads, String bindings, ResumableStateProto before, Envelope input,
                             Context.Builder builder) {
        var profile = before == null ? IntegerLimits.current() : before.getHeader().getIntegerProfile();
        var prepared = prepare(payloads, bindings, before, input, builder);
        if (input.event() instanceof ChildReported report && report.value() != null
                && before.getHeader().getLifecycle().equals("WAITING")
                && !before.getAwaitablesOrThrow(report.operationId()).hasResult()) {
            IntegerLimits.checkValue(report.value(), profile, "child", "retain");
        }
        return IntegerLimits.evaluate(profile, prepared);
    }

    /** Validate on a private graph. The host can durably admit the input before invoking guest code. */
    static Supplier<Decision> prepare(ManagedPayloads payloads, String bindings, ResumableStateProto before, Envelope input,
                                      Context.Builder builder) {
        return prepare(payloads, bindings, before, input, builder, false);
    }

    /** Evidence can settle a handle while a different guest input owns the next evaluation. */
    static Supplier<Decision> prepare(ManagedPayloads payloads, String bindings, ResumableStateProto before, Envelope input,
                                      Context.Builder builder, boolean deferGuest) {
        if (bindings.isBlank()) throw new IllegalArgumentException("Binding version required");
        var event = input.event();
        if (before == null) {
            if (!(event instanceof Start start) || start.deferred() || !start.arguments().isEmpty()
                    || !start.blockers().isEmpty()) throw new IllegalArgumentException("Expected immediate start");
            var table = new AwaitableTable();
            table.beginManaged(input.executionId(), input.timestamp(), 0);
            return () -> TransitionEngine.advance(table, null, false, false, Trigger.START,
                    () -> execute(payloads, bindings, null, input, null, table, builder),
                    () -> { throw new IllegalStateException("Start cannot be parked"); });
        }
        ResumableState state;
        try {
            state = ResumableState.fromProto(before);
        } catch (NullPointerException malformed) {
            throw new IllegalArgumentException("Invalid managed state", malformed);
        }
        state.verify(payloads.source().getCharacters().toString(), bindings);
        payloads.validate(state);
        if (!before.equals(state.toProto())) throw new IllegalArgumentException("Unsupported managed state");
        if (!input.executionId().equals(state.header().getExecutionId())) {
            throw new IllegalArgumentException("Event belongs to another execution");
        }
        var table = state.getAwaitableTable();
        table.beginManaged(input.executionId(), input.timestamp(), state.header().getStateVersion());
        // Restore rebuilds parent links. Late evidence after cancellation or panic
        // belongs only to the primitive, even when a prior receipt is already saved.
        if (state.closed() && state.terminalResult() == null) table.detachComposites();
        Trigger trigger = switch (event) {
            case Tick ignored -> throw new IllegalArgumentException("Expected a managed event");
            case NoEffect ignored -> throw new IllegalArgumentException("Expected a managed event");
            case Start ignored -> throw new IllegalArgumentException("Execution already exists");
            case Resume ignored -> Trigger.RESUME;
            case Cancel cancel -> {
                if (cancel.byParent() && !state.header().hasParentExecutionId()) {
                    throw new IllegalArgumentException("Missing parent");
                }
                if (state.closed()) yield null;
                table.close(TransitionEngine.cancelExternal(true, null), cancel.byParent() ? "parent" : "owner");
                yield Trigger.DEFER;
            }
            case SetBlockers update -> {
                if (state.closed() || state.header().getHostBlockersList().equals(update.blockers())) yield null;
                if (state.header().getHostBlockersList().contains("ResourceLimit")
                        && !update.blockers().contains("ResourceLimit")) {
                    throw new IllegalArgumentException("ResourceLimit requires a compatible profile migration");
                }
                state.hostBlockers(update.blockers());
                yield Trigger.DEFER;
            }
            case SignalAccepted signal -> {
                if (state.closed() && table.signals().stream().noneMatch(s -> s.id().equals(signal.id()))) {
                    throw new IllegalStateException("Execution closed");
                }
                // Both direct and worker ingress must check the receiver before the host admits this event.
                IntegerLimits.checkValue(signal.value(), state.header().getIntegerProfile(), "signal", "reject");
                var value = decode(signal.value());
                FailureGraph.ingress(state, value, false);
                payloads.signal(signal.type(), value);
                yield table.signal(signal.id(), signal.type(), value) ? Trigger.DEFER : null;
            }
            case SignalMatched match -> {
                if (table.signals().stream().anyMatch(s -> s.id().equals(match.signalId())
                        && !s.consumedBy().isEmpty() && s.consumedBy().equals(match.operationId()))) yield null;
                var awaited = state.getAwaitedHandleId();
                if (awaited != null && !table.get(awaited).isPending()) {
                    throw new IllegalStateException("Resume the ready continuation before matching another signal");
                }
                if (state.closed() || !match.equals(nextMatch(table)) || !table.matchSignal()) {
                    throw new IllegalArgumentException("Expected the first eligible signal and receive");
                }
                yield Trigger.RESOLUTION;
            }
            case TimerFired timer -> {
                var h = timer(table, timer.operationId());
                if (!h.isPending() && ManagedProtocol.project(before, input, before) instanceof Applied<?>) yield null;
                if (!eligible(state, h) || !h.isPending()) throw new IllegalArgumentException("Inactive timer");
                // The timer resolves at observation time. Guest code runs at the later event emission time.
                table.beginManaged(input.executionId(), timer.firedAt(), state.header().getStateVersion());
                if (!table.fireDue(h, timer.firedAt())) throw new IllegalArgumentException("Timer is not due");
                table.beginManaged(input.executionId(), input.timestamp(), state.header().getStateVersion());
                yield Trigger.RESOLUTION;
            }
            case Completion reply -> {
                var h = handle(table, reply.operationId());
                if (h.operation().kind() != Operation.Kind.LOCAL) throw new IllegalArgumentException("Expected a local handle");
                if (!h.isPending()) {
                    if (StateValueCodec.toProto(h.getResult()).equals(reply.value())) yield null;
                    throw new IllegalStateException("Conflicting completion");
                }
                if (state.closed()) throw new IllegalStateException("Execution closed");
                var value = payloads.external(decode(reply.value()));
                FailureGraph.ingress(state, value, true);
                TransitionEngine.resolve(h, value);
                yield Trigger.RESOLUTION;
            }
            case ChildReported report -> {
                var h = handle(table, report.operationId());
                if (h.operation().kind() != Operation.Kind.SPAWN) throw new IllegalArgumentException("Expected a child");
                if (!h.isPending() && ManagedProtocol.project(before, input, before) instanceof Applied<?>) yield null;
                if (!h.isPending()) throw new IllegalArgumentException("Conflicting child outcome");
                var value = SpawnSupport.outcome(table.executionId(), table.parentId(), h.operation().name(), input.timestamp(), report);
                payloads.childResult(h.operation().name(), value);
                FailureGraph.ingress(state, value, true);
                TransitionEngine.resolve(h, value);
                yield Trigger.RESOLUTION;
            }
            case Confirmed reply -> {
                var h = handle(table, reply.operationId());
                if (!h.isPending() && ManagedProtocol.project(before, input, before) instanceof Applied<?>) yield null;
                var value = payloads.external(decode(reply.value()));
                var operation = h.operation();
                TransitionEngine.checkProviderVerdict(value);
                if (ActionBinding.supports(operation.name())) {
                    ActionBinding.checkReply(operation.name(), operation.argument(), value);
                }
                operation.reconcile(reply.attemptId(), CONFIRMED, reply.receipt());
                FailureGraph.ingress(state, value, true);
                TransitionEngine.resolve(h, value);
                yield Trigger.RESOLUTION;
            }
            case Invalidated proof -> {
                if (!proof.noEffect() || !proof.fenced()) throw new IllegalArgumentException("OutcomeUnknown");
                if (ManagedProtocol.project(before, input, before) instanceof Applied<?>) yield null;
                invalidate(state, proof);
                yield Trigger.RESOLUTION;
            }
            case Withdrawn withdrawal -> {
                var h = handle(table, withdrawal.operationId());
                var op = h.operation();
                if (!op.uncertain() || !op.attempts().getLast().id().equals(withdrawal.attemptId())
                        || h.cancellationRequested() || input.timestamp() >= op.deadline()) {
                    throw new IllegalStateException("Stale attempt");
                }
                op.withdrawUnsent(op.attempts().getLast());
                yield Trigger.RESOLUTION;
            }
        };
        if (trigger == null) return () -> unchanged(before);
        return () -> TransitionEngine.advance(table, state.getAwaitedHandleId(), state.closed(), state.hostBlocked() || deferGuest, trigger,
                () -> execute(payloads, bindings, before, input, state, table, builder),
                () -> {
                    if (trigger == Trigger.RESUME) return unchanged(before);
                    state.advanceRevision(event instanceof Cancel);
                    state.settleDispatch();
                    state.validate();
                    return new Decision(ManagedProtocol.project(before, input, state.toProto()), null, false);
                });
    }

    private static Decision unchanged(ResumableStateProto before) {
        return new Decision(new Applied<>(before, List.of()), null, false);
    }

    static Object decode(LocalValue value) {
        try {
            var decoded = StateValueCodec.fromProto(value, null);
            if (decoded == null || !StateValueCodec.toProto(decoded).equals(value)) {
                throw new IllegalArgumentException("Invalid managed input");
            }
            return decoded;
        } catch (NullPointerException malformed) {
            // A nested unset LocalValue decodes to null, which the immutable containers reject.
            throw new IllegalArgumentException("Invalid managed input", malformed);
        }
    }

    private static Decision execute(ManagedPayloads payloads, String bindings, ResumableStateProto before, Envelope input,
                                    ResumableState state, AwaitableTable table, Context.Builder builder) {
        var source = payloads.source();
        var verified = input.event() instanceof ChildReported || input.event() instanceof Confirmed || input.event() instanceof Invalidated
                || input.event() instanceof Withdrawn;
        // Only the input's resolution graph may survive a panic. The guest mutates
        // its private continuation and may enqueue actions before the failing site.
        table.dispatchLimits().settle(false);
        var evidence = state == null ? null : state.toProto();
        var session = new DurableSession(table, bindings);
        try (var context = builder.allowAllAccess(true).build()) {
            var host = context.getPolyglotBindings();
            host.putMember("durableSession", session);
            if (state != null && (!state.starting() || state.header().hasChildFunction())) {
                host.putMember("resumeState", new SuspendedResult(state));
            }
            var value = context.eval(source);
            ResumableState next;
            if (session.result() != null) {
                next = new ResumableState();
                next.capture(ResumableState.computeSourceHash(source.getCharacters().toString()),
                        bindings, state == null ? null : state.header(), table, session.result());
                table.close(TransitionEngine.cancelExternal(false, session.result()));
            } else {
                SuspendedResult suspended = value.asHostObject();
                next = suspended.state();
                if (state != null && state.starting()) {
                    next.capture(state.getSourceHash(), bindings, state.header(), table, null);
                }
            }
            next.settleDispatch();
            next.validate();
            payloads.validate(next);
            return new Decision(ManagedProtocol.project(before, input, next.toProto()), null, true);
        } catch (PolyglotException error) {
            if (session.invalidPolicy() != null) throw session.invalidPolicy();
            if (session.breach() != null) throw session.breach();
            if (!error.isGuestException() || error.isInternalError()) throw error;
            if (session.panic() != null) {
                var text = source.getCharacters().toString();
                ResumableState terminal;
                if (evidence == null) {
                    var empty = new AwaitableTable();
                    empty.beginManaged(input.executionId(), input.timestamp(), 0);
                    terminal = new ResumableState();
                    terminal.capture(ResumableState.computeSourceHash(text), bindings, null, empty, null);
                } else {
                    terminal = ResumableState.fromProto(evidence);
                    terminal.getAwaitableTable().beginManaged(input.executionId(), input.timestamp(),
                            before.getHeader().getStateVersion());
                    terminal.advanceRevision(false);
                }
                var panic = terminal.header().hasStartEntry() ? session.panic() : session.panic().forScript();
                terminal.panic(panic.panic(input.executionId()));
                terminal.verify(text, bindings);
                return new Decision(ManagedProtocol.project(before, input, terminal.toProto()), null, true);
            }
            if (!verified) throw error;
            // Keep the verified verdict, never speculative guest effects.
            var restored = ResumableState.fromProto(evidence);
            restored.getAwaitableTable().beginManaged(input.executionId(), input.timestamp(), before.getHeader().getStateVersion());
            restored.advanceRevision(false);
            return new Decision(ManagedProtocol.guestError(before, input, restored.toProto(), error.getMessage()), error, false);
        }
    }

    private static void invalidate(ResumableState state, Invalidated proof) {
        var table = state.getAwaitableTable();
        var id = proof.operationId();
        var h = handle(table, id);
        var op = h.operation();
        op.reconcile(proof.attemptId(), INVALIDATED, proof.evidence());
        var time = table.now();
        if (h.cancellationRequested()) {
            TransitionEngine.resolve(h, h.canceledFailure(time));
        } else if (time >= op.deadline()) {
            table.fireDue(h, time);
        } else if (op.attempts().size() >= op.maxAttempts()) {
            if (ActionBinding.supports(op.name())) {
                // This private graph is discarded before admission. Preserve the uncertain
                // attempt until its actual family error and receipt can be confirmed together.
                throw new IllegalArgumentException("Confirm the final action attempt with verified error evidence");
            }
            TransitionEngine.resolve(h, ReLangFailure.host(table.executionId(), id, time, op.name(),
                    "Retry budget exhausted").withParent(table.parentId()));
        }
    }

    private static AwaitableHandle handle(AwaitableTable table, String id) {
        var h = table.get(id);
        if (h == null) throw new IllegalStateException("Unknown operation");
        return h;
    }

    static SignalMatched nextMatch(AwaitableTable table) {
        for (var signal : table.signals()) {
            if (!signal.consumedBy().isEmpty()) continue;
            for (var h : table.getAll().values()) {
                if (h.isPending() && !h.cancellationRequested() && h.operation().kind() == Operation.Kind.RECEIVE
                        && signal.type().equals(h.operation().name())) return new SignalMatched(h.getId(), signal.id());
            }
        }
        return null;
    }

    static AwaitableHandle timer(AwaitableTable table, String id) {
        var h = table.get(id);
        if (h == null || h.operation().kind() != Operation.Kind.TIMER && h.operation().kind() != Operation.Kind.REQUEST
                && !(h.operation().kind() == Operation.Kind.SPAWN && h.operation().timeoutMillis() != null)) {
            throw new IllegalArgumentException("Unknown timer or operation deadline");
        }
        return h;
    }

    static boolean eligible(ResumableState state, AwaitableHandle h) {
        // A released timer is gone. A request can still reach its deadline while the
        // owner is live. Dispatch checks cancellation and uncertain attempts separately.
        if (h.operation().kind() == Operation.Kind.SPAWN) {
            // Creation checks the cancellation fence separately. The deadline still competes
            // until the host commits a report or proves that creation is impossible.
            return !state.closed() || state.header().getLifecycle().equals("COMPLETED");
        }
        if (!state.closed()) return h.operation().kind() != Operation.Kind.TIMER || !h.cancellationRequested();
        return state.header().getLifecycle().equals("COMPLETED")
                && h.operation().kind() == Operation.Kind.REQUEST && !h.cancellationRequested();
    }
}
