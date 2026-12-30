package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MapObjectSyntaxTest {
    private static ReLangParser.SourceContext parse(String source) {
        return ReLangTruffleParser.parseAntlr(Source.newBuilder("relang", source, "maps.re").build());
    }

    @Test
    void constructorBracesAreStillUnexpectedAtTheOpeningBrace() {
        var failure = assertThrows(ReLangSyntaxException.class, () -> parse("type P { x: Int }\nP { x: 1 }"));
        var error = failure.getErrors().getFirst();
        assertEquals("RL1001", error.code());
        assertEquals(2, error.line());
        assertEquals(2, error.column());
        assertEquals("{", error.sourceSnippet());
        parse("type P { x: Int }\nP(x: 1)");
        parse("let obj = { \"x\": 1 }");
    }

    @Test
    void emptyBracesAfterAnArrowAreABlockButAKeySelectsAnObject() {
        var source = parse("match { false -> {} false -> ({}) _ -> { \"a\": 1 } }");
        var stmt = assertInstanceOf(ReLangParser.StatementExprContext.class, source.command(0).statement());
        var match = assertInstanceOf(ReLangParser.ExprMatchSubjectlessContext.class, stmt.expr());
        assertNotNull(match.matchArm(0).matchBody().block());
        var group = assertInstanceOf(ReLangParser.ExprParenContext.class, match.matchArm(1).matchBody().expr());
        assertInstanceOf(ReLangParser.ExprObjectContext.class, group.expr());
        assertInstanceOf(ReLangParser.ExprObjectContext.class, match.matchArm(2).matchBody().expr());
    }
}
