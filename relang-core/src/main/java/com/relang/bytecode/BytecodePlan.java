package com.relang.bytecode;

import com.oracle.truffle.api.source.SourceSection;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;

import java.util.List;
import java.util.Map;

/**
 * Typed operations in evaluation order. Slots are local to a function. Positive site IDs
 * belong to the source, independent of the instruction indices chosen by Truffle.
 */
record BytecodePlan(List<Function> functions) {
    static final String ENTRY = "<entry>";

    record Function(String name, int parameterCount, List<Slot> slots, List<Op> body, SourceSection section) {}
    record Slot(int index, String name, ReLangType type) {
        String key() {
            return name == null ? "$" + index : name;
        }
    }
    record Site(int id, SourceRange span, List<Slot> saved) {}

    sealed interface Op {}
    record Statement(SourceSection section, Map<String, Integer> visible) implements Op {}
    record Constant(Slot target, Object value) implements Op {}
    record Copy(Slot target, Slot value) implements Op {}
    enum Operator {
        IS_HANDLE, SIZE, NEGATE, NOT, STRING, CONDITION, AND, OR, GUARD, RANGE_START, RANGE_END, NO_MATCH, NO_GUARD
    }
    record Unary(Slot target, Operator operator, Slot input, SourceSection location) implements Op {}
    record RecordShape(String name, List<String> fields) {}
    record Construct(Slot target, RecordShape shape, List<Slot> fields) implements Op {}
    record Field(Slot target, Slot receiver, String name, SourceSection location) implements Op {}
    record BinaryOperator(String symbol, SourceSection location) {}
    record Binary(Slot target, BinaryOperator operator, Slot left, Slot right) implements Op {
        // Compiler-generated operations have no guest operator to diagnose.
        Binary(Slot target, String symbol, Slot left, Slot right) {
            this(target, new BinaryOperator(symbol, null), left, right);
        }
    }
    record Invoke(Slot target, FunctionSignature function, List<Slot> arguments, Site site) implements Op {}
    record Await(Slot target, Slot handle, Site site, SourceSection location) implements Op {}
    record Checkpoint(Slot target, Site site, boolean automatic) implements Op {}
    record Receive(Slot target, String type) implements Op {}
    record Propagate(Slot target, Slot value, boolean preserveNone) implements Op {}
    record Return(Slot value) implements Op {}

    // Negative labels are loop headers. Other labels are ordinary forward branches.
    record Label(int id) implements Op {}
    record Jump(Label target) implements Op {}
    record BranchUnless(Slot condition, Label target, SourceRange span) implements Op {}
}
