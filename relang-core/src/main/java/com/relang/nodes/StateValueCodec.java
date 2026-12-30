package com.relang.nodes;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.protobuf.ByteString;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.ListValue;
import com.relang.proto.ResumableStateProtos.MapValue;
import com.relang.proto.ResumableStateProtos.ProductValue;
import com.relang.proto.ResumableStateProtos.RecordField;
import com.relang.proto.ResumableStateProtos.RecordValue;

import java.math.BigInteger;
import java.util.HexFormat;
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
        return findUnsupported(value, null);
    }

    // Only handles owned by this exact table may be persisted as ID references.
    static Object findUnsupported(Object value, AwaitableTable table) {
        return switch (value) {
            case null -> null;
            case Long ignored -> null;
            case WideInt ignored -> null;
            case Boolean ignored -> null;
            case Double ignored -> null;
            case String ignored -> null;
            case ReLangNone ignored -> null;
            case ReLangUnit ignored -> null;
            case AwaitableHandle handle -> table == null || table.get(handle.getId()) == handle ? null : handle;
            case ReLangBytes ignored -> null;
            case ReLangDuration ignored -> null;
            case ReLangTimestamp ignored -> null;
            case ReLangJson ignored -> null;
            case ReLangFailure ignored -> null; // Closed schema excludes live handles.
            case ReLangMap map -> findUnsupportedIn(map.entries().values().toArray(), table);
            case ReLangList list -> findUnsupportedIn(list.elements().toArray(), table);
            case ReLangProduct product -> findUnsupportedIn(product.getComponents(), table);
            case ReLangRecord record -> findUnsupportedIn(record.getFields().values().toArray(), table);
            default -> value;
        };
    }

    private static Object findUnsupportedIn(Object[] values, AwaitableTable table) {
        for (var value : values) {
            var unsupported = findUnsupported(value, table);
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
            case WideInt big -> {
                var obj = new JsonObject();
                obj.addProperty("$int", HexFormat.of().formatHex(big.value().toByteArray()));
                yield obj;
            }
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
            case ReLangFailure failure -> tagged("typedFailure", toJson(failure.encodedDetail()));
            case ReLangMap map -> {
                var rows = new JsonArray();
                map.entries().forEach((key, item) -> {
                    var pair = new JsonArray();
                    pair.add(toJson(key));
                    pair.add(toJson(item));
                    rows.add(pair);
                });
                var obj = tagged("map");
                obj.addProperty("keyKind", map.keyKind().name());
                obj.add(VALUE, rows);
                yield obj;
            }
            case ReLangList list -> {
                var values = new JsonArray();
                for (var item : list.elements()) values.add(toJson(item));
                yield tagged("list", values);
            }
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
        var decoded = decodeJson(elem, awaitableTable);
        new FailureGraph(false).accept(decoded);
        return decoded;
    }

    private static Object decodeJson(JsonElement elem, AwaitableTable awaitableTable) {
        if (elem.isJsonNull()) {
            return null;
        }
        if (elem instanceof JsonPrimitive primitive) {
            return fromJsonPrimitive(primitive);
        }
        if (elem instanceof JsonObject number && number.has("$int")) {
            if (number.size() != 1 || !(number.get("$int") instanceof JsonPrimitive hex)
                    || !hex.isString() || !hex.getAsString().matches("[0-9a-f]+")) {
                throw new IllegalArgumentException("Invalid large integer");
            }
            return wideInteger(HexFormat.of().parseHex(hex.getAsString()));
        }
        if (!(elem instanceof JsonObject obj) || !obj.has(TYPE)) {
            throw new IllegalArgumentException("Invalid value in saved state: " + elem);
        }
        var type = obj.get(TYPE).getAsString();
        return switch (type) {
            case "none" -> ReLangNone.SINGLETON;
            case "unit" -> ReLangUnit.SINGLETON;
            case "float" -> Double.valueOf(obj.get(VALUE).getAsString());
            case "string" -> {
                if (obj.size() != 2 || !(obj.get(VALUE) instanceof JsonPrimitive text) || !text.isString()) {
                    throw new IllegalArgumentException("Invalid string in saved state");
                }
                yield text.getAsString();
            }
            case "awaitable" -> resolveReference(obj.get("id").getAsString(), awaitableTable);
            case "bytes" -> new ReLangBytes(Base64.getDecoder().decode(obj.get(VALUE).getAsString()));
            case "duration" -> new ReLangDuration(storedMillis(obj.get(VALUE)));
            case "timestamp" -> new ReLangTimestamp(storedMillis(obj.get(VALUE)));
            case "json" -> new ReLangJson(obj.get(VALUE).getAsString());
            case "typedFailure" -> {
                if (obj.size() != 2 || !obj.has(VALUE)
                        || !(decodeJson(obj.get(VALUE), awaitableTable) instanceof ReLangRecord variant)) {
                    throw new IllegalArgumentException("Invalid typed failure");
                }
                yield CompositeCauses.decode(variant);
            }
            case "failure" -> throw new IllegalArgumentException("Failure without operation metadata");
            case "map" -> mapFromJson(obj, awaitableTable);
            case "list" -> {
                var values = new ArrayList<>();
                for (var item : obj.getAsJsonArray(VALUE)) values.add(decodeJson(item, awaitableTable));
                yield new ReLangList(values);
            }
            case "product" -> {
                var components = new ArrayList<>();
                for (var component : obj.getAsJsonArray(VALUE)) {
                    components.add(decodeJson(component, awaitableTable));
                }
                yield new ReLangProduct(components.toArray());
            }
            case "record" -> {
                var fields = new LinkedHashMap<String, Object>();
                for (var field : obj.getAsJsonObject("fields").entrySet()) {
                    if (field.getValue().isJsonNull()) throw new IllegalArgumentException("Missing record value");
                    fields.put(field.getKey(), decodeJson(field.getValue(), awaitableTable));
                }
                yield new ReLangRecord(obj.get("name").getAsString(), fields);
            }
            default -> throw new IllegalArgumentException("Unknown value type in saved state: " + type);
        };
    }

    private static ReLangMap mapFromJson(JsonObject obj, AwaitableTable table) {
        if (obj.size() != 3 || !(obj.get("keyKind") instanceof JsonPrimitive kind) || !kind.isString()
                || !(obj.get(VALUE) instanceof JsonArray rows)) throw new IllegalArgumentException("Invalid map");
        var keyKind = ReLangMap.KeyKind.valueOf(kind.getAsString());
        var entries = new LinkedHashMap<Object, Object>();
        for (var row : rows) {
            if (!(row instanceof JsonArray pair) || pair.size() != 2) throw new IllegalArgumentException("Invalid map pair");
            addEntry(entries, decodeJson(pair.get(0), table), decodeJson(pair.get(1), table));
        }
        var result = new ReLangMap(keyKind, entries);
        // Reject lossy coercions, including untagged strings and unknown nested fields.
        if (!toJson(result).equals(obj)) throw new IllegalArgumentException("Noncanonical map");
        return result;
    }

    private static long storedMillis(JsonElement value) {
        if (!(value instanceof JsonPrimitive number) || !number.isNumber()) {
            throw new IllegalArgumentException("Expected signed milliseconds in saved state");
        }
        return Long.parseLong(number.getAsString());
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
        var integer = Long.parseLong(text);
        if (!Long.toString(integer).equals(text)) throw new IllegalArgumentException("Noncanonical integer");
        return integer;
    }

    private static WideInt wideInteger(byte[] bytes) {
        if (bytes.length < 9 || bytes[0] == 0 && bytes[1] >= 0 || bytes[0] == -1 && bytes[1] < 0) {
            throw new IllegalArgumentException("Noncanonical large integer");
        }
        return new WideInt(new BigInteger(bytes));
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
            case WideInt big -> builder.setBigIntegerValue(ByteString.copyFrom(big.value().toByteArray()));
            case Boolean b -> builder.setBoolValue(b);
            // JSON preserves NaN as text, so the continuation digest must ignore NaN payload bits.
            case Double d -> builder.setDoubleValue(d.isNaN() ? Double.NaN : d);
            case String s -> builder.setStringValue(s);
            case ReLangNone ignored -> builder.setNoneValue(true);
            case ReLangUnit ignored -> builder.setUnitValue(true);
            case AwaitableHandle handle -> builder.setAwaitableRef(handle.getId());
            case ReLangBytes bytes -> builder.setBytesValue(ByteString.copyFrom(bytes.getData()));
            case ReLangDuration duration -> builder.setDurationMillis(duration.toMillis());
            case ReLangTimestamp timestamp -> builder.setTimestampMillis(timestamp.toEpochMillis());
            case ReLangJson json -> builder.setJsonText(json.getJsonText());
            case ReLangFailure failure -> builder.setFailure(toProto(failure.encodedDetail()).getRecordValue());
            case ReLangMap map -> {
                var items = MapValue.newBuilder().setKeyKind(MapValue.KeyKind.valueOf(map.keyKind().name()));
                map.entries().forEach((key, item) -> items.addEntries(MapValue.Entry.newBuilder()
                        .setKey(toProto(key)).setValue(toProto(item))));
                builder.setMapValue(items);
            }
            case ReLangList list -> {
                var items = ListValue.newBuilder();
                for (var item : list.elements()) items.addElements(toProto(item));
                builder.setListValue(items);
            }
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
        var decoded = decodeProto(value, awaitableTable);
        new FailureGraph(false).accept(decoded);
        return decoded;
    }

    private static Object decodeProto(LocalValue value, AwaitableTable awaitableTable) {
        return switch (value.getValueCase()) {
            case LONG_VALUE -> value.getLongValue();
            case BIG_INTEGER_VALUE -> wideInteger(value.getBigIntegerValue().toByteArray());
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
            case FAILURE -> CompositeCauses.decode((ReLangRecord) decodeProto(
                    LocalValue.newBuilder().setRecordValue(value.getFailure()).build(), awaitableTable));
            case FAILURE_MESSAGE -> throw new IllegalArgumentException("Failure without operation metadata");
            case MAP_VALUE -> mapFromProto(value, awaitableTable);
            case LIST_VALUE -> new ReLangList(value.getListValue().getElementsList().stream()
                    .map(element -> decodeProto(element, awaitableTable)).toList());
            case PRODUCT_VALUE -> new ReLangProduct(value.getProductValue().getComponentsList().stream()
                    .map(component -> decodeProto(component, awaitableTable))
                    .toArray());
            case RECORD_VALUE -> {
                var record = value.getRecordValue();
                var fields = new LinkedHashMap<String, Object>();
                for (var field : record.getFieldsList()) {
                    if (field.getValue().getValueCase() == LocalValue.ValueCase.VALUE_NOT_SET) {
                        throw new IllegalArgumentException("Missing record value");
                    }
                    if (fields.putIfAbsent(field.getName(), decodeProto(field.getValue(), awaitableTable)) != null) {
                        throw new IllegalArgumentException("Duplicate record field");
                    }
                }
                yield new ReLangRecord(record.getTypeName(), fields);
            }
            case VALUE_NOT_SET -> null;
        };
    }

    private static ReLangMap mapFromProto(LocalValue value, AwaitableTable table) {
        var map = value.getMapValue();
        var keyKind = ReLangMap.KeyKind.valueOf(map.getKeyKind().name());
        var entries = new LinkedHashMap<Object, Object>();
        for (var entry : map.getEntriesList()) {
            addEntry(entries, decodeProto(entry.getKey(), table), decodeProto(entry.getValue(), table));
        }
        var result = new ReLangMap(keyKind, entries);
        if (!toProto(result).equals(value)) throw new IllegalArgumentException("Noncanonical map");
        return result;
    }

    private static void addEntry(LinkedHashMap<Object, Object> entries, Object key, Object value) {
        if (key == null || value == null || entries.putIfAbsent(key, value) != null) {
            throw new IllegalArgumentException("Missing or duplicate map entry");
        }
    }

    // ----- Helpers -----

    private static AwaitableHandle resolveReference(String id, AwaitableTable awaitableTable) {
        if (awaitableTable == null || awaitableTable.get(id) == null) {
            throw new IllegalArgumentException("Missing handle " + id);
        }
        return awaitableTable.get(id);
    }

    private static IllegalArgumentException unsupported(Object value) {
        return new IllegalArgumentException("Cannot serialize value of type: " + value.getClass().getName());
    }
}
