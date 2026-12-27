package com.relang.diagnostics;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LocatedDiagnosticTest {
    private static List<ReLangDiagnostic> diagnostics(String text) {
        var source = Source.newBuilder("relang", text, "sample.re").build();
        return new ReLangTypeChecker().check(ReLangTruffleParser.parseAntlr(source))
                .stream().map(TypeError::toDiagnostic).toList();
    }

    @Test
    void declarationAndValueUseUtf16Columns() {
        var text = "let ok = 0;\r\nlet s = \"😀\"; let n: Int = \"oops\";";
        var lines = text.split("\\r\\n");
        var error = diagnostics(text).getFirst();
        assertEquals(DiagnosticCodes.TYPE_MISMATCH, error.code());
        assertEquals(DiagnosticSeverity.ERROR, error.severity());
        assertEquals("Int", error.expected());
        assertEquals("String", error.actual());
        int start = lines[1].indexOf("\"oops\"");
        int declaration = lines[1].indexOf("Int");
        assertEquals(new SourceRange(2, start, 2, start + 6), error.primaryRange().toUtf16(lines));
        assertEquals(new SourceRange(2, declaration, 2, declaration + 3), error.notes().getFirst().range().toUtf16(lines));
        var cli = CliDiagnosticRenderer.renderSingle(error, "sample.re", text);
        assertTrue(cli.contains("sample.re:2:" + (start + 1)), cli);
        assertTrue(cli.contains("note: Declared type Int at 2:" + (declaration + 1)), cli);
    }

    @Test
    void invalidCodePointNeverSplitsASurrogatePair() {
        var text = "let n = 😀1;";
        var failure = assertThrows(ReLangSyntaxException.class, () -> diagnostics(text));
        var error = failure.getDiagnostics().getFirst();
        assertEquals(new SourceRange(1, 8, 1, 10), error.primaryRange().toUtf16(new String[]{text}));
        assertTrue(CliDiagnosticRenderer.renderSingle(error, "sample.re", text).contains("^^"));
    }

    @Test
    void numericAdviceDoesNotOfferAnEdit() {
        var error = diagnostics("let n: Int = 1.5 + 2.5;").getFirst();
        assertEquals(new SourceRange(1, 13, 1, 22), error.primaryRange());
        assertEquals("Float", error.actual());
        assertEquals("Int", error.expected());
        assertTrue(error.help().contains("integral"));
        assertTrue(error.help().contains("range"));
        assertTrue(error.fixes().isEmpty());
    }

    @Test
    void retainIndependentErrorsWithoutCascadingThroughACast() {
        var errors = diagnostics("let n: Int = missing as Float; let m: Bool = 2;");
        assertEquals(List.of("RL2002", "RL2001"), errors.stream().map(e -> e.code().value()).toList());
        assertEquals("Bool", errors.getLast().expected());
    }

    @Test
    void preserveUnresolvedNamesThroughAliases() {
        for (var use : List.of("y as Float", "y.find { true }")) {
            var errors = diagnostics("let x = missing; let y = x; " + use);
            assertEquals(List.of("RL2002"), errors.stream().map(e -> e.code().value()).toList());
        }
        var typed = diagnostics("let n: Int = missing; n as Float;");
        assertEquals(List.of("RL2002"), typed.stream().map(e -> e.code().value()).toList());
        var mixed = diagnostics("let n: Int = missing; let y = n; y as Float;");
        assertEquals(List.of("RL2002"), mixed.stream().map(e -> e.code().value()).toList());
        for (var code : List.of("fn f() = missing; f() as Float;",
                "let x = [missing]; x.find { it as Float == 1.0 };")) {
            assertEquals(List.of("RL2002"), diagnostics(code).stream().map(e -> e.code().value()).toList());
        }
        assertEquals(List.of("RL2002", "RL2010"), diagnostics("let x: Int = missing; x.any { true };")
                .stream().map(e -> e.code().value()).toList());
        assertEquals(List.of("RL2002", "RL2022"), diagnostics("let x: String = missing; x as Float;")
                .stream().map(e -> e.code().value()).toList());
        var errors = diagnostics("let x = missing as Bool;");
        assertEquals(List.of("RL2002", "RL2022"), errors.stream().map(e -> e.code().value()).toList());
    }

    @Test
    void numericAdviceFollowsTheHighlightedComponent() {
        for (var text : List.of("let n: [Int] = [1.5];", "let n: Int & Int = 1 & 1.5;",
                "let n: Int = if true { 1.5 } else { 2.5 };")) {
            var error = diagnostics(text).getFirst();
            assertEquals(text.indexOf("1.5"), error.primaryRange().startColumn());
            assertEquals("Float", error.actual());
            assertEquals("Int", error.expected());
            assertTrue(error.help().contains("integral"));
        }
    }

    @Test
    void reportsMultilineValueAndOrderedNotes() {
        var error = diagnostics("let n: Int = 1.5 +\r\n   2.5;").getFirst();
        assertEquals(new SourceRange(1, 13, 2, 6), error.primaryRange());
        var notes = List.of(new DiagnosticNote("First", SourceRange.point(2, 3)),
                new DiagnosticNote("Second", SourceRange.point(1, 7)));
        var cli = CliDiagnosticRenderer.renderSingle(error.withNotes(notes), "sample.re", null);
        assertTrue(cli.contains("note: First at 2:4\nnote: Second at 1:8"), cli);
    }
}
