package com.relang.bytecode;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.*;
import com.relang.nodes.AwaitableTable;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WarningPipelineTest {
    // The first production warning is scheduled for 005. The fixture never changes source semantics.
    private static final class Fixture extends ReLangTypeChecker {
        CheckedSource analyze(Source source) {
            return checkSource(source, List.of());
        }

        @Override
        public List<TypeError> check(ReLangParser.SourceContext tree) {
            var errors = super.check(tree);
            warn(new ReLangDiagnostic(new DiagnosticCode("RL2999", DiagnosticCategory.TYPE, "Fixture"),
                    DiagnosticSeverity.WARNING, "Test warning", SourceRange.point(1, 0),
                    List.of(new DiagnosticNote("Second operand", SourceRange.point(1, 4))),
                    "Review the operands.", List.of()));
            return errors;
        }
    }

    @Test
    void warningPreservesCompilationAndResult() {
        var source = Source.newBuilder("relang", "1 + 2", "warning.re").build();
        var checked = new Fixture().analyze(source);
        var silent = ReLangTypeChecker.parseAndCheck(source);
        assertTrue(silent.warnings().isEmpty());
        assertEquals(1, checked.warnings().size());
        var stderr = new ByteArrayOutputStream();
        CliDiagnosticRenderer.printWarnings(silent, stderr);
        assertEquals(0, stderr.size());
        CliDiagnosticRenderer.printWarnings(checked, stderr);
        var rendered = stderr.toString(StandardCharsets.UTF_8);
        assertTrue(rendered.startsWith("warning[RL2999]: Test warning"), rendered);
        assertTrue(rendered.contains("note: Second operand at 1:5"), rendered);
        for (var input : List.of(checked, silent)) {
            var compiled = BytecodeCompiler.compile(null, BytecodeLowering.lower(input));
            assertEquals(3L, new BytecodeProgram("1 + 2", compiled, new AwaitableTable()).start());
        }
    }
}
