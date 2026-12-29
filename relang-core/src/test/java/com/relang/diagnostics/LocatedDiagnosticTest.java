package com.relang.diagnostics;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LocatedDiagnosticTest {
    private static List<ReLangDiagnostic> diagnostics(String text) {
        var source = Source.newBuilder("relang", text, "sample.re").build();
        return new ReLangTypeChecker().check(ReLangTruffleParser.parseAntlr(source))
                .stream().map(TypeError::toDiagnostic).toList();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "fn f(a: Int, b: Int): Int = b; f(1, if true { none } else { 1 }) | Argument 2 of 'f': expected Int but got None",
            "fn f(a: Int, b: Int): Int = b; f(b: if true { none } else { 1 }, a: 1) | Argument 'b' of 'f': expected Int but got None",
            "type R { a: Int } R { a: if true { none } else { 1 } } | Field 'a': expected Int but got None",
            "fn f(c: Bool): Int = if c { none } else { 1 }; | Return type mismatch: expected Int but got None",
            "let n: Int = match 1 { 0 -> none, _ -> 1 }; | Cannot assign None to variable of declared type Int",
            "var n = 1; n = if true { none } else { 1 }; | Cannot assign None to variable of type Int",
            "fn f(a: Int = if true { none } else { 1 }): Int = a; | Cannot assign None to variable of declared type Int",
            "let x: [Int] = [if true { none } else { 1 }]; | Cannot assign None to component of type Int",
            "let p: Int & Bool = (none & true); | Cannot assign None to component of type Int"
    })
    void keepsSlotContextAtTheBadBranch(String source, String message) {
        var error = diagnostics(source).getFirst();
        assertEquals(message, error.message());
        if (source.contains("f(b:")) assertEquals("Update argument 'b' to type Int.", error.help());
        assertEquals("RL2001", error.code().value());
        assertEquals("Int", error.expected());
        assertEquals("None", error.actual());
        int column = source.indexOf("none");
        assertEquals(new SourceRange(1, column, 1, column + 4), error.primaryRange());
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
        assertTrue(error.help().contains("finite"));
        assertFalse(error.help().contains("64-bit"));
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
        for (var text : List.of("let n: [Int] = [1.5];", "let n: Int & Int = (1 & 1.5);",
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
