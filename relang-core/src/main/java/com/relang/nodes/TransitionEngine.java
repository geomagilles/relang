package com.relang.nodes;

import com.relang.proto.ResumableStateProtos.LocalValue;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Shared transition rules for restored, private working state. Adapters validate the
 * event and its evidence first. A resolution synchronously settles the graph before
 * the engine selects exactly one continuation or parked-state projection.
 */
public final class TransitionEngine {
    private TransitionEngine() {}

    public enum Trigger { START, RESUME, RESOLUTION, DEFER }

    /** Return false for a replay of a committed value. Never overwrite an earlier outcome. */
    public static boolean resolve(AwaitableHandle handle, Object value) {
        if (!handle.isPending()) {
            if (Objects.equals(handle.getResult(), value)) return false;
            throw new IllegalArgumentException("Conflicting completion");
        }
        handle.resolve(value);
        return true;
    }

    /** An event can settle other handles without granting permission to run the guest. */
    public static <T> T advance(AwaitableTable table, String awaited, boolean closed, boolean hostBlocked,
                                Trigger trigger, Supplier<T> evaluate, Supplier<T> parked) {
        if (closed || hostBlocked || trigger == Trigger.DEFER || table.blocked()) return parked.get();
        if (awaited == null) {
            // A reply cannot start an execution without an awaited handle.
            if (trigger == Trigger.RESOLUTION) return parked.get();
        } else {
            var wait = table.get(awaited);
            if (wait == null) throw new IllegalArgumentException("Unknown awaited handle");
            if (wait.isPending()) return parked.get();
        }
        return evaluate.get();
    }

    /** A provider cannot enforce a runtime deadline by sending a completion. */
    public static void checkProviderVerdict(Object value) {
        if (value instanceof ReLangFailure failure && failure.getMessage().equals("ActionTimedOut")) {
            throw new IllegalArgumentException("Expected a runtime deadline verdict");
        }
    }

    /** Check provenance at the action boundary. Nested failures are portable return data. */
    public static void checkAction(Object value, String execution, String operation, String family, Object name) {
        if (value instanceof ReLangFailure failure) {
            failure.requireOrigin(execution, operation);
            if (!failure.getMessage().startsWith("Action") || !family.equals(failure.member("actionType"))
                    || !name.equals(failure.member("actionName"))) {
                throw new IllegalArgumentException("Failure does not describe the originating action");
            }
        }
    }

    public static void checkAction(Object value, String execution, String operation, String family, String name,
                                   Long timeoutMillis) {
        checkAction(value, execution, operation, family, name);
        if (value instanceof ReLangFailure failure && failure.getMessage().equals("ActionTimedOut")
                && !Objects.equals(timeoutMillis, ((ReLangDuration) failure.member("timeout")).toMillis())) {
            throw new IllegalArgumentException("Invalid timeout for action");
        }
    }

    /** A successful owner may leave external requests running. */
    public static boolean cancelExternal(boolean canceled, Object result) {
        return canceled || result instanceof ReLangFailure
                || result instanceof LocalValue value && value.hasFailure();
    }
}
