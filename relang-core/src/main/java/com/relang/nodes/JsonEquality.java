package com.relang.nodes;

import com.google.gson.stream.JsonToken;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.diagnostics.DiagnosticCodes;

import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Intern shallow shapes shared by the two documents so nesting does not recurse through equals/hashCode. */
final class JsonEquality {
    private final Map<Object, Integer> ids = new HashMap<>();

    static boolean equal(String left, String right, SourceSection location) {
        var comparison = new JsonEquality();
        try {
            return comparison.read(left) == comparison.read(right);
        } catch (IOException | IllegalArgumentException | IllegalStateException malformed) {
            throw ReLangTypeError.at(location, new RuntimeDiagnostics.Spec(DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                    "Cannot compare malformed JSON.", "Supply a single valid JSON value for each operand."));
        }
    }

    private static final class Container {
        final List<Integer> array;
        final Map<String, List<Integer>> object;
        String name;

        Container(boolean isArray) {
            array = isArray ? new ArrayList<>() : null;
            object = isArray ? null : new HashMap<>();
        }

        void add(int id) {
            if (array != null) array.add(id);
            // Preserve each occurrence of a repeated provider key in source order.
            else object.computeIfAbsent(name, ignored -> new ArrayList<>()).add(id);
        }

        Object finish() { return array == null ? object : array; }
    }

    private int read(String text) throws IOException {
        var stack = new ArrayDeque<Container>();
        try (var reader = JsonNumbers.valueReader(text)) {
            while (true) {
                Object value;
                switch (reader.peek()) {
                    case BEGIN_ARRAY -> {
                        reader.beginArray();
                        stack.push(new Container(true));
                        continue;
                    }
                    case BEGIN_OBJECT -> {
                        reader.beginObject();
                        stack.push(new Container(false));
                        continue;
                    }
                    case NAME -> {
                        stack.element().name = reader.nextName();
                        continue;
                    }
                    case END_ARRAY -> {
                        reader.endArray();
                        value = stack.pop().finish();
                    }
                    case END_OBJECT -> {
                        reader.endObject();
                        value = stack.pop().finish();
                    }
                    case STRING -> value = reader.nextString();
                    case BOOLEAN -> value = reader.nextBoolean();
                    case NULL -> {
                        reader.nextNull();
                        value = JsonToken.NULL;
                    }
                    case NUMBER -> {
                        var token = JsonNumbers.at(text, reader.nextInt());
                        if (!token.lookingAt()) throw new IllegalArgumentException();
                        value = Decimal.of(token.group());
                    }
                    default -> throw new IllegalArgumentException();
                }
                int id = ids.computeIfAbsent(value, ignored -> ids.size());
                if (stack.isEmpty()) {
                    if (reader.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException();
                    return id;
                }
                stack.element().add(id);
            }
        }
    }

    // Decimal digits times ten to an arbitrary signed power. Never expand an
    // exponent or round the coefficient, including outside BigDecimal's scale range.
    private record Decimal(String coefficient, BigInteger power) {
        static Decimal of(String text) {
            int e = Math.max(text.indexOf('E'), text.indexOf('e'));
            var mantissa = e < 0 ? text : text.substring(0, e);
            int point = mantissa.indexOf('.');
            int fraction = point < 0 ? 0 : mantissa.length() - point - 1;
            var digits = mantissa.replace(".", "");
            boolean negative = digits.startsWith("-");
            int first = negative ? 1 : 0;
            int end = digits.length();
            while (first < end && digits.charAt(first) == '0') first++;
            if (first == end) return new Decimal("0", BigInteger.ZERO);
            while (digits.charAt(end - 1) == '0') end--;
            var exponent = e < 0 ? BigInteger.ZERO : new BigInteger(text.substring(e + 1));
            return new Decimal((negative ? "-" : "") + digits.substring(first, end),
                    exponent.add(BigInteger.valueOf(digits.length() - end - fraction)));
        }
    }
}
