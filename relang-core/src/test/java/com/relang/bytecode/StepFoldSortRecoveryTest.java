package com.relang.bytecode;

import com.relang.nodes.ReLangList;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepFoldSortRecoveryTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("fold-sort").build();

    private static StepResponse restored(byte[] module, StepRequest request) throws IOException {
        return StepWire.response(StepProgram.load(module).step(StepWire.request(request)));
    }

    private static StepRequest echo(StepState state, Dispatch command) {
        return StepRequest.newBuilder().setState(state).setCompletion(Completion.newBuilder()
                .setOperationId(command.getOperationId()).setValue(command.getArgument())).build();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void restoresTheKeyPrefixAndPriorAccumulatorAtEveryWait(boolean helper) throws IOException {
        var source = Files.readString(Path.of("../conformance/events/fold-sort/program.re"));
        if (helper) source = source.replace("await dispatch(\"echo\", x + 100)", "fetch(x + 100)");
        var module = StepProgram.compile(source);
        var live = StepProgram.load(module);
        var direct = live.step(START);
        var recovered = restored(module, START);
        var identities = new HashSet<String>();
        List<Object> keys = List.of(1L, 1L, 2L);
        var sums = List.of(0L, 11L, 23L);
        for (long position : new long[]{11, 12, 23, 111, 112, 123}) {
            assertEquals(direct, recovered);
            assertEquals(1, recovered.getCommandsCount());
            var command = recovered.getCommands(0);
            assertEquals("echo", command.getAction());
            int index = identities.size();
            assertTrue(identities.add(command.getOperationId()));
            assertEquals(position, command.getArgument().getLongValue());
            var saved = recovered.getState().getCheckpoint();
            assertEquals(command.getOperationId(), saved.getAwaitedHandleId());
            assertEquals(index < 3 || helper ? 2 : 1, saved.getFramesCount());
            var locals = saved.getFrames(0).getLocalsMap();
            assertEquals(StateValueCodec.toProto(Math.min(3L, index + 1)), locals.get("keys"));
            if (index < 3) {
                var prefix = new ReLangList(keys.subList(0, index));
                assertTrue(locals.entrySet().stream().anyMatch(entry ->
                        entry.getKey().startsWith(BytecodePlan.SORT_KEYS)
                                && entry.getValue().equals(StateValueCodec.toProto(prefix))));
            } else {
                assertEquals(StateValueCodec.toProto(sums.get(index - 3)), locals.get("a"));
            }
            direct = live.step(echo(direct.getState(), direct.getCommands(0)));
            recovered = restored(module, echo(recovered.getState(), command));
            var duplicate = restored(module, echo(recovered.getState(), command));
            assertEquals(recovered.getState(), duplicate.getState());
            assertEquals(0, duplicate.getCommandsCount());
        }
        assertEquals(direct, recovered);
        assertEquals(0, recovered.getCommandsCount());
        assertEquals(46, recovered.getState().getResult().getLongValue());
    }
}
