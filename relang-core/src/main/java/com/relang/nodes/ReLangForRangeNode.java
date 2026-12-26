package com.relang.nodes;

import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.instrumentation.StandardTags;
import com.oracle.truffle.api.instrumentation.Tag;
import com.oracle.truffle.api.nodes.NodeInfo;

@NodeInfo(shortName = "for", description = "For loop over integer range")
public final class ReLangForRangeNode extends ReLangNode {

    @Child private ReLangNode startNode;
    @Child private ReLangNode endNode;
    @Child private ReLangNode bodyNode;
    private final int varSlot;
    private final boolean inclusive;
    private final int counterSlot;

    public ReLangForRangeNode(ReLangNode startNode, ReLangNode endNode, ReLangNode bodyNode, int varSlot, boolean inclusive) {
        this(startNode, endNode, bodyNode, varSlot, inclusive, -1);
    }

    public ReLangForRangeNode(ReLangNode startNode, ReLangNode endNode, ReLangNode bodyNode,
                              int varSlot, boolean inclusive, int counterSlot) {
        this.counterSlot = counterSlot;
        this.startNode = startNode;
        this.endNode = endNode;
        this.bodyNode = bodyNode;
        this.varSlot = varSlot;
        this.inclusive = inclusive;
    }

    @Override
    public boolean hasTag(Class<? extends Tag> tag) {
        return tag == StandardTags.StatementTag.class;
    }

    @Override
    public Object executeGeneric(VirtualFrame frame) {
        var startVal = startNode.executeGeneric(frame);
        var endVal = endNode.executeGeneric(frame);

        if (!(startVal instanceof Long start)) {
            throw new ReLangTypeError(this, RuntimeDiagnostics.rangeBoundMustBeInt("start", startVal));
        }
        if (!(endVal instanceof Long end)) {
            throw new ReLangTypeError(this, RuntimeDiagnostics.rangeBoundMustBeInt("end", endVal));
        }

        var saved = counterSlot < 0 ? null : frame.getValue(counterSlot);
        if (saved != null) frame.setObject(counterSlot, null);
        for (long i = saved instanceof Long current ? current : start; inclusive ? i <= end : i < end; i++) {
            if (saved == null) frame.setObject(varSlot, i);
            saved = null;
            try {
                bodyNode.executeGeneric(frame);
            } catch (ReLangSuspendException e) {
                if (counterSlot >= 0) frame.setObject(counterSlot, i);
                throw e;
            } catch (ReLangBreakException e) {
                break;
            } catch (ReLangContinueException e) {
                // continue to next iteration
            }
            if (i == Long.MAX_VALUE) break;
        }
        return UNIT;
    }
}
