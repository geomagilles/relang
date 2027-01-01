package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import org.antlr.v4.runtime.tree.Trees;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ImmediateMapSyntaxTest {
    @Test
    void parsesTrailingBodiesBeforeResolvingTargets() {
        for (var code : List.of("xs.map { it }", "(xs).map { it }", "Point { it }",
                "for x in xs.map { it } { f(x) }", "xs\n.map { it }[0]")) {
            var tree = ReLangTruffleParser.parseAntlr(Source.newBuilder("relang", code, "map.re").build());
            var bodies = Trees.findAllRuleNodes(tree, ReLangParser.RULE_trailingLambda);
            assertEquals(1, bodies.size(), code);
            assertEquals("{it}", bodies.iterator().next().getText(), code);
        }
    }
}
