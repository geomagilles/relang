package com.relang.nodes;

import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.RootNode;
import com.relang.ReLang;
import com.relang.ReLangContext;

public final class ReLangDurableBuiltin extends RootNode {
    private final String name;

    public ReLangDurableBuiltin(ReLang language, String name) {
        super(language);
        this.name = name;
    }

    @Override public Object execute(VirtualFrame frame) {
        var table = ReLangContext.get(this).getAwaitableTable();
        return invoke(table, name, frame.getArguments(), 0);
    }

    public static Object invoke(AwaitableTable table, String name, Object[] args, int offset) {
        return switch (name) {
            case "timer" -> table.timer(args[offset]);
            case "request" -> table.request((String) args[offset], args[offset + 1], (long) args[offset + 2],
                    (ReLangDuration) args[offset + 3]);
            case "<receive>" -> table.receive((String) args[offset]);
            default -> throw new IllegalArgumentException("Unknown durable operation " + name);
        };
    }
}
