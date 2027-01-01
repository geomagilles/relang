package com.relang.bytecode;

import com.relang.nodes.*;
import com.relang.parser.ReLangType;
import com.relang.proto.ResumableStateProtos.OperationProto;
import com.relang.proto.ResumableStateProtos.SignalProto;
import com.relang.proto.StepProtos.*;

import java.util.*;
import java.util.function.Consumer;

import static com.relang.bytecode.StepException.Kind.INVALID_REQUEST;
import static com.relang.bytecode.StepException.Kind.REJECTED_COMPLETION;
import static com.relang.parser.ReLangTypeChecker.DeclarationKind.SIGNAL;

final class StepSignals {
    private StepSignals() {}

    private static void channel(String type, ValueTypeCheck types) {
        var declaration = types.declarations().get(type);
        if (declaration == null || declaration.kind() != SIGNAL) {
            throw new StepException(INVALID_REQUEST, "Expected a declared signal channel");
        }
    }

    private static Object payload(SignalProto message, StepState state, ValueTypeCheck types) {
        if (message.getId().isBlank() || !message.getUnknownFields().asMap().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Invalid signal identity");
        }
        channel(message.getType(), types);
        IntegerLimits.checkValue(message.getValue(), state.getIntegerProfile(), "signal", "reject");
        var value = StepProgram.checkExternalValue(message.getValue());
        ReLangFailure.requireExternal(value);
        if (!types.accepts(new ReLangType.UserType(message.getType()), value)) {
            throw new StepException(INVALID_REQUEST, "Invalid signal payload");
        }
        return value;
    }

    static StepResponse accept(StepState previous, SignalAccepted event, ValueTypeCheck types,
                               Consumer<Object> validate) {
        if (!event.getExecutionId().equals(previous.getExecutionId()) || !event.hasValue()
                || !event.getUnknownFields().asMap().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Invalid signal target or fields");
        }
        var message = SignalProto.newBuilder().setId(event.getSignalId()).setType(event.getType())
                .setValue(event.getValue()).build();
        var value = payload(message, previous, types);
        validate.accept(value);
        for (var prior : previous.getSignalsList()) {
            if (!prior.getId().equals(message.getId())) continue;
            if (!prior.getType().equals(message.getType())
                    || !StateValueCodec.fromProto(prior.getValue(), null).equals(value)) {
                throw new StepException(REJECTED_COMPLETION, "Conflicting signal ID");
            }
            return StepResponse.newBuilder().setState(previous).setAcceptedSignalId(message.getId()).build();
        }
        if (StepProgram.isClosed(previous)) throw new StepException(REJECTED_COMPLETION, "Execution closed");
        return StepResponse.newBuilder().setState(previous.toBuilder().addSignals(message))
                .setAcceptedSignalId(message.getId()).build();
    }

    static SignalMatched next(StepState state) {
        if (!state.hasCheckpoint() || state.getReconciliationReady() || state.getBlockersCount() != 0) return null;
        var available = new HashMap<String, String>();
        for (var receive : state.getReceivesList()) {
            if (receive.getResolutionOrder() == 0 && !receive.getWithdrawn()) {
                available.putIfAbsent(receive.getType(), receive.getOperationId());
            }
        }
        for (var signal : state.getSignalsList()) {
            if (!signal.getConsumedBy().isEmpty()) continue;
            var id = available.get(signal.getType());
            if (id != null) return SignalMatched.newBuilder().setOperationId(id).setSignalId(signal.getId()).build();
        }
        return null;
    }

    static boolean eligible(StepState state, SignalMatched event) {
        if (event.getOperationId().isBlank() || event.getSignalId().isBlank() || event.hasMatchedAt()
                || !event.getUnknownFields().asMap().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Invalid signal match");
        }
        for (var signal : state.getSignalsList()) {
            if (signal.getId().equals(event.getSignalId()) && signal.getConsumedBy().equals(event.getOperationId())) {
                return false;
            }
        }
        if (!event.equals(next(state))) throw new StepException(REJECTED_COMPLETION, "Expected first eligible signal pair");
        return true;
    }

    static void match(StepState.Builder state, AwaitableTable handles, SignalMatched event) {
        for (var message : state.getSignalsBuilderList()) {
            if (message.getId().equals(event.getSignalId())) {
                message.setConsumedBy(event.getOperationId());
                handles.get(event.getOperationId()).resolve(StateValueCodec.fromProto(message.getValue(), null));
                capture(state, handles);
                StepJoins.capture(state, handles);
                return;
            }
        }
        throw new StepException(INVALID_REQUEST, "Unknown signal");
    }

    static void capture(StepState.Builder state, AwaitableTable table) {
        var positions = new HashMap<String, Integer>();
        for (int i = 0; i < state.getReceivesCount(); i++) positions.put(state.getReceives(i).getOperationId(), i);
        for (var handle : table.getAll().values()) {
            var op = handle.operation();
            if (op.kind() != Operation.Kind.RECEIVE) continue;
            var index = positions.get(handle.getId());
            if (index != null && state.getReceives(index).getResolutionOrder() != 0) continue;
            var receive = StepReceive.newBuilder().setOperationId(handle.getId()).setType(op.name())
                    .setOrdinal(handle.sequence() - 1).setCreatedAt(handle.getCreatedAt())
                    .setResolutionOrder(handle.resolutionOrder());
            if (handle.isFailed()) receive.setCanceledAt(handle.resolvedAt()).setWithdrawn(true);
            if (index == null) state.addReceives(receive);
            else state.setReceives(index, receive);
        }
    }

    static void close(StepState.Builder state) {
        for (int i = 0; i < state.getReceivesCount(); i++) {
            if (state.getReceives(i).getResolutionOrder() == 0) state.getReceivesBuilder(i).setWithdrawn(true);
        }
    }

    static ReLangFailure cancellation(String execution, String parent, StepReceive receive) {
        return AwaitableHandle.canceledFailure(execution, receive.getOperationId(), receive.getCanceledAt(),
                "receive", receive.getType(), "requested").withParent(parent);
    }

    static Map<String, StepReceive> validate(StepState state, Set<String> actions, Set<String> timers,
                                             Set<Long> orders, ValueTypeCheck types) {
        var receives = new HashMap<String, StepReceive>();
        var deliveries = new HashMap<String, ArrayDeque<SignalProto>>();
        var ids = new HashSet<String>();
        var buffered = new HashSet<String>();
        for (var message : state.getSignalsList()) {
            payload(message, state, types);
            if (!ids.add(message.getId())) throw new IllegalArgumentException("Duplicate signal");
            if (message.getConsumedBy().isEmpty()) buffered.add(message.getType());
            else {
                if (buffered.contains(message.getType())) throw new IllegalArgumentException("Invalid signal FIFO");
                deliveries.computeIfAbsent(message.getType(), ignored -> new ArrayDeque<>()).add(message);
            }
        }
        long previous = -1;
        var lastDelivery = new HashMap<String, Long>();
        for (var receive : state.getReceivesList()) {
            var id = receive.getOperationId();
            var ordinal = receive.getOrdinal();
            var order = receive.getResolutionOrder();
            var canceled = receive.hasCanceledAt();
            var queue = deliveries.get(receive.getType());
            var message = queue == null || canceled || order == 0 ? null : queue.poll();
            channel(receive.getType(), types);
            if (ordinal <= previous || ordinal >= state.getNextOperation() || actions.contains(id) || timers.contains(id)
                    || !id.equals(AwaitableTable.stepOperationId(state.getExecutionId(), ordinal))
                    || receives.put(id, receive) != null || !receive.getUnknownFields().asMap().isEmpty()
                    || order < 0 || order > state.getResolutionCount() || order != 0 && !orders.add(order)
                    || receive.getWithdrawn() != (canceled || order == 0 && StepProgram.isClosed(state))
                    || canceled && order == 0 || (message != null) != (order != 0 && !canceled)
                    || message != null && !message.getConsumedBy().equals(id)) {
                throw new IllegalArgumentException("Invalid receive registration");
            }
            previous = ordinal;
            if (message != null && order <= lastDelivery.getOrDefault(receive.getType(), 0L)) {
                throw new IllegalArgumentException("Receive order mismatch");
            }
            if (order == 0 || canceled) lastDelivery.merge(receive.getType(), order == 0 ? Long.MAX_VALUE : order, Math::max);
            else lastDelivery.put(receive.getType(), order);
            var handle = state.getCheckpoint().getAwaitablesMap().get(id);
            if (handle == null) {
                if (order == 0 && state.hasCheckpoint()) throw new IllegalArgumentException("Missing pending receive");
                continue;
            }
            var expected = OperationProto.newBuilder().setKind("RECEIVE").setName(receive.getType()).build();
            if (!handle.getOperation().equals(expected) || handle.getSequence() != ordinal + 1
                    || handle.getCreatedAt() != receive.getCreatedAt() || handle.getResolutionOrder() != order
                    || handle.getCancellationRequested() != canceled
                    || !handle.getCancellationReason().equals(canceled ? "requested" : "")
                    || canceled && (handle.getResolvedAt() != receive.getCanceledAt()
                    || !handle.getResult().equals(StateValueCodec.toProto(cancellation(state.getExecutionId(), StepProgram.parentId(state), receive))))
                    || message != null && !handle.getResult().equals(message.getValue())) {
                throw new IllegalArgumentException("Receive does not match live handle");
            }
        }
        if (deliveries.values().stream().anyMatch(queue -> !queue.isEmpty())) throw new IllegalArgumentException("Missing signal receiver");
        return receives;
    }
}
