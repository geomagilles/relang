package com.relang.bytecode;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.bytecode.BytecodeRootNode;
import com.oracle.truffle.api.bytecode.ConstantOperand;
import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.bytecode.GenerateBytecode;
import com.oracle.truffle.api.bytecode.LocalAccessor;
import com.oracle.truffle.api.bytecode.Operation;
import com.oracle.truffle.api.bytecode.Variadic;
import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.ReLang;
import com.relang.bytecode.BytecodePlan.BinaryKind;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangList;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.ReLangTimestamp;
import com.relang.nodes.ReLangTypeError;
import com.relang.nodes.ReLangUnit;
import com.relang.nodes.RuntimeDiagnostics;
import com.relang.nodes.ValueTypeCheck;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Operations for the source compiler. Each call receives the current run in argument 0. */
@GenerateBytecode(languageClass = ReLang.class, enableSerialization = true, enableYield = true, enableBlockScoping = false,
        enableTagInstrumentation = true, tagTreeNodeLibrary = BytecodeScopes.class)
public abstract class DurableRoot extends RootNode implements BytecodeRootNode {
    protected DurableRoot(ReLang language, FrameDescriptor descriptor) {
        super(language, descriptor);
    }

    // Debugger metadata belongs to source execution. Step modules store their own function names.
    private transient String name;
    private final transient Map<Integer, Map<String, Integer>> scopes = new HashMap<>();

    final void describe(BytecodePlan.Function function, BytecodeExpressions expressions) {
        // Only materialized slots occupy a Truffle local. Durable slot keys are unchanged.
        var indices = new int[function.slots().size()];
        int next = 1; // local zero holds the resume ID
        for (var slot : function.slots()) {
            if (expressions.get(slot) == null) indices[slot.index()] = next++;
        }
        name = function.name();
        BytecodePlan.operations(function.body()).forEach(op -> {
            if (op instanceof BytecodePlan.Statement statement) {
                var visible = new HashMap<String, Integer>();
                statement.visible().forEach((name, slot) -> visible.put(name, indices[slot]));
                scopes.put(statement.section().getCharIndex(), Map.copyOf(visible));
            }
        });
    }

    @Override public final String getName() { return name; }

    final Map<String, Integer> bindings(SourceSection section) {
        return scopes.getOrDefault(section.getCharIndex(), Map.of());
    }

    enum Manual { INSTANCE }

    @Operation
    public static final class Receive {
        @Specialization static Object run(BytecodeProgram program, String type) {
            return program.handles().receive(type);
        }
    }

    @Operation
    public static final class Unwrap {
        @Specialization static Object run(BytecodeProgram program, Object value, boolean preserveNone) {
            if (value instanceof ReLangNone && !preserveNone) {
                return program.handles().failure("ValueFailed", Map.of("operation", "unwrap"));
            }
            return value;
        }
    }

    @Operation
    public static final class IsFailure {
        @Specialization static boolean run(Object value) { return value instanceof ReLangFailure; }
    }

    record Call(String function, Object[] arguments) {}
    record Waiting(AwaitableHandle handle) {}
    record Suspension(int site, Object pending, Object[] slots) {}

    @Operation
    public static final class Save {
        @Specialization
        static Suspension run(int site, Object pending, @Variadic Object[] slots) {
            return new Suspension(site, pending, slots);
        }
    }

    @Operation
    public static final class Not {
        @Specialization
        static boolean run(boolean value) {
            return !value;
        }
    }

    @Operation
    public static final class Await {
        @Specialization
        static Object run(Object value, SourceSection location) {
            if (!(value instanceof AwaitableHandle handle)) {
                throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidAwaitOperand(value));
            }
            return handle.isPending() ? new Waiting(handle) : handle.observe();
        }
    }

    @Operation
    public static final class Suspended {
        @Specialization
        static boolean run(Object result) {
            return result instanceof Waiting || result instanceof Call || result instanceof Manual
                    || result instanceof ContinuationResult;
        }
    }

    @Operation
    public static final class HasTarget {
        @Specialization static boolean run(long pc) { return pc != 0; }
    }

    @Operation
    @ConstantOperand(type = long.class)
    public static final class BeforeTarget {
        @Specialization static boolean run(long pivot, long pc) { return pc < pivot; }
    }

    @Operation
    public static final class CallDirect {
        @Specialization static Object run(BytecodeProgram program, String name, @Variadic(startOffset = 2) Object[] args) {
            args[0] = program;
            args[1] = 0L;
            return program.callDirect(name, args);
        }
    }

    @Operation
    public static final class Invoke {
        @Specialization
        static Object run(BytecodeProgram program, String name, @Variadic(startOffset = 2) Object[] args) {
            args[0] = program;
            args[1] = 0L;
            return program.invoke(name, args);
        }
    }

    @Operation
    public static final class Construct {
        @Specialization
        static Object run(BytecodePlan.RecordShape shape, @Variadic Object[] values) {
            if (shape.name().equals("<list>")) return new ReLangList(java.util.List.of(values));
            var fields = new LinkedHashMap<String, Object>();
            for (int i = 0; i < values.length; i++) fields.put(shape.fields().get(i), values[i]);
            return new ReLangRecord(shape.name(), fields);
        }
    }

    @Operation
    public static final class ReadField {
        @Specialization
        static Object run(Object receiver, String name, SourceSection location) {
            if (receiver instanceof BytecodeProgram program) {
                var execution = program.handles();
                return switch (name) {
                    case "id" -> execution.executionId();
                    case "createdAt" -> new ReLangTimestamp(execution.createdAt());
                    case "parentId" -> ReLangNone.SINGLETON; // Only root executions can start today.
                    default -> throw new IllegalStateException("Unknown execution field " + name);
                };
            }
            if (receiver instanceof AwaitableHandle handle) {
                try {
                    return handle.member(name);
                } catch (IllegalArgumentException unknownMember) {
                    throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidFieldAccess(name, receiver));
                }
            }
            if (receiver instanceof ReLangFailure failure) return failure.member(name, location);
            if (receiver instanceof ReLangRecord record) return record.getField(name, location);
            throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidFieldAccess(name, receiver));
        }
    }

    @Operation
    @ConstantOperand(type = BytecodePlan.Operator.class)
    @ConstantOperand(type = SourceSection.class, specifyAtEnd = true)
    public static final class Unary {
        @Specialization
        static Object run(BytecodePlan.Operator op, Object value, SourceSection location) {
            return switch (op) {
                case IS_HANDLE -> value instanceof AwaitableHandle;
                case SIZE -> {
                    if (value instanceof ReLangList list) yield (long) list.elements().size();
                    throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidTraversalReceiver(value));
                }
                case NEGATE -> {
                    if (value instanceof Long n) yield -n;
                    if (value instanceof Double n) yield -n;
                    throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidNegation(value));
                }
                case STRING -> value instanceof Double d ? formatDouble(d) : value.toString();
                case RANGE_START, RANGE_END -> {
                    if (value instanceof Long) yield value;
                    var bound = op == BytecodePlan.Operator.RANGE_START ? "start" : "end";
                    throw ReLangTypeError.at(location, RuntimeDiagnostics.rangeBoundMustBeInt(bound, value));
                }
                case NO_MATCH -> throw ReLangTypeError.at(location, RuntimeDiagnostics.nonExhaustiveMatchOnSubject(value));
                case NO_GUARD -> throw ReLangTypeError.at(location, RuntimeDiagnostics.nonExhaustiveSubjectlessMatch());
                case NOT, CONDITION, GUARD, AND, OR -> {
                    if (value instanceof Boolean b) yield op == BytecodePlan.Operator.NOT ? !b : b;
                    var diagnostic = switch (op) {
                        case NOT -> RuntimeDiagnostics.logicalOperandMustBeBool("not", value);
                        case GUARD -> RuntimeDiagnostics.invalidSubjectlessMatchCondition(value);
                        case AND -> RuntimeDiagnostics.logicalOperandMustBeBool("and", value);
                        case OR -> RuntimeDiagnostics.logicalOperandMustBeBool("or", value);
                        default -> RuntimeDiagnostics.conditionMustBeBool(value);
                    };
                    throw ReLangTypeError.at(location, diagnostic);
                }
            };
        }
    }

    @Operation
    @ConstantOperand(type = LocalAccessor.class)
    @ConstantOperand(type = BytecodePlan.BinaryOperator.class)
    public static final class UpdateLocal {
        @Specialization
        static void run(VirtualFrame frame, LocalAccessor slot, BytecodePlan.BinaryOperator operator,
                        Object right, @Bind BytecodeNode node) {
            var left = slot.getObject(node, frame);
            slot.setObject(node, frame, Binary.run(operator, left, right));
        }
    }

    @Operation
    @ConstantOperand(type = BytecodePlan.BinaryOperator.class)
    @ConstantOperand(type = LocalAccessor.class)
    @ConstantOperand(type = Object.class)
    public static final class BinaryLocalConstant {
        @Specialization
        static Object run(VirtualFrame frame, BytecodePlan.BinaryOperator operator, LocalAccessor slot,
                          Object right, @Bind BytecodeNode node) {
            return Binary.run(operator, slot.getObject(node, frame), right);
        }
    }

    @Operation
    @ConstantOperand(type = BytecodePlan.BinaryOperator.class)
    public static final class Binary {
        @Specialization
        static Object run(BytecodePlan.BinaryOperator operator, Object left, Object right) {
            var op = operator.kind();
            if (op == BinaryKind.CHECK_BINDING) return checkBinding(operator.location(), left, (String) right);
            if (op == BinaryKind.ELEMENT) return ((ReLangList) left).elements().get(Math.toIntExact((long) right));
            if (op == BinaryKind.AND || op == BinaryKind.OR) {
                if (left instanceof AwaitableHandle a) {
                    if (right instanceof AwaitableHandle b) return a.owner().combine(op == BinaryKind.AND, a, b);
                    throw ReLangTypeError.at(operator.location(), RuntimeDiagnostics.logicalOperandMustBeAwaitable(op.symbol, right));
                }
                // A Boolean left operand reaches this operation only after the short-circuit test.
                if (left instanceof Boolean && right instanceof Boolean) return right;
                throw ReLangTypeError.at(operator.location(),
                        RuntimeDiagnostics.logicalOperandMustBeBool(op.symbol, left instanceof Boolean ? right : left));
            }
            if (op == BinaryKind.PRODUCT) return ReLangProduct.combine(left, right);
            if (op == BinaryKind.MATCHES) return valuesEqual(left, right);
            if (left instanceof Long a && right instanceof Long b) {
                if ((op == BinaryKind.DIV || op == BinaryKind.MOD) && b == 0) {
                    throw ReLangTypeError.at(operator.location(), RuntimeDiagnostics.zeroDivisor(op.symbol));
                }
                return integers(op, a, b);
            }
            if (left instanceof Number a && right instanceof Number b && op != BinaryKind.MOD) {
                return floats(op, a.doubleValue(), b.doubleValue());
            }
            if (op == BinaryKind.ADD && left instanceof String a && right instanceof String b) return a + b;
            if ((op == BinaryKind.EQ || op == BinaryKind.NE) && comparable(left, right)) {
                return (op == BinaryKind.EQ) == left.equals(right);
            }
            throw ReLangTypeError.at(operator.location(), RuntimeDiagnostics.invalidBinaryOperands(op.symbol, left, right));
        }

        @TruffleBoundary
        private static Object checkBinding(SourceSection location, Object value, String description) {
            var expected = ModuleFile.decodeBindingType(description);
            if (new ValueTypeCheck(expected.declarations(), true).accepts(expected.type(), value)) return value;
            throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidTypedBinding(expected.type().displayName(), value));
        }

        private static boolean comparable(Object left, Object right) {
            return left instanceof ReLangNone && (right instanceof ReLangNone || right instanceof String)
                    || left instanceof String && right instanceof ReLangNone
                    || left instanceof ReLangTimestamp && right instanceof ReLangTimestamp
                    || left instanceof String && right instanceof String
                    || left instanceof Boolean && right instanceof Boolean
                    || left instanceof ReLangProduct && right instanceof ReLangProduct
                    || left instanceof ReLangRecord && right instanceof ReLangRecord;
        }

        private static Object floats(BinaryKind op, double a, double b) {
            return switch (op) {
                case ADD -> a + b;
                case SUB -> a - b;
                case MUL -> a * b;
                case DIV -> a / b;
                case LT -> a < b;
                case LE -> a <= b;
                case GT -> a > b;
                case GE -> a >= b;
                case EQ -> a == b;
                case NE -> a != b;
                default -> throw new UnsupportedOperationException(op.symbol);
            };
        }

        private static Object integers(BinaryKind op, long a, long b) {
            return switch (op) {
                case ADD -> a + b;
                case SUB -> a - b;
                case MUL -> a * b;
                case DIV -> a / b;
                case MOD -> a % b;
                case LT -> a < b;
                case LE -> a <= b;
                case GT -> a > b;
                case GE -> a >= b;
                case EQ -> a == b;
                case NE -> a != b;
                default -> throw new UnsupportedOperationException(op.symbol);
            };
        }
    }

    @TruffleBoundary
    private static String formatDouble(double value) {
        if (value == Math.floor(value) && value >= -0x1p63 && value < 0x1p63) {
            return Long.toString((long) value) + ".0";
        }
        return Double.toString(value);
    }

    private static boolean valuesEqual(Object a, Object b) {
        if (a instanceof Long la && b instanceof Long lb) return la.longValue() == lb.longValue();
        if (a instanceof Double da && b instanceof Double db) return da.doubleValue() == db.doubleValue();
        if (a instanceof Boolean ba && b instanceof Boolean bb) return ba.booleanValue() == bb.booleanValue();
        if (a instanceof String sa && b instanceof String sb) return sa.equals(sb);
        return a instanceof ReLangNone && b instanceof ReLangNone;
    }
}
