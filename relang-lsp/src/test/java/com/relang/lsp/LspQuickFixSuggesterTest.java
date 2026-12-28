package com.relang.lsp;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class LspQuickFixSuggesterTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "missing", "fn f(x) = x", "fn f(x: Int) = x; f()", "fn f(x: Int) = x; f(1, timer(1s))",
            "fn f(x: Int) = x; g(1)", "type Pair { a: Int, b: Int } Pair { a: 1 }",
            "fn f(x: Int): Int { x = 1; x }", "let x: Int = 1.5", "\"😀${1@}\"",
            "let n = \"${missing}\";", "let n = \"${1+}\";", "let n = (1;;)", "let n = 1;; n",
            "let n = missing;;", "let n = 1;;;", "let n = 1;; // comment"
    })
    void declinesUnsafeOrAmbiguousEdits(String source) {
        var document = new LspCodeActionMapper.Document("test.re", source, null);
        var diagnostics = ReLangDiagnosticsEngine.analyze("test.re", source);
        assertFalse(diagnostics.isEmpty(), source);
        for (var diagnostic : diagnostics) {
            assertFalse(LspQuickFixSuggester.canRemoveExtraSemicolon(document, diagnostic));
            var mapped = LspDiagnosticMapper.toLspDiagnostic("test.re", source, diagnostic);
            assertFalse(mapped.has("data") && mapped.getAsJsonObject("data").has("relangQuickFixes"));
        }
    }
}
