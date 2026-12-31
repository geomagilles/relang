package com.relang.conformance;

import com.relang.bytecode.StepWire;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.PaymentBinding;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Exercise the published linked entry with a fresh process for every input. */
public final class PaymentScenario {
    public static final String ENTRY = "checkout.process";
    public static final String SOURCE = "../examples/bindings/checkout.relang";

    private PaymentScenario() {}

    public static void check(List<String> launcher, Path work) throws Exception {
        var input = work.resolve("request.pb");
        var output = work.resolve("response.pb");
        var errors = work.resolve("stderr.txt");
        var command = new ArrayList<>(launcher);
        command.addAll(List.of("--step", input.toString()));
        var builder = new ProcessBuilder(command).redirectOutput(output.toFile()).redirectError(errors.toFile());
        var argument = ModuleLaunch.arguments("[{\"$type\":\"payments.Order\",\"id\":\"o1\",\"total\":5}]").getFirst();
        var first = send(builder, input, output, errors, StepRequest.newBuilder().setStart("checkout")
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
            var done = send(builder, input, output, errors, StepRequest.newBuilder().setState(first.getState())
                    .setNowMillis(200).setCompletion(Completion.newBuilder()
                            .setOperationId(intent.getOperationId()).setValue(value)));
            if (done.getCommandsCount() != 0 || !done.getState().getResult().equals(value)) {
                throw new AssertionError("Unexpected payment outcome");
            }
        }
    }

    private static StepResponse send(ProcessBuilder builder, Path input, Path output, Path errors,
                                     StepRequest.Builder request) throws Exception {
        Files.write(input, StepWire.request(request.build()));
        var process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Payment process timed out");
        }
        if (process.exitValue() != 0) throw new AssertionError(Files.readString(errors));
        return StepWire.response(Files.readAllBytes(output));
    }
}
