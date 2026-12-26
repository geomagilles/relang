package com.relang.nodes;

import com.oracle.truffle.api.frame.VirtualFrame;

import java.util.ArrayList;

/** Only the current input and position survive a suspended predicate. */
public final class ReLangTraversalNode extends ReLangNode {
    @Child private ReLangNode input;
    @Child private ReLangNode predicate;
    private final String method;
    private final int index;
    private final int item;

    public ReLangTraversalNode(ReLangNode input, ReLangNode predicate, String method, int index, int item) {
        this.input = input;
        this.predicate = predicate;
        this.method = method;
        this.index = index;
        this.item = item;
    }

    @Override public Object executeGeneric(VirtualFrame frame) {
        var list = ((ReLangList) input.executeGeneric(frame)).elements();
        int start = frame.getValue(index) instanceof Long saved ? saved.intValue() : 0;
        frame.setObject(index, null);
        for (int i = start; i < list.size(); i++) {
            var value = list.get(i);
            frame.setObject(item, value);
            try {
                boolean matches = evaluateAsBoolean(predicate.executeGeneric(frame));
                if (matches != method.equals("all")) return method.equals("find") ? value : matches;
            } catch (ReLangSuspendException suspended) {
                frame.setObject(index, (long) i);
                throw suspended;
            }
        }
        return method.equals("find") ? ReLangNone.SINGLETON : method.equals("all");
    }

    public static final class Literal extends ReLangNode {
        @Children private final ReLangNode[] items;
        public Literal(ReLangNode[] items) { this.items = items; }
        @Override public Object executeGeneric(VirtualFrame frame) {
            var values = new ArrayList<>();
            for (var item : items) values.add(item.executeGeneric(frame));
            return new ReLangList(values);
        }
    }
}
