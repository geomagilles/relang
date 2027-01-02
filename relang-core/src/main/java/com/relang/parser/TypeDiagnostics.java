package com.relang.parser;

import com.relang.diagnostics.DiagnosticCode;
import com.relang.diagnostics.DiagnosticCodes;

import java.util.HashSet;
import java.util.List;

/**
 * Centralized builders for type-checker diagnostics.
 */
final class TypeDiagnostics {

    private TypeDiagnostics() {
        // Utility class
    }

    static Spec runtimeDeclaration(String name) {
        return new Spec(DiagnosticCodes.TYPE_INVALID_DECLARATION,
                "'" + name + "' is a runtime-owned type", "Choose another name for your declaration.");
    }

    static Spec runtimeConstructor(String name) {
        return new Spec(DiagnosticCodes.TYPE_UNKNOWN_FUNCTION,
                "Only the runtime can construct '" + name + "'",
                "Inspect a failure from an operation or return a business outcome as data.");
    }

    static Spec awaitableArity() {
        return new Spec(DiagnosticCodes.TYPE_INVALID_DECLARATION, "Awaitable requires exactly two type arguments",
                "Use Awaitable<T, S> for a visible source or *T to hide it.");
    }

    static Spec invalidUnwrap(ReLangType operand, boolean fallible, boolean selecting) {
        var help = switch (operand) {
            case ReLangType.AwaitableType handle when selecting ->
                    "The `!` binds to the handle before `wait`. " + (handle.source() == null
                            ? "Keep the source visible before selecting the handle."
                            : "Use `wait task` to select the handle or `wait task catch return` to propagate failure.");
            case ReLangType.AwaitableType handle ->
                    "The `!` binds to the handle before `await`. " + handleUnwrapHelp(handle.inner());
            case ReLangType.UnknownType ignored ->
                    "Give the value an explicit optional type before unwrapping it.";
            default -> fallible
                    ? "Use `result catch return` to propagate failure or `result catch fallback` to recover locally."
                    : "Remove `!` or apply it to an optional value.";
        };
        return new Spec(DiagnosticCodes.TYPE_INVALID_OPERATOR,
                "Postfix `!` requires an optional value, found " + operand.displayName(), help);
    }

    private static String handleUnwrapHelp(ReLangType reply) {
        if (reply instanceof ReLangType.UnknownType) {
            return "Give the reply an explicit optional type first, for example `let reply: !Int? = await task`.";
        }
        var successes = new HashSet<ReLangType>();
        ReLangType.collectAlternatives(reply, successes);
        successes.removeIf(ReLangTypeChecker::isFailure);
        if (successes.remove(ReLangType.NoneType.INSTANCE) && !successes.isEmpty()) {
            return "Use `(await task catch return)!` to unwrap an optional reply.";
        }
        return "Use `await task` to wait or `await task catch return` to propagate failure.";
    }

    static Spec unwrapNone() {
        return new Spec(DiagnosticCodes.TYPE_INVALID_OPERATOR, "Cannot unwrap a None-only operand",
                "Use an optional value with a present alternative or supply a fallback with `??`.");
    }

    static Spec notTransferable(ReLangType type) {
        return new Spec(DiagnosticCodes.TYPE_NOT_TRANSFERABLE,
                "Cannot transfer a value of type " + type.displayName(),
                "Keep handles local. Send only data, including in empty collections and inactive alternatives.");
    }

    static Spec unsupportedCast(ReLangType operand, String operator, ReLangType target) {
        String help;
        if (operator.equals("as") && operand instanceof ReLangType.OptionalType optional
                && (optional.inner().equals(target) || optional.inner().isNumeric() && target.isNumeric())) {
            help = "Use `as?` to convert an optional operand.";
        } else if (ReLangTypeChecker.hasUnknownValue(operand)) {
            help = "Give the operand a checked type before converting it.";
        } else if (operand.unwrapOptional() instanceof ReLangType.JsonType) {
            help = "Decode Json into a concrete record with supported field types.";
        } else {
            help = "Use the same type or convert between Int and Float.";
        }
        return new Spec(DiagnosticCodes.TYPE_INVALID_CAST,
                "Unsupported conversion: " + operand.displayName() + " " + operator + " " + target.displayName(), help);
    }

    static Spec invalidDecode(ReLangType operand, String operator, ReLangType target, String problem) {
        return new Spec(DiagnosticCodes.TYPE_INVALID_CAST,
                "Unsupported conversion: " + operand.displayName() + " " + operator + " " + target.displayName(),
                problem == null ? "Use `as?` to decode an optional Json operand." : problem);
    }

    static Spec literalOutOfRange(String type) {
        return new Spec(DiagnosticCodes.TYPE_LITERAL_OUT_OF_RANGE, type + " literal out of range",
                "Use a signed 64-bit value" + (type.equals("Duration") ? " in milliseconds." : "."));
    }

    static Spec invalidConstant() {
        return new Spec(DiagnosticCodes.TYPE_INVALID_DECLARATION,
                "A constant requires a scalar literal without interpolation",
                "Use a literal or move the expression into a function.");
    }

    static Spec immutableConstant(String name) {
        return new Spec(DiagnosticCodes.TYPE_IMMUTABLE_BINDING, "Cannot reassign constant '" + name + "'",
                "Declare a separate mutable local with `var`.");
    }

    static Spec typeExpansionLimit() {
        return new Spec(DiagnosticCodes.TYPE_INVALID_DECLARATION,
                "Expanded type exceeds " + TypeExpansionLimit.MAX_NODES + " nodes or " + TypeExpansionLimit.MAX_DEPTH + " levels",
                "Reduce type nesting or repeated alias expansion.");
    }

    static Spec recursiveAlias(String name) {
        return new Spec(DiagnosticCodes.TYPE_INVALID_DECLARATION, "Recursive type alias '" + name + "'",
                "Remove the cycle in the alias definitions.");
    }

    static Spec unknownProductBinding(boolean loop) {
        return new Spec(DiagnosticCodes.TYPE_MISMATCH, "The product type of this value is unknown",
                loop ? "Declare the list before the loop with an explicit element type, for example `let pairs: [Int & Int] = ...`."
                        : "Annotate the binding with the expected product type, for example `let (a & b): Int & Int = ...`.");
    }

    static Spec invalidProductBinding(ReLangType type) {
        return new Spec(DiagnosticCodes.TYPE_MISMATCH, "Product binding does not match " + type.displayName(),
                "Match the order and nesting of the product components.");
    }

    static Spec duplicateDeclaration(String kind, String name) {
        return new Spec(DiagnosticCodes.TYPE_INVALID_DECLARATION, kind + " '" + name + "' is already defined",
                "Choose a unique name for this declaration.");
    }

    static Spec missingTypeAnnotation(String parameterName) {
        return new Spec(
                DiagnosticCodes.TYPE_MISSING_TYPE_ANNOTATION,
                "Parameter '" + parameterName + "' must have a type annotation",
                "Add an explicit type, for example `" + parameterName + ": Int`."
        );
    }

    static Spec fieldDefaultExit(String operation) {
        return new Spec(DiagnosticCodes.TYPE_INVALID_DECLARATION,
                "Cannot exit a field default with '" + operation + "'",
                "Provide the field value directly or handle the early exit in a function.");
    }

    static Spec returnTypeMismatch(ReLangType expected, ReLangType actual) {
        return new Spec(
                DiagnosticCodes.TYPE_MISMATCH,
                "Return type mismatch: expected " + expected.displayName() + " but got " + actual.displayName(),
                "Update the return expression or change the function return type annotation."
        ).types(expected, actual);
    }

    static Spec invalidNegationOperand(ReLangType operand) {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_OPERATOR,
                "Cannot negate type " + operand.displayName() + ", expected Int, Float or Duration",
                "Use `-` only on Int, Float or Duration expressions."
        );
    }

    static Spec invalidSafeNegation(ReLangType operand) {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_OPERATOR,
                "Operator '-?' cannot infer a single negatable type from " + operand.displayName(),
                "Use Int, Float, Duration or an optional of one of those types."
        );
    }

    static Spec invalidNotOperand(ReLangType operand) {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_OPERATOR,
                "Operator 'not' requires Bool, got " + operand.displayName(),
                "Convert the expression to Bool before using `not`."
        );
    }

    static Spec unknownOperator(String operator) {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_OPERATOR,
                "Unknown operator: " + operator,
                "Use a valid ReLang operator."
        );
    }

    static Spec invalidBinaryOperator(String operator, ReLangType left, ReLangType right, String help) {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_OPERATOR,
                "Operator '" + operator + "' cannot be applied to " + left.displayName() + " and " + right.displayName(),
                help
        );
    }

    static Spec invalidModuloOperands(ReLangType left, ReLangType right) {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_OPERATOR,
                "Operator '%' can only be applied to Int, got " + left.displayName() + " and " + right.displayName(),
                "Convert both operands to Int before using `%`."
        );
    }

    static Spec logicalOperandMustBeBool(String operator, ReLangType actual) {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_OPERATOR,
                "Operator '" + operator + "' requires Bool operands, got " + actual.displayName(),
                "Convert both operands to Bool before using `" + operator + "`."
        );
    }

    static Spec undefinedVariable(String name, boolean assignment) {
        return new Spec(
                DiagnosticCodes.TYPE_UNDEFINED_VARIABLE,
                "Undefined variable '" + name + "'",
                "Declare it first with `" + (assignment ? "var " : "let ") + name + " = ...`."
        );
    }

    static Spec outOfScopeVariable(String name) {
        return new Spec(
                DiagnosticCodes.TYPE_OUT_OF_SCOPE_VARIABLE,
                "Variable '" + name + "' is out of scope",
                "Move the declaration to an outer scope or use the variable inside its declaring block."
        );
    }

    static Spec missingReducerInitial() {
        return new Spec(DiagnosticCodes.TYPE_ARITY_MISMATCH, "A reduction needs an initial value",
                "Use `reduce(initial) { accumulator, item -> ... }`.");
    }

    static Spec accumulatorMismatch(ReLangType expected, ReLangType actual) {
        return collection("Expected an accumulator of type " + expected.displayName() + ", got " + actual.displayName(),
                "The initial value and body result must both fit the accumulator parameter.").types(expected, actual);
    }

    static Spec invalidSortKey(ReLangType actual) {
        return collection("Expected a single ordering type (Int, Float or String), got " + actual.displayName(),
                "Use sortedBy with a selector that returns the same ordering type for every element.");
    }

    static Spec traversalParameterCount(String method) {
        if (method.equals("reduce")) {
            return new Spec(DiagnosticCodes.TYPE_ARITY_MISMATCH, "The reduce body requires two parameters",
                    "Name the accumulator first and the list element second.");
        }
        return new Spec(DiagnosticCodes.TYPE_ARITY_MISMATCH, "The " + method + " body accepts one parameter",
                "Name the list element once or use the implicit parameter `it`.");
    }

    static Spec trailingLambda(String name, boolean constructor) {
        return new Spec(DiagnosticCodes.UNSUPPORTED_CONSTRUCT, "A trailing lambda is not supported on '" + name + "'",
                constructor ? "Construct the value with parentheses and pass fields as arguments."
                        : "Only built-in operations with a lambda parameter accept a trailing lambda.");
    }

    static Spec aliasWithoutConstructor(String name, boolean union) {
        return new Spec(DiagnosticCodes.TYPE_UNKNOWN_FUNCTION,
                "Type alias `" + name + "` has no constructor",
                union ? "Use a value of one alternative, such as a concrete record constructor."
                        : "Supply a value of the underlying type.");
    }

    static Spec invalidSpawnTarget() {
        return new Spec(DiagnosticCodes.TYPE_INVALID_DECLARATION, "Expected a named function after `spawn`",
                "Declare a function with `fn` and spawn a call to that function.");
    }

    static Spec spawnDefaultExit(String parameter) {
        return new Spec(DiagnosticCodes.TYPE_INVALID_DECLARATION,
                "Default for '" + parameter + "' can return before the child is created",
                "Supply '" + parameter + "' explicitly or move the early return into the child body.");
    }

    static Spec unknownSpawnResult() {
        return new Spec(DiagnosticCodes.TYPE_NOT_TRANSFERABLE, "Cannot verify the child result type",
                "Declare a transferable return type on the spawned function.");
    }

    static Spec unknownFunction(String functionName) {
        return new Spec(
                DiagnosticCodes.TYPE_UNKNOWN_FUNCTION,
                "Unknown function: " + functionName,
                "Check the function name spelling or declare `" + functionName + "` before calling it."
        );
    }

    static Spec unknownNamedArgument(String functionName, String argumentName, String expectedSignature) {
        return new Spec(
                DiagnosticCodes.TYPE_UNKNOWN_NAMED_ARGUMENT,
                "Unknown named argument '" + argumentName + "' for function '" + functionName + "'",
                "Use one of the declared parameter names. Expected signature: " + expectedSignature
        );
    }

    static Spec duplicateNamedArgument(String functionName, String argumentName, String expectedSignature) {
        return new Spec(
                DiagnosticCodes.TYPE_UNKNOWN_NAMED_ARGUMENT,
                "Argument '" + argumentName + "' is provided more than once in call to '" + functionName + "'",
                "Pass each parameter only once. Expected signature: " + expectedSignature
        );
    }

    static Spec positionalAfterNamedArgument(String functionName, String expectedSignature) {
        return new Spec(
                DiagnosticCodes.TYPE_UNKNOWN_NAMED_ARGUMENT,
                "Positional argument cannot appear after named arguments in call to '" + functionName + "'",
                "Move positional arguments before named arguments. Expected signature: " + expectedSignature
        );
    }

    static Spec missingArguments(String functionName, int required, int actual, String expectedSignature,
                                 List<String> missing) {
        var params = "'" + String.join("', '", missing) + "'";
        var message = actual < required
                ? "Function '" + functionName + "' requires at least " + required + " arguments, got " + actual
                        + ". Missing " + params
                : "Call to '" + functionName + "' omits " + (missing.size() == 1 ? "required argument " : "required arguments ") + params;
        return new Spec(
                DiagnosticCodes.TYPE_ARITY_MISMATCH,
                message,
                "Supply " + params + ". Expected signature: " + expectedSignature
        );
    }

    static Spec overloadResolution(String functionName, List<String> signatures, boolean ambiguous) {
        var problem = ambiguous ? "Ambiguous call to '" : "No matching signature for '";
        return new Spec(ambiguous ? DiagnosticCodes.TYPE_AMBIGUOUS_CALL : DiagnosticCodes.TYPE_NO_MATCHING_SIGNATURE,
                problem + functionName + "'",
                "Use arguments that match exactly one signature: " + String.join(" or ", signatures) + ".");
    }

    static Spec reservedAction(String action) {
        var module = action.substring(0, action.indexOf('.'));
        return new Spec(DiagnosticCodes.TYPE_NO_MATCHING_SIGNATURE,
                "Only the " + module + " adapter can bind '" + action + "'",
                "Import the " + module + " module and call its typed function.");
    }

    static Spec boundAction(String expected) {
        return new Spec(DiagnosticCodes.TYPE_NO_MATCHING_SIGNATURE,
                "This argument requires the literal action name \"" + expected + "\"",
                "Use the action that accepts this argument.");
    }

    static Spec bindingRecord(String action, String name) {
        return new Spec(DiagnosticCodes.TYPE_INVALID_DECLARATION,
                "Missing or incompatible record '" + name + "' for '" + action + "'",
                "Check the record's fields and their declared types against the binding.");
    }

    static Spec methodArity(String method, int expected, int actual) {
        var parameters = switch (expected) {
            case 2 -> "key, value";
            case 1 -> "value";
            default -> "";
        };
        return new Spec(DiagnosticCodes.TYPE_ARITY_MISMATCH,
                "Method '" + method + "' expects " + expected + (expected == 1 ? " argument" : " arguments")
                        + ", got " + actual,
                "Use " + method + "(" + parameters + ").");
    }

    static Spec arityAtMost(String functionName, int maximum, int actual, String expectedSignature) {
        return new Spec(
                DiagnosticCodes.TYPE_ARITY_MISMATCH,
                "Function '" + functionName + "' accepts at most " + maximum + " arguments, got " + actual,
                "Remove extra arguments or update the function signature. Expected signature: " + expectedSignature
        );
    }

    static Spec argumentTypeMismatch(String functionName, String label, ReLangType expected, ReLangType actual) {
        return new Spec(
                DiagnosticCodes.TYPE_MISMATCH,
                "Argument " + label + " of '" + functionName + "': expected "
                        + expected.displayName() + " but got " + actual.displayName(),
                "Update argument " + label + " to type " + expected.displayName() + "."
        ).types(expected, actual);
    }

    static Spec recursiveReturnTypeInference(String functionName) {
        return new Spec(
                DiagnosticCodes.TYPE_RETURN_TYPE_INFERENCE,
                "Cannot infer return type for recursive function '" + functionName + "'; add explicit return type annotation",
                "Add an explicit return type to `fn " + functionName + "(...)`."
        );
    }

    static Spec catchReturnMismatch(ReLangType expected, ReLangType failure) {
        return new Spec(DiagnosticCodes.TYPE_MISMATCH,
                "`catch return` would return " + failure.displayName() + " from a function returning " + expected.displayName(),
                "Recover locally with `catch fallback` or allow `Failure` in the function result.").types(expected, failure);
    }

    static Spec invalidCatchOperand(ReLangType actual, boolean afterReturn) {
        if (afterReturn) {
            return new Spec(DiagnosticCodes.TYPE_INVALID_OPERATOR,
                    "The preceding `catch return` leaves no failure to handle.",
                    "Use `a() catch b() catch return` if the backup can fail, or just `a() catch b()` if it cannot.");
        }
        return new Spec(DiagnosticCodes.TYPE_INVALID_OPERATOR,
                "Cannot catch a failure on type " + actual.displayName(),
                "Use `catch` on a value that can be a Failure. Use `??` for absence.");
    }

    static Spec unknownSelection() {
        return new Spec(DiagnosticCodes.TYPE_INVALID_AWAIT, "Cannot wait on a value of unknown type",
                "Apply `wait` to the original operation handle.");
    }

    static Spec hiddenSource() {
        return new Spec(DiagnosticCodes.TYPE_INVALID_AWAIT, "Cannot wait on a handle with a hidden source",
                "Use `await` to collect the result or preserve the source type with `Awaitable<T, S>`.");
    }

    static Spec invalidAwaitList(ReLangType.ListType list) {
        return new Spec(DiagnosticCodes.TYPE_INVALID_AWAIT,
                "Cannot collect a list with element type " + list.element().displayName(),
                "Use a list of handles. Unwrap optional handles or branch on absence before adding them.");
    }

    static Spec invalidAwaitOperand(String prefix, ReLangType actual) {
        if (prefix.equals("wait") && actual instanceof ReLangType.ListType) {
            return new Spec(DiagnosticCodes.TYPE_INVALID_AWAIT, "Cannot wait on a list",
                    "Use `await` to collect a list of handles or `wait` on an individual visible source.");
        }
        return new Spec(DiagnosticCodes.TYPE_INVALID_AWAIT,
                "Cannot " + prefix + " non-awaitable type " + actual.displayName(),
                prefix.equals("wait") ? "Use `wait` on a handle with a visible source."
                        : "Use `await` on a handle or a selection.");
    }

    static Spec unknownExecutionField(String fieldName) {
        return new Spec(DiagnosticCodes.TYPE_UNKNOWN_FIELD, "Unknown execution field '" + fieldName + "'",
                "Use `self.id`, `self.parentId` or `self.createdAt`.");
    }

    static Spec unknownFieldInType(String fieldName, String typeName) {
        return new Spec(
                DiagnosticCodes.TYPE_UNKNOWN_FIELD,
                "No field '" + fieldName + "' in type " + typeName,
                "Check field name spelling or update type `" + typeName + "`."
        );
    }

    static Spec removedAwaitables() {
        return new Spec(DiagnosticCodes.TYPE_UNKNOWN_FIELD, "Cannot inspect operands with awaitables()",
                "Keep the original handles. Use `wait` to select the winning handle or joined handles.");
    }

    static Spec invalidCancellation(ReLangType receiver) {
        return new Spec(DiagnosticCodes.TYPE_UNKNOWN_FIELD,
                "Cannot cancel " + receiver.displayName(),
                "Call `cancel()` on a handle or a list of handles.");
    }

    static Spec unknownFieldOnType(String fieldName, ReLangType receiverType) {
        return new Spec(
                DiagnosticCodes.TYPE_UNKNOWN_FIELD,
                "Cannot access field '" + fieldName + "' on type " + receiverType.displayName(),
                "Use field access only on record values with the requested field."
        );
    }

    static Spec unknownType(String typeName) {
        return new Spec(
                DiagnosticCodes.TYPE_UNKNOWN_TYPE,
                "Unknown type: " + typeName,
                "Declare `type " + typeName + " { ... }` before using it."
        );
    }

    static Spec unknownFieldInConstruction(String fieldName, String typeName) {
        return new Spec(
                DiagnosticCodes.TYPE_UNKNOWN_FIELD,
                "Unknown field '" + fieldName + "' in type " + typeName,
                "Remove `" + fieldName + "` or add it to type `" + typeName + "`."
        );
    }

    static Spec fieldTypeMismatch(String fieldName, ReLangType expected, ReLangType actual) {
        return new Spec(
                DiagnosticCodes.TYPE_MISMATCH,
                "Field '" + fieldName + "': expected " + expected.displayName() + " but got " + actual.displayName(),
                "Update `" + fieldName + "` to type " + expected.displayName() + "."
        ).types(expected, actual);
    }

    static Spec missingField(String fieldName, String typeName) {
        return new Spec(
                DiagnosticCodes.TYPE_MISSING_FIELD,
                "Missing field '" + fieldName + "' in " + typeName + " construction",
                "Provide `" + fieldName + ": ...` in the constructor."
        );
    }

    static Spec componentMismatch(ReLangType expected, ReLangType actual) {
        return new Spec(DiagnosticCodes.TYPE_MISMATCH,
                "Cannot assign " + actual.displayName() + " to component of type " + expected.displayName(),
                "Use a value compatible with " + expected.displayName() + ".").types(expected, actual);
    }

    static Spec recordBindingMismatch(ReLangType actual) {
        return new Spec(
                DiagnosticCodes.TYPE_MISMATCH,
                "Record binding requires a concrete record or signal, found " + actual.displayName(),
                "Narrow the value to a single record type before extracting fields."
        );
    }

    static Spec declaredAssignmentMismatch(ReLangType declared, ReLangType actual) {
        return new Spec(
                DiagnosticCodes.TYPE_MISMATCH,
                "Cannot assign " + actual.displayName() + " to variable of declared type " + declared.displayName(),
                "Use a value compatible with " + declared.displayName() + "."
        ).types(declared, actual);
    }

    static Spec immutableParameterReassignment(String name) {
        return new Spec(
                DiagnosticCodes.TYPE_IMMUTABLE_PARAMETER,
                "Cannot reassign parameter '" + name + "'",
                "Introduce a mutable copy with `var " + name + " = " + name + "` before assigning to it."
        );
    }

    static Spec immutableBinding(String name, boolean loop) {
        return new Spec(
                DiagnosticCodes.TYPE_IMMUTABLE_BINDING,
                loop ? "Cannot reassign loop variable '" + name + "'" : "Cannot reassign immutable binding '" + name + "'",
                loop ? "Declare a separate mutable local with `var`." : "Use `var` to declare a mutable binding."
        );
    }

    static Spec assignmentMismatch(ReLangType expected, ReLangType actual) {
        return new Spec(
                DiagnosticCodes.TYPE_MISMATCH,
                "Cannot assign " + actual.displayName() + " to variable of type " + expected.displayName(),
                "Use a value compatible with " + expected.displayName() + "."
        ).types(expected, actual);
    }

    static Spec invalidCondition(String keyword, ReLangType conditionType) {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_CONDITION,
                "Condition must be Bool, got " + conditionType.displayName(),
                "Change the `" + keyword + "` condition to a Bool expression."
        ).types(ReLangType.BoolType.INSTANCE, conditionType);
    }

    static Spec breakOutsideLoop() {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_CONTROL_FLOW,
                "`break` can only be used inside a loop",
                "Use `break` inside `while` or `for`, or remove it."
        );
    }

    static Spec continueOutsideLoop() {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_CONTROL_FLOW,
                "`continue` can only be used inside a loop",
                "Use `continue` inside `while` or `for`, or remove it."
        );
    }

    static Spec dispatchLimit(ReLangType expected, ReLangType actual) {
        return collection("Expected an Int dispatch limit, got " + actual.displayName(),
                "Use a positive Int. A zero or negative limit causes a panic.").types(expected, actual);
    }

    static Spec invalidSelector(ReLangType expected, ReLangType actual) {
        return new Spec(DiagnosticCodes.TYPE_MISMATCH,
                "List index or slice bound must be " + expected.displayName() + ", got " + actual.displayName(),
                "Use an Int selector. With `?[` the selector may also be absent.").types(expected, actual);
    }

    static Spec collection(String message, String help) {
        return new Spec(DiagnosticCodes.TYPE_MISMATCH, message, help);
    }

    static Spec invalidListReceiver(ReLangType actual, boolean safe) {
        return new Spec(DiagnosticCodes.TYPE_MISMATCH,
                "Expected " + (safe ? "a list or optional list" : "a present list") + ", got " + actual.displayName(),
                safe ? "Give the receiver a list type such as `[Int]?`." : "Check the receiver for absence or use optional navigation.");
    }

    static Spec listElementMismatch(ReLangType expected, ReLangType actual) {
        return new Spec(DiagnosticCodes.TYPE_MISMATCH,
                "Expected list element of type " + expected.displayName() + ", got " + actual.displayName(),
                "Use compatible elements or declare a union element type.").types(expected, actual);
    }

    static Spec untypedList() {
        return untypedList("Int");
    }

    static Spec untypedList(String example) {
        return new Spec(DiagnosticCodes.TYPE_MISMATCH,
                "Cannot infer the element type of an empty list",
                "Provide the element type, for example `let xs: [" + example + "] = []`.");
    }

    static Spec invalidLoopList(ReLangType type) {
        return new Spec(DiagnosticCodes.TYPE_MISMATCH, "for requires a list, got " + type.displayName(),
                "Use a list or an integer range after `in`.");
    }

    static Spec untypedLoopList() {
        return new Spec(DiagnosticCodes.TYPE_MISMATCH,
                "Cannot infer the element type for this loop because an empty list has no known element type",
                "Declare the list before the loop with an explicit type such as `[Int]` or `[[Int]]`.");
    }

    static Spec invalidRangeBound(String label, ReLangType boundType) {
        return new Spec(
                DiagnosticCodes.TYPE_MISMATCH,
                label + " must be Int, got " + boundType.displayName(),
                "Use Int values for range bounds."
        ).types(ReLangType.IntType.INSTANCE, boundType);
    }

    static Spec incompleteMatch(List<String> missing) {
        return new Spec(DiagnosticCodes.TYPE_INCOMPLETE_MATCH,
                missing.isEmpty() ? "Subjectless match requires a final wildcard"
                        : "Non-exhaustive match. Missing: " + String.join(", ", missing),
                missing.isEmpty() ? "End the conditions with an explicit '_' arm."
                        : "Handle each missing case or choose a final '_' arm.");
    }

    static Spec ambiguousTypeTest() {
        return new Spec(DiagnosticCodes.TYPE_INVALID_MATCH_PATTERN, "This test cannot distinguish the possible payload types",
                "Use one known payload type. Pending handles and empty collections do not reveal it.");
    }

    static Spec invalidPattern() {
        return new Spec(DiagnosticCodes.TYPE_INVALID_MATCH_PATTERN, "Expected a literal, binding, type test or product pattern",
                "Bind the complete value with 'name: Type' and destructure it in the arm body. Use a subjectless match for conditions.");
    }

    static Spec misplacedWildcard() {
        return new Spec(DiagnosticCodes.TYPE_INVALID_MATCH_PATTERN, "The wildcard must be the last match arm",
                "Move this arm after the other cases.");
    }

    static Spec invalidSubjectlessMatchPattern(ReLangType patternType) {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_MATCH_PATTERN,
                "Subjectless match pattern must be Bool, got " + patternType.displayName(),
                "Use a Bool expression in each pattern arm."
        );
    }

    static Spec strayDollar() {
        return new Spec(DiagnosticCodes.TYPE_INVALID_INTERPOLATION,
                "Expected a name or braced expression after '$'", "Escape a literal dollar with \\$.");
    }

    static Spec unclosedInterpolation() {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_INTERPOLATION,
                "Unclosed interpolation in string",
                "Close interpolation with `}`."
        );
    }

    static Spec invalidInterpolationExpression(String expressionText) {
        return new Spec(
                DiagnosticCodes.TYPE_INVALID_INTERPOLATION,
                "Invalid expression in string interpolation: " + expressionText,
                "Use a valid ReLang expression inside `${...}`."
        );
    }

    record Spec(DiagnosticCode code, String message, String help, String expected, String actual) {
        Spec(DiagnosticCode code, String message, String help) {
            this(code, message, help, null, null);
        }

        Spec types(ReLangType target, ReLangType value) {
            var advice = help;
            if (target instanceof ReLangType.IntType && value instanceof ReLangType.FloatType) {
                advice = "Use an Int value. Converting Float to Int requires a finite, integral value.";
            } else if (target instanceof ReLangType.FloatType && value instanceof ReLangType.IntType) {
                advice = "Converting Int to Float can round large integers. Choose the conversion explicitly.";
            }
            return new Spec(code, message, advice, target.displayName(), value.displayName());
        }
    }
}
