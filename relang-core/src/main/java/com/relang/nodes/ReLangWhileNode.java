package com.relang.nodes;

import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.instrumentation.StandardTags;
import com.oracle.truffle.api.instrumentation.Tag;
import com.oracle.truffle.api.nodes.LoopNode;
import com.oracle.truffle.api.nodes.NodeInfo;
import com.oracle.truffle.api.nodes.RepeatingNode;

@NodeInfo(shortName = "while", description = "The node implementing a while loop")
public final class ReLangWhileNode extends ReLangNode {

    @Child private LoopNode loopNode;

    public ReLangWhileNode(ReLangNode conditionNode, ReLangNode bodyNode) {
        this(conditionNode, bodyNode, -1);
    }

    public ReLangWhileNode(ReLangNode conditionNode, ReLangNode bodyNode, int bodySlot) {
        this.loopNode = Truffle.getRuntime().createLoopNode(new ReLangRepeatingNode(conditionNode, bodyNode, bodySlot));
    }

    @Override
    public boolean hasTag(Class<? extends Tag> tag) {
        return tag == StandardTags.StatementTag.class;
    }

    @Override
    public Object executeGeneric(VirtualFrame frame) {
        loopNode.execute(frame);
        return UNIT;
    }

    private static class ReLangRepeatingNode extends ReLangNode implements RepeatingNode {
        @Child private ReLangNode conditionNode;
        @Child private ReLangNode bodyNode;

        private final int bodySlot;

        ReLangRepeatingNode(ReLangNode conditionNode, ReLangNode bodyNode, int bodySlot) {
            this.bodySlot = bodySlot;
            this.conditionNode = conditionNode;
            this.bodyNode = bodyNode;
        }

        private boolean evaluateCondition(VirtualFrame frame) {
            var value = conditionNode.executeGeneric(frame);
            if (value instanceof Boolean condition) return condition;
            throw ReLangTypeError.at(getEncapsulatingSourceSection(), RuntimeDiagnostics.conditionMustBeBool(value));
        }

        @Override
        public boolean executeRepeating(VirtualFrame frame) {
            boolean resumingBody = bodySlot >= 0 && frame.getValue(bodySlot) != null;
            if (resumingBody) frame.setObject(bodySlot, null);
            if (resumingBody || evaluateCondition(frame)) {
                try {
                    bodyNode.executeGeneric(frame);
                } catch (ReLangSuspendException e) {
                    if (bodySlot >= 0) frame.setObject(bodySlot, true);
                    throw e;
                } catch (ReLangBreakException e) {
                    return false; // exit loop
                } catch (ReLangContinueException e) {
                    // skip rest of body, continue loop
                }
                return true;
            }
            return false;
        }

        @Override
        public Object executeGeneric(VirtualFrame frame) {
            throw new UnsupportedOperationException("Should not be called directly");
        }
    }
}
