package com.relang.nodes;

import com.google.gson.Strictness;
import com.google.gson.JsonObject;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.protobuf.CodedInputStream;
import com.relang.RuntimeIdentity;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.parser.ReLangType;
import com.relang.proto.ResumableStateProtos.LocalValue;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static com.relang.nodes.RunnerSession.Fault;

/** ABI 3 accepts flat calls and one nested integer profile on open. Consume each field exactly once before accessing the store. */
final class RunnerJson {
    private static final int LIMIT = 16 * 1024 * 1024;
    private final Map<String, Object> fields = new HashMap<>();

    record Options(String source, String bindings, Path path, IntegerProfile profile) {}
    record Call(String op, String execution, long revision, String operation, String attempt, String key, Event event) {}

    private RunnerJson(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > LIMIT) throw invalid();
        try {
            var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
            if (text.charAt(0) == '\ufeff') throw invalid();
            try (var reader = new JsonReader(new StringReader(text.toString()))) {
                reader.setStrictness(Strictness.STRICT);
                reader.beginObject();
                while (reader.hasNext()) {
                    var name = reader.nextName();
                    if (fields.containsKey(name) || fields.size() >= 10) throw invalid();
                    Object value = switch (reader.peek()) {
                        case STRING -> {
                            var s = reader.nextString();
                            if (!StandardCharsets.UTF_8.newEncoder().canEncode(s)) throw invalid();
                            yield s;
                        }
                        case BOOLEAN -> reader.nextBoolean();
                        case BEGIN_OBJECT -> {
                            if (!name.equals("integerProfile")) throw invalid();
                            yield profile(reader);
                        }
                        case NUMBER -> {
                            if (!name.equals("abi")) throw invalid();
                            var number = reader.nextString();
                            if (!number.matches("0|[1-9][0-9]*")) throw invalid();
                            yield Integer.parseInt(number);
                        }
                        default -> throw invalid();
                    };
                    fields.put(name, value);
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
            }
        } catch (IOException | IllegalStateException | IllegalArgumentException malformed) {
            throw invalid();
        }
    }

    private static IntegerProfile profile(JsonReader reader) throws IOException {
        var object = new JsonObject();
        reader.beginObject();
        while (reader.hasNext()) {
            var name = reader.nextName();
            if (object.has(name)) throw invalid();
            switch (name) {
                case "accountingVersion" -> {
                    if (reader.peek() != JsonToken.NUMBER || !reader.nextString().equals("1")) {
                        throw new Fault(-3, "Unsupported accounting version");
                    }
                    object.addProperty(name, 1);
                }
                case "magnitudeBits", "numericInputBytes", "snapshotBytes" -> {
                    if (reader.peek() != JsonToken.STRING) throw invalid();
                    object.addProperty(name, reader.nextString());
                }
                default -> throw invalid();
            }
        }
        reader.endObject();
        if (object.size() != 4) throw invalid();
        return SnapshotCodec.profile(object);
    }

    private static Fault invalid() { return new Fault(-2, "Invalid managed runner input"); }

    private String text(String name) {
        if (fields.remove(name) instanceof String value && !value.isBlank()) return value;
        throw invalid();
    }

    private void end() {
        if (!fields.isEmpty()) throw invalid();
    }

    static Options options(byte[] bytes) throws IOException {
        var input = new RunnerJson(bytes);
        if (!(input.fields.remove("abi") instanceof Integer abi)) throw invalid();
        var semantics = input.text("semantics");
        var source = input.text("source");
        var bindings = input.text("bindings");
        var path = input.text("path");
        if (abi != 3 || !RuntimeIdentity.VERSION.equals(semantics)) {
            throw new Fault(-3, "Incompatible runner ABI or language semantics");
        }
        if (!(input.fields.remove("integerProfile") instanceof IntegerProfile profile)) throw invalid();
        input.end();
        try {
            var requested = Path.of(path).toAbsolutePath();
            var parent = requested.getParent();
            // The store normalizes paths. Reject missing or redirected parents before opening its lock.
            if (parent == null || !Files.isSameFile(parent, parent.normalize())) {
                throw new IOException("Ambiguous checkpoint directory");
            }
            return new Options(source, bindings, requested.normalize(), profile);
        } catch (IllegalArgumentException badPath) {
            throw invalid();
        }
    }

    static Call call(byte[] bytes, ValueTypeCheck types) {
        var input = new RunnerJson(bytes);
        var op = input.text("op");
        String execution = null, operation = null, attempt = null, key = null;
        long revision = 0;
        Event event = null;
        if (!op.equals("status") && !op.equals("start")) {
            execution = input.text("executionId");
            var number = input.text("revision");
            if (!number.matches("0|[1-9][0-9]*")) throw invalid();
            try {
                revision = Long.parseLong(number);
            } catch (NumberFormatException overflow) {
                throw invalid();
            }
            switch (op) {
                case "resume" -> { }
                case "cancel" -> event = new Cancel();
                case "poll" -> operation = input.text("operationId");
                case "success", "failure", "reconcile" -> {
                    operation = input.text("operationId");
                    attempt = input.text("attemptId");
                    key = input.text("commandKey");
                    var evidence = input.text("evidence");
                    if (op.equals("reconcile")) {
                        if (!Boolean.TRUE.equals(input.fields.remove("noEffect"))
                                || !Boolean.TRUE.equals(input.fields.remove("fenced"))) throw invalid();
                        event = new Invalidated(operation, attempt, evidence, true, true);
                    } else {
                        var value = op.equals("success") ? decode(input.text("value"), types)
                                : StateValueCodec.toProto(new ReLangFailure(input.text("message")));
                        event = new Confirmed(operation, attempt, value, evidence);
                    }
                }
                default -> throw invalid();
            }
        }
        input.end();
        return new Call(op, execution, revision, operation, attempt, key, event);
    }

    static String encode(Object value) {
        return Base64.getEncoder().encodeToString(StateValueCodec.toProto(value).toByteArray());
    }

    private static LocalValue decode(String text, ValueTypeCheck types) {
        try {
            var bytes = Base64.getDecoder().decode(text);
            if (!Base64.getEncoder().encodeToString(bytes).equals(text)) throw invalid();
            // Reserve room in the checkpoint for the awaitables map entry, handle and result.
            var input = CodedInputStream.newInstance(bytes);
            input.setRecursionLimit(CheckpointStore.VALUE_DEPTH);
            var value = LocalValue.parseFrom(input);
            if (!Arrays.equals(value.toByteArray(), bytes)) throw invalid();
            validate(ManagedTransition.decode(value), types);
            return value;
        } catch (IOException | IllegalArgumentException malformed) {
            throw invalid();
        }
    }

    static void checkJoins(ResumableState state, Confirmed reply) {
        int depth = CheckpointStore.joinDepths(state).getOrDefault(reply.operationId(), 0);
        if (!CheckpointStore.fitsJoin(reply.value(), depth)) throw invalid();
    }

    private static void validate(Object value, ValueTypeCheck types) {
        switch (value) {
            case null -> throw invalid();
            case ReLangFailure failure -> throw invalid();
            case ReLangRecord record -> {
                if (!types.accepts(new ReLangType.UserType(record.getTypeName()), record)) throw invalid();
                record.getFields().values().forEach(field -> validate(field, types));
            }
            case ReLangMap map -> map.entries().values().forEach(item -> validate(item, types));
            case ReLangList list -> list.elements().forEach(element -> validate(element, types));
            case ReLangProduct product -> {
                if (product.size() != 2) throw invalid();
                for (var field : product.getComponents()) validate(field, types);
            }
            default -> { } // The semantic decoder already rejects references, unset values and lossy tags.
        }
    }
}
