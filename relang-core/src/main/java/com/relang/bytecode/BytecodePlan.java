package com.relang.bytecode;

import com.oracle.truffle.api.source.SourceSection;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Typed operations in evaluation order. Slots are local to a function. Positive site IDs
 * belong to the source, independent of the instruction indices chosen by Truffle.
 */
record BytecodePlan(List<Function> functions, Map<String, UserTypeInfo> declarations) {
    BytecodePlan(List<Function> functions) {
        this(functions, Map.of());
    }

    static final String ENTRY = "<entry>";
    static final String POSITIONS = com.relang.nodes.FrameState.POSITIONS;
    static final String POSITION = com.relang.nodes.FrameState.POSITION;
    static final String FILTER_PREFIX = "$filterPrefix";
    static final String PREDICATE_CURSOR = "$cursor:";
    static final String SORT_KEYS = "$sortKeys";
    static final String MAP_PREFIX = "$mapPrefix";
    static final String SELECTION = "$selection";

    record Function(String name, int parameterCount, List<Slot> slots, List<Op> body, SourceSection section) {}
    record Slot(int index, String name, ReLangType type) {
        String key() {
            return name == null ? "$" + index : name;
        }
    }
    record Site(int id, SourceSection location, List<Slot> saved) {}

    sealed interface Op {}
    record Statement(SourceSection section, Map<String, Integer> visible) implements Op {}
    sealed interface Value extends Op {
        Slot target();
    }
    record ExecutionField(Slot target, String name, SourceSection location) implements Value {}
    record Constant(Slot target, Object value) implements Value {}
    record Copy(Slot target, Slot value) implements Value {}
    enum Operator {
        JSON_VALUE, SELECT_SOURCE, IS_LIST, CHECK_POSITIONS, COLLECT_POSITIONS, AND_HANDLE, OR_HANDLE, IS_HANDLE, SIZE, TO_FLOAT, SAFE_TO_FLOAT, TO_INT, SAFE_TO_INT, PARSE_INT, NEGATE, SAFE_NEGATE,
        NOT, STRING, CONDITION, AND, OR, GUARD,
        RANGE_START, RANGE_END, NO_MATCH, NO_GUARD, IS_PRODUCT, PRODUCT_LEFT, PRODUCT_RIGHT
    }
    record Unary(Slot target, Operator operator, Slot input, SourceSection location) implements Value {}
    record RecordShape(String name, List<String> fields) {}
    record Construct(Slot target, RecordShape shape, List<Slot> fields) implements Op {}
    record Field(Slot target, Slot receiver, String name, SourceSection location) implements Op {}
    enum BinaryKind {
        ADD("+"), SUB("-"), MUL("*"), DIV("/"), MOD("%"),
        SAFE_ADD(ADD), SAFE_SUB(SUB), SAFE_MUL(MUL), SAFE_DIV(DIV), SAFE_MOD(MOD),
        LT("<"), LE("<="), GT(">"), GE(">="), EQ("=="), NE("!="),
        CURSOR_NEXT("cursorNext"), ELEMENT("element"), MATCHES("matches"), AND("and"), OR("or"), PRODUCT("&"),
        PUT("put"), APPEND("append"), STABLE_SORT("stableSort"), INDEX("index"), SAFE_INDEX(INDEX), SLICE("slice"), SAFE_SLICE(SLICE),
        SLICE_INCLUSIVE("sliceInclusive"), SAFE_SLICE_INCLUSIVE(SLICE_INCLUSIVE),
        IS_TYPE("is"), CHECK_BINDING("checkBinding"), DECODE_RECORD("decode"), SAFE_DECODE_RECORD("decode?");

        final String symbol;
        final BinaryKind strict;

        BinaryKind(String symbol) {
            this.symbol = symbol;
            this.strict = this;
        }

        BinaryKind(BinaryKind strict) {
            this.symbol = strict.symbol + "?";
            this.strict = strict;
        }

        private static final Map<String, BinaryKind> BY_SYMBOL = Stream.of(values())
                .collect(Collectors.toUnmodifiableMap(kind -> kind.symbol, kind -> kind));
    }
    record BinaryOperator(BinaryKind kind, SourceSection location) {
        BinaryOperator(String symbol, SourceSection location) {
            this(BinaryKind.BY_SYMBOL.get(symbol), location);
            if (kind == null) throw new IllegalArgumentException("Unknown operator " + symbol);
        }

        boolean comparison() {
            return switch (kind) {
                case LT, LE, GT, GE, EQ, NE -> true;
                default -> false;
            };
        }
    }
    record Binary(Slot target, BinaryOperator operator, Slot left, Slot right) implements Value {
        // Compiler-generated operations have no guest operator to diagnose.
        Binary(Slot target, String symbol, Slot left, Slot right) {
            this(target, new BinaryOperator(symbol, null), left, right);
        }
    }

    record Invoke(Slot target, FunctionSignature function, List<Slot> arguments, Site site) implements Op {}
    record Await(Slot target, Slot handle, Site site, SourceSection location) implements Op {}
    record LimitDispatch(Slot target, Slot receiver, Slot limit, SourceSection location) implements Op {}
    record CancelWork(Slot target, Slot receiver) implements Op {}
    record Receive(Slot target, String type) implements Op {}
    record Coordinate(Slot target, boolean all, List<Slot> children, SourceSection location) implements Op {}
    record Unwrap(Slot target, Slot value, SourceSection location) implements Op {}
    record Return(Slot value) implements Op {}

    // A repeat uses a structured Truffle back edge. All labels are forward targets.
    record Repeat(Label exit, List<Op> body) implements Op {}

    static Stream<Op> operations(List<Op> body) {
        return body.stream().flatMap(op -> op instanceof Repeat loop ? operations(loop.body()) : Stream.of(op));
    }

    record Label(int id) implements Op {}
    record Jump(Label target) implements Op {}
    record BranchUnless(Slot condition, Label target, SourceRange span) implements Op {}
}
