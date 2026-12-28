package com.relang.nodes;

import com.oracle.truffle.api.source.Source;
import com.relang.module.ModuleLaunch;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;

import static com.relang.parser.ReLangTypeChecker.DeclarationKind.SIGNAL;

/** Validate incoming values against declarations from this execution's source. */
final class SignalPayload {
    private SignalPayload() {}

    static void validate(org.graalvm.polyglot.Source source, String name, Object value) {
        var tree = "relang-entry".equals(source.getURI().getScheme())
                ? ModuleLaunch.decode(source.getCharacters().toString()).checked().tree()
                : ReLangTruffleParser.parseAntlr(Source.newBuilder("relang", source.getCharacters(), source.getName()).build());
        var declarations = new ReLangTypeChecker().collectTypes(tree);
        var signal = declarations.get(name);
        if (signal == null || signal.kind() != SIGNAL
                || !new ValueTypeCheck(declarations, false).accepts(new ReLangType.UserType(name), value)) {
            throw new IllegalArgumentException("Invalid signal payload for " + name);
        }
    }
}
