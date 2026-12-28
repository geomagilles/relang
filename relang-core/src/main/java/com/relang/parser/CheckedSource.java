package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import org.antlr.v4.runtime.ParserRuleContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** One parse tree and the final types of expressions, local bindings and function signatures. */
public record CheckedSource(Source source, ReLangParser.SourceContext tree,
                            Map<ParserRuleContext, ReLangType> types, Map<String, FunctionSignature> functions,
                            Map<ReLangParser.ExprStringContext, List<Literals.Part>> templates,
                            Map<ReLangParser.ExprCallContext, FunctionSignature> callSignatures,
                            Map<ReLangParser.CallArgContext, Integer> argumentIndices,
                            Map<ReLangParser.ExprIdContext, ReLangParser.ExprContext> constantReads,
                            Set<ReLangParser.ExprFieldAccessContext> executionFields,
                            List<ReLangDiagnostic> warnings) {
    public CheckedSource {
        warnings = List.copyOf(warnings);
        executionFields = Set.copyOf(executionFields);
        constantReads = Map.copyOf(constantReads);
        templates = Map.copyOf(templates);
        callSignatures = Map.copyOf(callSignatures);
        argumentIndices = Map.copyOf(argumentIndices);
        types = Map.copyOf(types);
        functions = Map.copyOf(functions);
    }

    public ReLangType typeOf(ParserRuleContext node) {
        return Objects.requireNonNull(types.get(node), "Missing type for checked node");
    }
}
