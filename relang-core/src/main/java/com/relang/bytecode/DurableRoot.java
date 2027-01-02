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
import com.relang.nodes.ExactTime;
import com.relang.nodes.GuestPanic;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.JsonRecordDecoder;
import com.relang.nodes.ReLangDuration;
import com.relang.nodes.WideInt;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangJson;
import com.relang.nodes.ReLangList;
import com.relang.nodes.ReLangMap;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.ReLangTimestamp;
import com.relang.nodes.ReLangTypeError;
import com.relang.nodes.ReLangUnit;
import com.relang.nodes.RuntimeDiagnostics;
import com.relang.nodes.ValueEquality;
import com.relang.nodes.ValueTypeCheck;

import java.math.BigDecimal;
import java.util.ArrayList;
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

    @Operation
    public static final class LimitDispatch {
        @Specialization static Object run(BytecodeProgram program, Object targets, Object limit, SourceSection location) {
            return program.handles().concurrency(targets, limit, location);
        }
    }

    @Operation
    public static final class CancelWork {
        @Specialization static Object run(BytecodeProgram program, Object targets) {
            program.handles().cancel(targets);
            return ReLangUnit.SINGLETON;
        }
    }

    @Operation
    public static final class Receive {
        @Specialization static Object run(BytecodeProgram program, String type) {
            return program.handles().receive(type);
        }
    }

    @Operation
    public static final class Unwrap {
        @Specialization static Object run(SourceSection location, Object value) {
            if (value instanceof ReLangNone) {
                throw GuestPanic.at(location, GuestPanic.Code.ABSENT_OPTIONAL);
            }
            return value;
        }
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
            // A failed acquisition or absent selection has no operation to observe.
            if (value instanceof ReLangFailure || value == ReLangNone.SINGLETON) return value;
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
            return result instanceof Waiting || result instanceof Call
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
        static Object run(BytecodeProgram program, String name, SourceSection location,
                          @Variadic(startOffset = 2) Object[] args) {
            args[0] = program;
            args[1] = 0L;
            return program.invoke(name, location, args);
        }
    }

    @Operation
    public static final class Coordinate {
        @Specialization
        @TruffleBoundary
        static Object run(boolean all, SourceSection location, @Variadic Object[] values) {
            var children = new java.util.ArrayList<AwaitableHandle>(values.length);
            for (var value : values) {
                if (!(value instanceof AwaitableHandle handle)) {
                    throw ReLangTypeError.at(location,
                            RuntimeDiagnostics.logicalOperandMustBeAwaitable(all ? "and" : "or", value));
                }
                children.add(handle);
            }
            return children.getFirst().owner().combine(all, children);
        }
    }

    @Operation
    public static final class Construct {
        @Specialization
        static Object run(BytecodePlan.RecordShape shape, @Variadic Object[] values) {
            if (shape.name().equals("<list>")) return new ReLangList(java.util.List.of(values));
            if (shape.name().equals("<json>")) return ReLangJson.construct(false, values);
            if (shape.name().equals("<jsonArray>")) return ReLangJson.construct(true, values);
            if (shape.name().equals("<intMap>") || shape.name().equals("<stringMap>")) {
                var entries = new LinkedHashMap<Object, Object>();
                for (int i = 0; i < values.length; i += 2) entries.put(values[i], values[i + 1]);
                return new ReLangMap(shape.name().equals("<intMap>")
                        ? ReLangMap.KeyKind.INT : ReLangMap.KeyKind.STRING, entries);
            }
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
                    case "parentId" -> execution.parentId() == null ? ReLangNone.SINGLETON : execution.parentId();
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
        @TruffleBoundary
        private static ReLangList checkPositions(ReLangList list, SourceSection location) {
            for (var item : list.elements()) {
                if (!(item instanceof AwaitableHandle)) {
                    throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidTypedBinding("an awaitable handle", item));
                }
            }
            return list;
        }

        @TruffleBoundary
        private static ReLangList collectPositions(ReLangList list) {
            return new ReLangList(list.elements().stream().map(item -> ((AwaitableHandle) item).getResult()).toList());
        }

        @TruffleBoundary
        private static Object selectSource(Object value) {
            if (!(value instanceof AwaitableHandle handle)) return value;
            var operation = handle.operation();
            return switch (operation.kind()) {
                case AND -> ReLangProduct.fold(operation.children().stream().map(handle.owner()::get).toList());
                case OR -> handle.owner().get(operation.winner());
                default -> value;
            };
        }

        @Specialization
        static Object run(BytecodePlan.Operator op, Object value, SourceSection location) {
            Object result = switch (op) {
                case JSON_VALUE -> ReLangJson.insert(value, location);
                case SELECT_SOURCE -> selectSource(value);
                case IS_LIST -> value instanceof ReLangList;
                case CHECK_POSITIONS -> checkPositions((ReLangList) value, location);
                case COLLECT_POSITIONS -> collectPositions((ReLangList) value);
                case AND_HANDLE, OR_HANDLE -> {
                    if (!(value instanceof AwaitableHandle)) {
                        throw ReLangTypeError.at(location, RuntimeDiagnostics.logicalOperandMustBeAwaitable(
                                op == BytecodePlan.Operator.AND_HANDLE ? "and" : "or", value));
                    }
                    yield value;
                }
                case IS_HANDLE -> value instanceof AwaitableHandle;
                case IS_PRODUCT -> value instanceof ReLangProduct;
                case PRODUCT_LEFT, PRODUCT_RIGHT -> {
                    if (!(value instanceof ReLangProduct pair)) {
                        throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidTypedBinding("a product", value));
                    }
                    yield pair.get(op == BytecodePlan.Operator.PRODUCT_LEFT ? 0 : 1);
                }
                case TO_FLOAT, SAFE_TO_FLOAT -> {
                    if (op == BytecodePlan.Operator.SAFE_TO_FLOAT && value == ReLangNone.SINGLETON) yield value;
                    if (WideInt.isInt(value)) yield WideInt.exact(value).doubleValue();
                    throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidTypedBinding("Int", value));
                }
                case TO_INT, SAFE_TO_INT -> {
                    boolean safe = op == BytecodePlan.Operator.SAFE_TO_INT;
                    if (safe && value == ReLangNone.SINGLETON) yield value;
                    if (!(value instanceof Double n)) {
                        throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidTypedBinding("Float", value));
                    }
                    if (!Double.isFinite(n) || Math.rint(n) != n) {
                        if (safe) yield ReLangNone.SINGLETON;
                        throw GuestPanic.at(location, GuestPanic.Code.INVALID_NUMERIC_CAST);
                    }
                    // The constructor uses the exact binary64 value, unlike BigDecimal.valueOf.
                    yield WideInt.compact(new BigDecimal(n).toBigIntegerExact());
                }
                case SIZE -> {
                    if (value instanceof ReLangList list) yield (long) list.elements().size();
                    throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidTraversalReceiver(value));
                }
                case PARSE_INT -> {
                    if (value instanceof String text) yield IntegerLimits.parse(text, location);
                    throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidIntParse(value));
                }
                case NEGATE, SAFE_NEGATE -> {
                    boolean safe = op == BytecodePlan.Operator.SAFE_NEGATE;
                    if (safe && value == ReLangNone.SINGLETON) yield value;
                    if (value instanceof Long n && n != Long.MIN_VALUE) yield -n;
                    if (WideInt.isInt(value)) yield WideInt.compact(WideInt.exact(value).negate());
                    if (value instanceof ReLangDuration d) {
                        if (d.toMillis() == Long.MIN_VALUE) {
                            if (safe) yield ReLangNone.SINGLETON;
                            throw GuestPanic.at(location, GuestPanic.Code.TIME_OVERFLOW);
                        }
                        yield new ReLangDuration(ExactTime.negate(d.toMillis()));
                    }
                    if (value instanceof Double n) yield -n;
                    throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidNegation(value, safe));
                }
                case STRING -> value instanceof Double d ? formatDouble(d) : value.toString();
                case RANGE_START, RANGE_END -> {
                    if (WideInt.isInt(value)) yield value;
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
            return op != BytecodePlan.Operator.SIZE && WideInt.isInt(result)
                    ? IntegerLimits.check(result, location) : result;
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
            // UpdateLocal and BinaryLocalConstant also use this path before storing a result.
            // The traversal cursor indexes an already allocated list. It is not a guest expression.
            if (operator.kind() == BinaryKind.CURSOR_NEXT) return Math.incrementExact((long) left);
            Object result = evaluate(operator, left, right);
            return WideInt.isInt(result) ? IntegerLimits.check(result, operator.location()) : result;
        }

        private static Object evaluate(BytecodePlan.BinaryOperator operator, Object left, Object right) {
            var op = operator.kind().strict;
            boolean safe = op != operator.kind();
            // Both operands have already run. Guard only this operation's domain errors.
            if (safe && (left == ReLangNone.SINGLETON || right == ReLangNone.SINGLETON)) {
                return ReLangNone.SINGLETON;
            }
            if (op == BinaryKind.DECODE_RECORD || op == BinaryKind.SAFE_DECODE_RECORD) {
                if (left instanceof ReLangNone && op == BinaryKind.SAFE_DECODE_RECORD) return ReLangNone.SINGLETON;
                return decodeRecord(operator, (ReLangJson) left, (String) right);
            }
            if (op == BinaryKind.IS_TYPE || op == BinaryKind.CHECK_BINDING) {
                return checkBinding(operator, left, (String) right);
            }
            if (left instanceof ReLangMap map) {
                if (op == BinaryKind.INDEX) {
                    var found = map.get(right);
                    return found == null ? ReLangNone.SINGLETON : found;
                }
                if (op == BinaryKind.PUT) {
                    var entry = (ReLangProduct) right;
                    return map.put(entry.get(0), entry.get(1));
                }
            }
            if (op == BinaryKind.STABLE_SORT) return stableSort(left, right, operator.location());
            if (op == BinaryKind.APPEND) {
                var values = new java.util.ArrayList<>(((ReLangList) left).elements());
                values.add(right);
                return new ReLangList(values);
            }
            if (op == BinaryKind.INDEX || op == BinaryKind.SLICE || op == BinaryKind.SLICE_INCLUSIVE) {
                return access((ReLangList) left, right, op, safe, operator.location());
            }
            if (op == BinaryKind.ELEMENT) return ((ReLangList) left).elements().get(Math.toIntExact((long) right));
            if (op == BinaryKind.AND || op == BinaryKind.OR) {
                if (left instanceof AwaitableHandle a) {
                    if (right instanceof AwaitableHandle b) {
                        return a.owner().combine(op == BinaryKind.AND, a, b);
                    }
                    throw ReLangTypeError.at(operator.location(), RuntimeDiagnostics.logicalOperandMustBeAwaitable(op.symbol, right));
                }
                // A Boolean left operand reaches this operation only after the short-circuit test.
                if (left instanceof Boolean && right instanceof Boolean) return right;
                throw ReLangTypeError.at(operator.location(),
                        RuntimeDiagnostics.logicalOperandMustBeBool(op.symbol, left instanceof Boolean ? right : left));
            }
            if (op == BinaryKind.PRODUCT) return ReLangProduct.combine(left, right);
            if (op == BinaryKind.MATCHES || op == BinaryKind.EQ || op == BinaryKind.NE) {
                return (op != BinaryKind.NE) == ValueEquality.equal(left, right, operator.location());
            }
            if (WideInt.isInt(left) && WideInt.isInt(right)) {
                if ((op == BinaryKind.DIV || op == BinaryKind.MOD) && right.equals(0L)) {
                    if (safe) return ReLangNone.SINGLETON;
                    throw GuestPanic.integerZero(operator.location(), op.symbol);
                }
                if (left instanceof Long a && right instanceof Long b) {
                    try {
                        return integers(op, a, b);
                    } catch (ArithmeticException overflow) {
                        // Promote only when the exact result needs more than a signed long.
                    }
                }
                return wideIntegers(op, left, right);
            }
            if (left instanceof Double a && right instanceof Double b && op != BinaryKind.MOD) {
                return floats(op, a, b);
            }
            try {
                if (left instanceof ReLangDuration d) {
                    if (right instanceof ReLangDuration other) {
                        if (op == BinaryKind.ADD) return new ReLangDuration(ExactTime.add(d.toMillis(), other.toMillis()));
                        if (op == BinaryKind.SUB) return new ReLangDuration(ExactTime.subtract(d.toMillis(), other.toMillis()));
                    }
                    if (WideInt.isInt(right)) {
                        Number n = right instanceof WideInt wide ? wide.value() : (Long) right;
                        if (op == BinaryKind.MUL) return new ReLangDuration(ExactTime.multiply(d.toMillis(), n));
                        if (op == BinaryKind.DIV) {
                            if (right.equals(0L)) {
                                if (safe) return ReLangNone.SINGLETON;
                                throw GuestPanic.at(operator.location(), GuestPanic.Code.TIME_ZERO_DIVISOR);
                            }
                            return new ReLangDuration(ExactTime.divide(d.toMillis(), n));
                        }
                    }
                }
                if (left instanceof ReLangTimestamp t) {
                    if (right instanceof ReLangDuration d) {
                        if (op == BinaryKind.ADD) return new ReLangTimestamp(ExactTime.add(t.toEpochMillis(), d.toMillis()));
                        if (op == BinaryKind.SUB) return new ReLangTimestamp(ExactTime.subtract(t.toEpochMillis(), d.toMillis()));
                    }
                    if (right instanceof ReLangTimestamp other && op == BinaryKind.SUB) {
                        return new ReLangDuration(ExactTime.subtract(t.toEpochMillis(), other.toEpochMillis()));
                    }
                }
            } catch (ArithmeticException overflow) {
                if (safe) return ReLangNone.SINGLETON;
                throw GuestPanic.at(operator.location(), GuestPanic.Code.TIME_OVERFLOW);
            }
            if (!safe && op == BinaryKind.ADD && left instanceof String a && right instanceof String b) return a + b;
            throw ReLangTypeError.at(operator.location(), RuntimeDiagnostics.invalidBinaryOperands(operator.kind().symbol, left, right));
        }

        // List.sort is stable. Only positions move and no guest code runs in the comparator.
        @TruffleBoundary
        private static ReLangList stableSort(Object left, Object right, SourceSection location) {
            if (!(left instanceof ReLangList input) || !(right instanceof ReLangList keys)
                    || input.elements().size() != keys.elements().size()) {
                throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidBinaryOperands("sortedBy", left, right));
            }
            var order = new ArrayList<Integer>(input.elements().size());
            for (int i = 0; i < input.elements().size(); i++) {
                var first = keys.elements().getFirst();
                var key = keys.elements().get(i);
                if (!(WideInt.isInt(first) && WideInt.isInt(key)
                        || first instanceof Double && key instanceof Double
                        || first instanceof String && key instanceof String)) {
                    throw ReLangTypeError.at(location, RuntimeDiagnostics.invalidTypedBinding(
                            "sort keys of one type (Int, Float or String)", key));
                }
                order.add(i);
            }
            order.sort((i, j) -> compareKeys(keys.elements().get(i), keys.elements().get(j)));
            return new ReLangList(order.stream().map(input.elements()::get).toList());
        }

        private static int compareKeys(Object left, Object right) {
            if (left instanceof Long a && right instanceof Long b) return Long.compare(a, b);
            if (WideInt.isInt(left)) return WideInt.exact(left).compareTo(WideInt.exact(right));
            if (left instanceof Double a && right instanceof Double b) {
                // Both signed zeroes tie. Double.compare puts all NaNs last and ties them.
                return a.doubleValue() == b.doubleValue() ? 0 : Double.compare(a, b);
            }
            // String.compareTo would order UTF-16 surrogate pairs before some BMP scalars.
            var a = (String) left;
            var b = (String) right;
            int i = 0;
            while (i < a.length() && i < b.length()) {
                var x = a.codePointAt(i);
                var y = b.codePointAt(i);
                if (x != y) return Integer.compare(x, y);
                i += Character.charCount(x);
            }
            return Integer.compare(a.length(), b.length());
        }

        private static Object access(ReLangList list, Object selector, BinaryKind op, boolean safe,
                                     SourceSection location) {
            var values = list.elements();
            int size = values.size();
            if (op == BinaryKind.INDEX) {
                int index = position(selector, size);
                if (index >= 0 && index < size) return values.get(index);
            } else {
                var bounds = (ReLangProduct) selector;
                int start = position(bounds.get(0), size);
                int end = bounds.get(1) == ReLangUnit.SINGLETON ? size : position(bounds.get(1), size);
                boolean inclusive = op == BinaryKind.SLICE_INCLUSIVE;
                if (start >= 0 && start <= end && (!inclusive || end < size)) {
                    return new ReLangList(values.subList(start, inclusive ? end + 1 : end));
                }
            }
            if (safe) return ReLangNone.SINGLETON;
            throw GuestPanic.at(location, GuestPanic.Code.LIST_BOUNDS);
        }

        // Every WideInt exceeds the size of any JVM list, in either direction.
        // Normalize in long precision and narrow only a valid endpoint.
        private static int position(Object value, int size) {
            if (!(value instanceof Long index)) return -1;
            long offset = index < 0 ? size + index : index;
            return offset < 0 || offset > size ? -1 : (int) offset;
        }

        @TruffleBoundary
        private static Object decodeRecord(BytecodePlan.BinaryOperator op, ReLangJson input, String description) {
            var target = ModuleFile.decodeBindingType(description);
            return JsonRecordDecoder.decode(input, target.type(), target.declarations(),
                    op.kind() == BinaryKind.SAFE_DECODE_RECORD, op.location());
        }

        @TruffleBoundary
        private static Object checkBinding(BytecodePlan.BinaryOperator op, Object value, String description) {
            var expected = ModuleFile.decodeBindingType(description);
            boolean test = op.kind() == BinaryKind.IS_TYPE;
            // Testing a handle must not depend on whether a reply has arrived.
            boolean matches = new ValueTypeCheck(expected.declarations(), true, test).accepts(expected.type(), value);
            if (test) return matches;
            if (matches) return value;
            throw ReLangTypeError.at(op.location(), RuntimeDiagnostics.invalidTypedBinding(expected.type().displayName(), value));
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
                default -> throw new UnsupportedOperationException(op.symbol);
            };
        }

        @TruffleBoundary
        private static Object wideIntegers(BinaryKind op, Object left, Object right) {
            var a = WideInt.exact(left);
            var b = WideInt.exact(right);
            return switch (op) {
                case ADD -> WideInt.compact(a.add(b));
                case SUB -> WideInt.compact(a.subtract(b));
                case MUL -> WideInt.compact(a.multiply(b));
                case DIV -> WideInt.compact(a.divide(b));
                case MOD -> WideInt.compact(a.remainder(b));
                case LT -> a.compareTo(b) < 0;
                case LE -> a.compareTo(b) <= 0;
                case GT -> a.compareTo(b) > 0;
                case GE -> a.compareTo(b) >= 0;
                default -> throw new UnsupportedOperationException(op.symbol);
            };
        }

        private static Object integers(BinaryKind op, long a, long b) {
            return switch (op) {
                case ADD -> Math.addExact(a, b);
                case SUB -> Math.subtractExact(a, b);
                case MUL -> Math.multiplyExact(a, b);
                case DIV -> Math.divideExact(a, b);
                case MOD -> a % b;
                case LT -> a < b;
                case LE -> a <= b;
                case GT -> a > b;
                case GE -> a >= b;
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

}
