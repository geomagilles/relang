package com.relang.nodes;

import com.relang.bytecode.StepProgram;
import com.relang.execution.ExecutionProtocol.Confirmed;
import com.relang.execution.ExecutionProtocol.Envelope;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepState;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 068-R1. A suspended update saves its old operand separately from the mutable local. */
class CompoundAssignmentRecoveryTest {
    private static final Path CASE = Path.of("../conformance/events/compound-assignment");
    @TempDir Path temp;

    @ParameterizedTest @CsvSource({"3, 13", "0, 40"})
    void compiledStepCommitsAtMostOneUpdate(long reply, long expected) throws Exception {
        var module = StepProgram.compile(Files.readString(CASE.resolve("program.re")));
        var start = StepRequest.newBuilder().setStart("068-R1").build();
        var waiting = StepProgram.load(module).step(start);
        assertEquals(1, waiting.getCommandsCount());
        var command = waiting.getCommands(0);
        var checkpoint = waiting.getState().getCheckpoint();
        assertEquals(command.getOperationId(), checkpoint.getAwaitedHandleId());
        var locals = checkpoint.getFrames(0).getLocalsMap();
        assertEquals(StateValueCodec.toProto(40L), locals.get("total"));
        assertTrue(locals.containsValue(StateValueCodec.toProto(10L)));

        var event = Completion.newBuilder().setOperationId(command.getOperationId())
                .setValue(StateValueCodec.toProto(reply)).build();
        var saved = StepState.parseFrom(waiting.getState().toByteArray());
        var request = StepRequest.newBuilder().setState(saved).setCompletion(event).build();
        var done = StepProgram.load(module).step(request);
        assertEquals(StateValueCodec.toProto(expected), done.getState().getResult());
        assertEquals(0, done.getCommandsCount());
        assertEquals(1, done.getState().getResolutionCount());
        var committed = StepState.parseFrom(done.getState().toByteArray());
        var duplicate = StepProgram.load(module).step(request.toBuilder().setState(committed).build());
        assertEquals(committed, duplicate.getState());
        assertEquals(0, duplicate.getCommandsCount());
        assertEquals(0, duplicate.getSettledActionsCount());
    }

    private static DurableWorker worker(CheckpointStore store, String code) {
        return new DurableWorker(store, Source.create("relang", code), "v1", () -> 1000, ignored -> {});
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void replayAroundCheckpointDoesNotReapplyAddition(String format) throws Exception {
        var code = Files.readString(CASE.resolve("worker.re"));
        for (var phase : List.of("before-checkpoint", "after-checkpoint")) {
            var dir = Files.createDirectory(temp.resolve(phase));
            Files.writeString(dir.resolve("program.re"), code);
            var path = dir.resolve("state");
            var store = new CheckpointStore(path, format);
            var host = worker(store, code);
            var first = host.run(null);
            var id = first.revision().executionId();
            var operation = first.state().getAwaitedHandleId();
            var locals = store.read().state().peekFrame().getLocals();
            assertEquals(40L, locals.get("total"));
            assertTrue(locals.containsValue(10L));
            var intent = host.beginPoll(first, operation);
            var op = intent.state().getAwaitableTable().get(operation).operation();
            assertEquals(3L, op.argument());
            var reply = new Confirmed(operation, op.attempts().getFirst().id(), StateValueCodec.toProto(3L), "provider");
            var event = new Envelope(id, "receipt", 2000, reply);
            store.admit(intent.revision(), new CheckpointStore.Ticket("external/provider", 1900, event,
                    intent.state().header().getCodeVersion(), false));

            GoldenRecoveryTest.run(WorkerPanicTest.Crash.class, dir, format, phase, 86);
            var restarted = worker(new CheckpointStore(path, format), code);
            var done = restarted.run(restarted.load());
            assertEquals(13L, done.state().terminalResult());
            assertEquals(id, done.revision().executionId());
            var committed = Files.readAllBytes(path);
            assertEquals(done.revision(), restarted.deliver("provider", 1900, event).revision());
            assertArrayEquals(committed, Files.readAllBytes(path));
            assertEquals(1, store.commands().size());
            assertEquals(2, store.consumedCount());
            assertEquals(1, done.state().getAwaitableTable().get(operation).observations());
        }
    }
}
