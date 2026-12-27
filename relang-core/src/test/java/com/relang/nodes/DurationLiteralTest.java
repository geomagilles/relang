package com.relang.nodes;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class DurationLiteralTest {
    @ParameterizedTest
    @CsvSource({
            "0m, 0", "1ms, 1", "1m, 60000", "1min, 60000",
            "1_0m, 600000", "1_0min, 600000", "1_2_3ms, 123",
            "1_2s, 12000", "1_0h, 36000000", "153_722_867_280_912m, 9223372036854720000"
    })
    void evaluatesAsDuration(String literal, long millis, @TempDir Path dir) throws Exception {
        var source = org.graalvm.polyglot.Source.create("relang", "let d: Duration = " + literal + "; d");
        var worker = new DurableWorker(new CheckpointStore(dir.resolve("state"), "json"), source);
        var result = worker.run(null).state().terminalResult();
        assertEquals(millis, assertInstanceOf(ReLangDuration.class, result).toMillis());
    }

    @ParameterizedTest
    @ValueSource(strings = {"153722867280913m", "153_722_867_280_913min", "9_223_372_036_854_775_808ms"})
    void reportsEntireOverflowingLiteral(String literal) {
        var source = Source.newBuilder("relang", "let d = " + literal + ";", "duration.re").build();
        var errors = new ReLangTypeChecker().check(ReLangTruffleParser.parseAntlr(source));
        assertEquals(1, errors.size());
        var diagnostic = errors.getFirst().toDiagnostic();
        assertEquals("RL2021", diagnostic.code().value());
        assertEquals(new SourceRange(1, 8, 1, 8 + literal.length()), diagnostic.primaryRange());
    }
}
