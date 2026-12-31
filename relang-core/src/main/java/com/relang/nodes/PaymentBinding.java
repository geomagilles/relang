package com.relang.nodes;

import java.util.Map;

/** Runtime contract for the versioned payments module. The linked source pins its nominal declarations. */
public final class PaymentBinding {
    public static final String VERSION = "payments-v1";
    private static final String FAMILY = "payments";
    public static final Policy DEFAULT = new Policy(1, 60_000);
    private static final ThreadLocal<Map<String, Policy>> POLICIES = new ThreadLocal<>();

    private PaymentBinding() {}

    public record Policy(int maxAttempts, long timeoutMillis) {}

    @FunctionalInterface
    public interface Work<T, E extends Exception> {
        T run() throws E;
    }

    /** Only new managed intents consult the current deployment settings. */
    public static <T, E extends Exception> T withPolicies(Map<String, Policy> policies, Work<T, E> work) throws E {
        var previous = POLICIES.get();
        var copy = Map.copyOf(policies);
        for (var key : copy.keySet()) {
            if (!key.equals(FAMILY) && !supports(key)) throw new IllegalArgumentException("Unknown payment policy");
        }
        POLICIES.set(copy);
        try {
            return work.run();
        } finally {
            if (previous == null) POLICIES.remove();
            else POLICIES.set(previous);
        }
    }

    public static final class InvalidPolicy extends RuntimeException {
        private final String action;
        private InvalidPolicy(String action) {
            super("InvalidPolicy for " + action);
            this.action = action;
        }
        public String action() { return action; }
    }

    public static boolean supports(String action) {
        return "payments.charge".equals(action) || "payments.transfer".equals(action);
    }

    static String family(String action, String fallback) {
        return supports(action) ? FAMILY : fallback;
    }

    private static String prefix(ReLangRecord record) {
        return record.getTypeName().startsWith("payments.") ? "payments." : "";
    }

    public static void checkArgument(String action, Object argument) {
        if (argument instanceof ReLangRecord record) {
            var fields = record.getFields();
            var prefix = prefix(record);
            if ("payments.charge".equals(action) && record.getTypeName().equals(prefix + "Order")
                    && fields.size() == 2 && fields.get("id") instanceof String
                    && WideInt.isInt(fields.get("total"))) return;
            if ("payments.transfer".equals(action) && record.getTypeName().equals(prefix + "Transfer")
                    && fields.size() == 3 && WideInt.isInt(fields.get("amount"))
                    && identifier(fields.get("sender"), prefix + "AccountId")
                    && (identifier(fields.get("recipient"), prefix + "AccountId")
                    || identifier(fields.get("recipient"), prefix + "PaymentId"))) return;
        }
        throw new IllegalArgumentException("Invalid payment argument");
    }

    private static boolean identifier(Object value, String type) {
        return value instanceof ReLangRecord record && record.getTypeName().equals(type)
                && record.getFields().size() == 1 && record.getFields().get("id") instanceof String;
    }

    /** A provider cannot enforce a runtime deadline by sending a completion. */
    public static void checkProviderVerdict(Object value) {
        if (value instanceof ReLangFailure failure && failure.getMessage().equals("ActionTimedOut")) {
            throw new IllegalArgumentException("Expected a runtime deadline verdict");
        }
    }

    public static void checkReply(String action, Object argument, Object value) {
        if (!supports(action)) throw new IllegalArgumentException("Unknown payment action");
        if (value instanceof ReLangFailure failure && failure.getMessage().startsWith("Action")
                && FAMILY.equals(failure.member("actionType")) && action.equals(failure.member("actionName"))) return;
        if (value instanceof ReLangRecord result) {
            // A compacted step retains the digest instead of the original argument.
            var prefix = argument == null ? prefix(result) : prefix((ReLangRecord) argument);
            if (identifier(result, prefix + "Receipt") || result.getTypeName().equals(prefix + "Declined")
                    && result.getFields().size() == 1 && result.getFields().get("reason") instanceof String) return;
        }
        throw new IllegalArgumentException("Invalid payment reply");
    }

    public static ReLangFailure failure(String execution, String operation, long time, String action, String reason) {
        return error(execution, operation, time, action, "ProviderUnavailable", reason);
    }

    public static ReLangFailure invalid(String execution, String operation, long time, String action) {
        return error(execution, operation, time, action, "InvalidRequest", "Invalid deadline");
    }

    private static ReLangFailure error(String execution, String operation, long time, String action,
                                       String variant, String reason) {
        return ReLangFailure.create("ActionFailed", execution, operation, time, Map.of(
                "actionType", FAMILY, "actionName", action,
                "actionError", new ReLangRecord(variant, Map.of("reason", reason))));
    }

    public static AwaitableHandle create(AwaitableTable table, String action, Object argument, ReLangDuration caller) {
        checkArgument(action, argument);
        var policies = POLICIES.get();
        var policy = policies == null ? DEFAULT : policies.getOrDefault(action, policies.getOrDefault(FAMILY, DEFAULT));
        var now = table.now();
        var timeout = policy.timeoutMillis();
        if (policy.maxAttempts() <= 0 || timeout <= 0 || now > Long.MAX_VALUE - timeout) {
            throw new InvalidPolicy(action);
        }
        var invalid = caller != null && (caller.toMillis() <= 0 || now > Long.MAX_VALUE - caller.toMillis());
        if (!invalid && caller != null) timeout = Math.min(timeout, caller.toMillis());
        var handle = table.payment(action, argument, now, timeout, policy.maxAttempts());
        if (invalid) handle.fail(invalid(table.executionId(), handle.getId(), now, action));
        return handle;
    }
}
