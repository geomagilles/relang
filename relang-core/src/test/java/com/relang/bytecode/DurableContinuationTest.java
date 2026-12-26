package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.relang.nodes.ResumableState;
import com.relang.nodes.StateCodeMismatchException;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class DurableContinuationTest {
    @TempDir Path dir;

    @Test
    void resumesNestedCallsInFreshJvmWithoutReplayingEffects() throws Exception {
        var source = """
                fn payment(x) {
                    let saved = effect(x + 30);
                    return effect((await pending()) * 2 + saved);
                }
                fn order(x) {
                    let saved = effect(x + 20);
                    return effect(payment(saved) * 2 + saved);
                }
                fn main(x) {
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
                let i = 0;
                let sum = 0;
                while (i < 3) {
                    sum = sum + effect(i) + await pending();
                    i = i + 1;
                }
                effect(sum);
                """, List.of(10L, 20L, 30L), List.of(1, 1, 1), 63, List.of(0, 1, 2, 63));
    }

    @Test
    void recursiveCallersSurviveFurtherSuspensions() throws Exception {
        check("""
                fn recurse(n) {
                    if (n == 0) { return await pending(); }
                    let value = effect(n) + recurse(n - 1);
                    return effect(value) + await pending();
                }
                recurse(3);
                """, List.of(10L, 20L, 30L, 40L), List.of(5, 4, 3, 2), 106, List.of(3, 2, 1, 11, 33, 66));
    }

    @Test
    void preservesEarlierOperandsAndArgumentsAcrossAwaits() throws Exception {
        check("""
                fn combine(a, b) { return a * 100 + b; }
                let h = pending();
                combine(effect(2) + await h, effect(3) * await pending() + await h + await resolved(1));
                """, List.of(4L, 5L), List.of(1, 1), 620, List.of(2, 3));
    }

    @Test
    void rangeCallsRecursiveFunctionWithTwoPendingAwaitsInOneExpression() throws Exception {
        check("""
                fn work(n) {
                    if (n > 0) { return effect(n) + work(n - 1); }
                    return effect(10) + await pending() * effect(20) + await pending();
                }
                let total = 0;
                for i in effect(1)..=effect(2) {
                    total = total + work(i);
                }
                effect(total);
                """, List.of(1L, 2L, 3L, 4L), List.of(3, 3, 4, 4), 110,
                List.of(1, 2, 1, 10, 20, 2, 1, 10, 20, 110));
    }

    @Test
    void rejectsChangedSourceBeforeAnyEffect() {
        var source = "let x = await pending(); effect(x);";
        var first = new BytecodeProgram(source, ignored -> fail());
        var state = first.capture(first.start(), new ResumableState());
        var changed = new BytecodeProgram(source.replace("effect(x)", "effect(42)"), ignored -> fail());
        assertThrows(StateCodeMismatchException.class, () -> changed.resume(state, 1));
    }

    private void check(String source, List<Long> answers, List<Integer> depths,
                       long expected, List<Integer> effects) throws Exception {
        var liveEffects = new ArrayList<Object>();
        var prefixes = new ArrayList<List<String>>();
        var live = new BytecodeProgram(source, liveEffects::add);
        var callers = new ArrayDeque<ContinuationResult>();
        var result = live.start();
        var inputs = answers.iterator();
        while (result instanceof ContinuationResult || !callers.isEmpty()) {
            while (result instanceof ContinuationResult continuation) {
                callers.push(continuation);
                result = continuation.getResult();
            }
            if (result instanceof DurableRoot.Waiting waiting) {
                prefixes.add(liveEffects.stream().map(Object::toString).toList());
                waiting.handle().resolve(inputs.next());
                result = waiting.handle().getResult();
            }
            result = callers.pop().continueWith(result);
        }
        assertFalse(inputs.hasNext());
        assertEquals(expected, result);
        assertEquals(effects.stream().map(Integer::longValue).toList(), liveEffects);

        Files.writeString(dir.resolve("program.re"), source);
        Files.createFile(dir.resolve("effects.log"));
        runJvm("start");
        for (var i = 0; i < answers.size(); i++) {
            assertFalse(Files.exists(dir.resolve("result")));
            assertEquals(prefixes.get(i), Files.readAllLines(dir.resolve("effects.log")));
            var proto = ResumableStateProto.parseFrom(Files.readAllBytes(dir.resolve("state.pb")));
            assertEquals("PENDING", proto.getAwaitablesOrThrow(proto.getAwaitedHandleId()).getStatus());
            assertEquals(depths.get(i), proto.getFramesCount());
            runJvm(answers.get(i).toString());
        }
        assertEquals(Long.toString(expected), Files.readString(dir.resolve("result")));
        assertEquals(effects.stream().map(Object::toString).toList(), Files.readAllLines(dir.resolve("effects.log")));
    }

    private void runJvm(String input) throws Exception {
        var output = dir.resolve("process.log");
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-ea", "-cp", System.getProperty("relang.test.classpath"),
                DurableContinuationTest.class.getName(), dir.toString(), input)
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Child JVM timed out");
        }
        assertEquals(0, process.exitValue(), Files.readString(output));
    }

    public static void main(String[] args) throws IOException {
        var dir = Path.of(args[0]);
        var file = dir.resolve("state.pb");
        var program = new BytecodeProgram(Files.readString(dir.resolve("program.re")), value -> {
            try {
                Files.writeString(dir.resolve("effects.log"), value + "\n",
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        boolean start = args[1].equals("start");
        var state = start ? new ResumableState() : ResumableState.fromProtoBytes(Files.readAllBytes(file));
        var result = start ? program.start() : program.resume(state, Long.parseLong(args[1]));
        if (result instanceof ContinuationResult) {
            Files.write(file, program.capture(result, state).toProtoBytes());
        } else {
            Files.writeString(dir.resolve("result"), result.toString());
        }
    }
}
