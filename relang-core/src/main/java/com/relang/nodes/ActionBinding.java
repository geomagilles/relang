package com.relang.nodes;

/** Common selection for the linked bindings at dispatch, validation and recovery. */
public final class ActionBinding {
    private ActionBinding() {}

    public static boolean supports(String action) {
        return HttpBinding.supports(action) || PaymentBinding.supports(action);
    }

    public static boolean policyKey(String key) {
        return supports(key) || "payments".equals(key) || "http".equals(key);
    }

    public static String family(String action, String fallback) {
        return HttpBinding.supports(action) ? "http" : PaymentBinding.family(action, fallback);
    }

    public static String version(String action) {
        if (HttpBinding.supports(action)) return HttpBinding.VERSION;
        if (PaymentBinding.supports(action)) return PaymentBinding.VERSION;
        throw new IllegalArgumentException("Unknown binding");
    }

    public static String resultType(String action) {
        if (HttpBinding.supports(action)) return "HttpResponse";
        if (PaymentBinding.supports(action)) return "ChargeResult";
        throw new IllegalArgumentException("Unknown binding");
    }

    public static void checkArgument(String action, Object argument) {
        if (HttpBinding.supports(action) && argument instanceof String) return;
        PaymentBinding.checkArgument(action, argument);
    }

    public static boolean invalidUrl(String action, Object argument) {
        return HttpBinding.supports(action) && (!(argument instanceof String url) || !HttpBinding.validUrl(url));
    }

    public static void checkReply(String action, Object argument, Object value) {
        if (HttpBinding.supports(action)) HttpBinding.checkReply(value);
        else PaymentBinding.checkReply(action, argument, value);
    }

    public static ReLangFailure invalid(String execution, String id, long time, String action, Object argument) {
        return HttpBinding.supports(action)
                ? HttpBinding.invalid(execution, id, time, invalidUrl(action, argument) ? "Invalid URL" : "Invalid deadline")
                : PaymentBinding.invalid(execution, id, time, action);
    }

    public static ReLangFailure failure(String execution, String id, long time, String action, String reason) {
        return HttpBinding.supports(action) ? HttpBinding.failure(execution, id, time, reason)
                : PaymentBinding.failure(execution, id, time, action, reason);
    }

    public static AwaitableHandle create(AwaitableTable table, String action, Object argument, ReLangDuration caller) {
        checkArgument(action, argument);
        var policy = PaymentBinding.policy(action);
        var now = table.now();
        var timeout = policy.timeoutMillis();
        if (policy.maxAttempts() <= 0 || timeout <= 0 || now > Long.MAX_VALUE - timeout) {
            throw new PaymentBinding.InvalidPolicy(action);
        }
        var invalid = caller != null && (caller.toMillis() <= 0 || now > Long.MAX_VALUE - caller.toMillis());
        if (!invalid && caller != null) timeout = Math.min(timeout, caller.toMillis());
        var handle = table.boundAction(action, argument, now, timeout, policy.maxAttempts());
        if (invalid || invalidUrl(action, argument)) {
            handle.fail(invalid(table.executionId(), handle.getId(), now, action, argument).withParent(table.parentId()));
        }
        return handle;
    }
}
