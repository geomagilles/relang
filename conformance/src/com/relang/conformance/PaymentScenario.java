package com.relang.conformance;

import com.relang.module.ModuleLaunch;
import com.relang.nodes.PaymentBinding;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Exercise the published linked entry with a fresh process for every input. */
public final class PaymentScenario {
    public static final String ENTRY = "checkout.process";
    public static final String SOURCE = "../examples/bindings/checkout.relang";

    private PaymentScenario() {}

    public static void check(List<String> launcher, Path work) throws Exception {
        var process = StepProcess.create(launcher, work);
        var argument = ModuleLaunch.arguments("[{\"$type\":\"payments.Order\",\"id\":\"o1\",\"total\":5}]").getFirst();
        var first = process.send(StepRequest.newBuilder().setStart("checkout")
                .setNowMillis(100).addArguments(StateValueCodec.toProto(argument)));
        var intent = first.getCommands(0);
        if (first.getCommandsCount() != 1 || !intent.getAction().equals("payments.charge")
                || !intent.getBindingVersion().equals(PaymentBinding.VERSION) || intent.getMaxAttempts() != 1
                || intent.getDeadlineMillis() != 60100 || !StateValueCodec.toProto(argument).equals(intent.getArgument())) {
            throw new AssertionError("Unexpected payment intent");
        }
        // Independent outcomes from the same committed wait.
        for (var reply : List.of(new ReLangRecord("payments.Receipt", Map.of("id", "r1")),
                new ReLangRecord("payments.Declined", Map.of("reason", "refused")),
                PaymentBinding.failure("checkout", intent.getOperationId(), 200, intent.getAction(), "offline"))) {
            var value = StateValueCodec.toProto(reply);
            var done = process.send(StepRequest.newBuilder().setState(first.getState())
                    .setNowMillis(200).setCompletion(Completion.newBuilder()
                            .setOperationId(intent.getOperationId()).setValue(value)));
            if (done.getCommandsCount() != 0 || !done.getState().getResult().equals(value)) {
                throw new AssertionError("Unexpected payment outcome");
            }
        }
    }
}
