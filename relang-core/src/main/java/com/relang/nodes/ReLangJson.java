package com.relang.nodes;

import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonToken;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.source.SourceSection;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;
import com.relang.diagnostics.DiagnosticCodes;

import java.io.IOException;
import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.StringJoiner;

@ExportLibrary(InteropLibrary.class)
public final class ReLangJson implements TruffleObject, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String jsonText;

    private final transient boolean validated;

    public ReLangJson(String jsonText) {
        this(jsonText, false);
    }

    private ReLangJson(String jsonText, boolean validated) {
        this.jsonText = jsonText;
        this.validated = validated;
    }

    /** Preserve imported spelling, but require one complete value before embedding it. */
    private String fragment(SourceSection location) {
        if (!validated) {
            // Gson consumes an initial BOM as a document prefix. Inside an object it is invalid.
            if (jsonText.startsWith("\uFEFF")) throw invalidFragment(location);
            try (var reader = JsonNumbers.reader(jsonText)) {
                // Restored values can exceed Gson's default depth. Iterative skipping needs
                // at most one stack entry per opening delimiter, plus the document itself.
                reader.setNestingLimit(1 + jsonText.length() / 2);
                reader.skipValue();
                if (reader.peek() != JsonToken.END_DOCUMENT) throw invalidFragment(location);
            } catch (IOException | IllegalStateException | IllegalArgumentException invalid) {
                throw invalidFragment(location);
            }
        }
        return jsonText;
    }

    private static ReLangTypeError invalidFragment(SourceSection location) {
        return ReLangTypeError.at(location, new RuntimeDiagnostics.Spec(DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "Cannot insert malformed JSON.", "Supply a single valid JSON value."));
    }

    @TruffleBoundary
    public static ReLangJson insert(Object value, SourceSection location) {
        String text = switch (value) {
            case ReLangJson json -> json.fragment(location);
            case ReLangNone ignored -> "null";
            case String string -> new JsonPrimitive(string).toString();
            case Boolean bool -> bool.toString();
            case Long number -> number.toString();
            case WideInt number -> number.toString();
            case Double number -> decimal(number, location);
            case ReLangList list -> {
                var array = new StringJoiner(",", "[", "]");
                for (var item : list.elements()) array.add(insert(item, location).jsonText);
                yield array.toString();
            }
            default -> throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidTypedBinding("a JSON value", value));
        };
        return new ReLangJson(text, true);
    }

    private static String decimal(double number, SourceSection location) {
        if (!Double.isFinite(number)) throw GuestPanic.at(location, GuestPanic.Code.NONFINITE_JSON);
        if (number == 0) return "0";
        var shortest = BigDecimal.valueOf(number).stripTrailingZeros();
        // Double.toString considers two-digit candidates even if one digit suffices
        // (e.g. 4.9E-324). Try the nearest single digit under ties-to-even as well.
        if (shortest.precision() == 2) {
            var one = new BigDecimal(number).round(new MathContext(1, RoundingMode.HALF_EVEN));
            if (one.doubleValue() == number) shortest = one;
        }
        return shortest.toString();
    }

    @TruffleBoundary
    public static ReLangJson construct(boolean array, Object[] fields) {
        var result = new StringJoiner(",", array ? "[" : "{", array ? "]" : "}");
        for (int i = 0; i < fields.length; i++) {
            var prefix = array ? "" : new JsonPrimitive((String) fields[i++]) + ":";
            result.add(prefix + ((ReLangJson) fields[i]).fragment(null));
        }
        return new ReLangJson(result.toString(), true);
    }

    public String getJsonText() { return jsonText; }

    @ExportMessage
    boolean hasMetaObject() {
        return true;
    }

    @ExportMessage
    Object getMetaObject() {
        return ReLangMetaType.JSON;
    }

    @ExportMessage
    Object toDisplayString(@SuppressWarnings("unused") boolean allowSideEffects) {
        return toString();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ReLangJson other)) return false;
        return jsonText.equals(other.jsonText);
    }

    @Override
    public int hashCode() { return jsonText.hashCode(); }

    @Override
    public String toString() { return jsonText; }
}
