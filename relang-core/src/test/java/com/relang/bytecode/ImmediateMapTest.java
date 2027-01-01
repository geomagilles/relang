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

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ImmediateMapTest {
    private static StepResponse start(byte[] module) throws IOException {
        return StepProgram.load(module).step(StepRequest.newBuilder().setStart("map").build());
    }

    private static void done(Object expected, StepResponse response) {
        assertEquals(0, response.getCommandsCount());
        assertEquals(StateValueCodec.toProto(expected), response.getState().getResult(), response::toString);
    }

    private static ReLangList list(Object... items) {
        return new ReLangList(List.of(items));
    }

    @Test
    void keepsDuplicatesAndCapturesTheReceiverOnce() throws IOException {
        var module = StepProgram.compile("""
                var xs = [1, 1, 3]
                let ys = xs.map { n: Int ->
                    xs = [99]
                    var local = n
                    local += 1
                    local
                }
                (ys & xs)
                """);
        done(ReLangProduct.combine(list(2L, 2L, 4L), list(99L)), start(module));
    }

    @Test
    void skipsTheBodyForEmptyAndAbsentLists() throws IOException {
        var module = StepProgram.compile("""
                let empty: [Int] = []
                let missing: [Int]? = none
                let ys = empty.map { await dispatch("unexpected", it) }
                (ys & missing?.map { 1 / it })
                """);
        done(ReLangProduct.combine(list(), ReLangNone.SINGLETON), start(module));
    }

    @Test
    void helperReturnsLocallyButExplicitReturnExitsNestedMaps() throws IOException {
        var module = StepProgram.compile("""
                fn twice(n: Int): Int { return n * 2 }
                fn stop(): Int {
                    var total = 0
                    let rows = [1, 2, 3].map { row ->
                        [1, 2].map {
                            total += twice(row)
                            if total > 4 { return total + it }
                            total
                        }
                    }
                    0
                }
                stop()
                """);
        done(9L, start(module));
    }

    @Test
    void suspendedReturnOperandAbandonsBothMapsAfterOneReply() throws IOException {
        var module = StepProgram.compile("""
                fn stop(): Int {
                    [1, 2].map { row ->
                        [3, 4].map { return row + (await dispatch("echo", it) catch 0) }
                    }
                    0
                }
                stop()
                """);
        var first = start(module);
        assertEquals(1, first.getCommandsCount());
        var command = first.getCommands(0);
        assertEquals(StateValueCodec.toProto(3L), command.getArgument());
        var state = StepState.parseFrom(first.getState().toByteArray());
        var reply = new Completion(command.getOperationId(), command.getArgument());
        done(4L, StepProgram.load(module).step(StepProtocol.request(state, reply, 10)));
    }

    @Test
    void rejectsInconsistentProgressEvenWhenTheReceiverIsOptional() throws IOException {
        var module = StepProgram.compile("""
                let xs: [Int]? = [1, 2]
                xs?.map { await timer(0ms); it }
                """);
        var state = start(module).getState();
        var program = StepProgram.load(module);
        program.validate(state);
        rejectProgress(program, state, BytecodePlan.MAP_PREFIX, ReLangNone.SINGLETON);
        rejectProgress(program, state, BytecodePlan.MAP_PREFIX, list(1L));
        rejectProgress(program, state, "$cursor", 1L);
        rejectProgress(program, state, "$size", 3L);
    }

    private static void rejectProgress(StepProgram program, StepState state, String keyPrefix, Object value) {
        var changed = state.toBuilder();
        var caller = changed.getCheckpointBuilder().getFramesBuilder(0);
        var key = caller.getLocalsMap().keySet().stream().filter(k -> k.startsWith(keyPrefix)).findFirst().orElseThrow();
        caller.putLocals(key, StateValueCodec.toProto(value));
        assertEquals(StepException.Kind.INVALID_REQUEST,
                assertThrows(StepException.class, () -> program.validate(changed.build())).kind());
    }

    @Test
    void restoresThePrefixAndBothTotalBindingsAtEveryCompoundUpdate() throws IOException {
        var module = StepProgram.compile("""
                fn delta(n: Int): Int = await dispatch("delta", n)
                var total = 10
                let xs: [Int]? = [1, 2, 3]
                let ys = xs?.map {
                    total += delta(it)
                    let saved = total
                    var total = 100
                    total += delta(saved)
                    total
                }
                (ys & total)
                """);
        var step = start(module);
        for (long expected : new long[]{1, 11, 2, 13, 3, 16}) {
            assertEquals(1, step.getCommandsCount());
            var command = step.getCommands(0);
            assertEquals("delta", command.getAction());
            assertEquals(StateValueCodec.toProto(expected), command.getArgument());
            var state = StepState.parseFrom(step.getState().toByteArray());
            var reply = new Completion(command.getOperationId(), command.getArgument());
            step = StepProgram.load(module).step(StepProtocol.request(state, reply, 10));
        }
        done(ReLangProduct.combine(list(111L, 113L, 116L), 16L), step);
    }
}
