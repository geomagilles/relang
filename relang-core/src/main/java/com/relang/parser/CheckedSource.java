package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import org.antlr.v4.runtime.ParserRuleContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** One parse tree and the final types of expressions, let bindings and function signatures. */
public record CheckedSource(Source source, ReLangParser.SourceContext tree,
                            Map<ParserRuleContext, ReLangType> types, Map<String, FunctionSignature> functions,
                            Map<ReLangParser.ExprStringContext, List<Literals.Part>> templates,
                            Map<ReLangParser.CallArgContext, Integer> argumentIndices, boolean canSuspend) {
    public CheckedSource {
        templates = Map.copyOf(templates);
        argumentIndices = Map.copyOf(argumentIndices);
        types = Map.copyOf(types);
        functions = Map.copyOf(functions);
    }

    public ReLangType typeOf(ParserRuleContext node) {
        return Objects.requireNonNull(types.get(node), "Missing type for checked node");
    }
}
