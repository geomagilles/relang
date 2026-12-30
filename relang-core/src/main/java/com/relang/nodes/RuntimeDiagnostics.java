package com.relang.nodes;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.relang.diagnostics.DiagnosticCode;
import com.relang.diagnostics.DiagnosticCodes;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Centralized builders for runtime diagnostics.
 */
public final class RuntimeDiagnostics {
    private static final Pattern TYPE_IDENTIFIER = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");
    private static final int TYPE_PREVIEW_DEPTH = 3;
    private static final int TYPE_PREVIEW_LIST_SIZE = 16;

    private RuntimeDiagnostics() {
        // Utility class
    }

    public static Spec invalidBinaryOperands(String operator, Object left, Object right) {
        return new Spec(
                DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "Cannot apply '" + operator + "' to " + typeName(left) + " and " + typeName(right) + ".",
                "Check the types of both operands."
        );
    }

    public static Spec zeroDivisor(String operator) {
        return new Spec(DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "Integer '" + operator + "' requires a nonzero divisor, got 0.",
                "Check the divisor before evaluating this expression.");
    }

    public static Spec invalidIntParse(Object value) {
        return new Spec(DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "Int.parse requires a String, got " + typeName(value) + ".", "Supply decimal text.");
    }

    public static Spec invalidNegation(Object value, boolean safe) {
        var requirement = safe ? "Unary '-?' requires Int, Float, Duration or none"
                : "Unary '-' requires Int, Float or Duration";
        return new Spec(DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                requirement + ", got " + typeName(value) + ".", "Check the operand type.");
    }

    public static Spec invalidAwaitOperand(Object value) {
        return new Spec(
                DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "await requires an Awaitable value, got " + typeName(value) + ".",
                "Use an Awaitable returned by an operation such as timer."
        );
    }

    public static Spec invalidTypedBinding(String expected, Object value) {
        var actual = bindingTypeName(value, TYPE_PREVIEW_DEPTH);
        if (expected.equals(actual)) actual += " with incompatible contents";
        return new Spec(DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "A typed binding requires " + expected + ", got " + actual + ".",
                "Supply a value with one of the declared types.");
    }

    public static Spec invalidTraversalReceiver(Object value) {
        return new Spec(DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "Traversal requires a List, got " + typeName(value) + ".",
                "Check the collection value before traversal.");
    }

    public static Spec invalidFieldAccess(String fieldName, Object receiver) {
        return new Spec(
                DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "Cannot access field '" + fieldName + "' on value of type " + typeName(receiver) + ".",
                "Use field access only on records that define this field."
        );
    }

    static Spec missingRecordField(String fieldName, String typeName) {
        return new Spec(
                DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "No field '" + fieldName + "' in type '" + typeName + "'.",
                "Check field names against the record type declaration."
        );
    }

    public static Spec rangeBoundMustBeInt(String boundName, Object value) {
        return new Spec(
                DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "Range " + boundName + " must be Int, got " + typeName(value) + ".",
                "Convert the bound to Int before iterating."
        );
    }

    public static Spec logicalOperandMustBeAwaitable(String operator, Object value) {
        return new Spec(DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "Right operand of '" + operator + "' must be Awaitable, got " + typeName(value) + ".",
                "Use two awaitables when combining operations.");
    }

    public static Spec logicalOperandMustBeBool(String operator, Object value) {
        return new Spec(
                DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "Operand of '" + operator + "' must be Bool, got " + typeName(value) + ".",
                operator.equals("not") ? "Use a Bool expression after `not`."
                        : "Use Bool expressions on both sides of `" + operator + "`."
        );
    }

    public static Spec conditionMustBeBool(Object value) {
        return new Spec(
                DiagnosticCodes.RUNTIME_INVALID_CONDITION,
                "Condition must be Bool, got " + typeName(value) + ".",
                "Use a Bool expression in this condition."
        );
    }

    public static Spec nonExhaustiveMatchOnSubject(Object subject) {
        return new Spec(
                DiagnosticCodes.RUNTIME_NON_EXHAUSTIVE_MATCH,
                "Non-exhaustive match: no arm matched value " + String.valueOf(subject) + ".",
                "Add a matching arm or a wildcard `_ -> ...` arm."
        );
    }

    public static Spec nonExhaustiveSubjectlessMatch() {
        return new Spec(
                DiagnosticCodes.RUNTIME_NON_EXHAUSTIVE_MATCH,
                "Non-exhaustive match: no condition was true.",
                "Add a fallback arm `_ -> ...`."
        );
    }

    public static Spec invalidSubjectlessMatchCondition(Object value) {
        return new Spec(
                DiagnosticCodes.RUNTIME_INVALID_CONDITION,
                "Subjectless match arm condition must be Bool, got " + typeName(value) + ".",
                "Return Bool from each subjectless match condition."
        );
    }

    static Spec productIndexOutOfBounds(int index, int size) {
        return new Spec(
                DiagnosticCodes.RUNTIME_INVALID_OPERATION,
                "Product index " + index + " out of bounds (size: " + size + ").",
                "Use an index between 0 and " + Math.max(0, size - 1) + "."
        );
    }

    @TruffleBoundary
    private static String typeName(Object value) {
        var name = commonTypeName(value);
        return name != null ? name : value.getClass().getSimpleName();
    }

    private static String commonTypeName(Object value) {
        return switch (value) {
            case null -> "None";
            case ReLangNone ignored -> "None";
            case Long ignored -> "Int";
            case WideInt ignored -> "Int";
            case Double ignored -> "Float";
            case Boolean ignored -> "Bool";
            case String ignored -> "String";
            case ReLangMap ignored -> "Map";
            case ReLangRecord ignored -> "Record";
            case ReLangProduct ignored -> "Product";
            case ReLangFailure ignored -> "Failure";
            case AwaitableHandle ignored -> "Awaitable";
            default -> null;
        };
    }

    @TruffleBoundary
    private static String bindingTypeName(Object value, int depth) {
        return switch (value) {
            case null -> "Unknown";
            case ReLangBytes ignored -> "Bytes";
            case ReLangDuration ignored -> "Duration";
            case ReLangTimestamp ignored -> "Timestamp";
            case ReLangJson ignored -> "Json";
            case ReLangUnit ignored -> "Unit";
            case ReLangRecord record -> {
                // Host replies can supply their own record tags. Show only a short language identifier.
                var name = record.getTypeName();
                yield name != null && name.length() <= 80 && TYPE_IDENTIFIER.matcher(name).matches()
                        ? "record " + name : "Record";
            }
            case ReLangList list -> listTypeName(list, depth);
            default -> Objects.requireNonNullElse(commonTypeName(value), "Unknown");
        };
    }

    private static String listTypeName(ReLangList list, int depth) {
        var elements = list.elements();
        if (elements.isEmpty()) return "List (empty)";
        // Inspect every element before naming its common type. Keep diagnostic work bounded.
        if (depth == 0 || elements.size() > TYPE_PREVIEW_LIST_SIZE) return "List";
        var elementType = bindingTypeName(elements.getFirst(), depth - 1);
        for (int i = 1; i < elements.size(); i++) {
            if (!elementType.equals(bindingTypeName(elements.get(i), depth - 1))) return "List (mixed element types)";
        }
        return "[" + elementType + "]";
    }

    public record Spec(DiagnosticCode code, String message, String help) {}
}
