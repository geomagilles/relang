package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import org.antlr.v4.runtime.ParserRuleContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** One parse tree and the final types of expressions, local bindings and function signatures. */
public record CheckedSource(Source source, ReLangParser.SourceContext tree,
                            Map<ParserRuleContext, ReLangType> types, Map<String, FunctionSignature> functions,
                            Map<String, FunctionSignature> constructors,
                            Map<ReLangParser.ExprStringContext, List<Literals.Part>> templates,
                            Map<ReLangParser.ExprCallContext, FunctionSignature> callSignatures,
                            Map<ReLangParser.CallArgContext, Integer> argumentIndices,
                            Map<ReLangParser.ExprIdContext, ReLangParser.ExprContext> constantReads,
                            Set<ReLangParser.ExprFieldAccessContext> executionFields,
                            Set<ReLangParser.ExprPropagateContext> propagatesFailure,
                            Map<ReLangParser.MatchPatternContext, ReLangType> patternSources,
                            Map<ReLangParser.ExprContext, String> flattenedJoins,
                            Map<ParserRuleContext, Map<SourceRange, ReLangType>> resumeTypes,
                            Map<ReLangParser.ExprContext, List<ReLangType>> listOperandTypes,
                            List<ReLangDiagnostic> warnings) {
    public CheckedSource {
        warnings = List.copyOf(warnings);
        resumeTypes = Map.copyOf(resumeTypes);
        listOperandTypes = Map.copyOf(listOperandTypes);
        propagatesFailure = Set.copyOf(propagatesFailure);
        patternSources = Map.copyOf(patternSources);
        flattenedJoins = Map.copyOf(flattenedJoins);
        executionFields = Set.copyOf(executionFields);
        constantReads = Map.copyOf(constantReads);
        templates = Map.copyOf(templates);
        callSignatures = Map.copyOf(callSignatures);
        argumentIndices = Map.copyOf(argumentIndices);
        types = Map.copyOf(types);
        functions = Map.copyOf(functions);
        constructors = Map.copyOf(constructors);
    }

    /** Only expand a child when its direct handles contributed to this checked join. */
    public boolean flattenJoin(ReLangParser.ExprContext child, String kind) {
        return kind.equals(flattenedJoins.get(child));
    }

    public ReLangType typeOf(ParserRuleContext node) {
        return Objects.requireNonNull(types.get(node), "Missing type for checked node");
    }
}
