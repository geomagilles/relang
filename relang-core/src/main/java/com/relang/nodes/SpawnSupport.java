package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.ChildReported;

import java.util.Map;

/** The top-level result determines the child lifecycle. Nested failures remain data. */
public final class SpawnSupport {
    private static final ThreadLocal<Map<String, Long>> DEADLINES = new ThreadLocal<>();

    private SpawnSupport() {}

    /** Deployment settings apply only when the parent creates an intent. */
    public static <T, E extends Exception> T withDeadlines(Map<String, Long> deadlines,
                                                           PaymentBinding.Work<T, E> work) throws E {
        var previous = DEADLINES.get();
        var copy = Map.copyOf(deadlines);
        if (copy.keySet().stream().anyMatch(String::isBlank)) throw new IllegalArgumentException("Missing spawn target");
        DEADLINES.set(copy);
        try {
            return work.run();
        } finally {
            if (previous == null) DEADLINES.remove();
            else DEADLINES.set(previous);
        }
    }

    public static Long timeout(String function, boolean safe, long now) {
        var settings = DEADLINES.get();
        var timeout = settings == null ? null : settings.get(function);
        if (timeout != null && (!safe || timeout <= 0 || now > Long.MAX_VALUE - timeout)) {
            throw new PaymentBinding.InvalidPolicy("spawn:" + function);
        }
        return timeout;
    }

    public static ReLangFailure timeoutFailure(String execution, String parentId, String id, String function,
                                                long time, long timeoutMillis) {
        return ReLangFailure.create("FunctionTimedOut", execution, parentId, id, time,
                Map.of("functionName", function, "timeout", new ReLangDuration(timeoutMillis)));
    }

    public static Object outcome(String executionId, String parentId, String function, long now, ChildReported report) {
        var id = report.operationId();
        if (report.canceledAt() != null) {
            return ReLangFailure.create("FunctionCanceled", executionId, parentId, id, now, Map.of(
                    "functionName", function, "canceledAt", new ReLangTimestamp(report.canceledAt())));
        }
        if (report.panicId() != null) {
            return ReLangFailure.create("FunctionPanicked", executionId, parentId, id, now, Map.of(
                    "functionName", function, "childExecutionId", id, "panicId", report.panicId()));
        }
        var result = ManagedTransition.decode(report.value());
        checkReportedOrigins(executionId, id, result);
        if (result instanceof ReLangFailure failure) {
            return ReLangFailure.create("FunctionFailed", executionId, parentId, id, now, Map.of(
                    "functionName", function, "childExecutionId", id, "cause", failure));
        }
        return result;
    }

    private static void checkReportedOrigins(String executionId, String id, Object result) {
        ReLangFailure.forEach(result, cause -> {
            if (id.equals(cause.executionId())) cause.requireParent(executionId);
        });
    }

    public static void checkFailure(String parentId, String id, String function, ReLangFailure failure) {
        checkFailure(parentId, id, function, failure, null);
    }

    public static void checkFailure(String parentId, String id, String function, ReLangFailure failure, Long timeoutMillis) {
        failure.requireOrigin(parentId, id);
        if (!switch (failure.getMessage()) {
            case "FunctionPanicked" -> id.equals(failure.member("childExecutionId"));
            case "FunctionFailed" -> {
                checkReportedOrigins(parentId, id, failure.member("cause"));
                yield id.equals(failure.member("childExecutionId"));
            }
            case "FunctionCanceled" -> true;
            case "FunctionTimedOut" -> timeoutMillis != null
                    && ((ReLangDuration) failure.member("timeout")).toMillis() == timeoutMillis;
            default -> false;
        } || !function.equals(failure.member("functionName"))) {
            throw new IllegalArgumentException("Invalid child failure");
        }
    }
}
