package com.relang.bytecode;

import com.relang.nodes.ReLangList;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepPredicateRecoveryTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("predicates").build();

    private static StepResponse restored(byte[] module, StepRequest request) throws IOException {
        return StepWire.response(StepProgram.load(module).step(StepWire.request(request)));
    }

    private static StepRequest echo(StepState state, Dispatch command) {
        return StepRequest.newBuilder().setState(state).setCompletion(Completion.newBuilder()
                .setOperationId(command.getOperationId()).setValue(command.getArgument())).build();
    }

    @Test
    void restoresTheActiveAnyInsideFilterWithoutRepeatingOuterWrites() throws IOException {
        var source = Files.readString(Path.of("../conformance/events/nested-predicates/program.re"));
        var module = StepProgram.compile(source);
        var live = StepProgram.load(module);
        var direct = live.step(START);
        var recovered = restored(module, START);
        var identities = new HashSet<String>();
        long visited = 0;
        // 12 ends the first any. Only the second row needs a third test.
        for (long position : new long[]{11, 12, 21, 22, 23}) {
            assertEquals(direct, recovered);
            assertEquals(1, recovered.getCommandsCount());
            var command = recovered.getCommands(0);
            assertTrue(identities.add(command.getOperationId()));
            assertEquals(position, command.getArgument().getLongValue());
            var saved = recovered.getState().getCheckpoint();
            assertEquals(command.getOperationId(), saved.getAwaitedHandleId());
            assertEquals(2, saved.getFramesCount());
            visited = visited * 100 + position;
            var locals = saved.getFrames(0).getLocalsMap();
            assertEquals(StateValueCodec.toProto(visited), locals.get("visited"));
            if (position > 20) {
                assertTrue(locals.containsValue(StateValueCodec.toProto(new ReLangList(List.of(10L)))));
            }
            direct = live.step(echo(direct.getState(), direct.getCommands(0)));
            recovered = restored(module, echo(recovered.getState(), command));
            var duplicate = restored(module, echo(recovered.getState(), command));
            assertEquals(recovered.getState(), duplicate.getState());
            assertEquals(0, duplicate.getCommandsCount());
        }
        assertEquals(direct, recovered);
        assertEquals(0, recovered.getCommandsCount());
        assertEquals(5, recovered.getState().getResult().getLongValue());
    }

    @ParameterizedTest @ValueSource(strings = {"any", "all", "find"})
    void decisiveReplySkipsLaterRequestsButKeepsEarlierWork(String method) throws IOException {
        var source = """
                [1, 2, 3].%s {
                    dispatch("notify", it)
                    let n: Int = await dispatch("echo", it) catch return
                    n %s 2
                }
                """.formatted(method, method.equals("all") ? "<" : "==");
        var module = StepProgram.compile(source);
        var step = restored(module, START);
        var queued = new ArrayList<Dispatch>();
        for (long i = 1; i <= 2; i++) {
            assertEquals(2, step.getCommandsCount());
            var notify = step.getCommands(0);
            var test = step.getCommands(1);
            assertEquals("notify", notify.getAction());
            assertEquals("echo", test.getAction());
            assertEquals(i, notify.getArgument().getLongValue());
            assertEquals(i, test.getArgument().getLongValue());
            assertEquals(test.getOperationId(), step.getState().getCheckpoint().getAwaitedHandleId());
            queued.add(notify);
            step = restored(module, echo(step.getState(), test));
        }
        var expected = StateValueCodec.toProto(method.equals("find") ? 2L : method.equals("any"));
        assertEquals(0, step.getCommandsCount());
        assertEquals(expected, step.getState().getResult());
        assertEquals(4, step.getState().getOperationsCount());
        for (var pending : queued.reversed()) {
            step = restored(module, echo(step.getState(), pending));
            assertEquals(expected, step.getState().getResult());
            assertEquals(0, step.getCommandsCount());
        }
        assertEquals(4, step.getState().getResolutionCount());
    }
}
