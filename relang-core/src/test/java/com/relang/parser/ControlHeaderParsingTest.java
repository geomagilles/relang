package com.relang.parser;

import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonToken;
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.tree.Trees;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ControlHeaderParsingTest {
    @Test
    void fieldConditionKeepsItsBlockBeforeAnEmptyMap() {
        for (var header : List.of("if r.skip", "while r.skip", "for x in r.items",
                "if r.filter", "while r.any", "for x in r.map")) {
            var source = """
                    type Rule { skip: Bool, items: [Int], filter: Bool, any: Bool, map: [Int] }
                    fn overrides(r: Rule): Map<String, Int> {
                        %s { %sreturn { "a": 1 } }
                        {}
                    }
                    """.formatted(header, header.equals("if r.filter") ? "ping(); " : "");
            var parser = new ReLangParser(new CommonTokenStream(new ReLangLexer(CharStreams.fromString(source))));
            var tree = parser.source();
            assertEquals(0, parser.getNumberOfSyntaxErrors(), header);
            assertTrue(Trees.findAllRuleNodes(tree, ReLangParser.RULE_trailingLambda).isEmpty(), header);
        }
    }

    @Test
    void emptyControlBlockCanFollowAMultiStatementPredicate() {
        for (var code : List.of("if [1].any { let n = it; n > 0 }", "if xs.any { let n = it; n > 0 }",
                "if xs.any { check(it) catch return }", "if [1].any { return true }",
                "while xs.all { x -> return x }", "if xs.any { if it { return true }; false }")) {
            var parser = new ReLangParser(new CommonTokenStream(new ReLangLexer(CharStreams.fromString(code + "\n{}"))));
            var tree = parser.source();
            assertEquals(0, parser.getNumberOfSyntaxErrors(), code);
            assertEquals(1, Trees.findAllRuleNodes(tree, ReLangParser.RULE_trailingLambda).size(), code);
        }
    }

    @Test
    void nestedHeadersDoNotRescanTheirBodiesInFullContext() {
        for (var header : List.of("if ok", "if cfg_ok", "if yes()", "if ok and yes()", "while ok", "while yes()",
                "for x in xs", "for x in points()", "for x in 0 .. n", "for x in 0 ..= end()")) {
            int depth = 16;
            var text = (header + " {\n" + "n = 1;\n".repeat(12)).repeat(depth) + "}\n".repeat(depth);
            var tokens = new CommonTokenStream(new ReLangLexer(CharStreams.fromString(text)));
            // The linker supplies a qualified path as one ID, including its dots.
            tokens.fill();
            for (var token : tokens.getTokens()) {
                if (token.getText().equals("cfg_ok")) {
                    ((CommonToken) token).setText("cfg.ok");
                }
            }
            var parser = new ReLangParser(tokens);
            parser.setProfile(true);
            parser.source();
            assertEquals(0, parser.getNumberOfSyntaxErrors(), header);
            // Count full-context lookahead instead of timing a JVM warm-up or a busy CI worker.
            long lookahead = parser.getParseInfo().getTotalLLLookaheadOps();
            assertTrue(lookahead <= tokens.size(), () -> header + " used " + lookahead
                    + " full-context lookahead tokens for " + tokens.size() + " input tokens");
        }
    }

    @Test
    void onlyTheOuterControlHeaderClaimsTheBlock() {
        for (var code : List.of("P { x }", "P() { x }", "if test(P { x }) { 1 }",
                "if (P { x }) { 1 }", "while test(P() { x }) { break }", "for p in [P { x }] { p }",
                "if ok { P { x } } else { 2 }", "if [1].any { x } { 1 }",
                "if [1].any { x } {}", "if [1].any { x }\n{}", "if ([1].any { x })\n{}")) {
            var parser = new ReLangParser(new CommonTokenStream(new ReLangLexer(CharStreams.fromString(code))));
            var tree = parser.source();
            assertEquals(0, parser.getNumberOfSyntaxErrors(), code);
            var lambdas = Trees.findAllRuleNodes(tree, ReLangParser.RULE_trailingLambda);
            assertEquals(1, lambdas.size(), code);
            assertEquals("{x}", lambdas.iterator().next().getText(), code);
        }
        for (var code : List.of("let x = if yes() { 1 } else { 2 }",
                "if ok { work() }", "for x in points() { work(x) }", "match v { x -> 1 }")) {
            var parser = new ReLangParser(new CommonTokenStream(new ReLangLexer(CharStreams.fromString(code))));
            var tree = parser.source();
            assertEquals(0, parser.getNumberOfSyntaxErrors(), code);
            assertTrue(Trees.findAllRuleNodes(tree, ReLangParser.RULE_trailingLambda).isEmpty(), code);
        }
    }
}
