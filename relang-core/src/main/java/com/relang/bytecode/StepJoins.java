package com.relang.bytecode;

import com.relang.nodes.AwaitableTable;
import com.relang.nodes.Operation;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangList;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.AwaitableHandleProto;
import com.relang.proto.ResumableStateProtos.OperationProto;
import com.relang.proto.StepProtos.StepJoin;
import com.relang.proto.StepProtos.StepOperation;
import com.relang.proto.StepProtos.StepState;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Compact join decisions outlive the last alias. Children share the primitive operation sequence. */
final class StepJoins {
    private StepJoins() {}

    static void capture(StepState.Builder state, AwaitableTable table) {
        state.setResolutionCount(table.resolutionCount());
        var positions = new HashMap<String, Integer>();
        for (int i = 0; i < state.getJoinsCount(); i++) positions.put(state.getJoins(i).getId(), i);
        for (var handle : table.getAll().values()) {
            var op = handle.operation();
            if (op.kind() != Operation.Kind.AND && op.kind() != Operation.Kind.OR) continue;
            var index = positions.get(handle.getId());
            if (index != null && state.getJoins(index).getResolutionOrder() != 0) continue;
            var join = StepJoin.newBuilder().setId(handle.getId()).setOrdinal(handle.sequence() - 1)
                    .setCreatedAt(handle.getCreatedAt()).addAllChildren(op.children())
                    .setResolutionOrder(handle.resolutionOrder()).setWinner(op.winner()).setRace(op.kind() == Operation.Kind.OR);
            if (handle.isFailed()) join.setFailureDigest(StepProgram.replyDigest(StateValueCodec.toProto(handle.getResult())));
            if (index == null) state.addJoins(join);
            else state.setJoins(index, join);
        }
    }

    // A settled join already has its product. A closed owner will never form
    // another product. For pending joins, propagate the deepest use of each
    // operand backwards through the creation-ordered graph, including aliases.
    static Map<String, Integer> pendingDepths(StepState state) {
        if (!state.hasCheckpoint()) return Map.of();
        var depths = new HashMap<String, Integer>();
        // A later suspension may retain the collected list as a frame local.
        // Reserve one list wrapper and one LocalValue per path, even for
        // repeated aliases. Nested pending joins inherit the same reservation.
        for (var frame : state.getCheckpoint().getFramesList()) {
            var positions = frame.getLocalsMap().get(BytecodePlan.POSITIONS);
            if (positions == null) continue;
            for (var item : positions.getListValue().getElementsList()) {
                if (item.hasAwaitableRef()) depths.put(item.getAwaitableRef(), 2);
            }
        }
        for (int j = state.getJoinsCount() - 1; j >= 0; j--) {
            var join = state.getJoins(j);
            if (join.getResolutionOrder() != 0) continue;
            int inherited = depths.getOrDefault(join.getId(), 0);
            for (int i = 0; i < join.getChildrenCount(); i++) {
                // In ((a & b) & c), a and b each use two pairs of wrappers.
                int pairs = join.getRace() ? 0 : join.getChildrenCount() - Math.max(1, i);
                int extra = inherited + 2 * pairs;
                if (extra > 2 * StepProgram.MAX_JOIN_PAIRS) {
                    throw new StepException(StepException.Kind.TOO_LARGE, "Pending join exceeds protobuf nesting limit");
                }
                depths.merge(join.getChildren(i), extra, Math::max);
            }
        }
        return depths;
    }

    private record Child(long ordinal, long order, boolean failed) {}

    static Map<String, StepJoin> validate(StepState state, Map<String, StepOperation> operations, Set<Long> orders) {
        var joins = new HashMap<String, StepJoin>();
        if (state.getJoinsCount() == 0) return joins;
        var children = new HashMap<String, Child>();
        operations.forEach((id, op) -> children.put(id, new Child(op.getOrdinal(), op.getResolutionOrder(), op.getFailed())));
        for (var timer : state.getTimersList()) {
            children.put(timer.getCommand().getOperationId(),
                    new Child(timer.getOrdinal(), timer.getResolutionOrder(), timer.hasCanceledAt()));
        }
        for (var receive : state.getReceivesList()) {
            children.put(receive.getOperationId(),
                    new Child(receive.getOrdinal(), receive.getResolutionOrder(), receive.hasCanceledAt()));
        }
        var live = state.getCheckpoint().getAwaitablesMap();
        long previous = -1;
        for (var join : state.getJoinsList()) {
            var id = join.getId();
            var ordinal = join.getOrdinal();
            var order = join.getResolutionOrder();
            if (ordinal <= previous || ordinal >= state.getNextOperation() || children.containsKey(id)
                    || !id.equals(AwaitableTable.stepOperationId(state.getExecutionId(), ordinal))
                    || !join.getUnknownFields().asMap().isEmpty() || join.getChildrenCount() < 2
                    || order < 0 || order > state.getResolutionCount()) {
                throw new IllegalArgumentException("Invalid join identity or order");
            }
            previous = ordinal;
            String winner = "";
            long decisive = Long.MAX_VALUE;
            long latest = 0;
            boolean pending = false;
            for (var edge : join.getChildrenList()) {
                var child = children.get(edge);
                if (child == null || child.ordinal() >= ordinal) throw new IllegalArgumentException("Invalid join edge");
                pending |= child.order() == 0;
                latest = Math.max(latest, child.order());
                // Iteration in source order keeps the first edge on a tie.
                boolean decides = join.getRace() ? !child.failed() : child.failed();
                if (child.order() != 0 && decides && child.order() < decisive) {
                    decisive = child.order();
                    winner = edge;
                }
            }
            // The owner never re-enters a closed graph to settle an outstanding join.
            if (order == 0) {
                if (!join.getWinner().isEmpty() || !join.getFailureDigest().isEmpty()
                        || state.hasCheckpoint() && (!pending || !winner.isEmpty() || !live.containsKey(id))) {
                    throw new IllegalArgumentException("Invalid pending join");
                }
            } else {
                boolean failed = join.getRace() ? winner.isEmpty() : !winner.isEmpty();
                long trigger = winner.isEmpty() ? latest : decisive;
                // A success propagated from a child shares its order. A failure
                // or a new composite of settled operands gets a fresh position.
                boolean shared = !failed && order == trigger;
                if (!winner.equals(join.getWinner()) || winner.isEmpty() && pending
                        || order < trigger || join.getFailureDigest().size() != (failed ? 32 : 0)
                        || !shared && !orders.add(order)) {
                    throw new IllegalArgumentException("Invalid composite decision");
                }
            }
            if (live.containsKey(id)) validateLive(join, live);
            children.put(id, new Child(ordinal, order, !join.getFailureDigest().isEmpty()));
            joins.put(id, join);
        }
        return joins;
    }

    static void validateFailure(StepJoin join, ReLangFailure failure) {
        if (join.getRace()) {
            if (!failure.getMessage().equals("OrFailed")) throw new IllegalArgumentException("Expected race failure");
            var causes = ((ReLangList) failure.member("causes")).elements();
            if (causes.size() != join.getChildrenCount()) throw new IllegalArgumentException("Missing race causes");
            for (int i = 0; i < causes.size(); i++) {
                if (!join.getChildren(i).equals(((ReLangFailure) causes.get(i)).sourceId())) {
                    throw new IllegalArgumentException("Invalid race cause order");
                }
            }
        } else if (!failure.getMessage().equals("AndFailed")
                || !join.getWinner().equals(((ReLangFailure) failure.member("cause")).sourceId())) {
            throw new IllegalArgumentException("Invalid join cause");
        }
        if (!join.getFailureDigest().equals(StepProgram.replyDigest(StateValueCodec.toProto(failure)))) {
            throw new IllegalArgumentException("Unconfirmed composite failure");
        }
    }

    private static void validateLive(StepJoin join, Map<String, AwaitableHandleProto> live) {
        var handle = live.get(join.getId());
        var expected = OperationProto.newBuilder().setKind(join.getRace() ? "OR" : "AND").addAllChildren(join.getChildrenList())
                .setWinner(join.getWinner()).build();
        if (!expected.equals(handle.getOperation()) || handle.getSequence() != join.getOrdinal() + 1
                || handle.getCreatedAt() != join.getCreatedAt() || handle.getCancellationRequested()
                || !handle.getCancellationReason().isEmpty() || handle.getResolutionOrder() != join.getResolutionOrder()
                || handle.getStatus().equals("FAILED") != !join.getFailureDigest().isEmpty()
                || !live.keySet().containsAll(join.getChildrenList())) {
            throw new IllegalArgumentException("Join does not match live handle");
        }
        if (!handle.getStatus().equals("RESOLVED")) return;
        if (join.getRace()) {
            if (!handle.getResult().equals(live.get(join.getWinner()).getResult())) {
                throw new IllegalArgumentException("Race result does not match winner");
            }
            return;
        }
        // Walk the left fold backwards. Never construct a potentially exponential
        // product from untrusted graph edges to compare with the stored value.
        var value = handle.getResult();
        for (int i = join.getChildrenCount() - 1; i > 0; i--) {
            var pair = value.getProductValue();
            if (pair.getComponentsCount() != 2 || !pair.getComponents(1).equals(live.get(join.getChildren(i)).getResult())) {
                throw new IllegalArgumentException("Invalid join product");
            }
            value = pair.getComponents(0);
        }
        if (!value.equals(live.get(join.getChildren(0)).getResult())) {
            throw new IllegalArgumentException("Invalid join product");
        }
    }
}
