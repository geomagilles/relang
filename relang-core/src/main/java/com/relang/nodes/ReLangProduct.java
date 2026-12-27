package com.relang.nodes;

import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;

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
        var sb = new StringBuilder("(");
        for (int i = 0; i < components.length; i++) {
            if (i > 0) sb.append(" & ");
            sb.append(components[i]);
        }
        sb.append(")");
        return sb.toString();
    }

    public static ReLangProduct combine(Object left, Object right) {
        var values = new ArrayList<>();
        if (left instanceof ReLangProduct product) values.addAll(Arrays.asList(product.components));
        else values.add(left);
        if (right instanceof ReLangProduct product) values.addAll(Arrays.asList(product.components));
        else values.add(right);
        return new ReLangProduct(values.toArray());
    }
}
