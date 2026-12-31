package com.relang.conformance;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.LinkedHashMap;
import java.util.Map;

/** Deterministic host for managed CLI fixtures. Each call delivers just one deadline. */
public final class CliEvents {
    public static final String EXECUTION = "155e78e8-f298-499c-bc58-522c55ad11dd";
    public static final String START = envelope(EXECUTION, "start", 1000, "Start").toString();
    public static final String RESUME = envelope(EXECUTION, "resume", 2000, "Resume").toString();

    private final Map<String, Long> deadlines = new LinkedHashMap<>();

    public static JsonObject envelope(String execution, String event, long timestamp, String type) {
        var result = new JsonObject();
        result.addProperty("executionId", execution);
        result.addProperty("eventId", event);
        result.addProperty("timestamp", timestamp);
        result.addProperty("type", type);
        return result;
    }

    public static String fire(String operation, long time, String event) {
        var result = envelope(EXECUTION, event, time, "TimerFired");
        result.addProperty("operationId", operation);
        result.addProperty("firedAt", time);
        return result.toString();
    }

    public String nextFiring(String stderr) {
        var lines = stderr.lines().filter(line -> line.startsWith("{")).toList();
        if (lines.size() != 1) throw new AssertionError("Expected one trace record: " + stderr);
        var trace = JsonParser.parseString(lines.getFirst()).getAsJsonObject();
        if (!trace.get("phase").getAsString().equals("commit")) throw new AssertionError(stderr);
        for (var item : trace.getAsJsonArray("commands")) {
            var command = item.getAsJsonObject();
            var operation = command.get("operationId").getAsString();
            switch (command.get("kind").getAsString()) {
                case "RegisterTimer", "Dispatch" -> deadlines.put(operation, command.get("deadline").getAsLong());
                case "Release" -> deadlines.remove(operation);
            }
        }
        // Keep registration order on ties. The fixtures intentionally let unanswered requests expire.
        var next = deadlines.entrySet().stream().min(Map.Entry.comparingByValue())
                .orElseThrow(() -> new AssertionError("No outstanding deadline: " + stderr));
        long time = Math.max(trace.get("timestamp").getAsLong(), next.getValue());
        var id = next.getKey();
        deadlines.remove(id);
        return fire(id, time, "fire-" + trace.get("revision").getAsLong());
    }
}
