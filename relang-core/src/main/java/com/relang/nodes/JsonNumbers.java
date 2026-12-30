package com.relang.nodes;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;

import java.io.StringReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parse JSON structure without converting or limiting the source's numeric tokens. */
public final class JsonNumbers {
    private JsonNumbers() {}

    public static JsonReader reader(String json) {
        var reader = new JsonReader(new StringReader(indexedNumbers(json)));
        reader.setStrictness(Strictness.STRICT);
        return reader;
    }

    static JsonReader valueReader(String text) {
        // Gson otherwise consumes an initial BOM even inside a guest value.
        if (text.startsWith("\uFEFF")) throw new IllegalArgumentException("Invalid JSON value");
        var reader = reader(text);
        // Both readers are iterative. Allow one frame per opening delimiter plus the document.
        reader.setNestingLimit(1 + text.length() / 2);
        return reader;
    }

    public static Matcher at(String json, int offset) {
        return NUMBER.matcher(json).region(offset, json.length());
    }

    // Gson's number scanner rejects tokens longer than its 1024-character buffer.
    // Parse the structure with byte-count-independent placeholders. Each placeholder
    // is the offset of a strict JSON number in the untouched input, never a guest value.
    private static final Pattern NUMBER = Pattern.compile("-?(?:0|[1-9][0-9]*+)(?:\\.[0-9]++)?(?:[eE][+-]?[0-9]++)?");

    private static String indexedNumbers(String json) {
        var result = new StringBuilder();
        var number = NUMBER.matcher(json);
        int copied = 0;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') {
                while (++i < json.length() && json.charAt(i) != '"') {
                    if (json.charAt(i) == '\\') i++;
                }
            } else if (c == '-' || c >= '0' && c <= '9') {
                if (!number.region(i, json.length()).lookingAt()) throw new IllegalArgumentException("Invalid JSON number");
                // Keep adjacent malformed tokens separate, so [01] and [1-2] still fail.
                result.append(json, copied, i).append(' ').append(i).append(' ');
                copied = number.end();
                i = copied - 1;
            }
        }
        return result.append(json, copied, json.length()).toString();
    }
}
