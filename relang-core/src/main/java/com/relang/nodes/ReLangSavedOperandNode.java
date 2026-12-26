package com.relang.nodes;

import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.ControlFlowException;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.source.SourceSection;

/** Preserve an earlier operand while a later sibling, callee or await is suspended. */
public final class ReLangSavedOperandNode extends ReLangNode {
    @Child private ReLangNode operand;
    private final int slot;

    public ReLangSavedOperandNode(ReLangNode operand, int slot) {
        this.operand = operand;
        this.slot = slot;
    }

    @Override
    public Object executeGeneric(VirtualFrame frame) {
        var saved = frame.getValue(slot);
        if (saved != null) return saved;
        var result = operand.executeGeneric(frame);
        frame.setObject(slot, result);
        return result;
    }

    /** Successful evaluation and loop control both end the lifetime of the saved operands. */
    public static final class Scope extends ReLangNode {
        @Child private ReLangNode operation;
        private final int[] slots;

        public Scope(ReLangNode operation, int[] slots) {
            this.operation = operation;
            this.slots = slots;
        }

        @Override
        public void assignSourceSection(SourceSection section) {
            super.assignSourceSection(section);
            operation.assignSourceSection(section);
        }

        @Override
        public Object executeGeneric(VirtualFrame frame) {
            try {
                var value = operation.executeGeneric(frame);
                clear(frame);
                return value;
            } catch (ControlFlowException control) {
                if (!(control instanceof ReLangSuspendException)) clear(frame);
                throw control;
            }
        }

        @ExplodeLoop
        private void clear(VirtualFrame frame) {
            for (int slot : slots) frame.setObject(slot, null);
        }
    }
}
