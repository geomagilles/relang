package com.relang.bytecode;

import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.TimerFired;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class RandomStepTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("run").build();
    private static final double FIRST = 0x1.ce234669ef200p-8;
    private static final double SECOND = 0x1.b0928df766810p-3;

    @Test
    void knownPositions() throws IOException {
        var program = StepProgram.load(StepProgram.compile("random() - random()"));
        assertEquals(FIRST - SECOND, program.step(START).getState().getResult().getDoubleValue());
    }

    @Test
    void restoreTheLeftOperandAndRetryTheSameEvent() throws IOException {
        var bytes = StepProgram.compile("""
                fn second(): Float { await timer(1ms); random() }
                random() - second()
                """);
        var program = StepProgram.load(bytes);
        var wait = program.step(START);
        var state = wait.getState();
        assertEquals(1, state.getRandomCounter());
        var resume = StepRequest.newBuilder().setState(state).setNowMillis(1)
                .setTimerFired(TimerFired.newBuilder().setOperationId(wait.getTimers(0).getOperationId()).setFiredAt(1));
        var done = program.step(resume.build()).getState();
        assertEquals(2, done.getRandomCounter());
        assertEquals(FIRST - SECOND, done.getResult().getDoubleValue());
        assertEquals(done, StepWire.response(StepProgram.load(bytes).step(StepWire.request(resume.build()))).getState());
        assertThrows(StepException.class, () -> program.validate(state.toBuilder().clearRandomCounter().build()));
        assertThrows(StepException.class, () -> program.validate(state.toBuilder().setRandomCounter(-1).build()));
        var exhausted = state.toBuilder().setRandomCounter(Long.MAX_VALUE);
        assertThrows(StepException.class, () -> program.step(resume.setState(exhausted).build()));
    }

    @Test
    void deferredStartAndPanicDoNotConsumeDraws() throws IOException {
        var program = StepProgram.load(StepProgram.compile("let x = random(); 1 / 0"));
        var deferred = program.step(START.toBuilder().setDeferStart(true).build()).getState();
        assertTrue(deferred.hasRandomCounter());
        assertEquals(0, deferred.getRandomCounter());
        assertThrows(StepException.class, () -> program.validate(deferred.toBuilder().setRandomCounter(1).build()));
        var panic = program.step(START).getState();
        assertTrue(panic.hasPanic());
        assertEquals(0, panic.getRandomCounter());
    }
}
