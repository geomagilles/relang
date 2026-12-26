package com.relang.parser;

import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import org.antlr.v4.runtime.ParserRuleContext;
import com.relang.FunctionDescriptor;
import com.relang.ReLang;
import com.relang.ReLangRootNode;
import com.relang.nodes.ReLangNode;
import com.relang.nodes.ReLangSavedOperandNode;
import com.relang.nodes.ReLangAwaitNode;
import com.relang.nodes.ReLangBlockNode;
import com.relang.nodes.ReLangBuiltinResolvedNode;
import com.relang.nodes.ReLangBuiltinPendingNode;
import com.relang.nodes.LongLiteralNode;
import com.relang.nodes.DoubleLiteralNode;
import com.relang.nodes.BooleanLiteralNode;
import com.relang.nodes.StringLiteralNode;
import com.relang.nodes.NoneLiteralNode;
import com.relang.nodes.UnitLiteralNode;
import com.relang.nodes.AddNodeGen;
import com.relang.nodes.SubNodeGen;
import com.relang.nodes.MulNodeGen;
import com.relang.nodes.DivNodeGen;
import com.relang.nodes.ModNodeGen;
import com.relang.nodes.NegateNodeGen;
import com.relang.nodes.NotNodeGen;
import com.relang.nodes.LogicalAndNode;
import com.relang.nodes.LogicalOrNode;
import com.relang.nodes.LessThanNodeGen;
import com.relang.nodes.LessOrEqualNodeGen;
import com.relang.nodes.GreaterThanNodeGen;
import com.relang.nodes.GreaterOrEqualNodeGen;
import com.relang.nodes.EqualsNodeGen;
import com.relang.nodes.NotEqualsNodeGen;
import com.relang.nodes.ReLangIfNode;
import com.relang.nodes.ReLangWhileNode;
import com.relang.nodes.ReLangReadLocalVarNodeGen;
import com.relang.nodes.ReLangWriteLocalVarNodeGen;
import com.relang.nodes.ReLangReturnNode;
import com.relang.nodes.ReLangInvokeNode;
import com.relang.nodes.ReLangReadArgumentNode;
import com.relang.nodes.ReLangBreakNode;
import com.relang.nodes.ReLangContinueNode;
import com.relang.nodes.ReLangForRangeNode;
import com.relang.nodes.ReLangMatchNode;
import com.relang.nodes.ReLangMatchSubjectlessNode;
import com.relang.nodes.ToStringNodeGen;
import com.relang.nodes.DurationLiteralNode;
import com.relang.nodes.BytesLiteralNode;
import com.relang.nodes.ReLangBuiltinNowNode;
import com.relang.nodes.ReLangBuiltinFailureNode;
import com.relang.nodes.ReLangBuiltinJsonNode;
import com.relang.nodes.ReLangFieldAccessNode;
import com.relang.nodes.ReLangConstructNode;
import com.relang.nodes.ReLangProductNode;
import com.relang.nodes.ReLangPropagateNode;
import com.relang.nodes.ReLangDurableBuiltin;
import com.relang.nodes.ReLangCommitNode;
import com.relang.nodes.ReLangTraversalNode;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;
import org.antlr.v4.runtime.Token;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ReLangTruffleParser {

    private static class ParseContext {
        final FrameDescriptor.Builder frameBuilder = FrameDescriptor.newBuilder();
        final Map<String, Integer> locals = new HashMap<>();
        final Map<String, Integer> declarations = new HashMap<>();
        final Source source;
        final Map<ReLangParser.ExprStringContext, List<Literals.Part>> templates;
        final boolean resumable;
        final CheckedSource checked;
        int temporaryCount;

        ParseContext(Source source, Map<ReLangParser.ExprStringContext, List<Literals.Part>> templates, boolean resumable, CheckedSource checked) {
            this.checked = checked;
            this.resumable = resumable;
            this.templates = templates;
            this.source = source;
        }

        int temporary() {
            return frameBuilder.addSlot(com.oracle.truffle.api.frame.FrameSlotKind.Object, "$operand" + temporaryCount++, null);
        }

        int declare(String name) {
            var count = declarations.merge(name, 1, Integer::sum);
            var key = count == 1 ? name : name + "#" + count;
            int slot = frameBuilder.addSlot(com.oracle.truffle.api.frame.FrameSlotKind.Illegal, key, null);
            locals.put(name, slot);
            return slot;
        }

        int getSlot(String name) {
            return locals.containsKey(name) ? locals.get(name) : declare(name);
        }

        SourceSection sourceSection(ParserRuleContext ctx) {
            return ReLangTruffleParser.section(source, ctx);
        }
    }

    /** ANTLR indexes Unicode code points. Truffle uses UTF-16 offsets. */
    public static SourceSection section(Source source, ParserRuleContext ctx) {
        if (source == null || ctx == null || ctx.start == null) return null;
        int start = ctx.start.getStartIndex();
        int end = (ctx.stop == null ? ctx.start : ctx.stop).getStopIndex() + 1;
        if (start < 0 || end <= start || end > source.getLength()) return null;
        if (ctx.start.getInputStream().size() != source.getLength()) {
            var text = source.getCharacters();
            int length = end - start;
            start = Character.offsetByCodePoints(text, 0, start);
            end = Character.offsetByCodePoints(text, start, length);
        }
        return source.createSection(start, end - start);
    }

    /** When a statement is re-entered, its earlier operands must keep their original values. */
    private static final class Operands {
        private final ParseContext context;
        private final List<Integer> slots = new ArrayList<>();

        Operands(ParseContext context) {
            this.context = context;
        }

        ReLangNode save(ReLangNode operand) {
            if (!context.resumable) return operand;
            int slot = context.temporary();
            slots.add(slot);
            return new ReLangSavedOperandNode(operand, slot);
        }

        ReLangNode finish(ReLangNode node) {
            if (slots.isEmpty()) return node;
            return new ReLangSavedOperandNode.Scope(node, slots.stream().mapToInt(Integer::intValue).toArray());
        }
    }

    private record ParamInfo(List<String> names, List<ReLangNode> setupNodes, int requiredCount) {}

    /**
     * Parse source text into an ANTLR parse tree (no Truffle nodes).
     * Useful for static analysis passes before Truffle node construction.
     */
    public static ReLangParser.SourceContext parseAntlr(Source source) {
        var lexer = new ReLangLexer(CharStreams.fromString(source.getCharacters().toString()));
        var parser = new ReLangParser(new CommonTokenStream(lexer));
        var errors = new ArrayList<SyntaxError>();
        var errorListener = new BaseErrorListener() {
            @Override
            public void syntaxError(
                    Recognizer<?, ?> recognizer,
                    Object offendingSymbol,
                    int line,
                    int charPositionInLine,
                    String msg,
                    RecognitionException e
            ) {
                var sourceSnippet = offendingSymbol instanceof Token token
                        && token.getText() != null
                        && !"<EOF>".equals(token.getText())
                        ? token.getText()
                        : null;
                var translated = SyntaxDiagnosticTranslator.translate(msg, sourceSnippet);
                errors.add(new SyntaxError(
                        translated.code(),
                        line,
                        charPositionInLine,
                        translated.message(),
                        sourceSnippet,
                        translated.help()
                ));
            }
        };

        lexer.removeErrorListeners();
        parser.removeErrorListeners();
        lexer.addErrorListener(errorListener);
        parser.addErrorListener(errorListener);

        var tree = parser.source();
        if (!errors.isEmpty()) {
            throw new ReLangSyntaxException(
                    errors,
                    source != null ? source.getName() : null,
                    source != null ? source.getCharacters().toString() : null
            );
        }
        return tree;
    }

    /**
     * Build Truffle nodes from a pre-parsed ANTLR tree.
     */
    public static Map<String, FunctionDescriptor> buildTruffleNodes(ReLang language, ReLangParser.SourceContext tree, Source source) {
        return buildTruffleNodes(language, tree, source, Map.of(), true, null);
    }

    public static Map<String, FunctionDescriptor> buildTruffleNodes(ReLang language, CheckedSource checked) {
        return buildTruffleNodes(language, checked.tree(), checked.source(), checked.templates(), checked.canSuspend(), checked);
    }

    private static Map<String, FunctionDescriptor> buildTruffleNodes(
            ReLang language, ReLangParser.SourceContext tree, Source source,
            Map<ReLangParser.ExprStringContext, List<Literals.Part>> templates, boolean resumable, CheckedSource checked) {
        Map<String, FunctionDescriptor> functions = new HashMap<>();

        // Parse functions first (hoisting)
        for (var funcCtx : tree.function()) {
            switch (funcCtx) {
                case ReLangParser.FunctionBlockContext fb -> {
                    var functionName = fb.ID().getText();
                    var context = new ParseContext(source, templates, resumable, checked);
                    var paramInfo = parseTypedParams(context, fb.typedParameters());
                    var body = parseBlock(context, fb.block());

                    ReLangNode fullBody;
                    if (!paramInfo.setupNodes.isEmpty()) {
                        var allNodes = new ArrayList<>(paramInfo.setupNodes);
                        allNodes.add(body);
                        fullBody = new ReLangBlockNode(allNodes.toArray(new ReLangNode[0]));
                    } else {
                        fullBody = body;
                    }

                    var rootNode = new ReLangRootNode(language, context.frameBuilder.build(), fullBody,
                            functionName, context.sourceSection(funcCtx));
                    functions.put(functionName, new FunctionDescriptor(rootNode.getCallTarget(), paramInfo.names, paramInfo.requiredCount));
                }
                case ReLangParser.FunctionExprContext fe -> {
                    var functionName = fe.ID().getText();
                    var context = new ParseContext(source, templates, resumable, checked);
                    var paramInfo = parseTypedParams(context, fe.typedParameters());
                    var bodyExpr = parseExpr(context, fe.expr());
                    bodyExpr.statementBindings(Map.copyOf(context.locals));

                    // Wrap expression body - parameter setup + expression as single block
                    List<ReLangNode> bodyNodes = new ArrayList<>(paramInfo.setupNodes);
                    bodyNodes.add(bodyExpr);
                    var fullBody = new ReLangBlockNode(bodyNodes.toArray(new ReLangNode[0]));

                    var rootNode = new ReLangRootNode(language, context.frameBuilder.build(), fullBody,
                            functionName, context.sourceSection(funcCtx));
                    functions.put(functionName, new FunctionDescriptor(rootNode.getCallTarget(), paramInfo.names, paramInfo.requiredCount));
                }
                default -> throw new IllegalArgumentException("Unknown function type: " + funcCtx.getClass().getSimpleName());
            }
        }

        // Parse main body (top-level statements)
        var mainContext = new ParseContext(source, templates, resumable, checked);
        List<ReLangNode> mainNodes = new ArrayList<>();
        if (tree.command().isEmpty()) {
            // If no main code, minimal dummy
            mainNodes.add(new LongLiteralNode(0));
        } else {
            for (var cmd : tree.command()) {
                mainNodes.add(parseStatement(mainContext, cmd.statement()));
            }
        }

        var mainBody = new ReLangBlockNode(mainNodes.toArray(new ReLangNode[0]));
        var mainRoot = new ReLangRootNode(language, mainContext.frameBuilder.build(), mainBody,
                "<entry>", source == null ? null : source.createSection(0, source.getLength()));

        functions.put("", new FunctionDescriptor(mainRoot.getCallTarget(), List.of(), 0));

        // Register built-in functions for awaitables
        var resolvedRoot = new ReLangBuiltinResolvedNode(language);
        functions.put("resolved", new FunctionDescriptor(resolvedRoot.getCallTarget(), List.of("value"), 1));

        var pendingRoot = new ReLangBuiltinPendingNode(language);
        functions.put("pending", new FunctionDescriptor(pendingRoot.getCallTarget(), List.of(), 0));

        var nowRoot = new ReLangBuiltinNowNode(language);
        functions.put("now", new FunctionDescriptor(nowRoot.getCallTarget(), List.of(), 0));

        var failureRoot = new ReLangBuiltinFailureNode(language);
        functions.put("Failure", new FunctionDescriptor(failureRoot.getCallTarget(), List.of("message"), 1));

        var jsonRoot = new ReLangBuiltinJsonNode(language);
        functions.put("json", new FunctionDescriptor(jsonRoot.getCallTarget(), List.of("text"), 1));

        functions.put("timer", new FunctionDescriptor(new ReLangDurableBuiltin(language, "timer").getCallTarget(),
                List.of("d"), 1));
        functions.put("request", new FunctionDescriptor(new ReLangDurableBuiltin(language, "request").getCallTarget(),
                List.of("name", "argument", "attempts", "timeout"), 4));
        functions.put("<receive>", new FunctionDescriptor(new ReLangDurableBuiltin(language, "<receive>").getCallTarget(),
                List.of("type"), 1));
        return functions;
    }

    /**
     * Convenience method: ANTLR parse + build Truffle nodes in one call.
     */
    public static Map<String, FunctionDescriptor> parse(ReLang language, Source source) {
        var tree = parseAntlr(source);
        return buildTruffleNodes(language, tree, source);
    }

    private static ParamInfo parseTypedParams(ParseContext context, ReLangParser.TypedParametersContext paramsCtx) {
        List<String> names = new ArrayList<>();
        List<ReLangNode> setupNodes = new ArrayList<>();
        int requiredCount = 0;
        boolean seenDefault = false;

        if (paramsCtx != null) {
            int argIndex = 0;
            for (var param : paramsCtx.typedParam()) {
                var paramName = param.ID().getText();
                names.add(paramName);
                int slot = context.getSlot(paramName);

                ReLangNode defaultNode = null;
                if (param.expr() != null) {
                    defaultNode = parseExpr(context, param.expr());
                    seenDefault = true;
                } else {
                    if (seenDefault) {
                        throw new RuntimeException("Non-default parameter '" + paramName + "' follows default parameter");
                    }
                    requiredCount++;
                }

                ReLangNode readArg = new ReLangReadArgumentNode(argIndex, defaultNode);
                ReLangNode writeArg = ReLangWriteLocalVarNodeGen.create(readArg, slot);
                setupNodes.add(writeArg);
                argIndex++;
            }
        }

        return new ParamInfo(names, setupNodes, requiredCount);
    }

    /** Set source section on a node and return it, for chaining. */
    private static ReLangNode withSourceSection(ParseContext context, org.antlr.v4.runtime.ParserRuleContext ruleCtx, ReLangNode node) {
        var ss = context.sourceSection(ruleCtx);
        if (ss != null) node.assignSourceSection(ss);
        return node;
    }

    private static ReLangNode parseBlock(ParseContext context, ReLangParser.BlockContext ctx) {
        var outer = new HashMap<>(context.locals);
        List<ReLangNode> nodes = new ArrayList<>();
        for (var stmt : ctx.statement()) {
            nodes.add(parseStatement(context, stmt));
        }
        context.locals.clear();
        context.locals.putAll(outer);
        var node = new ReLangBlockNode(nodes.toArray(new ReLangNode[0]));
        return withSourceSection(context, ctx, node);
    }

    private static ReLangNode parseStatement(ParseContext context, ReLangParser.StatementContext ctx) {
        var visible = Map.copyOf(context.locals);
        var node = switch (ctx) {
            case ReLangParser.StatementExprContext s -> parseExpr(context, s.expr());
            case ReLangParser.StatementAssignmentContext s -> parseAssignment(context, s.assignment());
            case ReLangParser.StatementLetContext s -> parseLet(context, s);
            case ReLangParser.StatementIfContext s -> parseIf(context, s.expr(), s.block());
            case ReLangParser.StatementIfNoParensContext s -> parseIf(context, s.expr(), s.block());
            case ReLangParser.StatementWhileContext s -> parseWhile(context, s.expr(), s.block());
            case ReLangParser.StatementWhileNoParensContext s -> parseWhile(context, s.expr(), s.block());
            case ReLangParser.StatementForRangeContext s -> parseForRange(context, s.ID().getText(), s.expr(), s.block(), false);
            case ReLangParser.StatementForRangeInclusiveContext s -> parseForRange(context, s.ID().getText(), s.expr(), s.block(), true);
            case ReLangParser.StatementReturnContext s -> new ReLangReturnNode(parseExpr(context, s.expr()));
            case ReLangParser.StatementBreakContext ignored -> new ReLangBreakNode();
            case ReLangParser.StatementContinueContext ignored -> new ReLangContinueNode();
            case ReLangParser.StatementCheckpointContext ignored -> new com.relang.nodes.ReLangCheckpointNode();
            case null -> throw new IllegalArgumentException("Statement context cannot be null");
            default -> throw new IllegalArgumentException("Unknown statement type: " + ctx.getClass().getSimpleName());
        };
        node.statementBindings(visible);
        return withSourceSection(context, ctx, node);
    }

    private static ReLangNode parseLet(ParseContext context, ReLangParser.StatementLetContext ctx) {
        var varName = ctx.ID().getText();
        var valueNode = parseExpr(context, ctx.expr());
        int slot = context.declare(varName);
        return ReLangWriteLocalVarNodeGen.create(valueNode, slot);
    }

    private static ReLangNode parseIf(ParseContext context, ReLangParser.ExprContext test,
                                      List<ReLangParser.BlockContext> blocks) {
        var operands = new Operands(context);
        var condition = operands.save(parseExpr(context, test));
        var thenPart = parseBlock(context, blocks.getFirst());
        var elsePart = blocks.size() > 1 ? parseBlock(context, blocks.getLast()) : null;
        return operands.finish(new ReLangIfNode(condition, thenPart, elsePart));
    }

    private static ReLangNode parseWhile(ParseContext context, ReLangParser.ExprContext test,
                                         ReLangParser.BlockContext block) {
        return new ReLangWhileNode(parseExpr(context, test), parseBlock(context, block),
                context.resumable ? context.temporary() : -1);
    }

    private static ReLangNode parseAssignment(ParseContext context, ReLangParser.AssignmentContext ctx) {
        var varName = ctx.ID().getText();
        var valueNode = parseExpr(context, ctx.expr());
        int slot = context.getSlot(varName);
        return ReLangWriteLocalVarNodeGen.create(valueNode, slot);
    }

    private static ReLangNode parseExpr(ParseContext context, ReLangParser.ExprContext ctx) {
        var operands = new Operands(context);
        var node = switch (ctx) {
            case ReLangParser.ExprBinaryContext bin -> parseBinaryExpr(context, operands, bin);
            case ReLangParser.ExprIntContext intCtx -> new LongLiteralNode(Long.parseLong(intCtx.INT().getText().replace("_", "")));
            case ReLangParser.ExprFloatContext floatCtx -> new DoubleLiteralNode(Double.parseDouble(floatCtx.FLOAT().getText().replace("_", "")));
            case ReLangParser.ExprStringContext strCtx -> parseStringExpr(context, operands, strCtx);
            case ReLangParser.ExprTrueContext ignored -> new BooleanLiteralNode(true);
            case ReLangParser.ExprFalseContext ignored -> new BooleanLiteralNode(false);
            case ReLangParser.ExprNoneContext ignored -> new NoneLiteralNode();
            case ReLangParser.ExprUnitContext ignored -> new UnitLiteralNode();
            case ReLangParser.ExprNegateContext neg -> NegateNodeGen.create(parseExpr(context, neg.expr()));
            case ReLangParser.ExprAwaitContext awaitCtx -> new ReLangAwaitNode(operands.save(parseExpr(context, awaitCtx.expr())));
            case ReLangParser.ExprNotContext notCtx -> NotNodeGen.create(parseExpr(context, notCtx.expr()));
            case ReLangParser.ExprAndContext andCtx -> new LogicalAndNode(operands.save(parseExpr(context, andCtx.left)), parseExpr(context, andCtx.right));
            case ReLangParser.ExprOrContext orCtx -> new LogicalOrNode(operands.save(parseExpr(context, orCtx.left)), parseExpr(context, orCtx.right));
            case ReLangParser.ExprProductContext prod -> new ReLangProductNode(operands.save(parseExpr(context, prod.left)), parseExpr(context, prod.right));
            case ReLangParser.ExprParenContext paren -> parseExpr(context, paren.expr());
            case ReLangParser.ExprIdContext id -> ReLangReadLocalVarNodeGen.create(context.getSlot(id.ID().getText()));
            case ReLangParser.ExprCallContext call -> parseCallExpr(context, operands, call);
            case ReLangParser.ExprListContext list -> new ReLangTraversalNode.Literal(list.expr().stream()
                    .map(item -> operands.save(parseExpr(context, item))).toArray(ReLangNode[]::new));
            case ReLangParser.ExprTraversalContext traversal -> {
                var input = operands.save(parseExpr(context, traversal.receiver));
                var name = traversal.item == null ? "it" : traversal.item.getText();
                var outer = context.locals.get(name);
                int item = context.declare(name);
                var predicate = parseExpr(context, traversal.predicate);
                if (outer == null) context.locals.remove(name);
                else context.locals.put(name, outer);
                yield new ReLangTraversalNode(input, predicate, traversal.method.getText(), context.temporary(), item);
            }
            case ReLangParser.ExprHandleMethodContext method ->
                    new ReLangFieldAccessNode(parseExpr(context, method.expr()), method.ID().getText());
            case ReLangParser.ExprReceiveContext receive ->
                    new ReLangInvokeNode("<receive>", new ReLangNode[]{new StringLiteralNode(receive.ID().getText())});
            case ReLangParser.ExprPropagateContext prop -> new ReLangPropagateNode(parseExpr(context, prop.expr()),
                    context.checked != null && context.checked.typeOf(prop.expr()) instanceof ReLangType.UnionType);
            case ReLangParser.ExprFieldAccessContext fa -> new ReLangFieldAccessNode(parseExpr(context, fa.expr()), fa.ID().getText());
            case ReLangParser.ExprConstructContext con -> parseConstructExpr(context, operands, con);
            case ReLangParser.ExprIfElseContext ifElse -> parseIf(context, ifElse.expr(), ifElse.block());
            case ReLangParser.ExprMatchSubjectContext matchCtx -> parseMatchSubject(context, operands, matchCtx);
            case ReLangParser.ExprMatchSubjectlessContext matchCtx -> parseMatchSubjectless(context, operands, matchCtx);
            case ReLangParser.ExprDurationContext durCtx -> new DurationLiteralNode(Literals.durationMillis(durCtx));
            case ReLangParser.ExprBytesContext bytesCtx -> new BytesLiteralNode(Literals.bytes(bytesCtx));
            case null -> throw new IllegalArgumentException("Expression context cannot be null");
            default -> throw new IllegalArgumentException("Unknown expr type: " + ctx.getText());
        };
        var expression = operands.finish(withSourceSection(context, ctx, node));
        if (CheckedSource.commits(ctx) || context.checked != null
                && (ctx instanceof ReLangParser.ExprAndContext || ctx instanceof ReLangParser.ExprOrContext)
                && context.checked.typeOf(ctx) instanceof ReLangType.AwaitableType) {
            return new ReLangCommitNode(expression, context.temporary());
        }
        return expression;
    }

    private static ReLangNode parseBinaryExpr(ParseContext context, Operands operands, ReLangParser.ExprBinaryContext bin) {
        var left = operands.save(parseExpr(context, bin.left));
        var right = parseExpr(context, bin.right);

        return switch (bin.op.getText()) {
            case "+" -> AddNodeGen.create(left, right);
            case "-" -> SubNodeGen.create(left, right);
            case "*" -> MulNodeGen.create(left, right);
            case "/" -> DivNodeGen.create(left, right);
            case "%" -> ModNodeGen.create(left, right);
            case "<" -> LessThanNodeGen.create(left, right);
            case "<=" -> LessOrEqualNodeGen.create(left, right);
            case ">" -> GreaterThanNodeGen.create(left, right);
            case ">=" -> GreaterOrEqualNodeGen.create(left, right);
            case "==" -> EqualsNodeGen.create(left, right);
            case "!=" -> NotEqualsNodeGen.create(left, right);
            default -> throw new IllegalArgumentException("Unknown operator: " + bin.op.getText());
        };
    }

    private static ReLangNode parseCallExpr(ParseContext context, Operands operands, ReLangParser.ExprCallContext call) {
        var funcName = call.ID().getText();
        List<ReLangNode> args = new ArrayList<>();
        List<String> argNames = new ArrayList<>();

        if (call.callArguments() != null) {
            for (var callArg : call.callArguments().callArg()) {
                switch (callArg) {
                    case ReLangParser.CallArgPositionalContext pos -> {
                        args.add(operands.save(parseExpr(context, pos.expr())));
                        argNames.add(null);
                    }
                    case ReLangParser.CallArgNamedContext named -> {
                        args.add(operands.save(parseExpr(context, named.expr())));
                        argNames.add(funcName.equals("timer") ? "d" : named.ID().getText());
                    }
                    default -> throw new IllegalArgumentException("Unknown call arg type: " + callArg.getClass().getSimpleName());
                }
            }
        }
        return new ReLangInvokeNode(funcName, args.toArray(new ReLangNode[0]), argNames.toArray(new String[0]));
    }

    private static ReLangNode parseConstructExpr(ParseContext context, Operands operands, ReLangParser.ExprConstructContext con) {
        var typeName = con.ID().getText();
        var fieldNames = new ArrayList<String>();
        var fieldValues = new ArrayList<ReLangNode>();
        for (var fi : con.fieldInit()) {
            fieldNames.add(fi.ID().getText());
            fieldValues.add(operands.save(parseExpr(context, fi.expr())));
        }
        return new ReLangConstructNode(typeName,
                fieldNames.toArray(new String[0]),
                fieldValues.toArray(new ReLangNode[0]));
    }

    private static ReLangNode parseForRange(ParseContext context, String varName,
                                             List<ReLangParser.ExprContext> bounds,
                                             ReLangParser.BlockContext block, boolean inclusive) {
        var operands = new Operands(context);
        var startNode = operands.save(parseExpr(context, bounds.getFirst()));
        var endNode = operands.save(parseExpr(context, bounds.getLast()));
        var outer = context.locals.get(varName);
        int slot = context.declare(varName);
        var body = parseBlock(context, block);
        if (outer == null) context.locals.remove(varName);
        else context.locals.put(varName, outer);
        return operands.finish(new ReLangForRangeNode(startNode, endNode, body, slot, inclusive,
                context.resumable ? context.temporary() : -1));
    }

    private static ReLangNode parseMatchSubject(ParseContext context, Operands operands, ReLangParser.ExprMatchSubjectContext ctx) {
        var subject = operands.save(parseExpr(context, ctx.expr()));
        var arms = new ArrayList<ReLangMatchNode.MatchArmNode>();
        for (var armCtx : ctx.matchArm()) {
            arms.add(parseMatchArm(context, operands, armCtx));
        }
        return new ReLangMatchNode(subject, arms.toArray(new ReLangMatchNode.MatchArmNode[0]));
    }

    private static ReLangMatchNode.MatchArmNode parseMatchArm(ParseContext context, Operands operands, ReLangParser.MatchArmContext armCtx) {
        var patternCtx = armCtx.matchPattern();
        var bodyNode = parseMatchBody(context, armCtx.matchBody());

        return switch (patternCtx) {
            case ReLangParser.PatternWildcardContext ignored ->
                new ReLangMatchNode.MatchArmNode(ReLangMatchNode.MatchArmNode.MatchPatternKind.WILDCARD, null, bodyNode);
            case ReLangParser.PatternNoneContext ignored ->
                new ReLangMatchNode.MatchArmNode(ReLangMatchNode.MatchArmNode.MatchPatternKind.NONE, null, bodyNode);
            case ReLangParser.PatternExprContext exprCtx ->
                new ReLangMatchNode.MatchArmNode(ReLangMatchNode.MatchArmNode.MatchPatternKind.LITERAL, operands.save(parseExpr(context, exprCtx.expr())), bodyNode);
            case null -> throw new IllegalArgumentException("Match pattern cannot be null");
            default -> throw new IllegalArgumentException("Unknown match pattern: " + patternCtx.getClass().getSimpleName());
        };
    }

    private static ReLangNode parseMatchSubjectless(ParseContext context, Operands operands, ReLangParser.ExprMatchSubjectlessContext ctx) {
        var arms = new ArrayList<ReLangMatchSubjectlessNode.SubjectlessArmNode>();
        for (var armCtx : ctx.matchArm()) {
            var arm = parseSubjectlessArm(context, operands, armCtx);
            arm.assignSourceSection(context.sourceSection(armCtx.matchPattern()));
            arms.add(arm);
        }
        return new ReLangMatchSubjectlessNode(arms.toArray(new ReLangMatchSubjectlessNode.SubjectlessArmNode[0]));
    }

    private static ReLangMatchSubjectlessNode.SubjectlessArmNode parseSubjectlessArm(ParseContext context, Operands operands, ReLangParser.MatchArmContext armCtx) {
        var patternCtx = armCtx.matchPattern();
        var bodyNode = parseMatchBody(context, armCtx.matchBody());

        return switch (patternCtx) {
            case ReLangParser.PatternWildcardContext ignored ->
                new ReLangMatchSubjectlessNode.SubjectlessArmNode(true, null, bodyNode);
            case ReLangParser.PatternExprContext exprCtx ->
                new ReLangMatchSubjectlessNode.SubjectlessArmNode(false, operands.save(parseExpr(context, exprCtx.expr())), bodyNode);
            case ReLangParser.PatternNoneContext ignored ->
                new ReLangMatchSubjectlessNode.SubjectlessArmNode(true, null, bodyNode); // none in subjectless treated as wildcard
            case null -> throw new IllegalArgumentException("Match pattern cannot be null");
            default -> throw new IllegalArgumentException("Unknown match pattern: " + patternCtx.getClass().getSimpleName());
        };
    }

    private static ReLangNode parseMatchBody(ParseContext context, ReLangParser.MatchBodyContext bodyCtx) {
        if (bodyCtx.block() != null) {
            return parseBlock(context, bodyCtx.block());
        } else {
            return parseExpr(context, bodyCtx.expr());
        }
    }

    private static ReLangNode parseStringExpr(ParseContext context, Operands operands, ReLangParser.ExprStringContext ctx) {
        var parts = context.templates.get(ctx);
        if (parts == null) parts = Literals.string(ctx);
        ReLangNode result = null;
        for (var part : parts) {
            ReLangNode next = switch (part) {
                case Literals.Text text -> new StringLiteralNode(text.value());
                case Literals.Embedded expr -> operands.save(ToStringNodeGen.create(parseExpr(context, expr.expression())));
            };
            result = result == null ? next : AddNodeGen.create(result, next);
        }
        return result == null ? new StringLiteralNode("") : result;
    }
}
