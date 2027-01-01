package com.relang.conformance;

import com.relang.bytecode.StepProtocol;
import com.relang.proto.StepProtos.ChildReported;
import com.relang.proto.StepProtos.ChildTimeout;
import com.relang.proto.StepProtos.Tick;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.TimerFired;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Restart both executions, including a suspension before the parent can commit its first spawn. */
public final class SpawnScenario {
    public static final String ENTRY = "family.run";

    private SpawnScenario() {}

    public static String source(Path work) throws Exception {
        return Files.writeString(work.resolve("family.relang"), """
                fn delay(): Int { await timer(1ms); 42 }
                fn child(caller: String = self.id, n: Int = delay()): String {
                    await timer(2ms);
                    let expected: String? = caller;
                    if self.parentId == expected and self.id != caller and n == 42 { caller } else { "wrong" }
                }
                fn run(): !String = await spawn child()
                """).toString();
    }

    public static void check(List<String> launcher, Path work) throws Exception {
        var process = StepProcess.create(launcher, work);
        var first = process.send(StepRequest.newBuilder().setStart("parent").setNowMillis(100));
        if (first.getCommandsCount() != 0 || first.getTimersCount() != 1) throw new AssertionError("Premature spawn");
        var waiting = process.send(StepRequest.newBuilder().setState(first.getState()).setNowMillis(101)
                .setTimerFired(TimerFired.newBuilder().setOperationId(first.getTimers(0).getOperationId()).setFiredAt(101)));
        var parent = waiting.getState();
        var command = waiting.getCommands(0);
        if (!parent.hasCheckpoint() || waiting.getCommandsCount() != 1 || !command.getIsSpawn()
                || !command.getSpawnProfile().equals(parent.getIntegerProfile())) throw new AssertionError("Missing intent");
        var id = command.getOperationId();
        var child = process.send(StepProtocol.childStart(parent, id, 102).toBuilder());
        if (!child.getState().getExecutionId().equals(id) || !child.getState().hasCheckpoint()
                || child.getTimersCount() != 1) throw new AssertionError("Missing child checkpoint");
        var done = process.send(StepRequest.newBuilder().setState(child.getState()).setNowMillis(104)
                .setTimerFired(TimerFired.newBuilder().setOperationId(child.getTimers(0).getOperationId()).setFiredAt(104)));
        var report = ChildReported.newBuilder().setOperationId(id).setValue(done.getState().getResult());
        var result = process.send(StepRequest.newBuilder().setState(parent).setNowMillis(105).setChildReported(report));
        if (!result.getState().getResult().getStringValue().equals("parent")) throw new AssertionError("Lost caller");
        var duplicate = process.send(StepRequest.newBuilder().setState(result.getState()).setNowMillis(106)
                .setChildReported(report));
        if (!duplicate.getState().equals(result.getState())) throw new AssertionError("Duplicate settlement");

        // Replay the parent's first wait under a new deployment with a deadline on the next child.
        var timed = process.send(StepRequest.newBuilder().setState(first.getState()).setNowMillis(101)
                .setTimerFired(TimerFired.newBuilder().setOperationId(first.getTimers(0).getOperationId()).setFiredAt(101))
                .addChildTimeouts(ChildTimeout.newBuilder().setFunction(command.getAction()).setTimeoutMillis(4)));
        if (timed.getCommands(0).getDeadlineMillis() != 105) throw new AssertionError("Lost child deadline");
        var timeout = process.send(StepRequest.newBuilder().setState(timed.getState()).setNowMillis(105)
                .setTick(Tick.newBuilder().setFiredAt(105))).getState();
        if (!timeout.getResult().getFailure().getTypeName().equals("FunctionTimedOut")
                || !timeout.getOperations(0).getCancellationRequested()) throw new AssertionError("Missing cancellation");
        var late = process.send(StepRequest.newBuilder().setState(timeout).setNowMillis(106).setChildReported(report));
        if (!late.getState().equals(timeout)) throw new AssertionError("Late report changed timeout");
    }
}
