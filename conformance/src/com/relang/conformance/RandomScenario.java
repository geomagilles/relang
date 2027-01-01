package com.relang.conformance;

import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.TimerFired;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Every send uses a fresh process. Discard and retry the first completion. */
public final class RandomScenario {
    public static final String ENTRY = "draws.run";

    private RandomScenario() {}

    public static String source(Path work) throws Exception {
        return Files.writeString(work.resolve("draws.relang"), """
                fn second(): Float { await timer(1ms); random() }
                fn run(): Float = random() - second()
                """).toString();
    }

    public static void check(List<String> launcher, Path work) throws Exception {
        var process = StepProcess.create(launcher, work);
        var wait = process.send(StepRequest.newBuilder().setStart("run"));
        if (!wait.getState().hasCheckpoint() || wait.getState().getRandomCounter() != 1
                || wait.getState().getNextOperation() != 1) throw new AssertionError("Lost first position");
        var resume = StepRequest.newBuilder().setState(wait.getState()).setNowMillis(1)
                .setTimerFired(TimerFired.newBuilder().setOperationId(wait.getTimers(0).getOperationId()).setFiredAt(1));
        var done = process.send(resume).getState();
        if (done.getRandomCounter() != 2 || done.getResult().getDoubleValue() != 0x1.ce234669ef200p-8 - 0x1.b0928df766810p-3
                || !done.equals(process.send(resume).getState())) throw new AssertionError("Draw changed on retry");
    }
}
