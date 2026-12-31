package com.relang.nodes;

/** One interpreter step. Raw guest values are captured before polyglot conversion. */
public final class DurableSession {
    private final AwaitableTable table;
    private final String bindings;
    private Object result;
    private GuestPanic panic;
    private PaymentBinding.InvalidPolicy invalidPolicy;
    private IntegerLimits.Breach breach;

    DurableSession(AwaitableTable table, String bindings) {
        this.table = table;
        this.bindings = bindings;
    }

    public String bindings() { return bindings; }
    public AwaitableTable table() { return table; }
    public void complete(Object result) { this.result = result; }
    Object result() { return result; }
    public void invalidPolicy(PaymentBinding.InvalidPolicy policy) { invalidPolicy = policy; }
    PaymentBinding.InvalidPolicy invalidPolicy() { return invalidPolicy; }
    public void breach(IntegerLimits.Breach breach) { this.breach = breach; }
    IntegerLimits.Breach breach() { return breach; }
    public void panic(GuestPanic panic) { this.panic = panic; }
    GuestPanic panic() { return panic; }
}
