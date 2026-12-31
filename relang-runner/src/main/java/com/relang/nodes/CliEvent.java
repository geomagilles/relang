package com.relang.nodes;

import com.google.gson.JsonParser;
import com.google.gson.stream.JsonToken;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.module.ModuleLaunch;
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

    public static Envelope read(String argument, boolean start) throws IOException {
        var option = start ? "--input" : "--event";
        String json;
        try {
            json = argument.stripLeading().startsWith("{") ? argument : Files.readString(Path.of(argument));
        } catch (IOException | InvalidPathException unreadable) {
            throw new IOException("Cannot read " + option + " file");
        }
        var input = new CliEvent(option);
        input.readFields(json);
        return input.envelope(start);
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

    private Envelope envelope(boolean start) throws IOException {
        var id = text("executionId");
        var eventId = text("eventId");
        var timestamp = millis("timestamp");
        var type = text("type");
        if (start != type.equals("Start")) throw invalid("type");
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
            case "Completion" -> new Completion(text("operationId"), value());
            case "SignalAccepted" -> new SignalAccepted(text("signalId"), text("signalType"), value());
            case "SignalMatched" -> new SignalMatched(text("operationId"), text("signalId"));
            case "Confirmed" -> new Confirmed(text("operationId"), text("attemptId"), value(), text("receipt"));
            case "Invalidated" -> {
                if (!flag("noEffect")) throw invalid("noEffect");
                if (!flag("fenced")) throw invalid("fenced");
                yield new Invalidated(text("operationId"), text("attemptId"), text("evidence"), true, true);
            }
            // Tick and NoEffect belong to the step host. Only the sender can withdraw an unsent attempt.
            default -> throw invalid("type");
        };
        if (!fields.isEmpty()) throw new IOException("Unexpected field in " + option);
        return new Envelope(id, eventId, timestamp, event);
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

    private LocalValue value() throws IOException {
        var raw = take("value");
        try {
            return StateValueCodec.toProto(ModuleLaunch.arguments("[" + raw + "]").getFirst());
        } catch (RuntimeException malformed) {
            throw invalid("value");
        }
    }
}
