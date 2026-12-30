package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.relang.nodes.FrameState;
import com.relang.nodes.ResumableState;
import com.relang.nodes.StateCodeMismatchException;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class DurableContinuationTest {
    @TempDir Path dir;

    @Test
    void preservesEarlierOperandAndSkipsUnusedCatchAcrossRestart() throws Exception {
        check("""
                fn read(n: Int): !Int = await request("quote", effect(n), 1, 1h)
                effect(2) + (read(1) catch read(99) catch 0)
                """, List.of(40L), List.of(2), 42, List.of(2, 1));
    }

    @Test
    void compoundUpdateKeepsTheOriginalOperandAndRunsEachEffectOnce() throws Exception {
        check("""
                fn adjust(): Int {
                    var total = effect(10)
                    total += if total == 10 {
                        total = effect(40)
                        let delta: Int = await request("quote", effect(3), 1, 1h)
                        if delta == 0 { return total }
                        effect(delta)
                    } else { 0 }
                    effect(total)
                }
                adjust() * 100 + adjust()
                """, List.of(3L, 0L), List.of(2, 2), 1340, List.of(10, 40, 3, 3, 13, 10, 40, 3));
    }

    @Test
    void restoresRawJsonBeforeDecodingRecords() throws Exception {
        check("""
                type Box { id: Int?, amount: Float }
                fn receiveJson(): Json {
                    let raw = json("{\\"id\\":184467440737095516170e-1,\\"amount\\":1e400}");
                    await request("quote", effect(1), 1, 1h);
                    raw
                }
                let invalid = json("{\\"id\\":1.00000000000000001,\\"amount\\":0.0}");
                let restored = receiveJson() as Box;
                if (invalid as? Box) == none and (restored.id ?? 0) == 18446744073709551617
                    and restored.amount == (1.0 / 0.0) { effect(42) } else { 0 }
                """, List.of(1L), List.of(2), 42, List.of(1, 42));
    }

    @Test
    void restoresEqualityOperandsInOrder() throws Exception {
        check("""
                fn left(): Map<Int,Int> {
                    effect(1);
                    let m: Map<Int,Int> = { 9007199254740993: 42, 9007199254740992: 40 };
                    m
                }
                fn right(): Map<Int,Int> {
                    let answer: Int = await request("quote", effect(2), 1, 1h);
                    let m: Map<Int,Int> = { 9007199254740992: 40, 9007199254740993: answer };
                    m
                }
                let exact = json("1.00000000000000001");
                let equal = left() == right();
                if equal and exact != json("1") and json("1e0") == json("1.0") { effect(42) } else { 0 }
                """, List.of(42L), List.of(2), 42, List.of(1, 2, 42));
    }

    @Test
    void restoresMapEntriesAndComputedKeysInOrder() throws Exception {
        check("""
                fn read(n: Int): Int = await request("quote", effect(n), 1, 1h)
                fn load(m: Map<Int,Int>): Map<Int,Int>? { effect(1); m }
                let absent: Map<Int,Int>? = none;
                absent?.put(read(98), read(99));
                absent?[read(97)];
                let base: Map<Int,Int> = { 2: read(2), 3: effect(3) };
                let m = load(base)?.put(read(4), read(5)) ?? base;
                let hit = m[read(6)];
                let miss = m[read(7)];
                let safeHit = m?[read(8)];
                let safeMiss = m?[read(9)];
                if miss == none and safeMiss == none and (safeHit ?? 0) == 42 { hit ?? 0 } else { 0 }
                """, List.of(2L, 2L, 42L, 2L, 9L, 2L, 9L), List.of(2, 2, 2, 2, 2, 2, 2),
                42, List.of(2, 3, 1, 4, 5, 6, 7, 8, 9));
    }

    @Test
    void restoresListSelectorsInOrder() throws Exception {
        check("""
                fn load(): [Int]? { effect(1); [40, 2] }
                fn missing(): Int? { effect(2); none }
                fn bound(n: Int): Int = await request("quote", effect(n), 1, 1h)
                let absent: [Int]? = none;
                absent?[bound(98)..bound(99)];
                let skipped = load()?[missing()..bound(3)];
                let xs = load()?[bound(4)..bound(5)] ?? [0];
                let item = xs[bound(6)];
                if skipped == none { effect(item + xs[-1]) } else { 0 }
                """, List.of(1L, 0L, 2L, 0L), List.of(2, 2, 2, 2), 42, List.of(1, 2, 3, 1, 4, 5, 6, 42));
    }

    @Test
    void restoresOptionalDefaultsAndGuardedReads() throws Exception {
        check("""
                type Box { value: Int? }
                fn load(n: Int): Box? = if effect(n) == 0 { none } else { Box(n) }
                fn fallback(n: Int): Int = await request("quote", n, 1, 1h)
                let left: Int? = load(40)?.value ?? fallback(effect(99));
                if left != none {
                    let right = load(0)?.value ?? fallback(effect(2));
                    effect(left + right)
                } else { 0 }
                """, List.of(2L), List.of(2), 42, List.of(40, 0, 2, 42));
    }

    @Test
    void inlineAwaitConsumesTheAnswerWithoutCreatingAnotherHandle() throws Exception {
        check("let x = await request(\"quote\", 1, 1, 1h); effect(x);", List.of(42L), List.of(1), 42, List.of(42));
    }

    @Test
    void resumesNestedCallsInFreshProcessesWithoutReplayingEffects() throws Exception {
        var source = """
                fn payment(x: Int): Int {
                    let saved = effect(x + 30);
                    return effect((await request("quote", 1, 1, 1h)) * 2 + saved);
                }
                fn order(x: Int): Int {
                    let saved = effect(x + 20);
                    return effect(payment(saved) * 2 + saved);
                }
                fn main(x: Int): Int {
                    let saved = effect(x + 10);
                    return effect(order(saved) * 2 + saved);
                }
                main(3);
                """;
        check(source, List.of(7L), List.of(4), 387, List.of(13, 33, 63, 77, 187, 387));
    }

    @Test
    void loopRevisitsTheSameYieldWithDifferentLocals() throws Exception {
        check("""
                var i = 0;
                var sum = 0;
                while (i < 3) {
                    sum = sum + effect(i) + (await request("quote", 1, 1, 1h));
                    i = i + 1;
                }
                effect(sum);
                """, List.of(10L, 20L, 30L), List.of(1, 1, 1), 63, List.of(0, 1, 2, 63));
    }

    @Test
    void recursiveCallersSurviveFurtherSuspensions() throws Exception {
        check("""
                fn recurse(n: Int): Int {
                    if (n == 0) { return await request("quote", 1, 1, 1h); }
                    let value = effect(n) + recurse(n - 1);
                    return effect(value) + (await request("quote", 1, 1, 1h));
                }
                recurse(3);
                """, List.of(10L, 20L, 30L, 40L), List.of(5, 4, 3, 2), 106, List.of(3, 2, 1, 11, 33, 66));
    }

    @Test
    void preservesEarlierOperandsAndArgumentsAcrossAwaits() throws Exception {
        check("""
                fn combine(a: Int, b: Int): Int { return a * 100 + b; }
                let h = request("quote", 1, 1, 1h);
                combine(effect(2) + (await h), effect(3) * (await request("quote", 1, 1, 1h)) + (await h) + 1);
                """, List.of(4L, 5L), List.of(1, 1), 620, List.of(2, 3));
    }

    @Test
    void rangeCallsRecursiveFunctionWithTwoPendingAwaitsInOneExpression() throws Exception {
        check("""
                fn work(n: Int): Int {
                    if (n > 0) { return effect(n) + work(n - 1); }
                    return effect(10) + (await request("quote", 1, 1, 1h)) * effect(20) + (await request("quote", 1, 1, 1h));
                }
                var total = 0;
                for i in effect(1)..=effect(2) {
                    total = total + work(i);
                }
                effect(total);
                """, List.of(1L, 2L, 3L, 4L), List.of(3, 3, 4, 4), 110,
                List.of(1, 2, 1, 10, 20, 2, 1, 10, 20, 110));
    }

    @Test
    void skipsPreviousConditionsAndRestoresTheLoopBackEdge() throws Exception {
        check("""
                fn checked(n: Int): Int = n
                var i = 0;
                while (effect(i) < checked(await request("quote", 1, 1, 1h))) {
                    if (effect(i + 10) == 10) {
                        i = i + (await request("quote", 1, 1, 1h));
                    } else {
                        i = effect(i + 20) - 20 + (await request("quote", 1, 1, 1h));
                    }
                }
                effect(i + 100);
                """, List.of(2L, 1L, 2L, 1L, 2L), List.of(1, 1, 1, 1, 1), 102,
                List.of(0, 10, 1, 11, 21, 2, 102));
    }

    @Test
    void routesRestoresThroughSiblingLoopsAndThenBackToTheOuterBlock() throws Exception {
        check("""
                var sum = 0;
                for i in 1..=3 {
                    if i == 2 { continue; }
                    sum = sum + effect(i) + (await request("quote", 1, 1, 1h));
                }
                var n = 0;
                while n < 2 {
                    n = n + 1;
                    sum = sum + effect(10 + n) + (await request("quote", 1, 1, 1h));
                }
                effect(sum + (await request("quote", 1, 1, 1h)));
                """, List.of(1L, 2L, 3L, 4L, 5L), List.of(1, 1, 1, 1, 1), 42,
                List.of(1, 3, 11, 12, 42));
    }

    @Test
    void preservesRangeBoundsAndNestedLoopCounters() throws Exception {
        check("""
                var sum = 0;
                for i in effect(1)..(await request("quote", 1, 1, 1h)) {
                    for j in effect(1)..=2 {
                        sum = sum + effect(i * 10 + j) + (await request("quote", 1, 1, 1h));
                    }
                }
                effect(sum);
                """, List.of(3L, 1L, 2L, 3L, 4L), List.of(1, 1, 1, 1, 1), 76,
                List.of(1, 1, 11, 12, 1, 21, 22, 76));
    }

    @Test
    void restoresNamedArgumentsDefaultsRecordsAndOrderedConditions() throws Exception {
        check("""
                type Box { a: Int, b: Int }
                fn checked(n: Int): Int = n
                fn make(x: Int, delta: Int = effect(2) + (await request("quote", 1, 1, 1h)), extra: Int = effect(99)): Int {
                    return x + delta + extra;
                }
                let value = make(extra: effect(1), x: effect(3));
                let box = Box(a: effect(value), b: effect(4) + (await request("quote", 1, 1, 1h)));
                let subject = effect(box.a);
                match {
                    subject == effect(7) + checked(await request("quote", 1, 1, 1h)) -> effect(box.a + box.b),
                    effect(98) == subject -> 0,
                    _ -> effect(99)
                };
                """, List.of(5L, 6L, 4L), List.of(2, 1, 1), 21, List.of(1, 3, 2, 11, 4, 11, 7, 21));
    }

    @Test
    void restoresRecordArgumentsThenFieldDefaultsInDeclarationOrder() throws Exception {
        check("""
                type Quote {
                    first: Int, second: Int,
                    fee: Int = effect(first + 1) + (await request("quote", 1, 1, 1h)),
                    total: Int = effect(fee + second)
                }
                let quote = Quote(second: effect(4), first: effect(2) + (await request("quote", 1, 1, 1h)));
                effect(quote.first * 1000 + quote.second * 100 + quote.fee * 10 + quote.total);
                """, List.of(1L, 2L), List.of(1, 2), 3470, List.of(4, 2, 4, 10, 3470));
    }

    @Test
    void evaluatesSuppliedArgumentsBeforeSparseDefaultsAcrossRecursiveRestarts() throws Exception {
        check("""
                fn sum(first: Int = effect(2), n: Int, delta: Int = effect(first + 3) + (await request("quote", 1, 1, 1h)),
                       tag: Int, tail: Int = effect(first + delta + tag)): Int {
                    if n == 0 { return tail; }
                    return tail + sum(tag: effect(8), n: effect(n - 1));
                }
                sum(tag: effect(4), n: effect(1) + (await request("quote", 1, 1, 1h)));
                """, List.of(0L, 7L, 8L), List.of(1, 2, 3), 41,
                List.of(4, 1, 2, 5, 18, 8, 0, 2, 5, 23));
    }

    @Test
    void skipsShortCircuitedEffectsAndRestoresInterpolationAndProductOperands() throws Exception {
        check("""
                fn checked(n: Int): Int = n
                let skip = true or (effect(99) == checked(await request("quote", 1, 1, 1h)));
                let action = "quote";
                let message = "a=${effect(1)},b=${await request(action, 1, 1, 1h)},c=${effect(2) + (await request(action, 1, 1, 1h))}";
                let product = (effect(3) & checked(await request("quote", 1, 1, 1h)));
                match {
                    message == "a=1,b=7,c=10" and product == (3 & 9) -> effect(42),
                    _ -> effect(99)
                };
                """, List.of(7L, 8L, 9L), List.of(1, 1, 1), 42, List.of(1, 2, 3, 42));
    }

    @Test
    void rejectsLegacyCallerBeforeRunningTheCallee() {
        var source = "fn pay() { return effect(await request(\"quote\", 1, 1, 1h)); } pay();";
        var first = BytecodeRunner.probe(source, new ResumableState(), ignored -> fail());
        var state = first.capture(first.start(), new ResumableState());
        var callee = state.popFrame();
        var caller = state.popFrame();
        state.pushFrame(new FrameState(caller.getLocals(), List.of(0)));
        state.pushFrame(callee);
        var restored = BytecodeRunner.probe(source, state, ignored -> fail());
        assertThrows(IllegalArgumentException.class, () -> restored.resume(state));
        assertEquals(2, state.getFrameCount());
        assertTrue(state.getAwaitableTable().get(state.getAwaitedHandleId()).isPending());
    }

    @Test
    void rejectsAValidSiteFromTheWrongFunctionBeforeAnyEffect() {
        var source = "fn pay() { return effect(await request(\"quote\", 1, 1, 1h)); } pay();";
        var program = BytecodeRunner.probe(source, new ResumableState(), ignored -> fail());
        var state = program.capture(program.start(), new ResumableState());
        var callee = state.popFrame();
        state.popFrame();
        // A second await site cannot be the caller of pay().
        state.pushFrame(new FrameState(callee.getLocals(), callee.getExecutionPath()));
        state.pushFrame(callee);
        assertThrows(IllegalArgumentException.class, () -> program.resume(state));
        assertTrue(state.getAwaitableTable().get(state.getAwaitedHandleId()).isPending());
    }

    @Test
    void rejectsChangedSourceBeforeAnyEffect() {
        var source = "let x = await request(\"quote\", 1, 1, 1h); effect(x);";
        var first = BytecodeRunner.probe(source, new ResumableState(), ignored -> fail());
        var state = first.capture(first.start(), new ResumableState());
        var changed = BytecodeRunner.probe(source.replace("effect(x)", "effect(42)"), state, ignored -> fail());
        assertThrows(StateCodeMismatchException.class, () -> changed.resume(state));
    }

    private void check(String source, List<Long> answers, List<Integer> depths,
                       long expected, List<Integer> effects) throws Exception {
        var trace = liveTrace(source, answers, depths, expected, effects);
        var jvm = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-ea", "-cp", System.getProperty("relang.test.classpath"), BytecodeRunner.class.getName());
        var binary = System.getProperty("relang.bytecode.native");
        if (binary == null) {
            trace.checkRestarts(dir, List.of(jvm));
        } else {
            var image = List.of(binary);
            trace.checkRestarts(Files.createDirectory(dir.resolve("native")), List.of(image));
            trace.checkRestarts(Files.createDirectory(dir.resolve("mixed")), List.of(jvm, image));
        }
    }

    private static Trace liveTrace(String source, List<Long> answers, List<Integer> depths,
                                   long expected, List<Integer> effects) {
        var liveEffects = new ArrayList<Object>();
        var prefixes = new ArrayList<List<String>>();
        var live = BytecodeRunner.probe(source, new ResumableState(), liveEffects::add);
        var result = live.start();
        var inputs = answers.iterator();
        while (result instanceof ContinuationResult continuation) {
            var suspension = (DurableRoot.Suspension) continuation.getResult();
            var waiting = (DurableRoot.Waiting) suspension.pending();
            prefixes.add(liveEffects.stream().map(Object::toString).toList());
            waiting.handle().resolve(inputs.next());
            result = live.run(continuation.continueWith(waiting.handle().getResult()));
        }
        assertFalse(inputs.hasNext());
        assertEquals(expected, result);
        assertEquals(effects.stream().map(Integer::longValue).toList(), liveEffects);
        return new Trace(source, answers, depths, prefixes, expected, effects.stream().map(Object::toString).toList());
    }

    private record Trace(String source, List<Long> answers, List<Integer> depths, List<List<String>> prefixes,
                         long expected, List<String> effects) {
        void checkRestarts(Path dir, List<List<String>> runners) throws Exception {
            Files.writeString(dir.resolve("program.re"), source);
            Files.createFile(dir.resolve("effects.log"));
            runProcess(dir, runners.getFirst(), "start");
            for (var i = 0; i < answers.size(); i++) {
                assertFalse(Files.exists(dir.resolve("result")));
                assertEquals(prefixes.get(i), Files.readAllLines(dir.resolve("effects.log")));
                var proto = ResumableStateProto.parseFrom(Files.readAllBytes(dir.resolve("state.pb")));
                assertEquals("PENDING", proto.getAwaitablesOrThrow(proto.getAwaitedHandleId()).getStatus());
                assertEquals(depths.get(i), proto.getFramesCount());
                runProcess(dir, runners.get((i + 1) % runners.size()), answers.get(i).toString());
            }
            assertEquals(Long.toString(expected), Files.readString(dir.resolve("result")));
            assertEquals(effects, Files.readAllLines(dir.resolve("effects.log")));
        }
    }

    private static void runProcess(Path dir, List<String> runner, String input) throws Exception {
        var command = new ArrayList<>(runner);
        command.add(dir.toString());
        command.add(input);
        var output = dir.resolve("process.log");
        var process = new ProcessBuilder(command)
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Runner timed out: " + runner.getFirst());
        }
        assertEquals(0, process.exitValue(), Files.readString(output));
    }
}
