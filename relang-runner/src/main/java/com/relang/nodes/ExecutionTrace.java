package com.relang.nodes;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.nodes.CheckpointStore.Loaded;
import com.relang.nodes.CheckpointStore.Revision;
import com.relang.nodes.CheckpointStore.Ticket;

import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Best-effort projections only. Never serialize an event, command, provider key or guest value. */
record ExecutionTrace(Consumer<String> sink) {
    private static final Pattern UUID = Pattern.compile("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}");

    // The store also accepts producer tickets directly, without DurableWorker.deliver's prefix.
    private static String eventId(Ticket ticket) {
        var id = ticket.input().eventId();
        if (ticket.input().event() instanceof Start) {
            return id.equals("start") ? id : "sha256:" + ResumableState.computeSourceHash(id);
        }
        if (ticket.sourceId().equals("internal/" + id) && UUID.matcher(id).matches()) return id;
        return "sha256:" + ResumableState.computeSourceHash(id);
    }

    static String executionId(String id) {
        return UUID.matcher(id).matches() ? id : "sha256:" + ResumableState.computeSourceHash(id);
    }

    // Only linked action names are public. Dynamic request names can contain arbitrary guest data.
    static void actionPolicy(JsonObject item, String action, int maxAttempts) {
        if (!ActionBinding.supports(action)) return;
        item.addProperty("family", ActionBinding.family(action, "host"));
        item.addProperty("action", action);
        item.addProperty("binding", ActionBinding.version(action));
        item.addProperty("maxAttempts", maxAttempts);
        item.addProperty("delayMillis", 0);
        item.addProperty("repeat", maxAttempts > 1 ? "fencedNoEffect" : "never");
    }

    static void policyError(JsonObject line, JsonArray blockers) {
        for (var item : blockers) {
            var block = item.getAsJsonObject();
            if (block.get("reason").getAsString().equals("InvalidPolicy") && !block.get("deliveryId").isJsonNull()) {
                line.add("policyError", block.get("policy"));
            }
        }
    }

    private static JsonObject line(String phase, String id, long revision) {
        var line = new JsonObject();
        line.addProperty("phase", phase);
        line.addProperty("executionId", executionId(id));
        line.addProperty("revision", revision);
        return line;
    }

    void dispatch(Revision revision, String operation, String attempt, long timestamp) {
        if (sink == null) return;
        try {
            var line = line("dispatch", revision.executionId(), revision.version());
            line.addProperty("operationId", operation);
            line.addProperty("attemptId", attempt);
            line.addProperty("timestamp", timestamp);
            sink.accept(line.toString());
        } catch (RuntimeException ignored) {
            // Diagnostics must not swallow a provider exception or interrupt confirmation.
        }
    }

    void transition(String phase, Loaded saved, Ticket ticket, List<Issued> commands,
                    CheckpointStore.Observation observation) {
        if (sink == null) return;
        try {
            // A retained start has a journal but no checkpoint yet.
            var line = saved == null ? line(phase, ticket.input().executionId(), 0)
                    : line(phase, saved.revision().executionId(), saved.revision().version());
            if (ticket != null) addEvent(line, ticket, phase);
            var batch = new JsonArray();
            for (var issued : commands) {
                var item = new JsonObject();
                item.addProperty("commandIndex", issued.id().commandIndex());
                item.addProperty("kind", issued.command().getClass().getSimpleName());
                item.addProperty("operationId", issued.command().operationId());
                if (issued.command() instanceof RegisterTimer timer) {
                    item.addProperty("deadline", timer.deadline());
                } else if (issued.command() instanceof Spawn spawn && spawn.deadlineMillis() != null) {
                    item.addProperty("deadline", spawn.deadlineMillis());
                    item.addProperty("timeoutMillis", spawn.timeoutMillis());
                } else if (issued.command() instanceof Dispatch dispatch && dispatch.policy() instanceof Managed policy) {
                    item.addProperty("deadline", policy.deadline());
                    actionPolicy(item, dispatch.action(), policy.maxAttempts());
                }
                batch.add(item);
            }
            line.add("commands", batch);
            var blockers = new JsonArray();
            var waits = new JsonArray();
            var details = ManagedManifest.details(observation.blockers());
            if (saved == null) {
                line.addProperty("state", "Suspended");
                details.stream().map(ExecutionDescription.Blocker::reason).distinct().forEach(blockers::add);
            } else {
                var view = ExecutionDescription.from(saved.state(), saved.state().header().getCodeVersion(),
                        details, observation.verified());
                line.addProperty("state", view.state());
                view.blockers().forEach(blockers::add);
                view.waitIds().forEach(waits::add);
            }
            line.add("blockers", blockers);
            policyError(line, observation.blockers());
            line.add("waitIds", waits);
            sink.accept(line.toString());
        } catch (RuntimeException ignored) {
            // The input has already been handled. Never retry because of trace output.
        }
    }

    private static void addEvent(JsonObject line, Ticket ticket, String phase) {
        var input = ticket.input();
        line.addProperty("eventId", eventId(ticket));
        // A duplicate may arrive with a different timestamp. Only the original emission counts.
        if (!phase.equals("duplicate")) line.addProperty("timestamp", input.timestamp());
        line.addProperty("event", input.event().getClass().getSimpleName());
        var target = switch (input.event()) {
            case ChildReported e -> e.operationId();
            case Completion e -> e.operationId();
            case TimerFired e -> e.operationId();
            case SignalMatched e -> e.operationId();
            case Confirmed e -> e.operationId();
            case Withdrawn e -> e.operationId();
            case Invalidated e -> e.operationId();
            default -> null;
        };
        if (target != null) line.addProperty("operationId", target);
    }
}
