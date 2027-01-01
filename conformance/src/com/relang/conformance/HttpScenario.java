package com.relang.conformance;

import com.relang.nodes.HttpBinding;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;

import java.nio.file.Path;
import java.util.List;

/** Restart for the provider reply and again for a duplicate against the recorded result. */
public final class HttpScenario {
    public static final String ENTRY = "fetch.load";
    public static final String SOURCE = "../examples/bindings/fetch.relang";

    private HttpScenario() {}

    public static void check(List<String> launcher, Path work) throws Exception {
        var process = StepProcess.create(launcher, work);
        for (var path : List.of("ok", "missing", "invalid")) {
            var url = "https://example.test/" + path;
            var first = process.send(StepRequest.newBuilder().setStart(path)
                    .setNowMillis(100).addArguments(StateValueCodec.toProto(url)));
            var intent = first.getCommands(0);
            if (first.getCommandsCount() != 1 || !intent.getAction().equals("http.get")
                    || !intent.getBindingVersion().equals(HttpBinding.VERSION) || intent.getMaxAttempts() != 1
                    || intent.getDeadlineMillis() != 60100 || !StateValueCodec.toProto(url).equals(intent.getArgument())) {
                throw new AssertionError("Unexpected GET intent");
            }
            var id = intent.getOperationId();
            var value = StateValueCodec.toProto(HttpBinding.fixture(path, id, 200, url));
            var event = StepRequest.newBuilder().setState(first.getState()).setNowMillis(200)
                    .setCompletion(Completion.newBuilder().setOperationId(id).setValue(value));
            var done = process.send(event);
            var replay = process.send(event.setState(done.getState()));
            if (done.getCommandsCount() != 0 || !done.getState().getResult().equals(value)
                    || !replay.getState().equals(done.getState()) || replay.getCommandsCount() != 0) {
                throw new AssertionError("Unexpected GET outcome for " + path);
            }
        }
    }
}
