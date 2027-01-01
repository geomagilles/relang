package com.relang.worker;

import com.relang.bytecode.StepException;
import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.TimerFired;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class WorkerEngineTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("job").setNowMillis(100).build();

    @Test
    void matchesCoreAcrossAnExplicitReplyAndFreshProcessRecovery(@TempDir Path work) throws Exception {
        var module = StepProgram.compile("""
                fn left(): Int { random(); 20 }
                fn right(): Int = await dispatch("echo", 22)
                left() + right()
                """);
        var core = StepProgram.load(module);
        var worker = WorkerEngine.load(module);
        var waiting = worker.step(START);
        assertEquals(core.step(START), waiting);
        assertTrue(waiting.getState().hasCheckpoint());
        assertEquals(1, waiting.getState().getRandomCounter());
        assertEquals(1, waiting.getCommandsCount());
        var command = waiting.getCommands(0);
        assertEquals("echo", command.getAction());
        assertEquals(22, command.getArgument().getLongValue());

        var reply = StepRequest.newBuilder().setState(waiting.getState()).setNowMillis(101)
                .setCompletion(Completion.newBuilder().setOperationId(command.getOperationId())
                        .setValue(command.getArgument())).build();
        var expected = core.step(reply);
        assertEquals(42, expected.getState().getResult().getLongValue());
        assertEquals(1, expected.getState().getRandomCounter(), "The saved left operand must not run twice");
        assertEquals(0, expected.getCommandsCount());
        assertEquals(expected, worker.step(reply));

        Files.write(work.resolve("module"), module);
        Files.write(work.resolve("request"), reply.toByteArray());
        var host = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), WorkerEngineTest.class.getName(), work.toString())
                .inheritIO().start();
        if (!host.waitFor(60, TimeUnit.SECONDS)) {
            host.destroyForcibly();
            fail("Worker restart timed out");
        }
        assertEquals(0, host.exitValue());
        assertEquals(expected, StepResponse.parseFrom(Files.readAllBytes(work.resolve("response"))));
    }

    public static void main(String[] args) throws IOException {
        var work = Path.of(args[0]);
        var worker = WorkerEngine.load(Files.readAllBytes(work.resolve("module")));
        var request = StepRequest.parseFrom(Files.readAllBytes(work.resolve("request")));
        worker.validate(request.getState());
        Files.write(work.resolve("response"), worker.step(request).toByteArray());
    }

    @Test
    void overdueTimerStillNeedsAnEventAfterValidation() throws IOException {
        var module = StepProgram.compile("await timer(1ms); 42");
        var waiting = WorkerEngine.load(module).step(START);
        var worker = WorkerEngine.load(module);
        var saved = waiting.getState();
        worker.validate(saved);
        var empty = StepRequest.newBuilder().setState(saved).setNowMillis(500).build();
        assertEquals(StepException.Kind.INVALID_REQUEST,
                assertThrows(StepException.class, () -> worker.step(empty)).kind());
        var wrong = saved.toBuilder().setModuleId("other").build();
        assertEquals(StepException.Kind.WRONG_MODULE,
                assertThrows(StepException.class, () -> worker.validate(wrong)).kind());
        var timer = TimerFired.newBuilder().setOperationId(waiting.getTimers(0).getOperationId()).setFiredAt(500);
        var done = worker.step(empty.toBuilder().setTimerFired(timer).build());
        assertEquals(42, done.getState().getResult().getLongValue());
    }

    @Test
    void applyDetachedTerminalEvidenceBeforeSaving() throws IOException {
        var worker = WorkerEngine.load(StepProgram.compile("await timer(1ms); 1 / 0"));
        var wait = worker.step(START);
        var timer = TimerFired.newBuilder().setOperationId(wait.getTimers(0).getOperationId()).setFiredAt(101);
        var panic = worker.step(StepRequest.newBuilder().setState(wait.getState()).setNowMillis(101)
                .setTimerFired(timer).build()).getState();
        assertTrue(panic.hasPanic());
        var detached = StepResponse.newBuilder().setTerminalPanic(panic.getPanic()).setSettledTimer(timer).build();
        assertEquals(panic, worker.closePanic(wait.getState(), detached));

        var background = WorkerEngine.load(StepProgram.compile("dispatch(\"echo\", 1); 42"));
        var first = background.step(START);
        var command = first.getCommands(0);
        var closed = first.getState();
        var reply = StepRequest.newBuilder().setState(closed).setNowMillis(102).setCompletion(
                Completion.newBuilder().setOperationId(command.getOperationId()).setValue(command.getArgument()));
        var settled = background.step(reply.build());
        assertEquals(1, settled.getSettledActionsCount());
        var ledger = background.settleClosed(closed, settled.toBuilder().setState(closed).build());
        assertEquals(closed.getResult(), ledger.getResult());
        assertEquals(1, ledger.getResolutionCount());
        background.validate(ledger);
        assertEquals(0, background.step(reply.setState(ledger).build()).getSettledActionsCount());
    }
}
