package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class ListAccessSyntaxTest {
    private static Source source(String code) {
        return Source.newBuilder("relang", code, "lists.re").build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"[1|,]", "xs|? [0]", "xs\n|?[0]", "xs[0]|?", "xs[0..1]|?"})
    void reportsTheObsoleteOrMisplacedMarker(String marked) {
        var before = marked.substring(0, marked.indexOf('|'));
        var failure = assertThrows(ReLangSyntaxException.class,
                () -> ReLangTruffleParser.parseAntlr(source(marked.replace("|", ""))));
        var error = failure.getErrors().getFirst();
        assertEquals(1 + before.chars().filter(c -> c == '\n').count(), error.line());
        assertEquals(before.length() - before.lastIndexOf('\n') - 1, error.column());
    }

    @Test
    void distinguishesSuffixesFromNewStatements() {
        var script = ReLangTruffleParser.parseAntlr(source("xs\n[1]\nxs.append\n(1)"));
        assertEquals(4, script.command().size());
        var second = assertInstanceOf(ReLangParser.StatementExprContext.class, script.command(1).statement());
        assertInstanceOf(ReLangParser.ExprListContext.class, second.expr());
        var chain = ReLangTruffleParser.parseAntlr(source("xs?[0]\n?.name"));
        var only = assertInstanceOf(ReLangParser.StatementExprContext.class, chain.command(0).statement());
        var field = assertInstanceOf(ReLangParser.ExprFieldAccessContext.class, only.expr());
        var index = assertInstanceOf(ReLangParser.ExprIndexContext.class, field.expr());
        assertEquals("?[", index.op.getText());
    }

    @Test
    void preservesDeclarationCommasAndOptionalListTypes() {
        var checked = ReLangTypeChecker.parseAndCheck(source(
                "type Item { value: Int, } fn f(x: [Int]?) = x?[0]"));
        assertEquals("Int?", checked.functions().get("f").returnType().displayName());
    }

    @ParameterizedTest
    @ValueSource(strings = {"xs[..n ?? 1]", "xs[n ?? 1..]", "xs[0..n ?? 1]"})
    void requiresGroupingForLowPrecedenceBounds(String code) {
        assertThrows(ReLangSyntaxException.class, () -> ReLangTruffleParser.parseAntlr(source(code)));
        ReLangTruffleParser.parseAntlr(source(code.replace("n ?? 1", "(n ?? 1)")));
        ReLangTruffleParser.parseAntlr(source("xs[n ?? 1]"));
    }
}
