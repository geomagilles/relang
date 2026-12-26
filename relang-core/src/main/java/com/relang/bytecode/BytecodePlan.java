package com.relang.bytecode;

import com.relang.diagnostics.SourceRange;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;

import java.util.List;

/**
 * Typed operations in evaluation order. Slots are local to a function. Positive site IDs
 * belong to the source, independent of the instruction indices chosen by Truffle.
 */
record BytecodePlan(List<Function> functions) {
    static final String ENTRY = "<entry>";

    record Function(String name, int parameterCount, List<Slot> slots, List<Op> body) {}
    record Slot(int index, String name, ReLangType type) {}
    record Site(int id, SourceRange span, List<Slot> saved) {}

    sealed interface Op {}
    record Constant(Slot target, Object value) implements Op {}
    record Copy(Slot target, Slot value) implements Op {}
    record Binary(Slot target, String operator, Slot left, Slot right) implements Op {}
    record Invoke(Slot target, FunctionSignature function, List<Slot> arguments, Site site) implements Op {}
    record Await(Slot target, Slot handle, Site site) implements Op {}
    record Return(Slot value) implements Op {}

    // Negative labels are loop headers. Other labels are ordinary forward branches.
    record Label(int id) implements Op {}
    record Jump(Label target) implements Op {}
    record BranchUnless(Slot condition, Label target, SourceRange span) implements Op {}
}
