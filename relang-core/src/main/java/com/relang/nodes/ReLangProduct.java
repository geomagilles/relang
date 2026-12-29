package com.relang.nodes;

import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;

import java.io.Serial;
import java.io.Serializable;
import java.util.Arrays;
import java.util.List;

/**
 * Runtime representation of a product value (conjunction of values).
 * For example, {@code (42 & "ok")} creates a product with two components.
 * Supports structural equality.
 */
@ExportLibrary(InteropLibrary.class)
public final class ReLangProduct implements TruffleObject, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private final Object[] components;

    public ReLangProduct(Object[] components) {
        if (components.length != 2 || components[0] == null || components[1] == null) {
            throw new IllegalArgumentException("Expected two product components");
        }
        this.components = components.clone();
    }

    public Object get(int index) {
        if (index < 0 || index >= components.length) {
            throw new ReLangTypeError(null, RuntimeDiagnostics.productIndexOutOfBounds(index, components.length));
        }
        return components[index];
    }

    public int size() { return components.length; }

    public Object[] getComponents() { return components.clone(); }

    @ExportMessage
    boolean hasMetaObject() {
        return true;
    }

    @ExportMessage
    Object getMetaObject() {
        return ReLangMetaType.PRODUCT;
    }

    @ExportMessage
    Object toDisplayString(@SuppressWarnings("unused") boolean allowSideEffects) {
        return toString();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ReLangProduct other)) return false;
        return Arrays.deepEquals(components, other.components);
    }

    @Override
    public int hashCode() { return Arrays.deepHashCode(components); }

    @Override
    public String toString() {
        return "(" + components[0] + " & " + components[1] + ")";
    }

    public static ReLangProduct combine(Object left, Object right) {
        return new ReLangProduct(new Object[]{left, right});
    }

    /** Join graphs retain their direct children. Their guest-visible product associates left. */
    public static ReLangProduct fold(List<?> values) {
        if (values.size() < 2) throw new IllegalArgumentException("Expected at least two join operands");
        var result = combine(values.get(0), values.get(1));
        for (int i = 2; i < values.size(); i++) result = combine(result, values.get(i));
        return result;
    }
}
