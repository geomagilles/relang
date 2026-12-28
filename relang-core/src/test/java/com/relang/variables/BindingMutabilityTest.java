package com.relang.variables;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BindingMutabilityTest {
    private static Source source(String program) {
        return Source.newBuilder("relang", program, "binding.re").build();
    }

    private static ReLangDiagnostic error(String program) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> ReLangTypeChecker.parseAndCheck(source(program)));
        return failure.getDiagnostics().getFirst();
    }

    private static List<ReLangDiagnostic> warnings(String program) {
        return ReLangTypeChecker.parseAndCheck(source(program)).warnings();
    }

    @Test
    void letWriteOffersOnlyTheResolvedDeclarationKeyword() {
        var program = "let n = 1;\nif true { let   n = 2;\n n = 3; }; n";
        var diagnostic = error(program);
        assertEquals("RL2026", diagnostic.code().value());
        assertEquals(new SourceRange(3, 1, 3, 2), diagnostic.primaryRange());
        assertEquals(new SourceRange(2, 16, 2, 17), diagnostic.notes().getFirst().range());
        var edit = diagnostic.fixes().getFirst().edits().getFirst();
        assertEquals(new SourceRange(2, 10, 2, 13), edit.range());
        assertEquals("var", edit.newText());
        try (var context = Context.create("relang")) {
            assertEquals(1, context.eval("relang", program.replace("let   n", "var   n")).asInt());
        }
    }

    @Test
    void loopVariablesAndParametersHaveNoDeclarationEdit() {
        for (var range : List.of("0..2", "0..=2")) {
            var diagnostic = error("var i = 3; for i in " + range + " { i = 1; }; i");
            assertEquals("RL2026", diagnostic.code().value());
            assertTrue(diagnostic.fixes().isEmpty());
        }
        var parameter = error("fn f(n: Int): Int { n = 1; n }");
        assertEquals("RL2012", parameter.code().value());
        assertTrue(parameter.fixes().isEmpty());
    }

    @Test
    void writesBelongToTheNearestBinding() {
        var program = "var x = 1; if true { var x = 2; x = 3; }; x";
        var diagnostics = warnings(program);
        assertEquals(1, diagnostics.size());
        var warning = diagnostics.getFirst();
        assertEquals("RL2027", warning.code().value());
        assertEquals(DiagnosticSeverity.WARNING, warning.severity());
        assertEquals(new SourceRange(1, 4, 1, 5), warning.primaryRange());
        assertTrue(warnings("var x = 1; if true { x = x + 1; }; x").isEmpty());
        assertTrue(warnings("let x = 1; x").isEmpty());
        try (var context = Context.create("relang")) {
            assertEquals(1, context.eval("relang", program).asInt());
            assertEquals(2, context.eval("relang", "var x = 1; x = x + 1; x").asInt());
        }
    }

    @Test
    void neverReassignedEditOnlyTouchesTheDeclarationKeyword() {
        var program = "var n = 1; if true { var  n = 2; n }; n = 3; n";
        var diagnostics = warnings(program);
        assertEquals(1, diagnostics.size());
        var warning = diagnostics.getFirst();
        assertEquals("RL2027", warning.code().value());
        assertEquals(1, warning.fixes().size());
        var fix = warning.fixes().getFirst();
        assertEquals("Change 'var' to 'let'", fix.title());
        assertEquals(1, fix.edits().size());
        var edit = fix.edits().getFirst();
        int column = program.lastIndexOf("var");
        assertEquals(new SourceRange(1, column, 1, column + 3), edit.range());
        assertEquals("let", edit.newText());
        var fixed = program.substring(0, column) + edit.newText() + program.substring(column + 3);
        assertTrue(warnings(fixed).isEmpty());
    }

    @Test
    void undefinedNamesSuggestTheBindingKindRequiredByTheirUse() {
        var write = error("x = 2");
        assertEquals("RL2002", write.code().value());
        assertTrue(write.help().contains("`var x = ...`"));
        var read = error("x + 2");
        assertEquals("RL2002", read.code().value());
        assertTrue(read.help().contains("`let x = ...`"));
    }

    @Test
    void undefinedSelfReadsRecommendTheSameMutableBindingAsTheWrite() {
        for (var program : List.of("x = x + 1", "x = \"$x\"")) {
            var failure = assertThrows(ReLangTypeCheckException.class, () -> ReLangTypeChecker.parseAndCheck(source(program)));
            assertEquals(2, failure.getDiagnostics().size());
            for (var diagnostic : failure.getDiagnostics()) {
                assertEquals("RL2002", diagnostic.code().value());
                assertTrue(diagnostic.help().contains("`var x = ...`"), diagnostic.help());
            }
        }
        assertTrue(error("x = y + 1").help().contains("`let y = ...`"));
    }

    @Test
    void parameterWriteSuggestsAMutableCopy() {
        var parameter = error("fn f(n: Int): Int { n = n + 1; n }");
        assertEquals("RL2012", parameter.code().value());
        assertTrue(parameter.help().contains("`var n = n`"));
        assertTrue(warnings("fn f(n: Int): Int { var n = n; n = n + 1; n }").isEmpty());
    }

    @Test
    void inferredFunctionsWarnOnceAndShadowParameters() {
        assertEquals(1, warnings("fn f(n: Int) { var x = n; x } f(2)").size());
        assertTrue(warnings("fn f(n: Int) { var n = n; n = 2; n } f(1)").isEmpty());
    }

    @Test
    void defaultLocalsUseEarlierParametersWithoutUpdatingThem() {
        var program = """
                fn f(n: Int = 1, m: Int = if true { var n = n; n = n + 1; n } else { 0 }) = n * 10 + m
                f()
                """;
        assertTrue(warnings(program).isEmpty());
        try (var context = Context.create("relang")) {
            assertEquals(12, context.eval("relang", program).asInt());
        }
        var invalid = error("fn f(n: Int, m: Int = if true { n = 2; n } else { 0 }) = m");
        assertEquals("RL2012", invalid.code().value());
        assertTrue(invalid.fixes().isEmpty());
    }

    @Test
    void embeddedWritesAndTraversalCapturesResolveTheOuterSlot() {
        var interpolation = "var x = 1; \"${if true { x = x + 1; x } else { 0 }}\"; x";
        var traversal = "var x = 1; [2, 3].any { if true { x = x + it; false } else { true } }; x";
        assertTrue(warnings(interpolation).isEmpty());
        assertTrue(warnings(traversal).isEmpty());
        try (var context = Context.create("relang")) {
            assertEquals(2, context.eval("relang", interpolation).asInt());
            assertEquals(6, context.eval("relang", traversal).asInt());
        }
    }

    @Test
    void incompatibleWritesHaveNoDeclarationEdit() {
        var mismatch = error("let n = 1; n = true;");
        assertEquals("RL2026", mismatch.code().value());
        assertTrue(mismatch.fixes().isEmpty());
        assertTrue(error("let n = 1; n = missing;").fixes().isEmpty());
    }

    @Test
    void mutableBindingsKeepTheirNumericTypes() {
        assertEquals("RL2001", error("var x = 0.0; x = 1;").code().value());
        assertEquals("RL2001", error("var x = 0; x = 1.0;").code().value());
        assertTrue(warnings("var x = 0.0; x = 1 as Float;").isEmpty());
    }
}
