package com.relang.bytecode;

import com.oracle.truffle.api.source.SourceSection;
import com.relang.bytecode.BytecodePlan.Slot;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker.DeclarationKind;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;
import com.relang.parser.TypeError;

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

    static void validate(BytecodePlan plan) {
        var validator = new StepValidator(plan);
        for (var function : plan.functions()) {
            // Loop bodies are nested inside Repeat operations.
            var ops = BytecodePlan.operations(function.body()).toList();
            ops.forEach(validator::operation);
            if (function.name().equals(BytecodePlan.ENTRY)) validator.result(ops);
        }
    }

    // The protocol has no timer, signal or composite-resolution events.
    private void operation(BytecodePlan.Op op) {
        var managed = switch (op) {
            case BytecodePlan.Receive ignored -> true;
            case BytecodePlan.Invoke call -> switch (call.function().name()) {
                case "timer", "request" -> true;
                case "dispatch" -> {
                    if (holdsAwaitable(call.arguments().get(1).type(), new HashSet<>())) {
                        throw error(call.site().location(), "An action argument cannot contain an awaitable.",
                                "Await it before dispatching the action.");
                    }
                    yield false;
                }
                default -> false;
            };
            // Operands of unknown type may be Booleans. AwaitableTable.combine rejects handles at runtime.
            case BytecodePlan.Binary binary -> switch (binary.operator().kind()) {
                case AND, OR -> binary.target().type() instanceof ReLangType.AwaitableType;
                default -> false;
            };
            default -> false;
        };
        if (managed) throw new IllegalArgumentException("This operation requires a durable worker");
    }

    /** The value of the last statement is the program result, and so is any top-level return. */
    private void result(List<BytecodePlan.Op> ops) {
        var results = new HashSet<Slot>();
        for (var op : ops) {
            if (op instanceof BytecodePlan.Return(Slot value)) results.add(value);
        }
        SourceSection statement = null;
        for (var op : ops) {
            var value = switch (op) {
                case BytecodePlan.Return(Slot returned) -> returned;
                // Each branch copies its last value into an unnamed result slot.
                case BytecodePlan.Copy(Slot target, Slot source) when target.name() == null && results.contains(target) -> source;
                default -> null;
            };
            if (op instanceof BytecodePlan.Statement next) statement = next.section();
            if (value != null && holdsAwaitable(value.type(), new HashSet<>())) {
                throw error(statement, "The program result cannot contain an awaitable.",
                        "Await it, or end the program with another value such as `unit`.");
            }
        }
    }

    private boolean holdsAwaitable(ReLangType type, Set<String> visited) {
        return switch (type) {
            case ReLangType.AwaitableType ignored -> true;
            case ReLangType.OptionalType optional -> holdsAwaitable(optional.inner(), visited);
            case ReLangType.ListType list -> holdsAwaitable(list.element(), visited);
            case ReLangType.MapType map -> holdsAwaitable(map.value(), visited);
            case ReLangType.ProductType product -> product.components().stream().anyMatch(t -> holdsAwaitable(t, visited));
            case ReLangType.UnionType union -> union.alternatives().stream().anyMatch(t -> holdsAwaitable(t, visited));
            case ReLangType.UserType user -> {
                var info = declarations.get(user.name());
                if (info == null || !visited.add(user.name())) yield false;
                // The selected variant can change after resume. Check the entire declared group.
                if (info.kind() == DeclarationKind.SEALED) {
                    yield declarations.values().stream().filter(v -> user.name().equals(v.sealedParent()))
                            .anyMatch(v -> holdsAwaitable(new ReLangType.UserType(v.name()), visited));
                }
                yield info.fields().values().stream().anyMatch(t -> holdsAwaitable(t, visited));
            }
            default -> false;
        };
    }

    private ReLangTypeCheckException error(SourceSection location, String message, String help) {
        var snippet = location.getCharacters().toString().lines().findFirst().orElse("");
        var error = new TypeError(DiagnosticCodes.TYPE_MISMATCH, location.getStartLine(), location.getStartColumn() - 1,
                message, snippet, help);
        var source = location.getSource();
        return new ReLangTypeCheckException(List.of(error), source.getName(), source.getCharacters().toString());
    }
}
