package com.relang.nodes;

import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;

import java.io.Serial;
import java.io.Serializable;

/**
 * The singleton none value in ReLang, representing absence of a value.
 */
@ExportLibrary(InteropLibrary.class)
public final class ReLangNone implements TruffleObject, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public static final ReLangNone SINGLETON = new ReLangNone();

    private ReLangNone() {}

    @Serial
    private Object readResolve() {
        return SINGLETON;
    }

    @ExportMessage
    boolean isNull() {
        return true;
    }

    @ExportMessage
    boolean hasMetaObject() {
        return true;
    }

    @ExportMessage
    Object getMetaObject() {
        return ReLangMetaType.NONE;
    }

    @ExportMessage
    Object toDisplayString(@SuppressWarnings("unused") boolean allowSideEffects) {
        return "none";
    }

    @Override
    public String toString() {
        return "none";
    }
}
