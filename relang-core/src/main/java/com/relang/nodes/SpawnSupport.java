package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.ChildReported;

import java.util.Map;

/** The top-level result determines the child lifecycle. Nested failures remain data. */
public final class SpawnSupport {
    private SpawnSupport() {}

    public static Object outcome(String parentId, String function, long now, ChildReported report) {
        var id = report.operationId();
        if (report.canceledAt() != null) {
            return ReLangFailure.create("FunctionCanceled", parentId, id, now, Map.of(
                    "functionName", function, "canceledAt", new ReLangTimestamp(report.canceledAt())));
        }
        if (report.panicId() != null) {
            return ReLangFailure.create("FunctionPanicked", parentId, id, now, Map.of(
                    "functionName", function, "childExecutionId", id, "panicId", report.panicId()));
        }
        var result = ManagedTransition.decode(report.value());
        if (result instanceof ReLangFailure failure) {
            return ReLangFailure.create("FunctionFailed", parentId, id, now, Map.of(
                    "functionName", function, "childExecutionId", id, "cause", failure));
        }
        return result;
    }

    public static void checkFailure(String parentId, String id, String function, ReLangFailure failure) {
        failure.requireOrigin(parentId, id);
        if (!switch (failure.getMessage()) {
            case "FunctionPanicked", "FunctionFailed" -> id.equals(failure.member("childExecutionId"));
            case "FunctionCanceled" -> true;
            default -> false;
        } || !function.equals(failure.member("functionName"))) {
            throw new IllegalArgumentException("Invalid child failure");
        }
    }
}
