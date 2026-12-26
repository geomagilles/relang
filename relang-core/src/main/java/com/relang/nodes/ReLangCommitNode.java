package com.relang.nodes;

import com.oracle.truffle.api.frame.VirtualFrame;
import com.relang.ReLangContext;

/** Return the committed value on re-entry, including a false status read or a newly created handle. */
public final class ReLangCommitNode extends ReLangNode {
    @Child private ReLangNode expression;
    private final int slot;

    public ReLangCommitNode(ReLangNode expression, int slot) {
        this.expression = expression;
        this.slot = slot;
    }

    @Override public Object executeGeneric(VirtualFrame frame) {
        var saved = frame.getValue(slot);
        if (saved != null) {
            frame.setObject(slot, null);
            return saved;
        }
        var result = expression.executeGeneric(frame);
        if (!ReLangContext.get(this).getAwaitableTable().managed()) return result;
        frame.setObject(slot, result);
        var pause = new ReLangSuspendException();
        pause.getState().automatic(true);
        throw pause;
    }
}
