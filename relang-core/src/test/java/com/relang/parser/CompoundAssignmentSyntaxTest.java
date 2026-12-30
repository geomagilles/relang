package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class CompoundAssignmentSyntaxTest {
    private static ReLangParser.SourceContext parse(String source) {
        return ReLangTruffleParser.parseAntlr(Source.newBuilder("relang", source, "updates.re").build());
    }

    @ParameterizedTest
    @ValueSource(strings = {"+=", "-=", "*=", "/=", "%="})
    void contiguousOperatorStartsAnUpdateOnlyAtAStatementBoundary(String op) {
        var tree = parse("return\ntotal " + op + " 1 + 2");
        assertEquals(2, tree.command().size());
        var statement = assertInstanceOf(ReLangParser.StatementAssignmentContext.class, tree.command(1).statement());
        var update = statement.assignment();
        assertEquals(op, update.assignmentOperator().start.getText());
        assertInstanceOf(ReLangParser.ExprBinaryContext.class, update.expr());
        assertThrows(ReLangSyntaxException.class, () -> parse("total " + op.charAt(0) + " = 2"));
        assertThrows(ReLangSyntaxException.class, () -> parse("return total " + op + " 1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"total.x += 1", "total[0] += 1", "(total) += 1", "total += x += 2",
            "x = total += 1", "let x = total += 1", "f(total += 1)", "return total = 1",
            "return let x = 1", "total += ", "total += 1 total += 2"})
    void rejectsNonLocalTargetsAndExpressionUpdates(String code) {
        assertThrows(ReLangSyntaxException.class, () -> parse("fn f() { " + code + " }"));
    }
}
