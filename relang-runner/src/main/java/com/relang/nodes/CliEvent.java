package com.relang.nodes;

import com.google.gson.JsonParser;
import com.google.gson.stream.JsonToken;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.module.ModuleLaunch;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import com.relang.proto.ResumableStateProtos.LocalValue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Decode one managed input without consulting the store, a clock or an event ID generator. */
public final class CliEvent {
    private final String option;
    private final Map<String, String> fields = new HashMap<>();

    private CliEvent(String option) {
        this.option = option;
    }

    /** Parse before opening the store. A failure binds its action name from the verified request. */
    public sealed interface Input {
        String executionId();
        Envelope bind(CheckpointStore.Loaded saved);
    }

    private record Ready(Envelope envelope) implements Input {
        public String executionId() { return envelope.executionId(); }
        public Envelope bind(CheckpointStore.Loaded saved) { return envelope; }
    }

    private record ProviderFailure(String executionId, String eventId, long timestamp, String operationId,
                                   String attemptId, String receipt, String reason) implements Input {
        public Envelope bind(CheckpointStore.Loaded saved) {
            var handle = saved.state().getAwaitableTable().get(operationId);
            if (handle == null || handle.operation().kind() != Operation.Kind.REQUEST) {
                throw new IllegalArgumentException("Expected a request operationId in --event");
            }
            var action = handle.operation().name();
            var failure = ActionBinding.supports(action)
                    ? ActionBinding.failure(executionId, operationId, timestamp, action, reason)
                    : ReLangFailure.host(executionId, operationId, timestamp, action, reason);
            return new Envelope(executionId, eventId, timestamp,
                    new Confirmed(operationId, attemptId, StateValueCodec.toProto(
                            failure.withParent(saved.state().getAwaitableTable().parentId())), receipt));
        }
    }

    public static Input read(String argument, boolean start) throws IOException {
        var option = start ? "--input" : "--event";
        String json;
        try {
            json = argument.stripLeading().startsWith("{") ? argument : Files.readString(Path.of(argument));
        } catch (IOException | InvalidPathException unreadable) {
            throw new IOException("Cannot read " + option + " file");
        }
        var input = new CliEvent(option);
        input.readFields(json);
        var parsed = input.envelope(start);
        if (!input.fields.isEmpty()) throw new IOException("Unexpected field in " + option);
        return parsed;
    }

    private void readFields(String json) throws IOException {
        // Keep exact numeric tokens and nested duplicate names for ModuleLaunch's value decoder.
        try (var reader = JsonNumbers.reader(json)) {
            reader.beginObject();
            while (reader.hasNext()) {
                var name = reader.nextName();
                var value = JsonRecordDecoder.capture(reader, json).getJsonText();
                if (!StandardCharsets.UTF_8.newEncoder().canEncode(value) || fields.putIfAbsent(name, value) != null) {
                    throw new IllegalArgumentException();
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException();
        } catch (IOException | IllegalArgumentException | IllegalStateException malformed) {
            // JSON parser diagnostics may include the input path, private values or unknown field names.
            throw new IOException("Expected one JSON object with unique fields for " + option);
        }
    }

    private Input envelope(boolean start) throws IOException {
        var id = text("executionId");
        var eventId = text("eventId");
        var timestamp = millis("timestamp");
        var type = text("type");
        if (start != type.equals("Start")) throw invalid("type");
        if (type.equals("Confirmed") && fields.containsKey("reason")) {
            if (fields.containsKey("value")) throw new IOException("Expected either value or reason in --event");
            return new ProviderFailure(id, eventId, timestamp, text("operationId"), text("attemptId"),
                    text("receipt"), text("reason"));
        }
        Event event = switch (type) {
            case "Start" -> {
                var deferred = fields.containsKey("deferred") && flag("deferred");
                var blockers = fields.containsKey("blockers") ? blockers() : List.<String>of();
                if (!deferred && !blockers.isEmpty()) throw invalid("blockers");
                yield new Start(id, List.of(), blockers, deferred);
            }
            case "Resume" -> new Resume();
            case "Cancel" -> new Cancel();
            case "SetBlockers" -> new SetBlockers(blockers());
            case "TimerFired" -> new TimerFired(text("operationId"), millis("firedAt"));
            case "Completion" -> new Completion(text("operationId"), reply());
            case "SignalAccepted" -> new SignalAccepted(text("signalId"), text("signalType"), value());
            case "SignalMatched" -> new SignalMatched(text("operationId"), text("signalId"));
            case "Confirmed" -> new Confirmed(text("operationId"), text("attemptId"), reply(), text("receipt"));
            case "Invalidated" -> {
                if (!flag("noEffect")) throw invalid("noEffect");
                if (!flag("fenced")) throw invalid("fenced");
                yield new Invalidated(text("operationId"), text("attemptId"), text("evidence"), true, true);
            }
            // Tick and NoEffect belong to the step host. Only the sender can withdraw an unsent attempt.
            default -> throw invalid("type");
        };
        return new Ready(new Envelope(id, eventId, timestamp, event));
    }

    private IOException invalid(String field) {
        return new IOException("Missing or invalid " + field + " in " + option);
    }

    private String take(String field) throws IOException {
        var raw = fields.remove(field);
        if (raw == null) throw invalid(field);
        return raw;
    }

    private String text(String field) throws IOException {
        var raw = take(field);
        if (!raw.startsWith("\"")) throw invalid(field);
        var text = JsonParser.parseString(raw).getAsString();
        if (text.isBlank()) throw invalid(field);
        return text;
    }

    private long millis(String field) throws IOException {
        try {
            return Long.parseLong(take(field));
        } catch (NumberFormatException malformed) {
            throw invalid(field);
        }
    }

    private boolean flag(String field) throws IOException {
        return switch (take(field)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw invalid(field);
        };
    }

    private List<String> blockers() throws IOException {
        var raw = take("blockers");
        if (!raw.startsWith("[")) throw invalid("blockers");
        var blockers = new ArrayList<String>();
        for (var item : JsonParser.parseString(raw).getAsJsonArray()) {
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) throw invalid("blockers");
            var name = item.getAsString();
            if (!(name.equals("InvalidPolicy") || name.equals("ResourceLimit")) || blockers.contains(name)) {
                throw invalid("blockers");
            }
            blockers.add(name);
        }
        return blockers;
    }

    private LocalValue reply() throws IOException {
        // Keep the numeric token bound at ingress. Only the worker may charge a reply's
        // Int magnitude, after correlation and durable admission so it can retain the input.
        return value(IntegerLimits.current().toBuilder().setMagnitudeBits(Integer.MAX_VALUE).build());
    }

    private LocalValue value() throws IOException {
        return value(IntegerLimits.current());
    }

    private LocalValue value(IntegerProfile profile) throws IOException {
        var raw = take("value");
        try {
            return IntegerLimits.evaluate(profile, () ->
                    StateValueCodec.toProto(ModuleLaunch.arguments("[" + raw + "]").getFirst()));
        } catch (IntegerLimits.Breach breach) {
            throw new IOException("ResourceLimit: " + breach.diagnostic().getKind() + " at " + option + " value");
        } catch (RuntimeException malformed) {
            throw invalid("value");
        }
    }
}
