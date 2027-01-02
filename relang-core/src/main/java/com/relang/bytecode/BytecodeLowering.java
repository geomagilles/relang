package com.relang.bytecode;

import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.bytecode.BytecodePlan.*;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.SourceRange;
import com.relang.nodes.ReLangBytes;
import com.relang.nodes.ReLangDuration;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.ReLangUnit;
import com.relang.nodes.WideInt;
import com.relang.module.ModuleBundle;
import com.relang.parser.ModuleLinker;
import com.relang.parser.CheckedSource;
import com.relang.parser.FailureTypes;
import com.relang.parser.Literals;
import com.relang.parser.ReLangParser.*;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;
import com.relang.parser.TypeError;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntFunction;

import static com.relang.bytecode.BytecodePlan.Operator.*;
import static com.relang.parser.ReLangType.BoolType;
import static com.relang.parser.ReLangType.IntType;
import static com.relang.parser.ReLangTypeChecker.hasUnknownValue;

/** Lower checked syntax to ordered operations. Every yield has a complete list of live values. */
final class BytecodeLowering {
    private static final ReLangType UNIT = new ReLangType.UnitType();
    private static final ReLangType STRING_TYPE = new ReLangType.StringType();
    private static final ReLangType JSON = new ReLangType.JsonType();

    // Interpolations have independent token streams. Allocate IDs across the entire module.
    /** Allocate resume IDs across the whole closure and keep each section in its original file. */
    private static final class Sites {
        int next;
        final Source root;
        final ModuleLinker.Locations locations;
        final Map<String, Source> files = new HashMap<>();

        Sites(CheckedSource checked, ModuleBundle bundle) {
            if (bundle == null || bundle.sources().size() == 1) {
                locations = null;
                root = checked.source();
            } else {
                locations = ModuleLinker.locations(bundle.module(), bundle.sources());
                bundle.sources().forEach((name, text) -> files.put(name,
                        Source.newBuilder("relang", text, ModuleBundle.path(name)).build()));
                root = files.get(bundle.module());
            }
        }
    }
    private record Loop(Label exit, Label advance) {}

    private final CheckedSource checked;
    private final Sites sites;
    private final Map<String, UserTypeInfo> declarationsByType;
    private ReLangType returnType = new ReLangType.UnknownType();
    private final List<Op> body = new ArrayList<>();
    private final List<Slot> slots = new ArrayList<>();
    private final Map<String, Slot> variables = new HashMap<>();
    private final Map<String, Integer> declarations = new HashMap<>();
    private final Map<Slot, SourceRange> bindingSites = new HashMap<>();
    private final List<Slot> locals = new ArrayList<>();
    private final List<Slot> operands = new ArrayList<>();
    private Loop loop;
    private int nextLabel;

    private BytecodeLowering(CheckedSource checked, Sites sites, Map<String, UserTypeInfo> declarationsByType) {
        this.checked = checked;
        this.sites = sites;
        this.declarationsByType = declarationsByType;
    }

    static BytecodePlan lower(CheckedSource checked) {
        return lower(checked, null);
    }

    static Map<String, FunctionSignature> spawnTargets(CheckedSource checked) {
        var targets = new HashMap<String, FunctionSignature>();
        checked.callSignatures().forEach((call, target) -> {
            if (call.SPAWN() != null) targets.put(target.name(), target);
        });
        return Map.copyOf(targets);
    }

    static BytecodePlan lower(CheckedSource checked, ModuleBundle bundle) {
        var sites = new Sites(checked, bundle);
        var types = new ReLangTypeChecker().collectTypes(checked.tree());
        var entry = new BytecodeLowering(checked, sites, types);
        var functions = new ArrayList<Function>();
        var targets = spawnTargets(checked);
        for (var declaration : checked.tree().function()) {
            var function = new BytecodeLowering(checked, sites, types);
            var name = declaration instanceof FunctionBlockContext fn
                    ? fn.ID().getText() : ((FunctionExprContext) declaration).ID().getText();
            functions.add(function.function(name, declaration));
            var target = targets.get(name);
            if (target != null && needsBinder(target)) {
                functions.add(new BytecodeLowering(checked, sites, types).spawnBinder(target, declaration));
            }
        }
        for (var declaration : checked.tree().typeDecl()) {
            if (declaration instanceof DeclTypeContext record) {
                functions.add(new BytecodeLowering(checked, sites, types).constructor(record));
            }
        }
        var commands = checked.tree().command().stream().map(CommandContext::statement).toList();
        entry.functionBody(commands, checked.tree());
        functions.add(entry.finish(BytecodePlan.ENTRY, 0, sites.root.createSection(0, sites.root.getLength())));
        return new BytecodePlan(List.copyOf(functions), Map.copyOf(types));
    }

    private Function function(String name, FunctionContext fn) {
        var params = fn instanceof FunctionBlockContext block
                ? block.typedParameters() : ((FunctionExprContext) fn).typedParameters();
        var signature = checked.functions().get(name);
        int count = parameters(signature, i -> params.typedParam(i).expr());
        if (fn instanceof FunctionBlockContext block) functionBody(block.block().statement(), block.block());
        else {
            var expr = ((FunctionExprContext) fn).expr();
            statement(expr);
            body.add(new Return(checkValue(returnType, expression(expr), expr)));
        }
        return finish(name, count, location(fn));
    }

    private static boolean needsBinder(FunctionSignature target) {
        return target.params().stream().anyMatch(ReLangTypeChecker.ParamSignature::hasDefault);
    }

    private static FunctionSignature spawnCall(FunctionSignature target, boolean bind) {
        return new FunctionSignature((bind ? "$bindSpawn:" : "$spawn:") + target.name(), target.params(),
                target.requiredCount(), ReLangType.AwaitableType.primitive(target.returnType()),
                bind ? target.declarationRange() : null);
    }

    // Reuse ordinary parameter lowering in a distinct parent frame. A wait in a
    // default can resume here before there is any creation intent. Only the
    // fully initialized parameter values cross the boundary, never omission flags.
    private Function spawnBinder(FunctionSignature target, FunctionContext fn) {
        var params = fn.getRuleContext(TypedParametersContext.class, 0);
        var count = parameters(target, i -> params.typedParam(i).expr());
        var spawn = spawnCall(target, false);
        var result = temporary(spawn.returnType());
        body.add(new Invoke(result, spawn, List.copyOf(locals), site(fn)));
        body.add(new Return(result));
        return finish(spawnCall(target, true).name(), count, location(fn));
    }

    // A constructor owns its defaults and resumable sites, even when called recursively.
    private Function constructor(DeclTypeContext record) {
        var signature = checked.constructors().get(record.ID().getText());
        int count = parameters(signature, i -> record.fieldDecl(i).expr());
        var result = temporary(returnType);
        var names = locals.stream().map(Slot::name).toList();
        body.add(new Construct(result, new RecordShape(signature.name(), names), List.copyOf(locals)));
        body.add(new Return(result));
        return finish(signature.name(), count, location(record));
    }

    private int parameters(FunctionSignature signature, IntFunction<ExprContext> defaultAt) {
        returnType = signature.returnType();
        for (var param : signature.params()) declare(param.name(), param.type(), param.declarationRange());
        // Presence flags distinguish an omitted argument from an explicit none. Keep later
        // arguments and flags live if an earlier default suspends.
        var omitted = new Slot[locals.size()];
        for (int i = 0; i < omitted.length; i++) {
            if (!signature.params().get(i).hasDefault()) continue;
            omitted[i] = new Slot(slots.size(), "$omitted" + i, BoolType.INSTANCE);
            slots.add(omitted[i]);
            operands.add(omitted[i]);
        }
        int count = slots.size();
        for (int i = 0; i < omitted.length; i++) {
            if (omitted[i] == null) continue;
            var value = defaultAt.apply(i);
            // An omitted optional field without an explicit default already holds none.
            if (value != null) {
                var skip = label();
                body.add(new BranchUnless(omitted[i], skip, span(value)));
                storeBinding(locals.get(i), expression(value), value);
                body.add(skip);
            }
            // Later suspensions must validate this parameter as an initialized value.
            operands.remove(omitted[i]);
        }
        return count;
    }

    private void functionBody(List<StatementContext> statements, ParserRuleContext block) {
        var type = block instanceof BlockContext functionBlock
                ? checked.typeOf(functionBlock) : new ReLangType.UnknownType();
        var result = temporary(type);
        statements(statements, result);
        var location = statements.isEmpty() ? block : statements.getLast();
        body.add(new Return(checkValue(returnType, result, location)));
    }

    private Function finish(String name, int parameterCount, SourceSection section) {
        return new Function(name, parameterCount, List.copyOf(slots), List.copyOf(body), section);
    }

    private void statement(ParserRuleContext ctx) {
        var visible = new HashMap<String, Integer>();
        variables.forEach((name, slot) -> visible.put(name, slot.index()));
        body.add(new Statement(location(ctx), Map.copyOf(visible)));
    }

    private void statements(List<StatementContext> statements, Slot result) {
        if (statements.isEmpty()) unitResult(result);
        for (var statement : statements) {
            statement(statement);
            var target = statement == statements.getLast() ? result : null;
            switch (statement) {
                case StatementLetContext s -> {
                    var value = expression(s.expr());
                    if (s.recordBinding() != null) {
                        bindRecord(s.recordBinding(), value);
                    } else if (s.productBinding() == null) {
                        var binding = declare(s.ID().getSymbol(), checked.typeOf(s));
                        storeBinding(binding, value, s.expr());
                    } else {
                        bindProduct(s.productBinding(), checkValue(checked.typeOf(s), value, s.expr()));
                    }
                    unitResult(target);
                }
                case StatementAssignmentContext s -> {
                    assign(s.assignment());
                    unitResult(target);
                }
                case StatementReturnContext s -> body.add(new Return(s.expr() == null
                        ? constant(ReLangUnit.SINGLETON, UNIT) : checkValue(returnType, resultValue(s.expr()), s.expr())));
                case StatementExprContext s -> copyResult(target, resultValue(s.expr()));
                case StatementWhileContext s -> loop(s.expr(), s.block(), target);
                case StatementWhileNoParensContext s -> loop(s.expr(), s.block(), target);
                case StatementForRangeContext s -> range(s, s.ID().getText(), s.expr(), s.block(), false, target);
                case StatementForRangeInclusiveContext s -> range(s, s.ID().getText(), s.expr(), s.block(), true, target);
                case StatementForListContext s -> {
                    iterateList(s, s.expr(), expression(s.expr()), s.ID() == null ? null : s.ID().getSymbol(), (item, labels) -> {
                        if (s.recordBinding() != null) bindRecord(s.recordBinding(), item);
                        else if (s.productBinding() != null) bindProduct(s.productBinding(), item);
                        loopBody(s.block(), labels);
                    });
                    unitResult(target);
                }
                case StatementIfContext s -> branch(s.expr(), s.block(), target);
                case StatementIfNoParensContext s -> branch(s.expr(), s.block(), target);
                case StatementBreakContext ignored -> body.add(new Jump(loop.exit()));
                case StatementContinueContext ignored -> body.add(new Jump(loop.advance()));
                default -> throw unsupported(statement);
            }
        }
    }

    private void bindRecord(RecordBindingContext pattern, Slot value) {
        if (!(checked.typeOf(pattern) instanceof ReLangType.UserType type)) {
            // The initializer exits before any projection. Keep names for unreachable code.
            for (var field : pattern.fields) declare(field, new ReLangType.UnknownType());
            return;
        }
        var record = checkValue(type, value, pattern);
        var declaration = declarationsByType.get(type.name());
        var fields = declaration == null ? FailureTypes.fields(type.name()) : declaration.fields();
        for (var token : pattern.fields) {
            var name = token.getText();
            body.add(new Field(declare(token, fields.get(name)), record, name, operatorLocation(token)));
        }
    }

    private void bindProduct(ProductBindingContext pattern, Slot value) {
        // A & B & C binds ((A & B) & C). Read the initializer once, then walk its left spine.
        var bindings = pattern.binding();
        var values = new Slot[bindings.size()];
        for (int i = bindings.size() - 1; i > 0; i--) {
            var right = temporary(checked.typeOf(bindings.get(i)));
            var left = temporary(i == 1 ? checked.typeOf(bindings.getFirst()) : new ReLangType.UnknownType());
            body.add(new Unary(left, PRODUCT_LEFT, value, location(pattern)));
            body.add(new Unary(right, PRODUCT_RIGHT, value, location(pattern)));
            values[i] = right;
            value = left;
        }
        values[0] = value;
        for (int i = 0; i < bindings.size(); i++) {
            var part = bindings.get(i);
            if (part.recordBinding() != null) bindRecord(part.recordBinding(), values[i]);
            else if (part.productBinding() != null) bindProduct(part.productBinding(), values[i]);
            else body.add(new Copy(declare(part.ID().getSymbol(), checked.typeOf(part)), values[i]));
        }
    }

    private void assign(AssignmentContext assignment) {
        var binding = variables.get(assignment.ID().getText());
        var expr = assignment.expr();
        var operator = assignment.assignmentOperator();
        if (operator.getText().equals("=")) {
            storeBinding(binding, expression(expr), expr);
            return;
        }

        // Retain the proven read type and value even if the operand writes this local before a wait.
        var left = retain(binding, checked.typeOf(assignment));
        var right = expression(expr);
        operands.removeLast();
        var result = temporary(checked.typeOf(operator));
        var operation = new BinaryOperator(operator.getText().substring(0, 1), operatorLocation(operator.start));
        body.add(new Binary(result, operation, left, right));
        storeBinding(binding, result, operator);
    }

    private void storeBinding(Slot binding, Slot value, ParserRuleContext expr) {
        // An inferred variable may have deferred but bounded alternatives.
        // On reassignment a new reply still has to fit those alternatives.
        if (hasUnknownValue(value.type()) && !binding.type().equals(value.type())) emitCheck(binding, value, expr);
        else body.add(new Copy(binding, value));
    }

    private Slot checkValue(ReLangType expected, Slot value, ParserRuleContext expr) {
        if (!needsCheck(expected, value)) return value;
        var checkedValue = temporary(expected);
        emitCheck(checkedValue, value, expr);
        return checkedValue;
    }

    private static boolean needsCheck(ReLangType expected, Slot value) {
        return !hasUnknownValue(expected) && hasUnknownValue(value.type());
    }

    private void emitCheck(Slot binding, Slot value, ParserRuleContext expr) {
        var descriptor = ModuleFile.encodeBindingType(binding.type(), declarationsByType);
        body.add(new Binary(binding, new BinaryOperator(BinaryKind.CHECK_BINDING, location(expr)),
                value, constant(descriptor, STRING_TYPE)));
    }

    private void unitResult(Slot result) {
        if (result != null) body.add(new Constant(result, ReLangUnit.SINGLETON));
    }

    private Slot resultValue(ExprContext expr) {
        var slot = expression(expr);
        // Keep the storage slot's declared type for later writes and checkpoints. Only the
        // read that contributes to a result carries the narrower type proved at this site.
        var read = checked.typeOf(expr);
        if (slot.name() == null || slot.type().equals(read)) return slot;
        if (hasUnknownValue(slot.type())) return checkValue(read, slot, expr);
        return new Slot(slot.index(), slot.name(), read);
    }

    private void copyResult(Slot target, Slot value) {
        if (target != null) body.add(new Copy(target, value));
    }

    private void block(BlockContext block, Slot result) {
        inScope(() -> statements(block.statement(), result));
    }

    private void inScope(Runnable emit) {
        var outer = new HashMap<>(variables);
        int base = locals.size();
        emit.run();
        locals.subList(base, locals.size()).clear();
        variables.clear();
        variables.putAll(outer);
    }

    private void branch(ExprContext condition, List<BlockContext> blocks, Slot result) {
        var otherwise = label();
        var end = label();
        body.add(new BranchUnless(test(condition, CONDITION), otherwise, span(condition)));
        block(blocks.getFirst(), blocks.size() == 2 ? result : null);
        body.add(new Jump(end));
        body.add(otherwise);
        if (blocks.size() == 2) block(blocks.getLast(), result);
        body.add(end);
        if (blocks.size() == 1) unitResult(result);
    }

    private void loop(ExprContext condition, BlockContext block, Slot result) {
        int startIndex = body.size();
        var exit = label();
        body.add(new BranchUnless(test(condition, CONDITION), exit, span(condition)));
        var advance = label();
        loopBody(block, new Loop(exit, advance));
        body.add(advance);
        finishLoop(startIndex, exit);
        body.add(exit);
        unitResult(result);
    }

    private void finishLoop(int startIndex, Label exit) {
        var iteration = body.subList(startIndex, body.size());
        var repeat = new Repeat(exit, List.copyOf(iteration));
        iteration.clear();
        body.add(repeat);
    }

    private void loopBody(BlockContext block, Loop current) {
        var outer = loop;
        loop = current;
        block(block, null);
        loop = outer;
    }

    private void range(StatementContext statement, String name, List<ExprContext> bounds,
                       BlockContext block, boolean inclusive, Slot result) {
        // Evaluate both bounds before checking their types.
        var start = retain(bounds.getFirst());
        var end = expression(bounds.getLast());
        operands.removeLast();
        var counter = temporary(IntType.INSTANCE);
        var limit = temporary(IntType.INSTANCE);
        body.add(new Unary(counter, RANGE_START, start, location(bounds.getFirst())));
        body.add(new Unary(limit, RANGE_END, end, location(bounds.getLast())));
        operands.add(counter);
        operands.add(limit);
        var outer = variables.get(name);
        var variable = declare(name, IntType.INSTANCE, null);
        int startIndex = body.size();
        var exit = label();
        var advance = label();
        var test = temporary(BoolType.INSTANCE);
        body.add(new Binary(test, inclusive ? "<=" : "<", counter, limit));
        body.add(new BranchUnless(test, exit, span(statement)));
        body.add(new Copy(variable, counter));
        loopBody(block, new Loop(exit, advance));
        body.add(advance);
        if (inclusive) {
            body.add(new Binary(test, "<", counter, limit));
            body.add(new BranchUnless(test, exit, span(statement)));
        }
        body.add(new Binary(counter, "+", counter, constant(1L, IntType.INSTANCE)));
        finishLoop(startIndex, exit);
        body.add(exit);
        unitResult(result);
        if (outer == null) variables.remove(name);
        else variables.put(name, outer);
        locals.removeLast();
        operands.removeLast();
        operands.removeLast();
    }

    private Slot expression(ExprContext expr) {
        if (expr instanceof ExprParenContext paren) return expression(paren.expr());
        // The literal decoder already includes a directly applied minus in the range check.
        if (expr instanceof ExprNegateContext n && n.start.getText().equals("-")
                && n.expr() instanceof ExprDurationContext d) return expression(d);
        if (expr instanceof ExprIdContext name) {
            var constant = checked.constantReads().get(name);
            return constant == null ? variables.get(name.ID().getText()) : expression(constant);
        }
        var type = checked.typeOf(expr);
        var result = temporary(type);
        switch (expr) {
            case ExprIntContext n -> body.add(new Constant(result, Literals.integer(n)));
            case ExprFloatContext n -> body.add(new Constant(result, Double.parseDouble(n.getText().replace("_", ""))));
            case ExprTrueContext ignored -> body.add(new Constant(result, true));
            case ExprFalseContext ignored -> body.add(new Constant(result, false));
            case ExprNoneContext ignored -> body.add(new Constant(result, ReLangNone.SINGLETON));
            case ExprUnitContext ignored -> body.add(new Constant(result, ReLangUnit.SINGLETON));
            case ExprDurationContext d -> body.add(new Constant(result, new ReLangDuration(Literals.durationMillis(d))));
            case ExprBytesContext b -> body.add(new Constant(result, new ReLangBytes(Literals.bytes(b))));
            case ExprStringContext s -> string(s, result);
            case ExprCastContext c -> {
                var operand = checked.typeOf(c.expr());
                var input = checkValue(operand, expression(c.expr()), c.expr());
                var source = operand.unwrapOptional();
                var target = type.unwrapOptional();
                boolean safe = c.op.getText().equals("as?");
                if (source instanceof ReLangType.JsonType && target instanceof ReLangType.UserType) {
                    var kind = safe ? BinaryKind.SAFE_DECODE_RECORD : BinaryKind.DECODE_RECORD;
                    var descriptor = ModuleFile.encodeDecoderType(target, declarationsByType);
                    body.add(new Binary(result, new BinaryOperator(kind, operatorLocation(c.op)),
                            input, constant(descriptor, STRING_TYPE)));
                } else if (source instanceof ReLangType.FloatType && target instanceof IntType) {
                    body.add(new Unary(result, safe ? SAFE_TO_INT : TO_INT, input, operatorLocation(c.op)));
                } else if (source instanceof IntType && target instanceof ReLangType.FloatType) {
                    body.add(new Unary(result, safe ? SAFE_TO_FLOAT : TO_FLOAT, input, operatorLocation(c.op)));
                } else {
                    // Identity also preserves absence, NaN and the sign of zero.
                    body.add(new Copy(result, input));
                }
            }
            case ExprIntParseContext p -> {
                var argument = p.callArguments().callArg(0).getRuleContext(ExprContext.class, 0);
                body.add(new Unary(result, PARSE_INT, expression(argument), location(p)));
            }
            case ExprNegateContext n -> {
                var safe = n.start.getText().equals("-?");
                var operand = expression(n.expr());
                if (safe) operand = checkValue(type, operand, n.expr());
                body.add(new Unary(result, safe ? SAFE_NEGATE : NEGATE, operand, operatorLocation(n.start)));
            }
            case ExprIsContext test -> {
                var value = expression(test.expr());
                var matches = test.negated == null ? result : temporary(BoolType.INSTANCE);
                typeTest(matches, value, checked.typeOf(test.expr()), test.typeRefAtom());
                if (test.negated != null) body.add(new Unary(result, NOT, matches, location(test)));
            }
            case ExprNotContext n -> body.add(new Unary(result, NOT, expression(n.expr()), location(n)));
            case ExprBinaryContext b -> binary(result, b.op.getText(), b.left, b.right);
            case ExprProductContext p -> binary(result, "&", p.left, p.right);
            case ExprAndContext a when type instanceof ReLangType.AwaitableType -> coordinate(result, "and", a);
            case ExprOrContext o when type instanceof ReLangType.AwaitableType -> coordinate(result, "or", o);
            case ExprAndContext a when type instanceof ReLangType.UnknownType -> dynamicLogical(result, AND, a);
            case ExprOrContext o when type instanceof ReLangType.UnknownType -> dynamicLogical(result, OR, o);
            case ExprAndContext a -> logical(result, AND, a.left, a.right);
            case ExprOrContext o -> logical(result, OR, o.left, o.right);
            case ExprAwaitContext a when a.op.getText().equals("wait") -> select(a, result);
            case ExprAwaitContext a -> collect(a, result);
            case ExprListContext list -> {
                int base = operands.size();
                for (var item : list.expr()) retain(item);
                var values = operands.subList(base, operands.size());
                body.add(new Construct(result, new RecordShape("<list>", List.of()), List.copyOf(values)));
                values.clear();
            }
            case ExprObjectContext object -> object(object, result);
            case ExprPutContext put -> navigate(put.op.getText(), put.receiver, result, value -> {
                var input = saveCollection(value, put.receiver);
                var key = retain(listOperand(put.key), put.key);
                var item = listOperand(put.value);
                operands.removeLast();
                operands.removeLast();
                var entry = temporary(ReLangType.product(List.of(key.type(), item.type())));
                body.add(new Binary(entry, "&", key, item));
                body.add(new Binary(result, new BinaryOperator(BinaryKind.PUT, operatorLocation(put.method)), input, entry));
            });
            case ExprIndexContext i -> navigate(i.op.getText(), i.receiver, result, value -> index(i, value, result));
            case ExprAppendContext a -> navigate(a.op.getText(), a.receiver, result, value -> {
                var input = saveCollection(value, a.receiver);
                var item = listOperand(a.value);
                operands.removeLast();
                var location = operatorLocation(a.method);
                if (a.method.getText().equals("concurrency")) body.add(new LimitDispatch(result, input, item, location));
                else body.add(new Binary(result, new BinaryOperator(BinaryKind.APPEND, location), input, item));
            });
            case ExprCatchContext c -> {
                var value = expression(c.left);
                var success = label();
                var end = label();
                body.add(new BranchUnless(isFailure(value), success, span(c.left)));
                if (c.propagate != null) {
                    // Only the failure alternatives reach this return. The script
                    // result contract must not admit arbitrary successful replies.
                    var failure = temporary(checked.typeOf(c.catchReturnEnd()));
                    body.add(new Copy(failure, value));
                    body.add(new Return(checkValue(returnType, failure, c)));
                } else {
                    if (c.handler != null) {
                        inScope(() -> {
                            // A suspension must retain the original failure even if the
                            // handler reassigns the variable used as its left operand.
                            var binding = declare(c.handler.ID().getSymbol(), checked.typeOf(c.handler));
                            body.add(new Copy(binding, value));
                            statements(c.handler.statement(), result);
                        });
                    } else {
                        body.add(new Copy(result, expression(c.right)));
                    }
                    body.add(new Jump(end));
                }
                body.add(success);
                body.add(new Copy(result, value));
                body.add(end);
            }
            case ExprCoalesceContext c -> optional(c.left, c.right, result, value -> body.add(new Copy(result, value)));
            case ExprTraversalContext t -> navigate(t.op.getText(), t.receiver, result, value -> traverse(t, value, result));
            case ExprReceiveContext ignored -> {
                var payload = (ReLangType.UserType) ((ReLangType.AwaitableType) type).inner();
                body.add(new Receive(result, payload.name()));
            }
            case ExprHandleMethodContext m when m.ID().getText().equals("sorted") ->
                    navigate(m.op.getText(), m.expr(), result, input -> sort(result, input, input, m.ID().getSymbol()));
            case ExprHandleMethodContext m -> navigate(m.op.getText(), m.expr(), result, handle -> {
                var name = m.ID().getText();
                if (name.equals("cancel")) {
                    body.add(new CancelWork(result, handle));
                } else if (name.equals("value") && !hasUnknownValue(type)) {
                    var observed = temporary(new ReLangType.UnknownType());
                    body.add(new Field(observed, handle, name, location(m)));
                    emitCheck(result, observed, m);
                } else body.add(new Field(result, handle, name, location(m)));
            });
            case ExprUnwrapContext u ->
                    body.add(new Unwrap(result, expression(u.expr()), operatorLocation(u.stop)));
            case ExprCallContext call -> invoke(call, result);
            case ExprIfElseContext c -> branch(c.expr(), c.block(), result);
            case ExprFieldAccessContext f when checked.executionFields().contains(f) ->
                    body.add(new ExecutionField(result, f.ID().getText(), location(f)));
            case ExprFieldAccessContext f -> navigate(f.op.getText(), f.expr(), result,
                    value -> body.add(new Field(result, value, f.ID().getText(), location(f))));
            case ExprMatchSubjectContext m -> match(m, m.expr(), m.matchArm(), result);
            case ExprMatchSubjectlessContext m -> match(m, null, m.matchArm(), result);
            default -> throw unsupported(expr);
        }
        return result;
    }

    private void object(ExprObjectContext object, Slot result) {
        var map = result.type() instanceof ReLangType.MapType type ? type : null;
        int base = operands.size();
        var entries = object.entry();
        for (var entry : entries) {
            var expr = entry.expr();
            if (map == null) operands.add(jsonValue(expr));
            else retain(listOperand(expr), expr);
        }
        // Literal keys cannot run code. Materialize them after the last value so
        // a saved prefix cannot replace a declared key on restoration.
        var fields = new ArrayList<Slot>();
        for (int i = 0; i < entries.size(); i++) {
            var key = Literals.objectKey(entries.get(i).key);
            fields.add(key instanceof java.math.BigInteger n ? constant(WideInt.compact(n), IntType.INSTANCE)
                    : constant(key, STRING_TYPE));
            fields.add(operands.get(base + i));
        }
        operands.subList(base, operands.size()).clear();
        var shape = map == null ? "<json>" : map.key() instanceof IntType ? "<intMap>" : "<stringMap>";
        body.add(new Construct(result, new RecordShape(shape, List.of()), List.copyOf(fields)));
    }

    private Slot jsonValue(ExprContext expr) {
        if (expr instanceof ExprParenContext group) return jsonValue(group.expr());
        if (expr instanceof ExprListContext list) {
            var result = temporary(JSON);
            int base = operands.size();
            for (var item : list.expr()) operands.add(jsonValue(item));
            var values = operands.subList(base, operands.size());
            body.add(new Construct(result, new RecordShape("<jsonArray>", List.of()), List.copyOf(values)));
            values.clear();
            return result;
        }
        // Convert before evaluating the next entry, even if a later entry suspends.
        return unary(JSON_VALUE, expr, JSON);
    }

    private Slot isFailure(Slot value) {
        var failed = temporary(BoolType.INSTANCE);
        var descriptor = ModuleFile.encodeBindingType(new ReLangType.FailureType(), declarationsByType);
        body.add(new Binary(failed, "is", value, constant(descriptor, STRING_TYPE)));
        return failed;
    }

    private void collect(ExprAwaitContext prefix, Slot result) {
        var input = expression(prefix.expr());
        var type = checked.typeOf(prefix.expr());
        var output = result.type() instanceof ReLangType.UnknownType ? result : temporary(new ReLangType.UnknownType());
        if (type instanceof ReLangType.ListType) {
            collectPositions(prefix, input, output);
        } else if (mayBeList(type)) {
            var scalar = label();
            var end = label();
            var list = temporary(BoolType.INSTANCE);
            body.add(new Unary(list, IS_LIST, input, location(prefix)));
            body.add(new BranchUnless(list, scalar, span(prefix)));
            collectPositions(prefix, input, output);
            body.add(new Jump(end));
            body.add(scalar);
            body.add(new Await(output, input, site(prefix), location(prefix)));
            body.add(end);
        } else {
            body.add(new Await(output, input, site(prefix), location(prefix)));
        }
        // Check the actual outcome when observed. A pending handle carries no runtime payload type.
        if (result != output) emitCheck(result, output, prefix);
    }

    private static boolean mayBeList(ReLangType type) {
        return switch (type) {
            case ReLangType.ListType ignored -> true;
            case ReLangType.UnknownType ignored -> true;
            case ReLangType.OptionalType optional -> mayBeList(optional.inner());
            case ReLangType.UnionType union -> union.alternatives().stream().anyMatch(BytecodeLowering::mayBeList);
            default -> false;
        };
    }

    // The operation table already holds every settled outcome. Save references and a cursor,
    // observe each position once and materialize the list only after the last observation.
    private void collectPositions(ExprAwaitContext prefix, Slot input, Slot output) {
        var location = location(prefix);
        var positions = new Slot(slots.size(), BytecodePlan.POSITIONS, checked.typeOf(prefix.expr()));
        slots.add(positions);
        var cursor = new Slot(slots.size(), BytecodePlan.POSITION, IntType.INSTANCE);
        slots.add(cursor);
        body.add(new Unary(positions, CHECK_POSITIONS, input, location));
        body.add(new Constant(cursor, 0L));
        operands.add(positions);
        operands.add(cursor);
        var start = body.size();
        var exit = label();
        var limit = temporary(IntType.INSTANCE);
        var more = temporary(BoolType.INSTANCE);
        var item = temporary(new ReLangType.UnknownType());
        body.add(new Unary(limit, SIZE, positions, location));
        body.add(new Binary(more, "<", cursor, limit));
        body.add(new BranchUnless(more, exit, span(prefix)));
        body.add(new Binary(item, "element", positions, cursor));
        body.add(new Await(output, item, site(prefix), location));
        body.add(new Binary(cursor, "cursorNext", cursor, constant(1L, IntType.INSTANCE)));
        finishLoop(start, exit);
        body.add(exit);
        operands.removeLast();
        operands.removeLast();
        body.add(new Unary(output, COLLECT_POSITIONS, positions, location));
    }

    private void select(ExprAwaitContext prefix, Slot result) {
        // The ordinary await site resumes with the outcome. Keep the operand
        // alongside it so even a successful none reply selects the same handle.
        var value = expression(prefix.expr());
        var handle = new Slot(slots.size(), BytecodePlan.SELECTION, checked.typeOf(prefix.expr()));
        slots.add(handle);
        body.add(new Copy(handle, value));
        operands.add(handle);
        var outcome = temporary(new ReLangType.UnknownType());
        body.add(new Await(outcome, handle, site(prefix), location(prefix)));
        operands.removeLast();
        var end = label();
        var success = label();
        body.add(new BranchUnless(isFailure(outcome), success, span(prefix)));
        body.add(new Copy(result, outcome));
        body.add(new Jump(end));
        body.add(success);
        body.add(new Unary(result, SELECT_SOURCE, handle, location(prefix)));
        body.add(end);
    }

    private void navigate(String op, ExprContext receiver, Slot result, Consumer<Slot> access) {
        if (op.equals("?.") || op.equals("?[")) optional(receiver, null, result, access);
        else access.accept(expression(receiver));
    }

    private void optional(ExprContext receiver, ExprContext fallback, Slot result, Consumer<Slot> present) {
        var value = expression(receiver);
        var absent = temporary(BoolType.INSTANCE);
        var access = label();
        var end = label();
        body.add(new Binary(absent, "matches", value, constant(ReLangNone.SINGLETON, new ReLangType.NoneType())));
        body.add(new BranchUnless(absent, access, span(receiver)));
        // A suspension in the fallback resumes inside this branch without reading the receiver again.
        if (fallback == null) body.add(new Constant(result, ReLangNone.SINGLETON));
        else body.add(new Copy(result, expression(fallback)));
        body.add(new Jump(end));
        body.add(access);
        present.accept(value);
        body.add(end);
    }

    private Slot saveCollection(Slot value, ExprContext receiver) {
        // The absence branch has already exited. Save the original collection even if a
        // selector changes its binding, and reject a missing receiver on restoration.
        var types = new LinkedHashSet<ReLangType>();
        ReLangType.collectAlternatives(checked.typeOf(receiver), types);
        types.removeIf(ReLangType.NoneType.class::isInstance);
        var present = types.isEmpty() ? value.type() : ReLangType.union(List.copyOf(types));
        return retain(value, present);
    }

    private Slot listOperand(ExprContext expr) {
        var value = expression(expr);
        if (!hasUnknownValue(value.type())) return value;
        var checkedValue = value;
        for (var expected : checked.listOperandTypes().getOrDefault(expr, List.of())) {
            checkedValue = checkValue(expected, value, expr);
        }
        return checkedValue;
    }

    private void index(ExprIndexContext access, Slot value, Slot result) {
        var input = saveCollection(value, access.receiver);
        boolean safe = access.op.getText().equals("?[");
        Slot selector;
        BinaryKind kind;
        if (access.range == null) {
            selector = listOperand(access.lower);
            kind = safe ? BinaryKind.SAFE_INDEX : BinaryKind.INDEX;
        } else {
            // Save a supplied lower bound across the upper expression, including none.
            // Omission has no expression to save, so materialize its default afterwards.
            var low = access.lower == null ? null : retain(listOperand(access.lower), access.lower);
            var high = access.upper == null ? constant(ReLangUnit.SINGLETON, UNIT) : listOperand(access.upper);
            if (low == null) low = constant(0L, IntType.INSTANCE);
            else operands.removeLast();
            selector = temporary(ReLangType.product(List.of(low.type(), high.type())));
            body.add(new Binary(selector, "&", low, high));
            boolean inclusive = access.upper != null && access.range.getText().equals("..=");
            if (inclusive) kind = safe ? BinaryKind.SAFE_SLICE_INCLUSIVE : BinaryKind.SLICE_INCLUSIVE;
            else kind = safe ? BinaryKind.SAFE_SLICE : BinaryKind.SLICE;
        }
        operands.removeLast();
        body.add(new Binary(result, new BinaryOperator(kind, operatorLocation(access.op)), input, selector));
    }

    private void reduce(ExprTraversalContext traversal, Slot receiver, Slot result) {
        // The initial expression may suspend or replace the source binding.
        var input = saveCollection(receiver, traversal.receiver);
        var initial = expression(traversal.initial);
        operands.removeLast();
        var lambda = traversal.trailingLambda();
        inScope(() -> {
            var parameter = lambda.lambdaParameter(0);
            var accumulator = declare(parameter.ID().getSymbol(), checked.typeOf(parameter));
            storeBinding(accumulator, initial, traversal.initial);
            iterateList(traversal, traversal.receiver, input, null, (item, labels) -> {
                // Commit only after the body completes. The previous value is a
                // normal immutable parameter at every suspension inside the body.
                var next = temporary(checked.typeOf(lambda));
                statements(lambda.statement(), next);
                storeBinding(accumulator, next, lambda.statement().getLast());
            });
            body.add(new Copy(result, accumulator));
        });
    }

    private void sort(Slot result, Slot input, Slot keys, Token method) {
        body.add(new Binary(result, new BinaryOperator(BinaryKind.STABLE_SORT, operatorLocation(method)), input, keys));
    }

    private void sortedBy(ExprTraversalContext traversal, Slot receiver, Slot result) {
        var lambda = traversal.trailingLambda();
        var type = new ReLangType.ListType(checked.typeOf(lambda));
        var keys = new Slot(slots.size(), BytecodePlan.SORT_KEYS + slots.size(), type);
        slots.add(keys);
        operands.add(keys);
        body.add(new Construct(keys, new RecordShape("<list>", List.of()), List.of()));
        var input = iterateList(traversal, traversal.receiver, receiver, null, (item, labels) -> {
            var key = temporary(type.element());
            statements(lambda.statement(), key);
            body.add(new Binary(keys, new BinaryOperator(BinaryKind.APPEND, operatorLocation(traversal.method)), keys, key));
        });
        operands.removeLast();
        sort(result, input, keys, traversal.method);
    }

    private void traverse(ExprTraversalContext traversal, Slot receiver, Slot result) {
        var lambda = traversal.trailingLambda();
        if (!checked.types().containsKey(lambda)) return; // The receiver never completes.
        if (traversal.initial != null) {
            reduce(traversal, receiver, result);
            return;
        }
        var method = traversal.method.getText();
        if (method.equals("sortedBy")) {
            sortedBy(traversal, receiver, result);
            return;
        }
        var prefixName = switch (method) {
            case "map" -> BytecodePlan.MAP_PREFIX;
            case "filter" -> BytecodePlan.FILTER_PREFIX;
            default -> null;
        };
        // The prefix shares the result slot. Safe navigation skips this loop on absence.
        // iterateList retains the receiver, cursor and size immediately after the prefix.
        var prefix = prefixName == null ? null
                : new Slot(result.index(), prefixName + result.index(), result.type().unwrapOptional());
        if (prefix != null) {
            operands.add(prefix);
            body.add(new Construct(prefix, new RecordShape("<list>", List.of()), List.of()));
        }
        var end = label();
        iterateList(traversal, traversal.receiver, receiver, null, (item, labels) -> {
            var value = temporary(checked.typeOf(lambda));
            statements(lambda.statement(), value);
            if (!method.equals("map")) {
                var predicate = temporary(BoolType.INSTANCE);
                var last = lambda.statement().getLast();
                var site = location(last instanceof StatementExprContext expr ? expr.expr() : last);
                body.add(new Unary(predicate, CONDITION, value, site));
                if (method.equals("all")) {
                    var inverted = temporary(BoolType.INSTANCE);
                    body.add(new Unary(inverted, NOT, predicate, site));
                    predicate = inverted;
                }
                body.add(new BranchUnless(predicate, labels.advance(), span(traversal)));
            }
            if (prefix != null) {
                var append = new BinaryOperator(BinaryKind.APPEND, operatorLocation(traversal.method));
                body.add(new Binary(prefix, append, prefix, method.equals("map") ? value : item));
            } else {
                if (method.equals("find")) body.add(new Copy(result, item));
                else body.add(new Constant(result, method.equals("any")));
                body.add(new Jump(end));
            }
        });
        if (prefix != null) operands.removeLast();
        else {
            body.add(new Constant(result, method.equals("find") ? ReLangNone.SINGLETON : method.equals("all")));
            body.add(end);
        }
    }

    private Slot traversalBinding(ExprTraversalContext traversal, ReLangType element) {
        var lambda = traversal.trailingLambda();
        if (lambda.lambdaParameter().isEmpty()) return declare(traversal.method, "it", element);
        var parameter = lambda.lambdaParameter().getLast();
        return declare(parameter.ID().getSymbol(), checked.typeOf(parameter));
    }

    private Slot iterateList(ParserRuleContext owner, ExprContext receiver, Slot value, Token binding,
                             BiConsumer<Slot, Loop> emitBody) {
        int base = operands.size();
        // Keep the original list and cursor live even if the body replaces the source binding.
        // Safe navigation has already taken the present branch. The captured
        // list stays present even if the original variable is reassigned.
        var listType = checked.typeOf(receiver).unwrapOptional();
        var input = retain(value, listType);
        var outer = new HashMap<>(variables);
        int localsBase = locals.size();
        var element = listType instanceof ReLangType.ListType list
                ? list.element() : new ReLangType.UnknownType();
        var parameter = owner instanceof ExprTraversalContext traversal ? traversalBinding(traversal, element) : null;
        // A suspended traversal must preserve the original element across the
        // body. Keep that immutable binding identifiable for validation.
        var cursorName = owner instanceof ExprTraversalContext traversal && !traversal.method.getText().equals("map")
                ? BytecodePlan.PREDICATE_CURSOR + parameter.key() : "$cursor" + slots.size();
        var cursor = new Slot(slots.size(), cursorName, IntType.INSTANCE);
        slots.add(cursor);
        body.add(new Constant(cursor, 0L));
        var limit = new Slot(slots.size(), "$size" + slots.size(), IntType.INSTANCE);
        slots.add(limit);
        body.add(new Unary(limit, SIZE, input, location(receiver)));
        operands.add(cursor);
        operands.add(limit);
        var item = binding != null ? declare(binding, element) : temporary(element);
        int startIndex = body.size();
        var exit = label();
        var advance = label();
        var test = temporary(BoolType.INSTANCE);
        body.add(new Binary(test, "<", cursor, limit));
        body.add(new BranchUnless(test, exit, span(owner)));
        body.add(new Binary(item, "element", input, cursor));
        if (owner instanceof ExprTraversalContext traversal) {
            var params = traversal.trailingLambda().lambdaParameter();
            storeBinding(parameter, item, params.isEmpty() ? traversal : params.getLast());
        }
        emitBody.accept(parameter == null ? item : parameter, new Loop(exit, advance));
        body.add(advance);
        body.add(new Binary(cursor, "cursorNext", cursor, constant(1L, IntType.INSTANCE)));
        finishLoop(startIndex, exit);
        body.add(exit);
        variables.clear();
        variables.putAll(outer);
        locals.subList(localsBase, locals.size()).clear();
        operands.subList(base, operands.size()).clear();
        return input;
    }

    // Snapshot an earlier read before evaluating a sibling that may mutate the binding or yield.
    private Slot retain(ExprContext expr) {
        return retain(expression(expr), expr);
    }

    private Slot retain(Slot value, ExprContext read) {
        // A temporary may already carry the destination type from a dynamic argument check.
        return retain(value, value.name() == null ? value.type() : checked.typeOf(read));
    }

    private Slot retain(Slot value, ReLangType type) {
        if (value.name() != null) {
            // A captured argument must keep its own guard even if a later operand
            // reassigns the local before suspending.
            var snapshot = temporary(type);
            body.add(new Copy(snapshot, value));
            value = snapshot;
        } else if (!value.type().equals(type)) {
            // A computed receiver already owns a temporary. Keep its saved key.
            value = new Slot(value.index(), null, type);
        }
        operands.add(value);
        return value;
    }

    // Allocate one operation for a contiguous chain. Retain the already evaluated
    // handles across suspension, without settling a prefix or canceling its siblings.
    private void coordinate(Slot result, String kind, ExprContext chain) {
        int base = operands.size();
        retainChildren(kind, chain);
        var children = operands.subList(base, operands.size());
        body.add(new Coordinate(result, kind.equals("and"), List.copyOf(children), location(chain)));
        children.clear();
    }

    private void retainChildren(String kind, ExprContext chain) {
        var children = switch (chain) {
            case ExprAndContext and -> List.of(and.left, and.right);
            case ExprOrContext or -> List.of(or.left, or.right);
            default -> throw unsupported(chain);
        };
        for (var child : children) {
            if (checked.flattenJoin(child, kind)) retainChildren(kind, child);
            else retain(child);
        }
    }

    private void binary(Slot result, String operator, ExprContext left, ExprContext right) {
        var first = retain(left);
        var second = expression(right);
        operands.removeLast();
        if (operator.endsWith("?")) {
            // Validate dynamic replies only after both expressions run, before absence can mask a mismatch.
            var leftType = checked.typeOf(left);
            var rightType = checked.typeOf(right);
            if (hasUnknownValue(leftType) || hasUnknownValue(rightType)) {
                var guards = ReLangTypeChecker.safeOperands(operator, leftType, rightType);
                if (guards != null) {
                    first = checkValue(guards.left(), first, left);
                    second = checkValue(guards.right(), second, right);
                }
            }
        }
        var section = left.getParent() instanceof ExprBinaryContext binary
                && ("+-*/%".contains(operator) || operator.endsWith("?"))
                ? operatorLocation(binary.op) : location(left.getParent());
        var operation = new BinaryOperator(operator, section);
        body.add(new Binary(result, operation, first, second));
    }

    // An opaque reply can introduce a Boolean or a local later assigned a handle.
    // Keep the original operands across suspension and create just one composite.
    private void dynamicLogical(Slot result, Operator op, ExprContext chain) {
        var inputs = new ArrayList<ExprContext>();
        var current = chain;
        while (true) {
            if (op == AND && current instanceof ExprAndContext pair) {
                inputs.add(pair.right);
                current = pair.left;
            } else if (op == OR && current instanceof ExprOrContext pair) {
                inputs.add(pair.right);
                current = pair.left;
            } else break;
        }
        inputs.add(current);
        var base = operands.size();
        var end = label();
        var first = retain(inputs.getLast());
        for (int i = inputs.size() - 1; i >= 0; i--) {
            var input = inputs.get(i);
            var value = i == inputs.size() - 1 ? first : retain(input);
            var booleanPath = label();
            var next = label();
            var isHandle = temporary(BoolType.INSTANCE);
            body.add(new Unary(isHandle, IS_HANDLE, first, location(input)));
            body.add(new BranchUnless(isHandle, booleanPath, span(input)));
            if (value != first) body.add(new Unary(result, op == AND ? AND_HANDLE : OR_HANDLE, value, location(input)));
            body.add(new Jump(next));
            body.add(booleanPath);
            body.add(new Unary(result, op, value, location(input)));
            if (i == 0) body.add(new Jump(end));
            else if (op == AND) body.add(new BranchUnless(result, end, span(input)));
            else {
                body.add(new BranchUnless(result, next, span(input)));
                body.add(new Jump(end));
            }
            body.add(next);
        }
        var children = operands.subList(base, operands.size());
        body.add(new Coordinate(result, op == AND, List.copyOf(children), location(chain)));
        children.clear();
        body.add(end);
    }

    private void logical(Slot result, Operator op, ExprContext left, ExprContext right) {
        var end = label();
        body.add(new Copy(result, test(left, op)));
        if (op == AND) body.add(new BranchUnless(result, end, span(left)));
        else {
            var evaluate = label();
            body.add(new BranchUnless(result, evaluate, span(left)));
            body.add(new Jump(end));
            body.add(evaluate);
        }
        body.add(new Copy(result, test(right, op)));
        body.add(end);
    }

    private void string(ExprStringContext string, Slot result) {
        body.add(new Constant(result, ""));
        operands.add(result);
        for (var part : checked.templates().get(string)) {
            var next = switch (part) {
                case Literals.Text text -> constant(text.value(), STRING_TYPE);
                case Literals.Embedded expr -> unary(STRING, expr.expression(), STRING_TYPE);
            };
            body.add(new Binary(result, "+", result, next));
        }
        operands.removeLast();
    }

    private void match(ExprContext expr, ExprContext subject, List<MatchArmContext> arms, Slot result) {
        var value = subject == null ? null : retain(subject);
        var end = label();
        for (var arm : arms) {
            var next = label();
            var outer = new HashMap<>(variables);
            int base = locals.size();
            pattern(arm.matchPattern(), value, next);
            var action = arm.matchBody();
            if (action.block() != null) block(action.block(), result);
            else if (action.statement() != null) statements(List.of(action.statement()), result);
            else body.add(new Copy(result, expression(action.expr())));
            locals.subList(base, locals.size()).clear();
            variables.clear();
            variables.putAll(outer);
            body.add(new Jump(end));
            body.add(next);
        }
        if (value != null) operands.removeLast();
        var input = value == null ? constant(ReLangUnit.SINGLETON, UNIT) : value;
        body.add(new Unary(result, value == null ? NO_GUARD : NO_MATCH, input, location(expr)));
        body.add(end);
    }

    private void typeTest(Slot result, Slot value, ReLangType source, TypeRefAtomContext target) {
        var type = testableType(source, checked.typeOf(target));
        if (type == null) {
            body.add(new Constant(result, false));
            return;
        }
        var descriptor = ModuleFile.encodeBindingType(type, declarationsByType);
        body.add(new Binary(result, "is", value, constant(descriptor, STRING_TYPE)));
    }

    // Empty lists and pending handles carry no runtime element type. Exclude incompatible
    // alternatives using the checked source before inspecting the value, even inside a pair.
    private ReLangType testableType(ReLangType source, ReLangType target) {
        var inputs = new LinkedHashSet<ReLangType>();
        ReLangType.collectAlternatives(source, inputs);
        var alternatives = new LinkedHashSet<ReLangType>();
        ReLangType.collectAlternatives(target, alternatives);
        var possible = new ArrayList<ReLangType>();
        for (var candidate : alternatives) {
            if (candidate instanceof ReLangType.ListType || candidate instanceof ReLangType.MapType
                    || candidate instanceof ReLangType.AwaitableType) {
                if (inputs.stream().noneMatch(input ->
                        ReLangTypeChecker.fitsTypeTest(input, candidate))) continue;
            } else if (candidate instanceof ReLangType.ProductType product) {
                var pairs = inputs.stream().filter(ReLangType.ProductType.class::isInstance)
                        .map(ReLangType.ProductType.class::cast).toList();
                if (pairs.isEmpty() || inputs.stream().anyMatch(ReLangType.UnknownType.class::isInstance)) {
                    possible.add(candidate);
                    continue;
                }
                var heads = ReLangType.union(pairs.stream().map(p -> p.components().getFirst()).toList());
                var tails = ReLangType.union(pairs.stream().map(p -> p.components().getLast()).toList());
                var left = testableType(heads, product.components().getFirst());
                var right = testableType(tails, product.components().getLast());
                if (left != null && right != null) possible.add(ReLangType.product(List.of(left, right)));
                continue;
            }
            possible.add(candidate);
        }
        return possible.isEmpty() ? null : ReLangType.union(possible);
    }

    private void pattern(MatchPatternContext pattern, Slot value, Label next) {
        switch (pattern) {
            case PatternWildcardContext ignored -> {}
            case PatternExprContext p -> {
                var matches = value == null ? test(p.expr(), GUARD) : temporary(BoolType.INSTANCE);
                if (value != null) body.add(new Binary(matches, "matches", value, expression(p.expr())));
                body.add(new BranchUnless(matches, next, span(p)));
            }
            case PatternNoneContext p -> {
                var matches = temporary(BoolType.INSTANCE);
                body.add(new Binary(matches, "matches", value, constant(ReLangNone.SINGLETON, new ReLangType.NoneType())));
                body.add(new BranchUnless(matches, next, span(p)));
            }
            case PatternIsContext p -> requireType(value, p, p.typeRefAtom(), next);
            case PatternBindingContext p -> {
                if (p.typeRefAtom() != null) requireType(value, p, p.typeRefAtom(), next);
                body.add(new Copy(declare(p.ID().getSymbol(), checked.typeOf(p)), value));
            }
            case PatternProductContext p -> productPattern(p, value, next);
            default -> throw unsupported(pattern);
        }
    }

    private void requireType(Slot value, MatchPatternContext pattern, TypeRefAtomContext target, Label next) {
        var matches = temporary(BoolType.INSTANCE);
        typeTest(matches, value, checked.patternSources().get(pattern), target);
        body.add(new BranchUnless(matches, next, span(target)));
    }

    private void productPattern(PatternProductContext pattern, Slot value, Label next) {
        // A non-product alternative or a differently grouped pair falls through to the next arm.
        var parts = pattern.matchPattern();
        // An interpolated literal can suspend. Keep the untested children on the
        // operand stack in reverse order so each is live through its own pattern.
        for (int i = parts.size() - 1; i > 0; i--) {
            var pair = temporary(BoolType.INSTANCE);
            body.add(new Unary(pair, IS_PRODUCT, value, location(pattern)));
            body.add(new BranchUnless(pair, next, span(pattern)));
            var left = temporary(new ReLangType.UnknownType());
            var right = temporary(new ReLangType.UnknownType());
            body.add(new Unary(left, PRODUCT_LEFT, value, location(pattern)));
            body.add(new Unary(right, PRODUCT_RIGHT, value, location(pattern)));
            operands.add(right);
            value = left;
        }
        operands.add(value);
        for (var part : parts) {
            pattern(part, operands.getLast(), next);
            operands.removeLast();
        }
    }

    private void invoke(ExprCallContext call, Slot result) {
        var function = checked.callSignatures().get(call);
        if (call.SPAWN() != null) {
            // Reject unsafe deployment policy before an argument or default can publish work.
            var guard = new FunctionSignature("$checkSpawn:" + function.name(), List.of(), 0, BoolType.INSTANCE, null);
            body.add(new Invoke(temporary(BoolType.INSTANCE), guard, List.of(), site(call)));
        }
        var bound = new Slot[function.params().size()];
        int base = operands.size();
        if (call.callArguments() != null) {
            for (var arg : call.callArguments().callArg()) {
                var expr = arg instanceof CallArgPositionalContext pos ? pos.expr() : ((CallArgNamedContext) arg).expr();
                var index = checked.argumentIndices().get(arg);
                var expected = function.params().get(index).type();
                bound[index] = retain(checkValue(expected, expression(expr), expr), expr);
            }
        }
        operands.subList(base, operands.size()).clear();
        var arguments = new ArrayList<>(Arrays.asList(bound));
        for (int i = 0; i < bound.length; i++) {
            if (!function.params().get(i).hasDefault()) continue;
            boolean missing = bound[i] == null;
            if (missing) arguments.set(i, constant(ReLangNone.SINGLETON, new ReLangType.NoneType()));
            arguments.add(constant(missing, BoolType.INSTANCE));
        }
        var invocation = call.SPAWN() == null ? function : spawnCall(function, needsBinder(function));
        body.add(new Invoke(result, invocation, List.copyOf(arguments), site(call)));
    }

    private Slot test(ExprContext expr, Operator op) {
        return unary(op, expr, BoolType.INSTANCE);
    }

    private Slot unary(Operator op, ExprContext expr, ReLangType type) {
        var result = temporary(type);
        body.add(new Unary(result, op, expression(expr), location(expr)));
        return result;
    }

    private Label label() {
        return new Label(++nextLabel);
    }

    private Site site(ParserRuleContext expr) {
        // Preserve the type proven at this specific wait or caller continuation. A name
        // can be shadowed while its outer binding is still live across the suspension.
        var facts = checked.resumeTypes().getOrDefault(expr, Map.of());
        var saved = new ArrayList<Slot>(locals.size() + operands.size());
        for (var slot : locals) {
            var declaration = bindingSites.get(slot);
            var refined = declaration == null ? null : facts.get(declaration);
            saved.add(refined == null ? slot : new Slot(slot.index(), slot.name(), refined));
        }
        saved.addAll(operands);
        return new Site(++sites.next, location(expr), List.copyOf(saved));
    }

    private Slot constant(Object value, ReLangType type) {
        var slot = temporary(type);
        body.add(new Constant(slot, value));
        return slot;
    }

    private Slot temporary(ReLangType type) {
        var slot = new Slot(slots.size(), null, type);
        slots.add(slot);
        return slot;
    }

    private Slot declare(Token token, ReLangType type) {
        return declare(token, token.getText(), type);
    }

    private Slot declare(Token token, String name, ReLangType type) {
        // The checker anchors implicit "it" at the method token but uses the binding's length.
        return declare(name, type, SourceRange.fromSnippet(token.getLine(), token.getCharPositionInLine(), name));
    }

    private Slot declare(String name, ReLangType type, SourceRange declaration) {
        int count = declarations.merge(name, 1, Integer::sum);
        var slot = new Slot(slots.size(), count == 1 ? name : name + "#" + count, type);
        slots.add(slot);
        locals.add(slot);
        variables.put(name, slot);
        if (declaration != null) bindingSites.put(slot, declaration);
        return slot;
    }

    private SourceSection operatorLocation(org.antlr.v4.runtime.Token token) {
        return localSection(ReLangTruffleParser.section(checked.source(), token, token), token.getLine());
    }

    private SourceSection location(ParserRuleContext ctx) {
        return localSection(ReLangTruffleParser.section(checked.source(), ctx), ctx.start.getLine());
    }

    private SourceSection localSection(SourceSection section, int line) {
        if (section == null || sites.locations == null) return section;
        var module = sites.locations.module(line);
        var offset = sites.locations.firstOffset(module);
        return sites.files.get(module).createSection(section.getCharIndex() - offset, section.getCharLength());
    }

    private SourceRange span(ParserRuleContext ctx) {
        var range = new SourceRange(ctx.start.getLine(), ctx.start.getCharPositionInLine(),
                ctx.stop.getLine(), ctx.stop.getCharPositionInLine() + ctx.stop.getStopIndex() - ctx.stop.getStartIndex() + 1);
        return sites.locations == null ? range : sites.locations.at(range).range();
    }

    private ReLangTypeCheckException unsupported(ParserRuleContext ctx) {
        var token = ctx.start;
        var error = new TypeError(DiagnosticCodes.UNSUPPORTED_CONSTRUCT, span(ctx).startLine(), token.getCharPositionInLine(),
                "Unsupported language construct", token.getText(),
                null);
        var source = location(ctx).getSource();
        return new ReLangTypeCheckException(List.of(error), source.getName(), source.getCharacters().toString());
    }
}
