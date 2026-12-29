package com.relang.nodes;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeDiagnosticsTest {
    @Test
    void reportsLanguageTypesAtDynamicBindingFailures() {
        record Example(String value, String expected, String actual) {}
        var examples = List.of(
                new Example("[1]", "Int", "[Int]"),
                new Example("[1]", "[Timestamp]", "[Int]"),
                new Example("[1, 2.0]", "[Timestamp]", "List (mixed element types)"),
                new Example("1s", "Int", "Duration"),
                new Example("now()", "Int", "Timestamp"),
                new Example("b\"abc\"", "Int", "Bytes"),
                new Example("json(\"1\")", "Int", "Json"),
                new Example("unit", "Int", "Unit"),
                new Example("Note { amount: 1 }", "Int", "record Note"),
                new Example("1", "Int", "record Int"));
        try (var context = Context.newBuilder("relang").allowAllAccess(true).option("engine.WarnInterpreterOnly", "false").build()) {
            for (var example : examples) {
                var code = "type Note { amount: Int } let r = request(\"echo\", "
                        + example.value() + ", 1, 1s); let t: " + example.expected() + " = await r; t";
                var result = context.eval("relang", code);
                var state = ((SuspendedResult) result.asHostObject()).state();
                var handle = state.getAwaitableTable().get(state.getAwaitedHandleId());
                // Only a host can supply a record named after a built-in type.
                handle.resolve(example.actual().equals("record Int")
                        ? new ReLangRecord("Int", Map.of("amount", 1L)) : handle.operation().argument());
                context.getPolyglotBindings().putMember("resumeState", new SuspendedResult(state));
                PolyglotException error;
                try {
                    error = assertThrows(PolyglotException.class, () -> context.eval("relang", code));
                } finally {
                    context.getPolyglotBindings().removeMember("resumeState");
                }
                assertTrue(error.getMessage().contains("error[RL3001]: A typed binding requires " + example.expected()
                        + ", got " + example.actual() + "."), error::getMessage);
                assertEquals("await r", error.getSourceLocation().getCharacters().toString());
            }
        }
    }

    @Test
    void reportsBoundedShapesForValuesFromHosts() {
        assertActual("List (empty)", new ReLangList(List.of()));
        assertActual("List", new ReLangList(Collections.nCopies(100, 1L)));
        var nominalInt = new ReLangRecord("Int", Map.of());
        assertActual("[record Int]", new ReLangList(List.of(nominalInt)));
        assertActual("List (mixed element types)", new ReLangList(List.of(1L, nominalInt)));
        assertActual("[Record]", new ReLangList(List.of(new ReLangRecord("bad\nname", Map.of()))));
        assertActual("Record", new ReLangRecord("R".repeat(500), Map.of()));
        assertActual("Unknown", new Object());
        assertActual("Unknown", null);

        Object nested = 1L;
        for (int i = 0; i < 100; i++) nested = new ReLangList(List.of(nested));
        assertActual("[[[List]]]", nested);
        assertEquals("A typed binding requires Note, got record Note.",
                RuntimeDiagnostics.invalidTypedBinding("Note", new ReLangRecord("Note", Map.of())).message());
    }

    private static void assertActual(String expected, Object value) {
        assertEquals("A typed binding requires Int, got " + expected + ".",
                RuntimeDiagnostics.invalidTypedBinding("Int", value).message());
    }
}
