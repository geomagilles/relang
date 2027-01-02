package com.relang.bytecode;

import com.relang.nodes.DispatchLimits;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.StateValueCodec;
import com.relang.nodes.TransitionEngine;
import com.relang.nodes.WideInt;
import com.relang.proto.StepProtos.StepDispatchLimit;
import com.relang.proto.StepProtos.StepOperation;
import com.relang.proto.StepProtos.StepState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The step ledger retains groups after the continuation and its handle table disappear. */
final class StepDispatchLimits {
    private StepDispatchLimits() {}

    static void capture(StepState.Builder next, int existing, List<DispatchLimits.Group> groups) {
        if (groups.isEmpty() && !next.getResult().hasFailure()) return;
        var ordinals = new HashMap<String, Long>();
        for (int i = existing; i < next.getOperationsCount(); i++) {
            var op = next.getOperations(i);
            if (!op.getCommand().getIsSpawn()) ordinals.put(op.getCommand().getOperationId(), op.getOrdinal());
        }
        var limited = new HashSet<String>();
        for (var group : groups) {
            var members = new ArrayList<Long>();
            for (var id : group.members()) {
                var ordinal = ordinals.get(id);
                if (ordinal == null) throw new IllegalArgumentException("Expected an uncommitted action");
                members.add(ordinal);
                limited.add(id);
            }
            members.sort(null);
            next.addDispatchLimits(StepDispatchLimit.newBuilder()
                    .setLimit(StateValueCodec.toProto(group.limit())).addAllOrdinals(members));
        }
        // Uncommitted work suppressed by failure was never offered to a provider.
        for (int i = existing; i < next.getOperationsCount(); i++) {
            var op = next.getOperations(i);
            if (op.getReplyDigest().isEmpty() && !op.getCommand().getIsSpawn()
                    && (next.getResult().hasFailure() || limited.contains(op.getCommand().getOperationId()))) {
                next.getOperationsBuilder(i).setQueued(true);
            }
        }
    }

    static void refill(StepState.Builder next) {
        if (next.getDispatchLimitsCount() == 0) return;
        var admitted = admission(next.build(), false);
        if (admitted.isEmpty()) return;
        for (int i = 0; i < next.getOperationsCount(); i++) {
            if (admitted.contains(next.getOperations(i).getCommand().getOperationId())) {
                next.getOperationsBuilder(i).clearQueued();
            }
        }
    }

    static void validate(StepState state) {
        if (state.getDispatchLimitsCount() == 0 && state.getOperationsList().stream().noneMatch(StepOperation::getQueued)) {
            return;
        }
        if (!admission(state, true).isEmpty()) throw new IllegalArgumentException("Unfilled dispatch limit");
    }

    private static Set<String> admission(StepState state, boolean restoring) {
        var stopped = TransitionEngine.cancelExternal(state.hasCanceled() || state.hasPanic(), state.getResult());
        var actions = new HashMap<Long, StepOperation>();
        for (var op : state.getOperationsList()) {
            if (!op.getCommand().getIsSpawn()) actions.put(op.getOrdinal(), op);
        }
        var limited = new HashSet<String>();
        var groups = new ArrayList<DispatchLimits.Group>();
        for (var group : state.getDispatchLimitsList()) {
            var value = group.getLimit();
            if (!group.getUnknownFields().asMap().isEmpty() || !value.getUnknownFields().asMap().isEmpty()
                    || !(value.hasLongValue() || value.hasBigIntegerValue()) || group.getOrdinalsCount() == 0) {
                throw new IllegalArgumentException("Invalid dispatch limit");
            }
            IntegerLimits.checkValue(value, state.getIntegerProfile(), "dispatch_limits.limit", "reject");
            var limit = StateValueCodec.fromProto(value, null);
            if (WideInt.exact(limit).signum() <= 0) throw new IllegalArgumentException("Nonpositive dispatch limit");
            var ids = new ArrayList<String>();
            long previous = -1;
            boolean queued = false;
            for (long ordinal : group.getOrdinalsList()) {
                var op = actions.get(ordinal);
                if (op == null || ordinal <= previous) throw new IllegalArgumentException("Invalid dispatch membership");
                previous = ordinal;
                var id = op.getCommand().getOperationId();
                ids.add(id);
                limited.add(id);
                if (op.getQueued()) queued = true;
                else if (restoring && queued && op.getReplyDigest().isEmpty()) {
                    throw new IllegalArgumentException("Out-of-order dispatch reservation");
                }
            }
            groups.add(new DispatchLimits.Group(limit, ids));
        }
        var pending = new ArrayList<String>();
        var reserved = new HashSet<String>();
        for (var op : state.getOperationsList()) {
            var id = op.getCommand().getOperationId();
            if (op.getQueued()) {
                if (!op.getReplyDigest().isEmpty() || op.getCommand().getIsSpawn()
                        || !stopped && (op.getCancellationRequested() || !limited.contains(id))) {
                    throw new IllegalArgumentException("Invalid queued operation");
                }
                if (!stopped && !state.getReconciliationReady()) pending.add(id);
            } else if (limited.contains(id) && op.getReplyDigest().isEmpty()) {
                reserved.add(id);
            }
        }
        return DispatchLimits.admit(groups, pending, reserved);
    }
}
