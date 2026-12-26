package com.relang.nodes;

import com.oracle.truffle.api.dsl.Fallback;
import com.oracle.truffle.api.dsl.NodeChild;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.nodes.NodeInfo;

@NodeInfo(shortName = "-")
@NodeChild(value = "left", type = ReLangNode.class)
@NodeChild(value = "right", type = ReLangNode.class)
public abstract class SubNode extends ReLangNode {

    @Specialization
    protected long sub(long left, long right) {
        return left - right;
    }

    @Specialization
    protected double sub(long left, double right) {
        return left - right;
    }

    @Specialization
    protected double sub(double left, long right) {
        return left - right;
    }

    @Specialization
    protected double sub(double left, double right) {
        return left - right;
    }

    @Fallback
    protected Object invalidOperands(Object left, Object right) {
        throw new ReLangTypeError(this, RuntimeDiagnostics.invalidBinaryOperands("-", left, right));
    }
}
