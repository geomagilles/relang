package com.relang;

import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.interop.UnknownIdentifierException;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntFunction;

/** Read-only view of the source bindings visible at a debugger stop. */
@ExportLibrary(InteropLibrary.class)
public final class ReLangScope implements TruffleObject {
    private final String name;
    private final Map<String, Object> values = new LinkedHashMap<>();

    public ReLangScope(String name, Map<String, Integer> bindings, IntFunction<Object> read) {
        this.name = name;
        bindings.forEach((key, slot) -> {
            var value = read.apply(slot);
            if (value != null) values.put(key, value);
        });
    }

    @ExportMessage boolean isScope() { return true; }
    @ExportMessage boolean hasMembers() { return true; }
    @ExportMessage boolean hasLanguageId() { return true; }
    @ExportMessage String getLanguageId() { return ReLang.ID; }
    @ExportMessage Object toDisplayString(boolean allowSideEffects) { return name; }
    @ExportMessage Object getMembers(boolean includeInternal) { return new ScopeMembers(values.keySet().toArray(String[]::new)); }
    @ExportMessage boolean isMemberReadable(String member) { return values.containsKey(member); }

    @ExportMessage Object readMember(String member) throws UnknownIdentifierException {
        if (!values.containsKey(member)) throw UnknownIdentifierException.create(member);
        return values.get(member);
    }

    @ExportLibrary(InteropLibrary.class)
    record ScopeMembers(String[] names) implements TruffleObject {
        @ExportMessage boolean hasArrayElements() { return true; }
        @ExportMessage long getArraySize() { return names.length; }
        @ExportMessage boolean isArrayElementReadable(long index) { return index >= 0 && index < names.length; }
        @ExportMessage Object readArrayElement(long index) { return names[(int) index]; }
    }
}
