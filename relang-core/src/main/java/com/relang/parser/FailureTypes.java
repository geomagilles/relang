package com.relang.parser;

import java.util.List;
import java.util.Map;

import static com.relang.parser.ReLangType.*;

/** Runtime-owned nominal tags have readable fields but no guest constructor or JSON decoder. */
public final class FailureTypes {
    private FailureTypes() {}

    private static final ReLangType TEXT = StringType.INSTANCE;
    private static final ReLangType OPTIONAL_TEXT = new OptionalType(TEXT);
    private static final ReLangType OPTIONAL_BYTES = new OptionalType(BytesType.INSTANCE);
    private static final ReLangType TIME = TimestampType.INSTANCE;
    private static final ReLangType FAILURE = FailureType.INSTANCE;
    private static final ReLangType META = new UserType("FailureMeta");
    private static final Map<String, Map<String, ReLangType>> MEMBERS = Map.of(
            "FailureMeta", Map.of("id", TEXT, "sourceId", TEXT, "failedAt", TIME, "execution", new UserType("ExecutionRef")),
            "ExecutionRef", Map.of("executionId", TEXT, "functionName", OPTIONAL_TEXT, "parentExecutionId", OPTIONAL_TEXT),
            "CancellationReason", Map.of("code", TEXT),
            "CompensationError", Map.of("operationId", TEXT, "cause", FAILURE),
            "HostError", Map.of("reason", TEXT),
            "ProviderUnavailable", Map.of("reason", TEXT),
            "InvalidRequest", Map.of("reason", TEXT),
            "HttpStatus", Map.of("status", IntType.INSTANCE, "statusText", TEXT, "body", OPTIONAL_BYTES, "headers", JsonType.INSTANCE),
            "InvalidResponse", Map.of("message", TEXT, "partialData", OPTIONAL_BYTES),
            "DispatchError", Map.of("reason", TEXT));
    private static final Map<String, Map<String, ReLangType>> VARIANTS = Map.of(
            "ActionFailed", Map.of("meta", META, "actionType", TEXT, "actionName", OPTIONAL_TEXT,
                    "actionError", ReLangType.union(List.of(new UserType("HostError"), new UserType("DispatchError"),
                            new UserType("ProviderUnavailable"), new UserType("InvalidRequest"),
                            new UserType("HttpStatus"), new UserType("InvalidResponse")))),
            "ActionTimedOut", Map.of("meta", META, "actionType", TEXT, "actionName", OPTIONAL_TEXT,
                    "timeout", DurationType.INSTANCE),
            "ActionCanceled", Map.of("meta", META, "actionType", TEXT, "actionName", OPTIONAL_TEXT,
                    "canceledAt", TIME, "reason", new UserType("CancellationReason")),
            "FunctionFailed", Map.of("meta", META, "functionName", TEXT, "childExecutionId", TEXT, "cause", FAILURE),
            "FunctionTimedOut", Map.of("meta", META, "functionName", TEXT, "timeout", DurationType.INSTANCE),
            "FunctionCanceled", Map.of("meta", META, "functionName", TEXT, "canceledAt", TIME),
            "FunctionPanicked", Map.of("meta", META, "functionName", TEXT, "childExecutionId", TEXT, "panicId", TEXT),
            "AndFailed", Map.of("meta", META, "cause", FAILURE),
            "OrFailed", Map.of("meta", META, "causes", new ListType(FAILURE)),
            "CompensationFailed", Map.of("meta", META, "original", new OptionalType(FAILURE),
                    "failures", new ListType(new UserType("CompensationError"))));

    public static boolean isVariant(String name) { return VARIANTS.containsKey(name); }
    public static boolean isMember(String name) { return MEMBERS.containsKey(name); }

    public static boolean reserved(String name) {
        return name.equals("Failure") || isVariant(name) || isMember(name);
    }

    static List<UserType> variants() {
        return VARIANTS.keySet().stream().sorted().map(UserType::new).toList();
    }

    public static Map<String, ReLangType> fields(String name) {
        if (name.equals("Failure")) return Map.of("meta", META);
        return VARIANTS.getOrDefault(name, MEMBERS.getOrDefault(name, Map.of()));
    }
}
