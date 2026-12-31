package com.relang.bytecode;

import com.oracle.truffle.api.source.SourceSection;
import com.relang.bytecode.BytecodePlan.Slot;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.TransferRules;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;
import com.relang.parser.TypeError;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reject programs that the step protocol could start but never finish. */
final class StepValidator {
    private final Map<String, UserTypeInfo> declarations;

    private StepValidator(BytecodePlan plan) {
        declarations = plan.declarations();
    }

    static ReLangType validate(BytecodePlan plan) {
        ReLangType scriptResult = null;
        var validator = new StepValidator(plan);
        for (var function : plan.functions()) {
            // Loop bodies are nested inside Repeat operations.
            var ops = BytecodePlan.operations(function.body()).toList();
            var payloads = new HashSet<Integer>();
            // Only propagate through single assignments. A later CHECK_BINDING
            // can replace a dynamically typed local with a handle.
            int[] writes = new int[function.slots().size()];
            for (var op : ops) {
                if (op instanceof BytecodePlan.Await await) payloads.add(await.target().index());
                if (op instanceof BytecodePlan.Value value) writes[value.target().index()]++;
                if (op instanceof BytecodePlan.Field field) writes[field.target().index()]++;
            }
            for (var op : ops) {
                // Transfer checks exclude handles throughout a reply, including its fields and elements.
                switch (op) {
                    case BytecodePlan.Copy copy -> payloadRead(copy.target(), copy.value(), writes, payloads);
                    case BytecodePlan.Field field -> payloadRead(field.target(), field.receiver(), writes, payloads);
                    case BytecodePlan.Binary binary -> {
                        switch (binary.operator().kind()) {
                            case INDEX, SAFE_INDEX, ELEMENT -> payloadRead(binary.target(), binary.left(), writes, payloads);
                            default -> { }
                        }
                    }
                    default -> { }
                }
                validator.operation(op, payloads);
            }
            if (function.name().equals(BytecodePlan.ENTRY)) scriptResult = validator.result(ops);
        }
        return java.util.Objects.requireNonNull(scriptResult);
    }

    private static void payloadRead(Slot target, Slot source, int[] writes, Set<Integer> payloads) {
        if (writes[target.index()] == 1 && payloads.contains(source.index())) payloads.add(target.index());
    }

    private static int productDepth(ReLangType type) {
        if (type instanceof ReLangType.ProductType pair) {
            return 1 + Math.max(productDepth(pair.components().getFirst()), productDepth(pair.components().getLast()));
        }
        if (type instanceof ReLangType.UnionType union) {
            return union.alternatives().stream().mapToInt(StepValidator::productDepth).max().orElse(0);
        }
        return 0;
    }

    private static int positionalDepth(ReLangType type) {
        return switch (type) {
            case ReLangType.OptionalType optional -> positionalDepth(optional.inner());
            case ReLangType.UnionType union ->
                    union.alternatives().stream().mapToInt(StepValidator::positionalDepth).max().orElse(0);
            case ReLangType.ListType list -> itemDepth(list.element());
            default -> 0;
        };
    }

    private static int itemDepth(ReLangType type) {
        return switch (type) {
            case ReLangType.UnionType union ->
                    union.alternatives().stream().mapToInt(StepValidator::itemDepth).max().orElse(0);
            case ReLangType.AwaitableType handle -> productDepth(handle.inner());
            default -> 0;
        };
    }

    // The protocol has no timer or signal events.
    private void operation(BytecodePlan.Op op, Set<Integer> payloads) {
        var managed = switch (op) {
            case BytecodePlan.Receive ignored -> true;
            case BytecodePlan.Unary unary when unary.operator() == BytecodePlan.Operator.CHECK_POSITIONS -> {
                // A later list collection can become active after unrelated commands have been sent.
                if (positionalDepth(unary.input().type()) >= StepProgram.MAX_JOIN_PAIRS) {
                    throw error(unary.location(), "List collection exceeds the step checkpoint nesting limit",
                            "Use at most " + StepProgram.MAX_JOIN_PAIRS + " flat join operands per item or balance nested joins.");
                }
                yield false;
            }
            case BytecodePlan.Coordinate coordination -> {
                if (!coordination.all()) yield false;
                var type = coordination.target().type();
                boolean tooDeep = type instanceof ReLangType.AwaitableType handle
                        ? productDepth(handle.inner()) > StepProgram.MAX_JOIN_PAIRS
                        : coordination.children().size() > StepProgram.MAX_JOIN_PAIRS + 1
                          && coordination.children().stream().noneMatch(child -> payloads.contains(child.index()));
                if (tooDeep) {
                    throw error(coordination.location(), "Join exceeds the step checkpoint nesting limit",
                            "Use at most " + (StepProgram.MAX_JOIN_PAIRS + 1) + " direct operands or balance nested joins.");
                }
                yield false;
            }
            case BytecodePlan.Invoke call -> switch (call.function().name()) {
                case "timer", "request" -> true;
                case "dispatch", "boundAction" -> {
                    if (!TransferRules.transferablePayload(call.arguments().get(1).type(), declarations)) {
                        throw error(call.site().location(), "An action argument cannot contain an awaitable.",
                                "Await it before dispatching the action.");
                    }
                    yield false;
                }
                default -> false;
            };
            default -> false;
        };
        if (managed) throw new IllegalArgumentException("This operation requires a durable worker");
    }

    /** The value of the last statement is the program result, and so is any top-level return. */
    private ReLangType result(List<BytecodePlan.Op> ops) {
        // Lowering ends the script with a synthetic return of the final statement's temporary.
        var last = (BytecodePlan.Return) ops.getLast();
        var alternatives = new ArrayList<ReLangType>();
        SourceSection statement = null;
        for (var op : ops) {
            if (op instanceof BytecodePlan.Statement next) statement = next.section();
            ReLangType type = switch (op) {
                case BytecodePlan.Return(Slot value) when op != last -> value.type();
                case BytecodePlan.Copy(Slot target, Slot source) when target.equals(last.value()) -> source.type();
                case BytecodePlan.Constant constant when constant.target().equals(last.value()) -> new ReLangType.UnitType();
                default -> null;
            };
            if (type == null) continue;
            if (!TransferRules.transferablePayload(type, declarations)) {
                throw error(statement, "The program result cannot contain an awaitable.",
                        "Await it, or end the program with another value such as `unit`.");
            }
            alternatives.add(type);
        }
        return alternatives.isEmpty() ? new ReLangType.UnitType() : ReLangType.union(alternatives);
    }

    private ReLangTypeCheckException error(SourceSection location, String message, String help) {
        var snippet = location.getCharacters().toString().lines().findFirst().orElse("");
        var error = new TypeError(DiagnosticCodes.TYPE_MISMATCH, location.getStartLine(), location.getStartColumn() - 1,
                message, snippet, help);
        var source = location.getSource();
        return new ReLangTypeCheckException(List.of(error), source.getName(), source.getCharacters().toString());
    }
}
