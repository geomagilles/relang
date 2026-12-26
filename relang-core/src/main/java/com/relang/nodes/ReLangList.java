package com.relang.nodes;

import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;

import java.io.Serializable;
import java.util.List;

@ExportLibrary(InteropLibrary.class)
public record ReLangList(List<Object> elements) implements TruffleObject, Serializable {
    public ReLangList { elements = List.copyOf(elements); }
    @Override public String toString() { return elements.toString(); }
    @ExportMessage String toDisplayString(boolean allowSideEffects) { return toString(); }
}
