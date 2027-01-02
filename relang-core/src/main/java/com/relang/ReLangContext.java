package com.relang;

import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.HeapIsolationException;
import com.oracle.truffle.api.interop.UnknownIdentifierException;
import com.oracle.truffle.api.interop.UnsupportedMessageException;
import com.oracle.truffle.api.nodes.Node;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.DurableSession;
import com.relang.nodes.GuestPanic;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ResumableState;
import com.relang.nodes.SuspendedResult;

/**
 * Per-context state for ReLang execution.
 * Manages the active execution and host bindings.
 */
public final class ReLangContext {

    private static final TruffleLanguage.ContextReference<ReLangContext> REF =
            TruffleLanguage.ContextReference.create(ReLang.class);
    private final TruffleLanguage.Env env;
    private AwaitableTable awaitableTable = new AwaitableTable();
    private DurableSession session;

    ReLangContext(TruffleLanguage.Env env) {
        this.env = env;
    }

    public static ReLangContext get(Node node) {
        return REF.get(node);
    }

    public TruffleLanguage.Env getEnv() {
        return env;
    }

    /**
     * Gets resumption state from polyglot bindings if available.
     * Host can set: context.getPolyglotBindings().putMember("resumeState", suspendedResult);
     */
    public ResumableState getResumptionState() {
        var result = binding("resumeState", SuspendedResult.class);
        return result == null ? null : result.state();
    }

    private <T> T binding(String name, Class<T> type) {
        try {
            var bindings = env.getPolyglotBindings();
            var interop = InteropLibrary.getFactory().getUncached();
            if (!interop.isMemberReadable(bindings, name)) return null;
            var value = interop.readMember(bindings, name);
            if (interop.isHostObject(value)) return type.cast(interop.asHostObject(value));
            throw new IllegalArgumentException("[RL3006] Invalid host binding " + name);
        } catch (SecurityException ignored) {
            return null;
        } catch (UnknownIdentifierException | UnsupportedMessageException | HeapIsolationException e) {
            throw new IllegalStateException("[RL3006] Unreadable host binding " + name, e);
        }
    }

    public AwaitableTable getAwaitableTable() {
        return awaitableTable;
    }

    public void begin(ResumableState state) {
        session = binding("durableSession", DurableSession.class);
        awaitableTable = state != null && state.getAwaitableTable() != null ? state.getAwaitableTable()
                : session == null ? new AwaitableTable() : session.table();
    }

    public String bindings() {
        return session == null ? ResumableState.DEFAULT_BINDINGS : session.bindings();
    }

    public void invalidPolicy(com.relang.nodes.PaymentBinding.InvalidPolicy policy) {
        if (session != null) session.invalidPolicy(policy);
    }

    public void breach(com.relang.nodes.IntegerLimits.Breach breach) {
        if (session != null) session.breach(breach);
    }

    public void panic(GuestPanic panic) {
        if (session != null) session.panic(panic);
    }

    public Object finish(Object result) {
        if (session != null) session.complete(result);
        else if (!(result instanceof ReLangFailure)) awaitableTable.commitDispatchLimits(null);
        return result;
    }
}
