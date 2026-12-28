package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import org.antlr.v4.runtime.CharStreams;

import java.util.List;

/** A single source-root-relative module. Entry selection never exposes runtime builtins. */
public final class ModuleSource {
    private ModuleSource() {}

    public static void validateName(String moduleName) {
        if (moduleName == null) throw new IllegalArgumentException("A module name is required");
        for (var segment : moduleName.split("\\.", -1)) {
            var lexer = new ReLangLexer(CharStreams.fromString(segment));
            lexer.module = true;
            lexer.removeErrorListeners();
            var token = lexer.nextToken();
            if (token.getType() != ReLangLexer.ID || !token.getText().equals(segment)) {
                throw new IllegalArgumentException("Invalid module name '" + moduleName + "'");
            }
        }
    }

    public static CheckedSource check(String moduleName, String source, List<FunctionSignature> builtins) {
        validateName(moduleName);
        var name = moduleName.replace('.', '/') + ".relang";
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", source, name).build(), builtins);
    }

    public static FunctionSignature entry(CheckedSource checked, String function) {
        if (!checked.tree().module) throw new IllegalArgumentException("Expected a checked module");
        for (var declaration : checked.tree().function()) {
            if (declaration.getToken(ReLangParser.ID, 0).getText().equals(function)) {
                if (declaration.start.getType() == ReLangParser.PRIVATE) {
                    throw new IllegalArgumentException("Private entry function '" + function + "'");
                }
                return checked.functions().get(function);
            }
        }
        throw new IllegalArgumentException("Unknown entry function '" + function + "'");
    }
}
