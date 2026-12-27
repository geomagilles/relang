package com.relang.nodes;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTruffleParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ScalarLiteralTest {
    @TempDir Path temp;

    private Object evaluate(String code) throws Exception {
        var source = org.graalvm.polyglot.Source.create("relang", code);
        var worker = new DurableWorker(new CheckpointStore(temp.resolve("state"), "protobuf"), source);
        return worker.run(null).state().terminalResult();
    }

    private ReLangParser.ExprContext expression(String code) {
        var source = Source.newBuilder("relang", code, "scalar.re").build();
        var tree = ReLangTruffleParser.parseAntlr(source);
        return assertInstanceOf(ReLangParser.StatementExprContext.class, tree.command(0).statement()).expr();
    }

    @Test
    void castBindsBetweenUnaryAndProduct() throws Exception {
        var cast = assertInstanceOf(ReLangParser.ExprCastContext.class, expression("-n as Float"));
        assertInstanceOf(ReLangParser.ExprNegateContext.class, cast.expr());
        for (var code : new String[]{"a + b as Float", "a * b as Float"}) {
            var binary = assertInstanceOf(ReLangParser.ExprBinaryContext.class, expression(code));
            assertInstanceOf(ReLangParser.ExprCastContext.class, binary.right);
        }
        var values = assertInstanceOf(ReLangProduct.class, evaluate("""
                let a = 1.5;
                let b = 2;
                (-b as Float) & (a + b as Float) & (a * b as Float)
                """));
        assertEquals(-2.0, values.get(0));
        assertEquals(3.5, values.get(1));
        assertEquals(3.0, values.get(2));
    }

    @Test
    void retainsScalarTypesAndDecodesBytesOnce() throws Exception {
        var values = assertInstanceOf(ReLangProduct.class, evaluate("""
                let i: Int = 42;
                let f: Float = 42e0;
                i & f & 42.0 & 1_2.5e+0_1 & b"\\x5cx41" & (-9_223_372_036_854_775_808 as Float)
                """));
        assertEquals(42L, values.get(0));
        assertEquals(42.0, values.get(1));
        assertEquals(42.0, values.get(2));
        assertEquals(125.0, values.get(3));
        assertArrayEquals(new byte[]{92, 120, 52, 49}, assertInstanceOf(ReLangBytes.class, values.get(4)).getData());
        assertEquals((double) Long.MIN_VALUE, values.get(5));
    }

    @ParameterizedTest
    @ValueSource(strings = {"(1e)", "(1e+)", "(1__0)", "(1__0m)", "(1.0e_2)", "1 as! Float",
            "let as = 3; as", "let b = 1; b\"\\xZZ\"", "b\"\\x1\"", "b\"\\n\"", "b\"a\nb\""})
    void rejectsMalformedTokens(String code) {
        assertThrows(ReLangSyntaxException.class, () -> expression(code));
    }
}
