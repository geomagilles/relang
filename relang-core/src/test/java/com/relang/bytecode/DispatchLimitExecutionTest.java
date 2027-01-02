package com.relang.bytecode;

import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class DispatchLimitExecutionTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("limits").build();

    private static StepResponse restored(byte[] module, StepRequest request) throws IOException {
        return StepWire.response(StepProgram.load(module).step(StepWire.request(request)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "-18446744073709551615"})
    void nonpositiveLimitPanicsEvenOnAnEmptyListAndWhenDiscarded(String limit) throws IOException {
        var text = "let empty: [*Int] = []; empty.concurrency(" + limit + "); 42";
        var result = restored(StepProgram.compile(text), START);
        var panic = result.getState().getPanic();
        assertEquals("INVALID_CONCURRENCY", panic.getCode());
        assertEquals(text.indexOf("concurrency"), panic.getStartUtf16());
        assertEquals(text.indexOf("concurrency") + 11, panic.getEndUtf16());
        assertEquals(0, result.getCommandsCount());
    }

    @Test
    void absentListSkipsArgumentAndItsEffects() throws IOException {
        var source = """
                let absent: [*Int]? = none
                absent?.concurrency(await dispatch("unexpected", 0) catch 0) == none
                """;
        var result = restored(StepProgram.compile(source), START);
        assertEquals(0, result.getCommandsCount());
        assertEquals(StateValueCodec.toProto(true), result.getState().getResult());
    }

    @Test
    void capturesOriginalReceiverAndRestoresSuspendingLimitExactlyOnce() throws IOException {
        var module = StepProgram.compile("""
                var calls = 0
                let h = dispatch("echo", 42)
                var tasks = [h, h]
                let returned = tasks.concurrency(if true {
                    calls += 1
                    tasks = [h]
                    await dispatch("limit", 1) catch 0
                } else { 0 })
                if calls == 1 and returned[1].id == h.id and tasks?[1] == none { 42 } else { 0 }
                """);
        var first = restored(module, START);
        assertEquals(2, first.getCommandsCount());
        assertEquals("echo", first.getCommands(0).getAction());
        var command = first.getCommands(1);
        assertEquals("limit", command.getAction());
        var response = restored(module, StepRequest.newBuilder().setState(StepState.parseFrom(first.getState().toByteArray()))
                .setCompletion(Completion.newBuilder().setOperationId(command.getOperationId())
                        .setValue(command.getArgument())).build());
        assertEquals(0, response.getCommandsCount());
        assertEquals(42, response.getState().getResult().getLongValue());
    }
}
