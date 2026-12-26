package com.relang.nodes;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangTruffleParser;

import java.util.HashMap;
import java.util.Map;

/** Validate incoming values against declarations from this execution's source. */
final class SignalPayload {
    private SignalPayload() {}

    static void validate(String source, String name, Object value) {
        var tree = ReLangTruffleParser.parseAntlr(Source.newBuilder("relang", source, "signal.re").build());
        var declarations = new HashMap<String, ReLangParser.DeclTypeContext>();
        for (var decl : tree.typeDecl()) {
            if (decl instanceof ReLangParser.DeclTypeContext record) declarations.put(record.ID(0).getText(), record);
        }
        var signal = declarations.get(name);
        if (signal == null || !signal.start.getText().equals("signal") || !matches(declarations, name, value)) {
            throw new IllegalArgumentException("Invalid signal payload for " + name);
        }
    }

    private static boolean matches(Map<String, ReLangParser.DeclTypeContext> types, String type, Object value) {
        if (type.endsWith("?")) return value instanceof ReLangNone || matches(types, type.substring(0, type.length() - 1), value);
        if (type.startsWith("[")) return value instanceof ReLangList list && list.elements().stream()
                .allMatch(element -> matches(types, type.substring(1, type.length() - 1), element));
        return switch (type) {
            case "Int" -> value instanceof Long;
            case "String" -> value instanceof String;
            case "Bool" -> value instanceof Boolean;
            case "Float" -> value instanceof Double;
            case "Bytes" -> value instanceof ReLangBytes;
            case "Timestamp" -> value instanceof ReLangTimestamp;
            case "Duration" -> value instanceof ReLangDuration;
            case "Json" -> value instanceof ReLangJson;
            default -> types.containsKey(type) && value instanceof ReLangRecord record && type.equals(record.getTypeName())
                    && record.getFields().size() == types.get(type).fieldDecl().size()
                    && types.get(type).fieldDecl().stream().allMatch(f -> record.hasField(f.ID().getText())
                    && matches(types, f.typeRef().getText(), record.getField(f.ID().getText())));
        };
    }
}
