package com.relang.conformance;

import com.relang.module.ModuleLaunch;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.SignalAccepted;
import com.relang.proto.StepProtos.SignalMatched;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.TimerFired;

import java.nio.file.Path;
import java.util.List;

/** Restart after each event, including admission before the first receive. */
public final class ApprovalScenario {
    public static final String ENTRY = "approval.decide";
    public static final String SOURCE = "../examples/signals/approval.relang";

    private ApprovalScenario() {}

    public static void check(List<String> launcher, Path work) throws Exception {
        var process = StepProcess.create(launcher, work);
        for (boolean approved : List.of(true, false)) {
            var execution = approved ? "yes" : "no";
            var start = process.send(StepRequest.newBuilder().setStart(execution).setNowMillis(100).setDeferStart(true));
            var approval = ModuleLaunch.arguments("""
                    [{"$type":"Approval","approved":%s,"reviewer":"Sam"}]
                    """.formatted(approved)).getFirst();
            var signal = SignalAccepted.newBuilder().setExecutionId(execution).setSignalId("A").setType("Approval")
                    .setValue(StateValueCodec.toProto(approval)).build();
            var accepted = process.send(StepRequest.newBuilder().setState(start.getState()).setNowMillis(101)
                    .setSignalAccepted(signal));
            var saved = accepted.getState();
            if (!accepted.getAcceptedSignalId().equals("A") || !saved.hasStart() || saved.getReceivesCount() != 0
                    || saved.getSignalsCount() != 1 || !saved.getSignals(0).getValue().equals(signal.getValue())) {
                throw new AssertionError("Signal was not buffered before registration");
            }
            var waiting = process.send(StepRequest.newBuilder().setState(saved).setNowMillis(102)
                    .setResume(Continue.getDefaultInstance()));
            var state = waiting.getState();
            if (!state.hasCheckpoint() || state.getReceivesCount() != 1 || waiting.getTimersCount() != 1
                    || !state.getReceives(0).getType().equals("Approval") || !state.getSignals(0).getConsumedBy().isEmpty()) {
                throw new AssertionError("A buffered signal requires an explicit match");
            }
            var timer = waiting.getTimers(0);
            if (timer.getDeadlineMillis() != 86_400_102L) throw new AssertionError("Expected 24h from registration");
            var id = state.getReceives(0).getOperationId();
            var match = SignalMatched.newBuilder().setOperationId(id).setSignalId("A").build();
            var done = process.send(StepRequest.newBuilder().setState(state).setNowMillis(103).setSignalMatched(match));
            if (!done.getState().getResult().getStringValue().equals(approved ? "approved" : "declined")
                    || !done.getState().getSignals(0).getConsumedBy().equals(id)
                    || !done.getWithdrawnTimerIdsList().equals(List.of(timer.getOperationId()))) {
                throw new AssertionError("Expected one consumption and timer withdrawal");
            }
            var retry = process.send(StepRequest.newBuilder().setState(done.getState()).setNowMillis(104)
                    .setSignalAccepted(signal));
            if (!retry.getAcceptedSignalId().equals("A") || !retry.getState().equals(done.getState())) {
                throw new AssertionError("Lost signal acknowledgement after closure");
            }

            // Replay an alternative event order from the same committed wait.
            if (approved) {
                var firing = TimerFired.newBuilder().setOperationId(timer.getOperationId()).setFiredAt(timer.getDeadlineMillis());
                var expired = process.send(StepRequest.newBuilder().setState(state).setNowMillis(timer.getDeadlineMillis())
                        .setTimerFired(firing)).getState();
                if (!expired.getResult().getStringValue().equals("escalated") || !expired.getReceives(0).getWithdrawn()
                        || !expired.getSignals(0).getConsumedBy().isEmpty()) {
                    throw new AssertionError("Expiry must release the receive without consuming the signal");
                }
                var late = process.send(StepRequest.newBuilder().setState(expired).setNowMillis(timer.getDeadlineMillis() + 1)
                        .setSignalMatched(match));
                if (!late.getEventRefused().equals("REJECTED_COMPLETION")) {
                    throw new AssertionError("Matched a signal after expiry");
                }
            }
        }
    }
}
