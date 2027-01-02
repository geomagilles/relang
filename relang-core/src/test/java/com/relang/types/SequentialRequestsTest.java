package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.ReLangType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SequentialRequestsTest {
    @Test
    void tracesFreshHandlesAcrossHelperBoundaries() {
        var helpers = """
                fn start(n: Int) = request("echo", n, 1, 10s)
                fn fetch(n: Int) { let pending = start(n); await pending }
                """;
        var checked = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang",
                helpers + "[1, 2].map { fetch(it) }", "serial.re").build());
        assertEquals(1, checked.warnings().size());
        var warning = checked.warnings().getFirst();
        assertEquals("RL2031", warning.code().value());
        assertEquals(new SourceRange(3, 7, 3, 10), warning.primaryRange());
        for (var body : new String[] {
                "[1, 2].map { start(it) }.map { await it }",
                "let prior = start(0); [1, 2].map { let next = start(it); await prior }",
                "[1, 2].map { await timer(0ms); it }"
        }) {
            var result = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", helpers + body, "parallel.re").build());
            assertTrue(result.warnings().isEmpty(), body);
        }
    }

    private static void warnings(int expected, String body) {
        var source = """
                type Job { task: *Int, other: *Int }
                type Node { task: *Int, prev: Node? }
                fn start(n: Int) = dispatch("echo", n)
                fn fetch(n: Int): !Int = await start(n)
                let prior = start(0)
                """ + body;
        var integer = ReLangType.IntType.INSTANCE;
        var dispatch = new ReLangTypeChecker.FunctionSignature("dispatch", List.of(
                new ReLangTypeChecker.ParamSignature("name", new ReLangType.StringType(), null),
                new ReLangTypeChecker.ParamSignature("argument", integer, null)), 2,
                ReLangType.AwaitableType.primitive(integer), null);
        var checked = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", source, "origins.re").build(),
                List.of(dispatch));
        assertEquals(expected, checked.warnings().stream().filter(w -> w.code().value().equals("RL2031")).count(), body);
    }

    @Test
    void inspectsInterpolationsInBothDirections() {
        warnings(1, "\"values: ${[1, 2].map { fetch(it) }}\"");
        warnings(1, "[1, 2].map { \"value: ${fetch(it)}\" }");
        warnings(0, "[1, 2].map { \"value: ${await prior}\" }");
    }

    @Test
    void distinguishesReassignmentFromLexicallyScopedShadowing() {
        warnings(0, "[1, 2].map { if it == 1 { let prior = start(it) }; await prior }");
        warnings(1, "[1, 2].map { let h = start(it); if it == 1 { let h = prior }; await h }");
        warnings(1, "[1, 2].map { var h = prior; h = if it == 1 { start(it) } else { prior }; await h }");
        warnings(1, "[1, 2].map { var h = prior; if it == 1 { h = start(it) } else { h = prior }; await h }");
        warnings(1, "[1, 2].map { var h = start(it); if it == 1 { h = prior }; await h }");
        warnings(0, "[1, 2].map { var h = start(it); h = prior; await h }");
    }

    @Test
    void projectsOnlyTheAwaitedProductComponentAndTracksLoopItems() {
        var bind = "[1, 2].map { let pair = (prior & start(it)); let (a & b) = pair; await ";
        warnings(1, bind + "b }");
        warnings(0, bind + "a }");
        warnings(1, "[1, 2].map { for h in [start(it)] { await h }; it }");
        warnings(0, "[1, 2].map { for h in [prior] { await h }; it }");
    }

    @Test
    void mergesOnlyPathsThatCanReachTheAwait() {
        warnings(1, "[1, 2].map { var h = prior; match it { 1 -> { h = start(it) } _ -> { h = prior } }; await h }");
        warnings(1, "[1, 2].map { let empty: [Int] = []; var h = start(it); for x in empty { h = prior }; await h }");
        warnings(0, "[1, 2].map { var h = prior; if it == 1 { h = start(it); return 1 }; await h }");
        warnings(1, "[1, 2].map { var h = prior; if it == 1 { return 1 } else { h = start(it) }; await h }");
    }

    @Test
    void projectsOnlyTheSelectedListElement() {
        var list = "[1, 2].map { let x = [prior, start(it)]; await x[";
        warnings(0, list + "0] }");
        warnings(1, list + "1] }");
        warnings(1, list + "it - 1] }");
    }

    @Test
    void projectsFreshHandlesThroughNestedProductPatterns() {
        var pair = "[1, 2].map { match (prior & start(it)) { (a & b) -> await ";
        warnings(1, pair + "b } }");
        warnings(0, pair + "a } }");
        var nested = "[1, 2].map { match (prior & (start(it) & prior)) { (_ & (a & b)) -> await ";
        warnings(1, nested + "a } }");
        warnings(0, nested + "b } }");
    }

    @Test
    void followsOnlyTheSelectedRecordFieldAcrossCallsAndBindings() {
        var setup = """
                fn make(task: *Int, other: *Int): Job = Job(other: other, task: task)
                """;
        var body = setup + "[1, 2].map { let job = make(start(it), prior); ";
        warnings(1, body + "await job.task }");
        warnings(0, body + "await job.other }");
        warnings(1, body + "let { task } = job; await task }");
        warnings(0, body + "let { other } = job; await other }");
    }

    @Test
    void tracksAssignmentsThatReachALaterLoopIteration() {
        var loop = "[1, 2].map { var h = prior; for i in 0..2 { await h; h = ";
        warnings(1, loop + "start(i) }; it }");
        warnings(0, loop + "prior }; it }");
        warnings(1, "[1, 2].map { var h = prior; for i in [1, 2] { await h; h = start(i) }; it }");
        warnings(1, "[1, 2].map { var h = prior; var i = 0; while i < 2 { await h; h = start(i); i += 1 }; it }");
    }

    @Test
    void terminatesWhenALoopNestsThePreviousRecord() {
        warnings(0, """
                [1, 2].map {
                    var node = Node(prior, none)
                    for i in 0..2 { node = Node(start(i), node) }
                    await prior
                }
                """);
    }

    @Test
    void distinguishesListPositionsFromNestedProductAndRecordFields() {
        warnings(1, "[1,2].map { let jobs = [it].map { (prior & start(it)) }; let (a & b) = jobs[0]; await b }");
        warnings(0, "[1,2].map { let jobs = [it].map { Job(start(it), prior) }; await jobs[0].other }");
        warnings(1, "[1,2].map { let jobs = [it].map { Job(start(it), prior) }; await jobs[0].task }");
        warnings(0, "[1,2].map { let jobs = [prior].append(start(it)); await jobs[0] }");
        warnings(1, "[1,2].map { let jobs = [prior].append(start(it)); await jobs[1] }");
    }

    @Test
    void skipsUnreachableLoopAndBooleanOperands() {
        warnings(0, "[1,2].map { var h = prior; false and if true { h = start(it); true } else { false }; await h }");
        warnings(0, "[1,2].map { var h = prior; for i in [1,2] { await h; h = start(i); break }; it }");
        warnings(1, "[1,2].map { var h = prior; for i in [1,2] { await h; h = start(i); continue; h = prior }; it }");
    }

    @Test
    @org.junit.jupiter.api.Timeout(value = 5, threadMode = org.junit.jupiter.api.Timeout.ThreadMode.SEPARATE_THREAD)
    void reachesAFixedPointForGrowingAndResetLists() {
        warnings(0, """
                fn parse(n: Int, rows: [[[Int]]], row: [[Int]], cell: [Int]): [[[Int]]] =
                    if n == 0 { rows } else {
                        match n % 3 {
                            0 -> parse(n - 1, rows, row, cell.append(n))
                            1 -> parse(n - 1, rows, row.append(cell), [])
                            _ -> parse(n - 1, rows.append(row), [], [])
                        }
                    }
                [1, 2].map { parse(it, [], [], []) }
                """);
        warnings(0, """
                fn collect(n: Int, xs: [Int]): [Int] = if n == 0 { xs } else { collect(n - 1, xs.append(n)) }
                [1, 2].map { collect(it, [])[0] }
                """);
        warnings(0, """
                [1, 2].map {
                    var xs = [it]
                    for i in 0..3 {
                        xs = match i { 1 -> xs.append(i), 2 -> [i], _ -> xs.append(i) }
                    }
                    xs[0]
                }
                """);
    }

    @Test
    void unwindsLoopBindingsAndRechecksTheConditionAfterContinue() {
        for (var jump : List.of("break", "continue")) {
            warnings(0, "[1,2].map { let h = prior; for i in 0..2 { let h = start(i); " + jump + " }; await h }");
        }
        warnings(0, "[1,2].map { var h = prior; while (await h catch return) < 3 { h = start(it); break }; it }");
        warnings(1, """
                [1, 2].map {
                    var h = prior
                    while (await h catch return) < 3 {
                        if it == 1 { h = start(it); continue }
                        break
                    }
                    it
                }
                """);
    }

    @Test
    void preservesRecordMembersThroughSlicesAndFind() {
        var prefix = "[1,2].map { let jobs = [Job(start(it), prior)]; ";
        for (var selection : List.of("jobs[0..1][0]", "jobs.find { true }!")) {
            warnings(1, prefix + "await " + selection + ".task }");
            warnings(0, prefix + "await " + selection + ".other }");
        }
        warnings(0, prefix + "for job in jobs[0..1] { await job.other }; it }");
        var mixed = "[1,2].map { let jobs = [Job(prior, prior), Job(start(it), prior)]; ";
        warnings(0, mixed + "await jobs[0..1][0].task }");
        warnings(0, mixed + "await jobs.find { true }!.task }");
        warnings(1, mixed + "await jobs[-1..=-1][0].task }");
    }

    @Test
    void keepsMapKeysAndValueFieldsSeparate() {
        warnings(0, "[1,2].map { let jobs: Map<String, Job> = { \"\": Job(prior, prior), \"x\": Job(start(it), prior) }; await jobs[\"\"]!.task }");
        warnings(0, "[1,2].map { let jobs: Map<Int, Job> = {}; await jobs.put(it, Job(prior,start(it))).put(1,Job(prior,prior))[1]!.other }");
        warnings(1, "[1,2].map { let jobs: Map<Int, Job> = { 0: Job(start(it), prior) }; await jobs[-0]!.task }");
        for (var key : List.of("1", "\"a\"")) {
            var type = key.equals("1") ? "Int" : "String";
            var prefix = "[1,2].map { let jobs: Map<" + type + ", Job> = { " + key + ": Job(start(it), prior) }; ";
            warnings(1, prefix + "await jobs[" + key + "]!.task }");
            warnings(0, prefix + "await jobs[" + key + "]!.other }");
            warnings(1, prefix + "await jobs.put(" + key + ", Job(prior, start(it)))[" + key + "]!.other }");
            warnings(0, prefix + "await jobs.put(" + key + ", Job(prior, start(it)))[" + key + "]!.task }");
        }
    }

    @Test
    void keepsIndependentCallsThroughAForwarderSeparate() {
        warnings(0, """
                fn identity(h: *Int): *Int = h
                fn forward(h: *Int): *Int = identity(h)
                [1,2].map { let next = forward(start(it)); await forward(prior) }
                """);
    }

    @Test
    void waitsForTheHelperResultBeforeProjectingAppendedPositions() {
        var helpers = """
                fn seed(h: *Int): [*Int] = [h]
                fn wrap(h: *Int, n: Int): [*Int] = seed(h).append(start(n))
                """;
        for (var jobs : List.of("seed(prior).append(dispatch(\"echo\", it))", "wrap(prior, it)")) {
            var code = helpers + "[1,2].map { let jobs = " + jobs + "; await jobs";
            warnings(0, code + "[0] }");
            warnings(1, code + "[1] }");
        }
    }

    @Test
    void preservesPositionsWhileAFallibleHelperWaitsForItsSuccessValue() {
        for (var handler : List.of("{ f -> return f }", "return")) {
            var code = """
                    fn check(n: Int): !Int = n
                    fn seed0(h: *Int): [*Int] = [h]
                    fn seed(h: *Int): ![*Int] {
                        let ok = check(1) catch %s
                        return seed0(h)
                    }
                    [1,2].map {
                        let jobs = (seed(prior) catch return).append(dispatch("echo",it))
                        await jobs[%%d]
                    }
                    """.formatted(handler);
            warnings(0, code.formatted(0));
            warnings(1, code.formatted(1));
        }
    }

    @Test
    void followsRecursiveHelpersThatExitByPropagatingFailure() {
        for (var handler : List.of("{ f -> return f }", "return")) {
            warnings(1, """
                    fn check(n: Int, stop: Failure): !Int = if n == 0 { stop } else { n }
                    fn drain(n: Int, stop: Failure): !Int {
                        let next = check(n, stop) catch %s
                        return drain(next - 1, stop)
                    }
                    let stock = request("stock", 1, 1, 1ms)
                    await stock catch 0
                    let stop = stock.failure()!
                    [1, 2].map {
                        let last = drain(it, stop) catch 0
                        await request("echo", last, 1, 10s)
                    }
                    """.formatted(handler));
        }
    }

    @Test
    void settlesMutuallyRecursiveHelpersRegardlessOfFirstEntry() {
        warnings(2, """
                fn a(n: Int): !Int = if n == 0 { fetch(n) } else { b(n - 1) }
                fn b(n: Int): !Int = a(n)
                [1, 2].map { a(it) }
                [1, 2].map { b(it) }
                """);
    }

    @Test
    void distinguishesFreshRequestsFromObservedHandlesInPredicates() {
        for (var method : List.of("filter", "find", "any", "all")) {
            var call = "[1,2]." + method;
            warnings(1, call + " { (fetch(it) catch 0) > 0 }");
            warnings(1, call + " { await start(it) catch 0; true }");
            warnings(0, call + " { let next = start(it); await prior catch 0; true }");
            warnings(0, call + " { await timer(0ms); false }");
            warnings(0, "[1,2].map { start(it) }." + method + " { (await it catch 0) > 0 }");
        }
    }

    @Test
    void nestedSearchesOnlyObserveHandlesAtReachablePositions() {
        for (var method : List.of("find", "any", "all")) {
            var stops = !method.equals("all");
            for (var start : List.of(
                    "[prior, start(it)]." + method + " { await it; ",
                    "var h = prior; [1,2]." + method + " { await h; h = start(it); ")) {
                var prefix = "[1,2].filter { " + start;
                warnings(0, prefix + stops + " }; true }");
                warnings(1, prefix + !stops + " }; true }");
            }
        }
    }

    @Test
    void filteringPreservesItemProvenanceAcrossNestedTraversals() {
        var prefix = "[1,2].map { let jobs = [prior, start(it)].filter { true }; await jobs";
        warnings(0, prefix + "[0] }");
        warnings(1, prefix + "[1] }");
        warnings(1, "[1,2].map { await [start(it)].filter { true }.find { true }! }");
        warnings(2, "[1,2].filter { [it].any { (fetch(it) catch 0) > 0 } }");
    }

    @Test
    void tracesFreshRequestsInReducersAndKeySelectors() {
        warnings(1, "[1,2].reduce(0) { a, x -> a + (fetch(x) catch 0) }");
        warnings(1, "[1,2].sortedBy { fetch(it) catch 0 }");
        warnings(0, "[1,2].map { start(it) }.reduce(0) { a, h -> a + (await h catch 0) }");
        warnings(0, "[1,2].map { start(it) }.sortedBy { await it catch 0 }");
        warnings(0, "[1,2].reduce(start(0)) { h, x -> await h; h }");
        warnings(1, "[1,2].reduce(prior) { h, x -> await h; start(x) }");
        warnings(0, "[1].reduce(prior) { h, x -> await h; start(x) }");
    }

    @Test
    void skippedLimitArgumentsDoNotSerializeOuterWork() {
        var body = "[1,2].map { xs?.concurrency(await start(it) catch 1); it }";
        warnings(0, "let xs: [*Int]? = none; " + body);
        warnings(0, "fn f(xs: [*Int]?) { if xs == none { " + body + " } }");
        warnings(1, "let xs: [*Int]? = [prior]; " + body);
    }

    @Test
    void nestedReductionSkipsItsSeedForAbsentInputs() {
        warnings(0, "fn f(xs: [Int]?) { if xs == none { xs?.reduce(0) { a, x -> await start(x); a } } }");
        warnings(0, "[1,2].map { let absent: [Int]? = none; absent?.sortedBy { await start(it) catch 0 }; await prior }");
        warnings(1, "let xs: [Int]? = [1]; xs?.sortedBy { await start(it) catch 0 }");
        warnings(0, "let xs: [Int]? = none; xs?.sorted()?.sortedBy { await start(it) catch 0 }");
        warnings(0, "let xs: [Int]? = none; xs?.sortedBy { it }?.reduce(0) { a, x -> await start(x); a }");
        warnings(0, "[1,2].map { let xs: [Int]? = none; xs?.sorted()?.reduce(await start(it)) {a, n -> a}; await prior }");
        warnings(1, "var xs: [Int]? = none; xs = [1]; xs?.sorted()?.sortedBy { await start(it) catch 0 }");
        var call = "[1,2].map { let absent: [Int]? = none; absent?.reduce(";
        warnings(1, call + "if true { return 0 } else { return 0 }) { a, x -> a }; await start(it) }");
        warnings(0, call + "await start(it)) { a, x -> a }; await prior }");
        warnings(1, "[1,2].map { let present: [Int]? = [it]; present?.reduce(await start(it)) { a, x -> a }; await prior }");
    }

    @Test
    void tracksHandlesReturnedByNestedReductionsAndStableTies() {
        warnings(0, "[1,2].map { await [start(it), prior].reduce(prior) { h, x -> x } }");
        warnings(1, "[1,2].map { await [prior, start(it)].reduce(prior) { h, x -> x } }");
        warnings(1, "[1,2].map { await [it].reduce(prior) { h, x -> start(x) } }");
        warnings(0, "[1,2].map { await [it].reduce(start(it)) { h, x -> prior } }");
        warnings(1, "[1,2].map { await [it].reduce(start(it)) { h, x -> h } }");
        var sorted = "[1,2].map { let jobs = [prior, start(it)].sortedBy { 0 }; await jobs";
        warnings(0, sorted + "[0] }");
        warnings(1, sorted + "[1] }");
    }
}
