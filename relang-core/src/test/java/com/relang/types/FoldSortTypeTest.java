package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.FunctionEffects;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FoldSortTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "fold-sort.re").build());
    }

    private static void rejects(String code, String snippet, String text) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var error = failure.getErrors().getFirst();
        assertEquals(code, error.code(), failure::getMessage);
        assertEquals(snippet, error.sourceSnippet(), failure::getMessage);
    }

    @Test
    void checksBothInputsAndTheResultAgainstOneAccumulatorSlot() {
        check("""
                fn total(xs: [Int]?): Int? = xs?.reduce(0) { a, x -> a + x }
                fn empty(): String = [].reduce("seed") { a, x: Int -> a }
                fn collect(xs: [Int]): [Int] = xs.reduce([]) { a: [Int], x -> a.append(x) }
                fn widened(xs: [Int]): Int? = xs.reduce(none) { a: Int?, x -> x }
                fn nested(xs: [[Int]], a: Int): Int = xs.reduce(a) { a, row ->
                    row.reduce(a) { a, x -> a + x }
                }
                """);
        rejects("RL2001", "false", "[1].reduce(false) { a: Int, x -> x }");
        rejects("RL2001", "String", "[1].reduce(0) { a, x: String -> a }");
        rejects("RL2001", "false", "[1].reduce(0) { a, x -> let n = a + x; false }");
        rejects("RL2001", "[]", "fn bad(): [String] = [1].reduce([]) { a, x -> [x] }");
        rejects("RL2001", "true", "true.reduce(0) { a, x -> a }");
    }

    @Test
    void inferredAccumulatorKeepsTheDynamicSeedContract() {
        check("""
                let total: Int = [1, 2].reduce(await request("echo", 0, 1, 10s) catch 0) { a, x -> a + x }
                """);
        check("""
                let total: Int = [1, 2].reduce(await request("echo", 0, 1, 10s) catch 0) { a, x ->
                    let n: Int = a
                    n + x
                }
                """);
    }

    @Test
    void inferredAccumulatorKeepsEmptyAndDynamicProductComponentsDistinct() {
        rejects("RL2001", "xs", """
                let seed = ([] & (await request("echo", 0, 1, 10s) catch 0))
                let typed: [Int] & Int = seed
                [1].reduce(seed) { a, x ->
                    let (xs & n) = a
                    for item in xs { item }
                    a
                }
                """);
    }

    @Test
    void populatedAccumulatorComponentsCannotRecoverAHiddenHandleSource() {
        var prelude = """
                type Clock = Awaitable<Timestamp, *Timestamp>
                let hidden: *Timestamp = timer(1s)
                let seed = ([] & (await request("echo", 0, 1, 10s) catch 0))
                let typed: [Clock] & Int = seed
                """;
        rejects("RL2001", "xs", prelude + """
                [1, 2].reduce(seed) { a, x ->
                    let (xs & n) = a
                    let restored: [Clock] = xs
                    ([hidden] & n)
                }
                """);
        var filled = "[1].reduce(seed) { a, x -> ([hidden] & 0) }";
        rejects("RL2001", filled, prelude + "let out: [Clock] & Int = " + filled);
        check(prelude + """
                let out: [Clock] & Int = [1, 2].reduce(seed) { a, x ->
                    let (xs & n) = a
                    let restored: [Clock] = xs
                    ([] & 0)
                }
                """);
    }

    @Test
    void missingSeedDoesNotCascadeIntoAccumulatorDiagnostics() {
        var failure = assertThrows(ReLangTypeCheckException.class, () ->
                check("[1].reduce(missing) { a, x -> let n: Int = a; n + x }"));
        assertEquals(1, failure.getErrors().size(), failure::getMessage);
        assertEquals("RL2002", failure.getErrors().getFirst().code());
        assertEquals("missing", failure.getErrors().getFirst().sourceSnippet());
    }

    @Test
    void requiresTwoDistinctImmutableParametersAndEnforcesLexicalBoundaries() {
        rejects("RL2003", "reduce", "[1].reduce { a, x -> a + x }");
        rejects("RL2003", "{ it }", "[1].reduce(0) { it }");
        rejects("RL2003", "{ a -> a }", "[1].reduce(0) { a -> a }");
        rejects("RL2003", "y", "[1].reduce(0) { a, x, y -> a }");
        rejects("RL2020", "a", "[1].reduce(0) { a, a -> a }");
        rejects("RL2012", "a", "[1].reduce(0) { a, x -> a += x; a }");
        rejects("RL2012", "x", "[1].reduce(0) { a, x -> x += a; x }");
        rejects("RL2002", "a", "[1].reduce(a) { a, x -> x }");
        rejects("RL2017", "break", "for x in [1] { [1].reduce(0) { a, n -> break } }");
    }

    @Test
    void sortingPreservesTheReceiverTypeAndRequiresOneOrderingType() {
        check("""
                fn natural(xs: [String]?): [String]? = xs?.sorted()
                fn byKey(xs: [Bool]?): [Bool]? = xs?.sortedBy { if it { 1 } else { 0 } }
                fn wide(xs: [Int]): [Int] = xs.sortedBy { x: Int | String -> "key" }
                fn empty(): [Float] = [].sortedBy { x: Float -> x }
                fn chained(xs: [Float]): [Float] = xs.sorted().sortedBy { it }
                """);
        rejects("RL2001", "[true]", "[true].sorted()");
        rejects("RL2001", "xs", "fn mixed(xs: [Int | Float]) = xs.sorted()");
        rejects("RL2001", "it", "fn mixed(xs: [Int | String]) = xs.sortedBy { it }");
        rejects("RL2001", "none", "[1].sortedBy { none }");
        rejects("RL2001", "it > 0", "[1].sortedBy { it > 0 }");
        rejects("RL2003", "sorted", "[1].sorted(1)");
        rejects("RL2003", "y", "[1].sortedBy { x, y -> x }");
        rejects("RL2012", "it", "[1].sortedBy { it += 1; it }");
    }

    @Test
    void infersEmptySortInputsFromConcreteListDestinationsOnly() {
        check("""
                fn ordered(): [String] = [].sorted().sortedBy { it }
                fn wider(): [Int | String] = [1].sorted()
                let xs: [Int] = [].sorted()
                let ys: [Int] = [].sortedBy { it }
                let zs: [Float]? = []?.sortedBy { x -> x }?.sorted()
                """);
        rejects("RL2001", "[]", "[].sorted()");
        rejects("RL2001", "it", "[].sortedBy { it }");
        rejects("RL2001", "[]", "let xs: [Bool] = [].sorted()");
        rejects("RL2001", "it", "let xs: [Int | String] = [].sortedBy { it }");
        rejects("RL2001", "false", "let xs: [Int] = [].sortedBy { false }");
    }

    @Test
    void onlyTheTerminatingReceiverContributesEffectsWhenTheTraversalIsUnchecked() {
        var effects = FunctionEffects.analyze(check("""
                fn stop(): Bool {
                    (if true { return true } else { return false }).reduce(true and false) { a, x -> a }
                }
                fn sort(): Bool {
                    (if true { return true } else { return false }).sortedBy {
                        await timer(1ms)
                        if true and false { 1 } else { 0 }
                    }
                }
                fn transform(): Bool {
                    (if true { await timer(1ms); return true } else { return false }).map { true and false }
                }
                """));
        assertTrue(effects.function("stop").pure());
        assertTrue(effects.function("sort").pure());
        assertTrue(effects.function("transform").maySuspend());
    }

    @Test
    void tracksSuspensionAndConditionalSnapshotReadsWithoutAttributingReadsToSorting() {
        var effects = FunctionEffects.analyze(check("""
                fn plain(xs: [String]) = xs.sorted()
                fn initial(xs: [Int], h: *Int) = xs.reduce(h.isResolved()) { a, x -> a }
                fn optional(xs: [Int]?, h: *Int) = xs?.reduce(h.isResolved()) { a, x -> a }
                fn body(xs: [Int], h: *Int) = xs.reduce(false) { a, x -> h.isResolved() }
                fn key(xs: [Int]) = xs.sortedBy { x ->
                    let h = timer(1ms)
                    let selected = wait h catch return
                    await selected catch return
                    x
                }
                fn caller() = (key([1]) catch return).reduce(0) { a, x -> a + x }
                """));
        assertFalse(effects.function("plain").readsSnapshot());
        assertTrue(effects.function("initial").readsSnapshot());
        assertFalse(effects.function("initial").conditionalSnapshotRead());
        assertTrue(effects.function("optional").conditionalSnapshotRead());
        assertTrue(effects.function("body").conditionalSnapshotRead());
        assertTrue(effects.function("caller").maySuspend());
    }
}
