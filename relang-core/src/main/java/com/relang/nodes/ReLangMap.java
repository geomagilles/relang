package com.relang.nodes;

import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Iteration preserves evaluation order. Equality depends on the key kind and entries alone. */
@ExportLibrary(InteropLibrary.class)
public final class ReLangMap implements TruffleObject, Serializable {
    @Serial private static final long serialVersionUID = 1L;

    public enum KeyKind { STRING, INT }

    private final KeyKind keyKind;
    private final Map<Object, Object> entries;

    public ReLangMap(KeyKind keyKind, Map<?, ?> entries) {
        this.keyKind = Objects.requireNonNull(keyKind);
        var copy = new LinkedHashMap<Object, Object>();
        entries.forEach((key, value) -> {
            check(key, value);
            if (copy.putIfAbsent(key, value) != null) throw new IllegalArgumentException("Duplicate map key");
        });
        this.entries = Collections.unmodifiableMap(copy);
    }

    private ReLangMap(ReLangMap previous, Object key, Object value) {
        keyKind = previous.keyKind;
        check(key, value);
        var next = new LinkedHashMap<>(previous.entries);
        next.put(key, value);
        entries = Collections.unmodifiableMap(next);
    }

    private void check(Object key, Object value) {
        if (value == null || !(keyKind == KeyKind.INT ? WideInt.isInt(key) : key instanceof String)) {
            throw new IllegalArgumentException("Invalid map entry");
        }
    }

    public static ReLangMap empty(KeyKind kind) { return new ReLangMap(kind, Map.of()); }
    public KeyKind keyKind() { return keyKind; }
    public Map<Object, Object> entries() { return entries; }
    public Object get(Object key) { return entries.get(key); }

    public ReLangMap put(Object key, Object value) {
        return new ReLangMap(this, key, value);
    }

    @Override public boolean equals(Object other) {
        return other instanceof ReLangMap map && keyKind == map.keyKind && entries.equals(map.entries);
    }

    @Override public int hashCode() { return Objects.hash(keyKind, entries); }
    @Override public String toString() { return entries.toString(); }
    @ExportMessage String toDisplayString(boolean allowSideEffects) { return toString(); }
}
