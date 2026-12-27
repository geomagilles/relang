package com.relang.lsp;

import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("LSP Quick Fix Suggester")
class LspQuickFixSuggesterTest {

    @Test
    void createsLocalBeforeTheEnclosingStatement() {
        for (var source : List.of("let a = [1,\n  missing];",
                "let s = \"v=$missing\";",
                "let s = \"v=${missing}\";",
                "fn f(): String {\n  return \"😄\\n  v=${missing}\"; }",
                "fn f(): Int { return missing; }", "fn f(): Int {\r\n    return missing;\r\n}")) {
            var diagnostic = ReLangDiagnosticsEngine.analyze("test.re", source).getFirst();
            assertEquals("RL2002", diagnostic.code().value());
            var mapped = LspDiagnosticMapper.toLspDiagnostic("test.re", source, diagnostic);
            var edit = mapped.getAsJsonObject("data").getAsJsonArray("relangQuickFixes")
                    .get(0).getAsJsonObject().getAsJsonArray("edits").get(0).getAsJsonObject();
            var start = edit.getAsJsonObject("range").getAsJsonObject("start");
            var lines = source.split("\n");
            var offset = start.get("character").getAsInt();
            for (int line = 0; line < start.get("line").getAsInt(); line++) {
                offset += lines[line].length() + 1;
            }
            assertEquals(source.startsWith("let") ? 0 : source.indexOf("return"), offset);
            var fixed = source.substring(0, offset) + edit.get("newText").getAsString() + source.substring(offset);
            assertTrue(ReLangDiagnosticsEngine.analyze("test.re", fixed).isEmpty(), fixed);
        }
    }

    @Test
    void omitsLocalWhenThereIsNoEnclosingStatement() {
        for (var source : List.of("fn f(): Int = missing;", "fn f(x: Int = missing): Int { return x; }",
                "fn f(): String = \"v=${missing}\";")) {
            var diagnostic = ReLangDiagnosticsEngine.analyze("test.re", source).getFirst();
            assertEquals("RL2002", diagnostic.code().value());
            var mapped = LspDiagnosticMapper.toLspDiagnostic("test.re", source, diagnostic);
            assertFalse(mapped.getAsJsonObject("data").has("relangQuickFixes"), source);
        }
    }

    @Test
    @DisplayName("suggests placeholder arguments for too few arguments")
    void arityAddArguments() {
        var diagnostic = ReLangDiagnostic.error(
                DiagnosticCodes.TYPE_ARITY_MISMATCH,
                "Function 'add' requires at least 3 arguments, got 1",
                new SourceRange(1, 0, 1, 10)
        );
        var source = "add(1)";
        var fixes = LspQuickFixSuggester.suggest(source, diagnostic);

        assertFalse(fixes.isEmpty());
        var edit = fixes.getFirst().edits().getFirst();
        assertEquals(", 0, 0", edit.newText());
    }

    @Test
    @DisplayName("suggests trimming extra arguments")
    void arityRemoveArguments() {
        var diagnostic = ReLangDiagnostic.error(
                DiagnosticCodes.TYPE_ARITY_MISMATCH,
                "Function 'add' accepts at most 2 arguments, got 4",
                new SourceRange(1, 0, 1, 20)
        );
        var source = "add(1, 2, 3, 4)";
        var fixes = LspQuickFixSuggester.suggest(source, diagnostic);

        assertFalse(fixes.isEmpty());
        var edit = fixes.getFirst().edits().getFirst();
        assertEquals("1, 2", edit.newText());
    }

    @Test
    @DisplayName("suggests missing field insertion")
    void missingField() {
        var diagnostic = ReLangDiagnostic.error(
                DiagnosticCodes.TYPE_MISSING_FIELD,
                "Missing field 'age' in User construction",
                new SourceRange(1, 0, 1, 20)
        );
        var source = "User{name: \"bob\"}";
        var fixes = LspQuickFixSuggester.suggest(source, diagnostic);

        assertFalse(fixes.isEmpty());
        var edit = fixes.getFirst().edits().getFirst();
        assertTrue(edit.newText().contains("age: 0"));
    }

    @Test
    @DisplayName("suggests function rename for unknown function typos")
    void unknownFunctionRename() {
        var diagnostic = ReLangDiagnostic.error(
                DiagnosticCodes.TYPE_UNKNOWN_FUNCTION,
                "Unknown function: rezolved",
                new SourceRange(2, 0, 2, 11)
        );
        var source = """
                fn main(): Int {
                    rezolved(1);
                }
                """;

        var fixes = LspQuickFixSuggester.suggest(source, diagnostic);

        assertFalse(fixes.isEmpty());
        assertTrue(fixes.getFirst().title().contains("resolved"));
        var edit = fixes.getFirst().edits().getFirst();
        assertEquals("resolved", edit.newText());
    }
}
