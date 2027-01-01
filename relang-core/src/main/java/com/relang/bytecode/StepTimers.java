package com.relang.bytecode;

import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.Operation;
import com.relang.nodes.ReLangDuration;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.AwaitableHandleProto;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.OperationProto;
import com.relang.proto.StepProtos.RegisterTimer;
import com.relang.proto.StepProtos.StepOperation;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import com.relang.proto.StepProtos.StepTimer;
import com.relang.proto.StepProtos.TimerFired;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static com.relang.bytecode.StepException.Kind.INVALID_REQUEST;
import static com.relang.bytecode.StepException.Kind.REJECTED_COMPLETION;

/** The timer ledger survives alias collection and fences duplicate or withdrawn firings. */
final class StepTimers {
    private StepTimers() {}

    static boolean due(StepState previous, TimerFired event) {
        if (!event.hasFiredAt() || event.getOperationId().isBlank() || !event.getUnknownFields().asMap().isEmpty()) {
            throw new StepException(INVALID_REQUEST, "Invalid timer firing");
        }
        for (var timer : previous.getTimersList()) {
            if (!timer.getCommand().getOperationId().equals(event.getOperationId())) continue;
            if (timer.hasFiredAt() && event.getFiredAt() == timer.getFiredAt()) return false;
            if (timer.getWithdrawn() || timer.hasFiredAt() || event.getFiredAt() < timer.getCommand().getDeadlineMillis()) {
                throw new StepException(REJECTED_COMPLETION, "Inactive or premature timer");
            }
            return true;
        }
        throw new StepException(REJECTED_COMPLETION, "Unknown timer");
    }

    static void capture(StepState.Builder state, AwaitableTable table) {
        var positions = new HashMap<String, Integer>();
        for (int i = 0; i < state.getTimersCount(); i++) {
            positions.put(state.getTimers(i).getCommand().getOperationId(), i);
        }
        for (var handle : table.getAll().values()) {
            var op = handle.operation();
            if (op.kind() != Operation.Kind.TIMER) continue;
            var index = positions.get(handle.getId());
            if (index != null && state.getTimers(index).getResolutionOrder() != 0) continue;
            var timer = StepTimer.newBuilder().setOrdinal(handle.sequence() - 1).setCreatedAt(handle.getCreatedAt())
                    .setCommand(RegisterTimer.newBuilder().setOperationId(handle.getId()).setDeadlineMillis(op.deadline()))
                    .setResolutionOrder(handle.resolutionOrder());
            if (op.argument() instanceof ReLangDuration delay) timer.setTimeoutMillis(delay.toMillis());
            if (handle.isFailed()) timer.setCanceledAt(handle.resolvedAt()).setWithdrawn(true);
            else if (!handle.isPending()) timer.setFiredAt(handle.resolvedAt());
            if (index == null) state.addTimers(timer);
            else state.setTimers(index, timer);
        }
    }

    static void close(StepState.Builder state) {
        for (int i = 0; i < state.getTimersCount(); i++) {
            if (state.getTimers(i).getResolutionOrder() == 0) state.getTimersBuilder(i).setWithdrawn(true);
        }
    }

    static void commands(StepState previous, StepResponse.Builder result) {
        var state = result.getState();
        for (int i = 0; i < state.getTimersCount(); i++) {
            var timer = state.getTimers(i);
            if (i >= previous.getTimersCount()) {
                if (!timer.getWithdrawn()) result.addTimers(timer.getCommand());
            } else if (timer.getWithdrawn() && !previous.getTimers(i).getWithdrawn()) {
                result.addWithdrawnTimerIds(timer.getCommand().getOperationId());
            }
        }
    }

    static Map<String, StepTimer> validate(StepState state, Map<String, StepOperation> operations, Set<Long> orders) {
        var timers = new HashMap<String, StepTimer>();
        long previous = -1;
        for (var timer : state.getTimersList()) {
            var command = timer.getCommand();
            var id = command.getOperationId();
            var ordinal = timer.getOrdinal();
            var order = timer.getResolutionOrder();
            if (ordinal <= previous || ordinal >= state.getNextOperation() || operations.containsKey(id)
                    || !id.equals(AwaitableTable.stepOperationId(state.getExecutionId(), ordinal))
                    || timers.put(id, timer) != null || !timer.getUnknownFields().asMap().isEmpty()
                    || !command.getUnknownFields().asMap().isEmpty()) {
                throw new IllegalArgumentException("Invalid timer identity");
            }
            previous = ordinal;
            if (timer.hasTimeoutMillis() && Math.addExact(timer.getCreatedAt(), timer.getTimeoutMillis()) != command.getDeadlineMillis()
                    || timer.hasFiredAt() && (timer.hasCanceledAt() || timer.getFiredAt() < command.getDeadlineMillis())
                    || (timer.hasCanceledAt() || timer.hasFiredAt()) != (order != 0)
                    || timer.getWithdrawn() != (timer.hasCanceledAt() || order == 0 && StepProgram.isClosed(state))
                    || order < 0 || order > state.getResolutionCount() || order != 0 && !orders.add(order)) {
                throw new IllegalArgumentException("Invalid timer deadline or resolution");
            }
            var live = state.getCheckpoint().getAwaitablesMap().get(id);
            if (live != null) validateLive(state, timer, live);
            else if (order == 0 && state.hasCheckpoint()) throw new IllegalArgumentException("Missing pending timer");
        }
        return timers;
    }

    static ReLangFailure cancellation(String execution, String parent, StepTimer timer) {
        return AwaitableHandle.canceledFailure(execution, timer.getCommand().getOperationId(), timer.getCanceledAt(),
                "timer", ReLangNone.SINGLETON, "requested").withParent(parent);
    }

    private static void validateLive(StepState state, StepTimer timer, AwaitableHandleProto handle) {
        long deadline = timer.getCommand().getDeadlineMillis();
        var argument = timer.hasTimeoutMillis() ? LocalValue.newBuilder().setDurationMillis(timer.getTimeoutMillis())
                : LocalValue.newBuilder().setTimestampMillis(deadline);
        var expected = OperationProto.newBuilder().setKind("TIMER").setDeadline(deadline).setArgument(argument).build();
        var canceled = timer.hasCanceledAt();
        if (!handle.getOperation().equals(expected) || handle.getSequence() != timer.getOrdinal() + 1
                || handle.getCreatedAt() != timer.getCreatedAt() || handle.getResolutionOrder() != timer.getResolutionOrder()
                || handle.getCancellationRequested() != canceled || !handle.getCancellationReason().equals(canceled ? "requested" : "")
                || canceled && (handle.getResolvedAt() != timer.getCanceledAt()
                    || !handle.getResult().equals(StateValueCodec.toProto(cancellation(state.getExecutionId(), StepProgram.parentId(state), timer))))
                || timer.hasFiredAt() && (handle.getResolvedAt() != timer.getFiredAt()
                    || !handle.getResult().equals(LocalValue.newBuilder().setTimestampMillis(timer.getFiredAt()).build()))) {
            throw new IllegalArgumentException("Timer does not match live handle");
        }
    }
}
