package com.relang.nodes;

/** One interpreter step. Raw guest values are captured before polyglot conversion. */
public final class DurableSession {
    private final AwaitableTable table;
    private final String bindings;
    private Object result;

    DurableSession(AwaitableTable table, String bindings) {
        this.table = table;
        this.bindings = bindings;
    }

    public String bindings() { return bindings; }
    public AwaitableTable table() { return table; }
    public void complete(Object result) { this.result = result; }
    Object result() { return result; }
}
