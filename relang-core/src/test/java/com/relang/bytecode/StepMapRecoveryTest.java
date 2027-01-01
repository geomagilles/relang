package com.relang.bytecode;

import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangList;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepMapRecoveryTest {
    private static StepResponse step(byte[] module, StepRequest request) throws IOException {
        return StepWire.response(StepProgram.load(module).step(StepWire.request(request)));
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void savedAdditionUsesTheRightBindingAndEachReplyOnce(boolean shadow) throws IOException {
        var source = Files.readString(Path.of("../conformance/events/immediate-map/program.re"));
        if (shadow) {
            source = source.replace("total += ", "var total = 100; total += ")
                    .replace("[11, 13, 16, 20]", "[101, 102, 103, 104]");
        }
        var module = StepProgram.compile(source);
        var current = step(module, StepRequest.newBuilder().setStart("map").build());
        var prefix = shadow ? List.of(101L, 102L, 103L, 104L) : List.of(11L, 13L, 16L, 20L);
        for (int i = 0; i < prefix.size(); i++) {
            assertEquals(1, current.getCommandsCount());
            var command = current.getCommands(0);
            assertEquals(i + 1, command.getArgument().getLongValue());
            var state = current.getState();
            assertEquals(i, state.getResolutionCount());
            var checkpoint = state.getCheckpoint();
            assertEquals(command.getOperationId(), checkpoint.getAwaitedHandleId());
            assertEquals(2, checkpoint.getFramesCount());
            var locals = checkpoint.getFrames(0).getLocalsMap();
            assertTrue(locals.containsValue(StateValueCodec.toProto(
                    new ReLangList(List.copyOf(prefix.subList(0, i))))));
            assertEquals(shadow || i == 0 ? 10L : prefix.get(i - 1), locals.get("total").getLongValue());
            var receipt = Completion.newBuilder().setOperationId(command.getOperationId())
                    .setValue(command.getArgument()).build();
            current = step(module, StepRequest.newBuilder().setState(state).setCompletion(receipt).build());
            var duplicate = step(module, StepRequest.newBuilder().setState(current.getState())
                    .setCompletion(receipt).build());
            assertEquals(current.getState(), duplicate.getState());
            assertEquals(0, duplicate.getCommandsCount());
            assertEquals(0, duplicate.getSettledActionsCount());
        }
        assertEquals(0, current.getCommandsCount());
        assertEquals(shadow ? 10L : 20L, current.getState().getResult().getLongValue());
    }

    @Test
    void failureInSecondInnerPositionExitsBothTraversals() throws IOException {
        var module = StepProgram.compile("""
                fn collect(): ![[Int]] {
                    [10, 20].map { base ->
                        [1, 2, 3].map {
                            let n: Int = await dispatch("echo", base + it) catch return
                            n
                        }
                    }
                }
                collect()
                """);
        var first = step(module, StepRequest.newBuilder().setStart("nested").build());
        assertEquals(1, first.getCommandsCount());
        var command = first.getCommands(0);
        assertEquals(11, command.getArgument().getLongValue());
        var second = step(module, StepRequest.newBuilder().setState(first.getState()).setCompletion(
                Completion.newBuilder().setOperationId(command.getOperationId()).setValue(command.getArgument())).build());
        assertEquals(1, second.getCommandsCount());
        var failed = second.getCommands(0);
        assertEquals(12, failed.getArgument().getLongValue());
        var failure = StateValueCodec.toProto(ReLangFailure.dispatch("nested", failed.getOperationId(),
                0, "echo", "offline"));
        var done = step(module, StepRequest.newBuilder().setState(second.getState()).setCompletion(
                Completion.newBuilder().setOperationId(failed.getOperationId()).setValue(failure)).build());
        assertEquals(failure, done.getState().getResult());
        assertEquals(0, done.getCommandsCount());
        assertFalse(done.getState().hasCheckpoint());
    }
}
