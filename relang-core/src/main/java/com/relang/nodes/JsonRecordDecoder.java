package com.relang.nodes;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;

import java.io.IOException;
import java.io.StringWriter;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Streaming decoder for checked record casts. No host-supplied names enter diagnostics. */
public final class JsonRecordDecoder {
    private JsonRecordDecoder() {}

    private static final class Frame {
        final ReLangType type;
        final int pathLength;
        final ArrayList<Object> items = new ArrayList<>();
        final LinkedHashMap<String, Object> fields = new LinkedHashMap<>();
        String name;

        Frame(ReLangType type, int pathLength) {
            this.type = type;
            this.pathLength = pathLength;
        }
    }

    public static Object decode(ReLangJson input, ReLangType target, Map<String, UserTypeInfo> declarations,
                                boolean safe, SourceSection location) {
        var text = input.getJsonText();
        var stack = new ArrayDeque<Frame>();
        var path = new StringBuilder("$");
        var expected = target;
        try (var reader = JsonNumbers.valueReader(text)) {
            while (true) {
                Object value;
                if (!stack.isEmpty() && !reader.hasNext()) {
                    var frame = stack.pop();
                    path.setLength(frame.pathLength);
                    expected = frame.type;
                    if (frame.type instanceof ReLangType.UserType record) {
                        reader.endObject();
                        var fields = new LinkedHashMap<String, Object>();
                        for (var field : declarations.get(record.name()).fields().entrySet()) {
                            var item = frame.fields.get(field.getKey());
                            if (item == null && !(field.getValue() instanceof ReLangType.OptionalType)) {
                                path.append('.').append(field.getKey());
                                return mismatch(safe, location, path, field.getValue(), "missing");
                            }
                            fields.put(field.getKey(), item == null ? ReLangNone.SINGLETON : item);
                        }
                        value = new ReLangRecord(record.name(), fields);
                    } else {
                        reader.endArray();
                        value = new ReLangList(frame.items);
                    }
                } else {
                    if (!stack.isEmpty()) {
                        var parent = stack.element();
                        path.setLength(parent.pathLength);
                        if (parent.type instanceof ReLangType.UserType record) {
                            var name = reader.nextName();
                            var type = declarations.get(record.name()).fields().get(name);
                            if (type == null) {
                                reader.skipValue();
                                continue;
                            }
                            parent.name = name;
                            expected = type;
                            path.append('.').append(name);
                            if (parent.fields.containsKey(name)) return mismatch(safe, location, path, expected, "malformed");
                        } else {
                            expected = ((ReLangType.ListType) parent.type).element();
                            path.append('[').append(parent.items.size()).append(']');
                        }
                    }
                    var token = reader.peek();
                    var type = expected.unwrapOptional();
                    if (token == JsonToken.NULL && expected instanceof ReLangType.OptionalType) {
                        reader.nextNull();
                        value = ReLangNone.SINGLETON;
                    } else if (type instanceof ReLangType.JsonType) {
                        value = capture(reader, text);
                    } else if (token == JsonToken.BEGIN_OBJECT && type instanceof ReLangType.UserType) {
                        reader.beginObject();
                        stack.push(new Frame(type, path.length()));
                        continue;
                    } else if (token == JsonToken.BEGIN_ARRAY && type instanceof ReLangType.ListType) {
                        reader.beginArray();
                        stack.push(new Frame(type, path.length()));
                        continue;
                    } else if (token == JsonToken.STRING && type instanceof ReLangType.StringType) {
                        value = reader.nextString();
                    } else if (token == JsonToken.BOOLEAN && type instanceof ReLangType.BoolType) {
                        value = reader.nextBoolean();
                    } else if (token == JsonToken.NUMBER && type.isNumeric()) {
                        var number = JsonNumbers.at(text, reader.nextInt());
                        if (!number.lookingAt()) throw new IllegalArgumentException();
                        long limit = IntegerLimits.current().getNumericInputBytes();
                        if (number.end() - number.start() > limit) throw IntegerLimits.breach("input", limit, location);
                        value = numeric(number.group(), type, location);
                        if (value == null) return mismatch(safe, location, path, expected, "number");
                    } else {
                        var observed = switch (token) {
                            case BEGIN_OBJECT -> "object";
                            case BEGIN_ARRAY -> "array";
                            case STRING -> "string";
                            case BOOLEAN -> "boolean";
                            case NULL -> "null";
                            case NUMBER -> "number";
                            default -> "malformed";
                        };
                        return mismatch(safe, location, path, expected, observed);
                    }
                }
                if (stack.isEmpty()) {
                    if (reader.peek() != JsonToken.END_DOCUMENT) return mismatch(safe, location, path, target, "malformed");
                    return value;
                }
                var parent = stack.element();
                if (parent.name == null) parent.items.add(value);
                else parent.fields.put(parent.name, value);
                path.setLength(parent.pathLength);
                expected = parent.type;
            }
        } catch (IOException | IllegalArgumentException | IllegalStateException malformed) {
            return mismatch(safe, location, path, expected, "malformed");
        }
    }

    private static Object mismatch(boolean safe, SourceSection location, StringBuilder path,
                                   ReLangType expected, String observed) {
        if (safe) return ReLangNone.SINGLETON;
        throw GuestPanic.invalidRecord(location, path.toString(), expected.displayName(), observed);
    }

    // A nonintegral token returns null. A valid integer over budget always suspends, including under as?.
    private static Object numeric(String token, ReLangType type, SourceSection location) {
        int e = Math.max(token.indexOf('e'), token.indexOf('E'));
        var mantissa = e < 0 ? token : token.substring(0, e);
        int point = mantissa.indexOf('.');
        int fraction = point < 0 ? 0 : mantissa.length() - point - 1;
        var digits = mantissa.replace(".", "");
        boolean negative = digits.startsWith("-");
        int first = negative ? 1 : 0;
        int end = digits.length();
        while (first < end && digits.charAt(first) == '0') first++;
        if (type instanceof ReLangType.FloatType) return first == end ? 0.0 : Double.parseDouble(token);
        if (first == end) return 0L;
        while (digits.charAt(end - 1) == '0') end--;
        long power = (long) digits.length() - end - fraction;
        if (e >= 0) {
            long exponent = 0;
            // Beyond twice the largest token length, no mantissa can offset the exponent.
            for (int i = e + 1; i < token.length() && exponent <= 2L * Integer.MAX_VALUE; i++) {
                char c = token.charAt(i);
                if (c >= '0' && c <= '9') exponent = 10 * exponent + c - '0';
            }
            power += token.charAt(e + 1) == '-' ? -exponent : exponent;
        }
        if (power < 0) return null;
        long bits = IntegerLimits.current().getMagnitudeBits();
        // A d-digit integer needs more than 3*(d-1) bits. Check the boundary exactly below.
        if (3 * (power + end - first - 1) >= bits) throw IntegerLimits.breach("bits", bits, location);
        var magnitude = new BigInteger(digits.substring(first, end));
        if (power > 0) magnitude = magnitude.multiply(BigInteger.TEN.pow((int) power));
        return IntegerLimits.check(WideInt.compact(negative ? magnitude.negate() : magnitude), location);
    }

    /** Copy one Json field without converting numbers or flattening duplicate names. */
    private static ReLangJson capture(JsonReader reader, String text) throws IOException {
        var out = new StringWriter();
        try (var writer = new JsonWriter(out)) {
            int depth = 0;
            do {
                switch (reader.peek()) {
                    case BEGIN_ARRAY -> { reader.beginArray(); writer.beginArray(); depth++; }
                    case BEGIN_OBJECT -> { reader.beginObject(); writer.beginObject(); depth++; }
                    case END_ARRAY -> { reader.endArray(); writer.endArray(); depth--; }
                    case END_OBJECT -> { reader.endObject(); writer.endObject(); depth--; }
                    case NAME -> writer.name(reader.nextName());
                    case NULL -> { reader.nextNull(); writer.nullValue(); }
                    case BOOLEAN -> writer.value(reader.nextBoolean());
                    case STRING -> writer.value(reader.nextString());
                    case NUMBER -> {
                        var number = JsonNumbers.at(text, reader.nextInt());
                        if (!number.lookingAt()) throw new IllegalArgumentException();
                        writer.jsonValue(number.group());
                    }
                    default -> throw new IllegalArgumentException();
                }
            } while (depth > 0);
        }
        return new ReLangJson(out.toString());
    }
}
