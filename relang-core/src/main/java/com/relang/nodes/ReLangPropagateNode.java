package com.relang.nodes;

import com.oracle.truffle.api.frame.VirtualFrame;
import com.relang.ReLangContext;

import java.util.Map;

public final class ReLangPropagateNode extends ReLangNode {
    @Child private ReLangNode value;
    private final boolean preserveNone;

    public ReLangPropagateNode(ReLangNode value, boolean preserveNone) {
        this.value = value;
        this.preserveNone = preserveNone;
    }

    public static Object unwrap(Object value, AwaitableTable table, boolean preserveNone) {
        if (value instanceof ReLangNone && !preserveNone) {
            return ReLangFailure.create("ValueFailed", table.executionId(), null, table.now(),
                    Map.of("operation", "unwrap"), table.newId());
        }
        return value;
    }

    @Override public Object executeGeneric(VirtualFrame frame) {
        var result = unwrap(value.executeGeneric(frame), ReLangContext.get(this).getAwaitableTable(), preserveNone);
        if (result instanceof ReLangFailure) throw new ReLangReturnException(result);
        return result;
    }
}
