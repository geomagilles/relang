package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.nodes.ReLangList;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.ReLangTypeError;
import com.relang.nodes.StateValueCodec;
import com.relang.nodes.WideInt;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigInteger;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FoldSortTest {
    private static StepResponse start(byte[] module) throws IOException {
        return StepProgram.load(module).step(StepRequest.newBuilder().setStart("fold-sort").build());
    }

    private static StepResponse reply(byte[] module, StepResponse step, long expected) throws IOException {
        assertEquals(1, step.getCommandsCount());
        var command = step.getCommands(0);
        assertEquals(StateValueCodec.toProto(expected), command.getArgument());
        var saved = StepState.parseFrom(step.getState().toByteArray());
        var reply = new Completion(command.getOperationId(), command.getArgument());
        return StepProgram.load(module).step(StepProtocol.request(saved, reply, 10));
    }

    private static void done(Object expected, StepResponse step) {
        assertEquals(0, step.getCommandsCount());
        assertEquals(StateValueCodec.toProto(expected), step.getState().getResult(), step::toString);
    }

    private static ReLangList list(Object... items) {
        return new ReLangList(List.of(items));
    }

    @Test
    void singletonStillEvaluatesOneKeyAcrossRestart() throws IOException {
        var module = StepProgram.compile("""
                var visits = 0
                let ranked = [7].sortedBy {
                    visits += 1
                    let key: Int = await dispatch("key", it) catch 0
                    key
                }
                (ranked & visits)
                """);
        done(ReLangProduct.combine(list(7L), 1L), reply(module, start(module), 7L));
    }

    @Test
    void reducesInOrderAndReturnsTheInitialValueForAnEmptyList() throws IOException {
        done(3L, start(StepProgram.compile("[1, 2].reduce(0) { a, x -> a + x }")));
        done(7123L, start(StepProgram.compile("""
                let empty: [Int] = []
                let seed = empty.reduce(7) { a, x -> 1 / x }
                [1, 2, 3].reduce(seed) { a: Int, x: Int -> a * 10 + x }
                """)));
    }

    @Test
    void returnFromReceiverSkipsUncheckedInitialExpression() throws IOException {
        done(1L, start(StepProgram.compile("""
                fn stop(): Int {
                    (if true { return 1 } else { return 2 }).reduce(0) { a, x -> a + x }
                }
                stop()
                """)));
    }

    @Test
    void skipsAllAbsentOperandsAndEmptyKeys() throws IOException {
        var module = StepProgram.compile("""
                fn seed(): Int = await dispatch("unexpected", 1)
                let absent: [Int]? = none
                let empty: [Int] = []
                let sum = absent?.reduce(seed()) { a, x -> a + x }
                let keys = absent?.sortedBy { seed() }
                let ordered = absent?.sorted()
                sum == none and keys == none and ordered == none and empty.sortedBy { seed() } == empty.sorted()
                """);
        done(true, start(module));
    }

    @Test
    void stableSortKeepsTheOriginalAndComparesExactIntegersAndUnicodeScalars() throws IOException {
        var wide = new WideInt(BigInteger.ONE.shiftLeft(64));
        done(list(-3L, 7L, wide), start(StepProgram.compile("[18446744073709551616, -3, 7].sorted()")));
        done(list("a", "ab", "Ａ", "😀"), start(StepProgram.compile("[\"😀\", \"ab\", \"Ａ\", \"a\"].sorted()")));
        var module = StepProgram.compile("""
                let xs = [31, 12, 21, 42]
                let ys = xs.sortedBy { it % 10 }
                (xs & ys)
                """);
        done(ReLangProduct.combine(list(31L, 12L, 21L, 42L), list(31L, 21L, 12L, 42L)), start(module));
    }

    @Test
    void floatingKeysTieAtSignedZeroAndPutAllNaNsLast() throws IOException {
        done(list(Double.NEGATIVE_INFINITY, 0.0, -0.0, Double.POSITIVE_INFINITY, Double.NaN),
                start(StepProgram.compile("[0.0 / 0.0, 0.0, 1.0 / 0.0, -0.0, -1.0 / 0.0].sorted()")));
        var module = StepProgram.compile("""
                let keys = [0.0 / 0.0, 0.0, 0.0 / 0.0, -0.0, -1.0]
                [0, 1, 2, 3, 4].sortedBy { keys[it] }
                """);
        done(list(4L, 1L, 3L, 0L, 2L), start(module));
    }

    @Test
    void nestedReturnAbandonsKeyEvaluationAndTheEnclosingFold() throws IOException {
        var module = StepProgram.compile("""
                fn stop(): Int {
                    [1, 2, 0].reduce(10) { a, n ->
                        [1, 0].sortedBy { if n == 2 { return a }; it }
                        a + 1 / n
                    }
                }
                stop()
                """);
        done(11L, start(module));
    }

    @Test
    void panicInAKeySkipsLaterWork() throws IOException {
        var source = """
                [1, 0, 2].sortedBy {
                    if it == 2 { dispatch("unexpected", 2) }
                    1 / it
                }
                """;
        var step = start(StepProgram.compile(source));
        assertEquals(0, step.getCommandsCount());
        assertEquals("INTEGER_ZERO_DIVISOR", step.getState().getPanic().getCode());
        assertEquals(source.indexOf('/'), step.getState().getPanic().getStartUtf16());
    }

    @Test
    void receiverPrecedesSuspendingSeedAndAccumulatorSurvivesEachStep() throws IOException {
        var module = StepProgram.compile("""
                fn echo(n: Int): Int = await dispatch("echo", n)
                var xs = [1, 2]
                let total = xs.reduce(if true { xs = [9]; echo(7) } else { 0 }) { a, n ->
                    a * 10 + echo(n)
                }
                (total & xs)
                """);
        var first = reply(module, start(module), 7);
        var second = reply(module, first, 1);
        reject(module, second, "a", "invalid");
        done(ReLangProduct.combine(712L, list(9L)), reply(module, second, 2));
    }

    @Test
    void rejectsDynamicKeysOfTheWrongTypeBeforeSorting() throws IOException {
        var module = StepProgram.compile("""
                fn key(n: Int): Int = await dispatch("key", n)
                [1, 2].sortedBy { key(it) }
                """);
        var second = reply(module, start(module), 1);
        var invalid = new Completion(second.getCommands(0).getOperationId(), StateValueCodec.toProto("bad"));
        var failure = assertThrows(StepException.class, () -> StepProgram.load(module)
                .step(StepProtocol.request(second.getState(), invalid, 10)));
        assertEquals(StepException.Kind.PROGRAM_FAILED, failure.kind());
        assertInstanceOf(ReLangTypeError.class, failure.getCause());
    }

    @Test
    void sortedInputStillEvaluatesEachKeyExactlyOnceAcrossRecovery() throws IOException {
        var module = StepProgram.compile("""
                fn key(n: Int): Int = await dispatch("key", n)
                var xs = [1, 2, 3]
                var visits = 0
                let sorted = xs.sortedBy { n ->
                    visits += 1
                    xs = [9]
                    key(n)
                }
                (sorted & visits)
                """);
        var second = reply(module, start(module), 1);
        reject(module, second, BytecodePlan.SORT_KEYS, list());
        reject(module, second, BytecodePlan.SORT_KEYS, list("bad key"));
        reject(module, second, BytecodePlan.SORT_KEYS, ReLangNone.SINGLETON);
        var third = reply(module, second, 2);
        done(ReLangProduct.combine(list(1L, 2L, 3L), 3L), reply(module, third, 3));
    }

    private static void reject(byte[] module, StepResponse step, String prefix, Object value) throws IOException {
        var changed = step.getState().toBuilder();
        var caller = changed.getCheckpointBuilder().getFramesBuilder(0);
        var key = caller.getLocalsMap().keySet().stream().filter(k -> k.startsWith(prefix)).findFirst().orElseThrow();
        caller.putLocals(key, StateValueCodec.toProto(value));
        var program = StepProgram.load(module);
        assertEquals(StepException.Kind.INVALID_REQUEST,
                assertThrows(StepException.class, () -> program.validate(changed.build())).kind());
    }
}
