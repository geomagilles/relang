package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.*;
import com.relang.nodes.IntegerLimits;
import com.relang.proto.StepProtos;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepState;

import java.util.ArrayList;

import static com.relang.bytecode.StepException.Kind.INVALID_REQUEST;

/** Logical events over the compiled step API. Entry selection is pinned by the loaded module. */
public final class StepProtocol {
    private StepProtocol() {}

    public static boolean supports(Event event) {
        return event instanceof Start || event instanceof Resume || event instanceof SetBlockers
                || event instanceof Cancel || event instanceof Completion || event instanceof ChildReported
                || event instanceof SignalAccepted || event instanceof SignalMatched
                || event instanceof TimerFired || event instanceof Tick || event instanceof NoEffect;
    }

    /** Project a parsed request without dropping unknown fields or silently accepting misplaced start data.
     * Raw byte streams still go through StepProgram.step(byte[]) to detect repeated oneof fields. */
    public static Event event(StepRequest request) {
        Event event = switch (request.getEventCase()) {
            case START -> new Start(request.getStart(), request.getArgumentsList(), request.getBlockersList(),
                    request.getDeferStart());
            case RESUME -> new Resume();
            case CANCEL -> new Cancel(request.getCanceledByParent());
            case SET_BLOCKERS -> new SetBlockers(request.getSetBlockers().getBlockersList());
            case SIGNAL_ACCEPTED -> new SignalAccepted(request.getSignalAccepted().getSignalId(),
                    request.getSignalAccepted().getType(), request.getSignalAccepted().getValue());
            case SIGNAL_MATCHED -> new SignalMatched(request.getSignalMatched().getOperationId(),
                    request.getSignalMatched().getSignalId());
            case TIMER_FIRED -> new TimerFired(request.getTimerFired().getOperationId(), request.getTimerFired().getFiredAt());
            case TICK -> new Tick(request.getTick().getFiredAt(), request.getTick().getExcludedOperationIdsList());
            case NO_EFFECT -> new NoEffect(request.getNoEffect().getOperationId(), request.getNoEffect().getFailure());
            case CHILD_REPORTED -> childReport(request.getChildReported());
            case COMPLETION -> {
                var reply = request.getCompletion();
                StepProgram.validateCompletion(reply);
                yield new Completion(reply.getOperationId(), reply.getValue());
            }
            case EVENT_NOT_SET -> throw new StepException(INVALID_REQUEST, "Missing step event");
        };
        var previous = request.hasState() ? request.getState() : null;
        if (!request(previous, event, request.getNowMillis()).equals(request)) {
            throw new StepException(INVALID_REQUEST, "Unsupported step request fields");
        }
        return event;
    }

    static ChildReported childReport(StepProtos.ChildReported wire) {
        if (!wire.getUnknownFields().asMap().isEmpty()) throw new StepException(INVALID_REQUEST, "Invalid child report");
        try {
            return new ChildReported(wire.getOperationId(), wire.hasValue() ? wire.getValue() : null,
                    wire.hasPanicId() ? wire.getPanicId() : null, wire.hasCanceledAt() ? wire.getCanceledAt() : null);
        } catch (IllegalArgumentException invalid) {
            throw new StepException(INVALID_REQUEST, invalid.getMessage(), invalid);
        }
    }

    /** The host must fence creation against cancellation and persist at most one start per identity. */
    public static StepRequest childStart(StepState parent, String operationId, long nowMillis) {
        var op = parent.getOperationsList().stream().filter(o -> o.getCommand().getOperationId().equals(operationId))
                .findFirst().orElseThrow(() -> new StepException(INVALID_REQUEST, "Unknown child"));
        var command = op.getCommand();
        if (!command.getIsSpawn() || op.getCancellationRequested() || !op.getReplyDigest().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Ineligible child");
        }
        return StepRequest.newBuilder().setStart(operationId).setNowMillis(nowMillis)
                .setIntegerProfile(command.getSpawnProfile())
                .setChild(StepProtos.ChildOrigin.newBuilder().setParentId(parent.getExecutionId())
                        .setOrdinal(op.getOrdinal()).setFunction(command.getAction()))
                .addAllArguments(command.getArgument().getListValue().getElementsList()).build();
    }

    /** Pass null only for a new root. StepProgram performs module, state and value checks before evaluation. */
    public static StepRequest request(StepState previous, Event event, long nowMillis) {
        if ((previous == null) != (event instanceof Start)) {
            throw new StepException(INVALID_REQUEST, "Expected a start without state or an event with state");
        }
        var request = StepRequest.newBuilder().setNowMillis(nowMillis);
        if (previous != null) request.setState(previous);
        switch (event) {
            case Start start -> request.setStart(start.executionId()).addAllArguments(start.arguments())
                    .addAllBlockers(start.blockers()).setDeferStart(start.deferred());
            case Resume ignored -> request.setResume(Continue.getDefaultInstance());
            case Cancel cancel -> request.setCancel(Continue.getDefaultInstance()).setCanceledByParent(cancel.byParent());
            case SetBlockers update -> request.setSetBlockers(
                    StepProtos.SetBlockers.newBuilder().addAllBlockers(update.blockers()));
            case SignalAccepted signal -> request.setSignalAccepted(StepProtos.SignalAccepted.newBuilder()
                    .setExecutionId(previous.getExecutionId()).setSignalId(signal.id())
                    .setType(signal.type()).setValue(signal.value()));
            case SignalMatched match -> request.setSignalMatched(StepProtos.SignalMatched.newBuilder()
                    .setOperationId(match.operationId()).setSignalId(match.signalId()));
            case TimerFired firing -> request.setTimerFired(StepProtos.TimerFired.newBuilder()
                    .setOperationId(firing.operationId()).setFiredAt(firing.firedAt()));
            case Tick tick -> request.setTick(StepProtos.Tick.newBuilder().setFiredAt(tick.firedAt())
                    .addAllExcludedOperationIds(tick.excludedOperationIds()));
            case NoEffect proof -> request.setNoEffect(StepProtos.NoEffect.newBuilder()
                    .setOperationId(proof.operationId()).setFailure(proof.failure()));
            case ChildReported report -> {
                var wire = StepProtos.ChildReported.newBuilder().setOperationId(report.operationId());
                if (report.value() != null) wire.setValue(report.value());
                else if (report.panicId() != null) wire.setPanicId(report.panicId());
                else wire.setCanceledAt(report.canceledAt());
                request.setChildReported(wire);
            }
            case Completion reply -> request.setCompletion(StepProtos.Completion.newBuilder()
                    .setOperationId(reply.operationId()).setValue(reply.value()));
            default -> throw new StepException(INVALID_REQUEST, "Unsupported compiled event");
        }
        return request.build();
    }

    /** The runner retains the envelope. The existing wire request carries just its observation time. */
    public static Result<StepState> step(StepProgram program, StepState previous, Envelope input) {
        if (previous != null && !previous.getExecutionId().equals(input.executionId())) {
            return new Rejected<>("Event belongs to another execution");
        }
        return step(program, previous, input.event(), input.timestamp());
    }

    /** Raw completions carry no verified receipt. On rejection the host retains the event and previous state. */
    public static Result<StepState> step(StepProgram program, StepState previous, Event event, long nowMillis) {
        try {
            var request = request(previous, event, nowMillis);
            var response = program.step(request);
            StepState next;
            if (response.hasState()) {
                next = previous != null && StepProgram.isClosed(previous) && response.getSettledActionsCount() != 0
                        ? program.settleClosed(previous, response) : response.getState();
            } else {
                if (response.getResourceLimit().getDisposition().equals("reject")) {
                    return new Rejected<>("ResourceLimit: " + response.getResourceLimit());
                }
                var prior = previous == null ? program.startRecord(request, IntegerLimits.defaults()) : previous;
                if (response.hasResourceLimit() || response.hasInvalidPolicy()) {
                    var blocker = response.hasResourceLimit() ? "ResourceLimit" : "InvalidPolicy";
                    var diagnostic = blocker + ": " + (response.hasResourceLimit()
                            ? response.getResourceLimit() : response.getInvalidPolicy());
                    var blocked = StepProgram.isClosed(prior) || prior.getBlockersList().contains(blocker)
                            ? prior : prior.toBuilder().addBlockers(blocker).build();
                    return new Blocked<>(blocked, diagnostic, previous == null ? new ResumeFromStart() : new Retain(event));
                }
                if (!response.hasTerminalPanic()) return new Rejected<>("Missing step outcome");
                next = program.closePanic(prior, response);
            }
            var commands = new ArrayList<Command>();
            // A previously queued action may be admitted for the first time.
            // Withdrawing it locally never requires a host cancellation.
            int existing = previous == null ? 0 : previous.getOperationsCount();
            for (int i = 0; i < next.getOperationsCount(); i++) {
                var operation = next.getOperations(i);
                var dispatch = operation.getCommand();
                if (operation.getQueued()) continue;
                if (i < existing && !previous.getOperations(i).getQueued()) {
                    if (operation.getCancellationRequested() && !previous.getOperations(i).getCancellationRequested()) {
                        commands.add(new RequestCancellation(dispatch.getOperationId()));
                    }
                } else if (dispatch.getIsSpawn() && operation.getCancellationRequested()) {
                    commands.add(new RequestCancellation(dispatch.getOperationId()));
                } else if (!operation.getCancellationRequested() && operation.getReplyDigest().isEmpty()) {
                    if (dispatch.getIsSpawn()) {
                        commands.add(new Spawn(dispatch.getOperationId(), dispatch.getAction(),
                                dispatch.getArgument(), dispatch.getSpawnProfile(),
                                dispatch.hasTimeoutMillis() ? dispatch.getTimeoutMillis() : null,
                                dispatch.hasDeadlineMillis() ? dispatch.getDeadlineMillis() : null));
                        continue;
                    }
                    var policy = dispatch.hasMaxAttempts()
                            ? new External(dispatch.getBindingVersion(), dispatch.getMaxAttempts(),
                                    dispatch.getDelayMillis(), dispatch.hasDeadlineMillis() ? dispatch.getDeadlineMillis() : null)
                            : new External();
                    commands.add(new Dispatch(dispatch.getOperationId(), dispatch.getAction(),
                            dispatch.getArgument(), policy));
                }
            }
            if (next.getTimersCount() != 0 || next.getReceivesCount() != 0) {
                var ordinals = new java.util.HashMap<String, Long>();
                next.getOperationsList().forEach(op -> ordinals.put(op.getCommand().getOperationId(), op.getOrdinal()));
                int priorTimers = previous == null ? 0 : previous.getTimersCount();
                for (int i = 0; i < next.getTimersCount(); i++) {
                    var timer = next.getTimers(i);
                    var id = timer.getCommand().getOperationId();
                    ordinals.put(id, timer.getOrdinal());
                    if (i >= priorTimers) {
                        if (!timer.getWithdrawn()) commands.add(new RegisterTimer(id, timer.getCommand().getDeadlineMillis()));
                    } else if (timer.getWithdrawn() && !previous.getTimers(i).getWithdrawn()) {
                        commands.add(new Release(id));
                    }
                }
                int priorReceives = previous == null ? 0 : previous.getReceivesCount();
                for (int i = 0; i < next.getReceivesCount(); i++) {
                    var receive = next.getReceives(i);
                    var id = receive.getOperationId();
                    ordinals.put(id, receive.getOrdinal());
                    if (i >= priorReceives) {
                        if (!receive.getWithdrawn()) commands.add(new RegisterReceive(id, receive.getType()));
                    } else if (receive.getWithdrawn() && !previous.getReceives(i).getWithdrawn()) {
                        commands.add(new Release(id));
                    }
                }
                commands.sort(java.util.Comparator.comparingLong(command -> ordinals.get(command.operationId())));
            }
            return new Applied<>(next, commands);
        } catch (StepException rejected) {
            return new Rejected<>(rejected.kind() + ": " + rejected.getMessage());
        }
    }
}
