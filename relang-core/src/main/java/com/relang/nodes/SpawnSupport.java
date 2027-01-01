package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.ChildReported;

import java.util.Map;

/** The top-level result determines the child lifecycle. Nested failures remain data. */
public final class SpawnSupport {
    private SpawnSupport() {}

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
        failure.requireOrigin(parentId, id);
        if (!switch (failure.getMessage()) {
            case "FunctionPanicked" -> id.equals(failure.member("childExecutionId"));
            case "FunctionFailed" -> {
                checkReportedOrigins(parentId, id, failure.member("cause"));
                yield id.equals(failure.member("childExecutionId"));
            }
            case "FunctionCanceled" -> true;
            default -> false;
        } || !function.equals(failure.member("functionName"))) {
            throw new IllegalArgumentException("Invalid child failure");
        }
    }
}
