package com.relang.nodes;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.protobuf.ByteString;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.ProductValue;
import com.relang.proto.ResumableStateProtos.RecordField;
import com.relang.proto.ResumableStateProtos.RecordValue;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;

/**
 * Converts runtime values to and from their JSON and Protocol Buffer forms.
 * Shared by frame locals and awaitable results, so both support the same types.
 * <p>
 * Awaitables are written as references to the {@link AwaitableTable}, at any depth.
 * In JSON, values without a direct JSON equivalent are objects tagged with {@code __type}.
 */
public final class StateValueCodec {

    private static final String TYPE = "__type";
    private static final String VALUE = "value";

    private StateValueCodec() {}

    /**
     * Returns the first value that cannot be saved, searching inside records and products,
     * or null if the whole value can be saved.
     */
    static Object findUnsupported(Object value) {
        return switch (value) {
            case null -> null;
            case Long ignored -> null;
            case Boolean ignored -> null;
            case Double ignored -> null;
            case String ignored -> null;
            case ReLangNone ignored -> null;
            case ReLangUnit ignored -> null;
            case AwaitableHandle ignored -> null;
            case ReLangBytes ignored -> null;
            case ReLangDuration ignored -> null;
            case ReLangTimestamp ignored -> null;
            case ReLangJson ignored -> null;
            case ReLangFailure ignored -> null;
            case ReLangProduct product -> findUnsupportedIn(product.getComponents());
            case ReLangRecord record -> findUnsupportedIn(record.getFields().values().toArray());
            default -> value;
        };
    }

    private static Object findUnsupportedIn(Object[] values) {
        for (var value : values) {
            var unsupported = findUnsupported(value);
            if (unsupported != null) {
                return unsupported;
            }
        }
        return null;
    }

    // ----- JSON -----

    static JsonElement toJson(Object value) {
        return switch (value) {
            case null -> JsonNull.INSTANCE;
            case Long l -> new JsonPrimitive(l);
            case Boolean b -> new JsonPrimitive(b);
            // JSON has no literal for NaN and infinities
            case Double d when !Double.isFinite(d) -> tagged("float", new JsonPrimitive(d.toString()));
            case Double d -> new JsonPrimitive(d);
            case String s -> tagged("string", new JsonPrimitive(s));
            case ReLangNone ignored -> tagged("none");
            case ReLangUnit ignored -> tagged("unit");
            case AwaitableHandle handle -> {
                var obj = tagged("awaitable");
                obj.addProperty("id", handle.getId());
                yield obj;
            }
            case ReLangBytes bytes ->
                    tagged("bytes", new JsonPrimitive(Base64.getEncoder().encodeToString(bytes.getData())));
            case ReLangDuration duration -> tagged("duration", new JsonPrimitive(duration.toMillis()));
            case ReLangTimestamp timestamp -> tagged("timestamp", new JsonPrimitive(timestamp.toEpochMillis()));
            case ReLangJson json -> tagged("json", new JsonPrimitive(json.getJsonText()));
            case ReLangFailure failure -> tagged("failure", new JsonPrimitive(failure.getMessage()));
            case ReLangProduct product -> {
                var components = new JsonArray();
                for (var component : product.getComponents()) {
                    components.add(toJson(component));
                }
                yield tagged("product", components);
            }
            case ReLangRecord record -> {
                var fields = new JsonObject();
                record.getFields().forEach((name, field) -> fields.add(name, toJson(field)));
                var obj = tagged("record");
                obj.addProperty("name", record.getTypeName());
                obj.add("fields", fields);
                yield obj;
            }
            default -> throw unsupported(value);
        };
    }

    /**
     * @param awaitableTable table used to resolve awaitable references; may be null
     */
    static Object fromJson(JsonElement elem, AwaitableTable awaitableTable) {
        if (elem.isJsonNull()) {
            return null;
        }
        if (elem instanceof JsonPrimitive primitive) {
            return fromJsonPrimitive(primitive);
        }
        if (!(elem instanceof JsonObject obj) || !obj.has(TYPE)) {
            throw new IllegalArgumentException("Invalid value in saved state: " + elem);
        }
        var type = obj.get(TYPE).getAsString();
        return switch (type) {
            case "none" -> ReLangNone.SINGLETON;
            case "unit" -> ReLangUnit.SINGLETON;
            case "float" -> Double.valueOf(obj.get(VALUE).getAsString());
            case "string" -> obj.get(VALUE).getAsString();
            case "awaitable" -> resolveReference(obj.get("id").getAsString(), awaitableTable);
            case "bytes" -> new ReLangBytes(Base64.getDecoder().decode(obj.get(VALUE).getAsString()));
            case "duration" -> new ReLangDuration(obj.get(VALUE).getAsLong());
            case "timestamp" -> new ReLangTimestamp(obj.get(VALUE).getAsLong());
            case "json" -> new ReLangJson(obj.get(VALUE).getAsString());
            case "failure" -> new ReLangFailure(obj.get(VALUE).getAsString());
            case "product" -> {
                var components = new ArrayList<>();
                for (var component : obj.getAsJsonArray(VALUE)) {
                    components.add(fromJson(component, awaitableTable));
                }
                yield new ReLangProduct(components.toArray());
            }
            case "record" -> {
                var fields = new LinkedHashMap<String, Object>();
                for (var field : obj.getAsJsonObject("fields").entrySet()) {
                    fields.put(field.getKey(), fromJson(field.getValue(), awaitableTable));
                }
                yield new ReLangRecord(obj.get("name").getAsString(), fields);
            }
            default -> throw new IllegalArgumentException("Unknown value type in saved state: " + type);
        };
    }

    private static Object fromJsonPrimitive(JsonPrimitive primitive) {
        if (primitive.isBoolean()) {
            return primitive.getAsBoolean();
        }
        var text = primitive.getAsString();
        if (primitive.isString()) {
            return text;
        }
        // A number with a decimal point or an exponent was saved from a Double.
        // If-else rather than a conditional expression, which would convert the Long to a Double.
        if (text.contains(".") || text.contains("e") || text.contains("E")) {
            return primitive.getAsDouble();
        }
        return primitive.getAsLong();
    }

    private static JsonObject tagged(String type) {
        var obj = new JsonObject();
        obj.addProperty(TYPE, type);
        return obj;
    }

    private static JsonObject tagged(String type, JsonElement value) {
        var obj = tagged(type);
        obj.add(VALUE, value);
        return obj;
    }

    // ----- Protocol Buffers -----

    public static LocalValue toProto(Object value) {
        var builder = LocalValue.newBuilder();
        switch (value) {
            case null -> { /* empty LocalValue represents null */ }
            case Long l -> builder.setLongValue(l);
            case Boolean b -> builder.setBoolValue(b);
            case Double d -> builder.setDoubleValue(d);
            case String s -> builder.setStringValue(s);
            case ReLangNone ignored -> builder.setNoneValue(true);
            case ReLangUnit ignored -> builder.setUnitValue(true);
            case AwaitableHandle handle -> builder.setAwaitableRef(handle.getId());
            case ReLangBytes bytes -> builder.setBytesValue(ByteString.copyFrom(bytes.getData()));
            case ReLangDuration duration -> builder.setDurationMillis(duration.toMillis());
            case ReLangTimestamp timestamp -> builder.setTimestampMillis(timestamp.toEpochMillis());
            case ReLangJson json -> builder.setJsonText(json.getJsonText());
            case ReLangFailure failure -> builder.setFailureMessage(failure.getMessage());
            case ReLangProduct product -> {
                var productBuilder = ProductValue.newBuilder();
                for (var component : product.getComponents()) {
                    productBuilder.addComponents(toProto(component));
                }
                builder.setProductValue(productBuilder);
            }
            case ReLangRecord record -> {
                var recordBuilder = RecordValue.newBuilder().setTypeName(record.getTypeName());
                record.getFields().forEach((name, field) -> recordBuilder.addFields(
                        RecordField.newBuilder().setName(name).setValue(toProto(field))));
                builder.setRecordValue(recordBuilder);
            }
            default -> throw unsupported(value);
        }
        return builder.build();
    }

    /**
     * @param awaitableTable table used to resolve awaitable references; may be null
     */
    public static Object fromProto(LocalValue value, AwaitableTable awaitableTable) {
        return switch (value.getValueCase()) {
            case LONG_VALUE -> value.getLongValue();
            case BOOL_VALUE -> value.getBoolValue();
            case DOUBLE_VALUE -> value.getDoubleValue();
            case STRING_VALUE -> value.getStringValue();
            case NONE_VALUE -> ReLangNone.SINGLETON;
            case UNIT_VALUE -> ReLangUnit.SINGLETON;
            case AWAITABLE_REF -> resolveReference(value.getAwaitableRef(), awaitableTable);
            case BYTES_VALUE -> new ReLangBytes(value.getBytesValue().toByteArray());
            case DURATION_MILLIS -> new ReLangDuration(value.getDurationMillis());
            case TIMESTAMP_MILLIS -> new ReLangTimestamp(value.getTimestampMillis());
            case JSON_TEXT -> new ReLangJson(value.getJsonText());
            case FAILURE_MESSAGE -> new ReLangFailure(value.getFailureMessage());
            case PRODUCT_VALUE -> new ReLangProduct(value.getProductValue().getComponentsList().stream()
                    .map(component -> fromProto(component, awaitableTable))
                    .toArray());
            case RECORD_VALUE -> {
                var record = value.getRecordValue();
                var fields = new LinkedHashMap<String, Object>();
                for (var field : record.getFieldsList()) {
                    fields.put(field.getName(), fromProto(field.getValue(), awaitableTable));
                }
                yield new ReLangRecord(record.getTypeName(), fields);
            }
            case VALUE_NOT_SET -> null;
        };
    }

    // ----- Helpers -----

    private static AwaitableHandle resolveReference(String id, AwaitableTable awaitableTable) {
        return awaitableTable == null ? null : awaitableTable.get(id);
    }

    private static IllegalArgumentException unsupported(Object value) {
        return new IllegalArgumentException("Cannot serialize value of type: " + value.getClass().getName());
    }
}
