package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.nodes.ReLangList;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ImmediatePredicateTest {
    private static StepResponse start(byte[] module) throws IOException {
        return StepProgram.load(module).step(StepRequest.newBuilder().setStart("predicate").build());
    }

    private static void done(Object expected, StepResponse response) {
        assertEquals(0, response.getCommandsCount());
        assertEquals(StateValueCodec.toProto(expected), response.getState().getResult(), response::toString);
    }

    private static ReLangList list(Object... items) {
        return new ReLangList(List.of(items));
    }

    @Test
    void filterKeepsOriginalItemsDespiteReceiverReassignmentAndShadowing() throws IOException {
        var module = StepProgram.compile("""
                var xs = [1, 2, 2, 3]
                var total = 0
                let ys = xs.filter { n: Int ->
                    xs = [99]
                    total += n
                    let n = 1
                    total > n
                }
                (ys & total)
                """);
        done(ReLangProduct.combine(list(2L, 2L, 3L), 8L), start(module));
    }

    @Test
    void skipsEmptyAndAbsentInputs() throws IOException {
        var module = StepProgram.compile("""
                let empty: [Int] = []
                let missing: [Int]? = none
                let xs = empty.filter { await dispatch("unexpected", it); true }
                let absent = missing?.filter { await dispatch("unexpected", it); true }
                let found = empty.find { 1 / it > 0 }
                let some = empty.any { 1 / it > 0 }
                let every = empty.all { 1 / it > 0 }
                (xs & absent & found & some & every)
                """);
        Object expected = list();
        for (var item : List.of(ReLangNone.SINGLETON, ReLangNone.SINGLETON, false, true)) {
            expected = ReLangProduct.combine(expected, item);
        }
        done(expected, start(module));
    }

    @ParameterizedTest
    @ValueSource(strings = {"find", "any", "all"})
    void decisiveItemStopsBeforeAPanic(String method) throws IOException {
        var module = StepProgram.compile("""
                var seen = 0
                let result = [1, 2, 0].%s {
                    seen += it
                    2 / it %s 1
                }
                (result & seen)
                """.formatted(method, method.equals("all") ? "!=" : "=="));
        Object expected = method.equals("find") ? 2L : method.equals("any");
        done(ReLangProduct.combine(expected, 3L), start(module));
    }

    @Test
    void returningFromAPredicateAbandonsEveryEnclosingTraversal() throws IOException {
        var module = StepProgram.compile("""
                fn stop(): Int {
                    [1, 2].filter { outer ->
                        [3, 4].any { return outer + it }
                    }
                    0
                }
                stop()
                """);
        done(4L, start(module));
    }

    @Test
    void resumesNestedPredicatesWithTheOriginalBindingsAndPrefix() throws IOException {
        var module = StepProgram.compile("""
                var visits = 0
                let xs = [1, 2, 3].filter { row ->
                    [1, 2].any {
                        visits += 1
                        await dispatch("visit", row * 10 + it)
                        row == it
                    }
                }
                (xs & visits)
                """);
        var step = start(module);
        for (long expected : new long[]{11, 21, 22, 31, 32}) {
            assertEquals(1, step.getCommandsCount());
            var command = step.getCommands(0);
            assertEquals("visit", command.getAction());
            assertEquals(StateValueCodec.toProto(expected), command.getArgument());
            var state = StepState.parseFrom(step.getState().toByteArray());
            if (expected == 31) {
                var program = StepProgram.load(module);
                program.validate(state);
                reject(program, state, BytecodePlan.FILTER_PREFIX, list(2L, 1L));
                reject(program, state, BytecodePlan.FILTER_PREFIX, list(1L, 1L));
                reject(program, state, BytecodePlan.PREDICATE_CURSOR + "it", 2L);
                reject(program, state, "row", 1L);
            }
            var reply = new Completion(command.getOperationId(), command.getArgument());
            step = StepProgram.load(module).step(StepProtocol.request(state, reply, 10));
        }
        done(ReLangProduct.combine(list(1L, 2L), 5L), step);
    }

    private static void reject(StepProgram program, StepState state, String prefix, Object value) {
        var changed = state.toBuilder();
        var caller = changed.getCheckpointBuilder().getFramesBuilder(0);
        var key = caller.getLocalsMap().keySet().stream().filter(k -> k.startsWith(prefix)).findFirst().orElseThrow();
        caller.putLocals(key, StateValueCodec.toProto(value));
        assertEquals(StepException.Kind.INVALID_REQUEST,
                assertThrows(StepException.class, () -> program.validate(changed.build())).kind());
    }
}
