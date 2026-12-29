import com.google.protobuf.ByteString;
import com.relang.proto.StepProtos.StepState;
import java.util.Random;

public class CheckBody {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void verify(Runner.Waiting wait, byte[] body, int expectedSize) throws Exception {
        var saved = StepState.parseFrom(wait.snapshot());
        var state = saved.getCheckpoint();
        var ordinal = saved.getOperationsCount() - 1;
        var command = saved.getOperations(ordinal).getCommand();
        check(command.getAction().equals(ordinal == 0 ? "body" : "advance"));
        check(command.getArgument().hasLongValue() && command.getArgument().getLongValue() == ordinal);
        check(command.getOperationId().equals(wait.operationId()));
        check(state.getAwaitedHandleId().equals(wait.operationId()));
        check(state.getAwaitablesCount() == 1);
        var pending = state.getAwaitablesOrThrow(wait.operationId());
        check(pending.getStatus().equals("PENDING") && !pending.hasResult());
        int payloads = 0;
        int lengths = 0;
        for (var frame : state.getFramesList()) {
            for (var value : frame.getLocalsMap().values()) {
                if (value.hasBytesValue()) {
                    check(body != null && value.getBytesValue().equals(ByteString.copyFrom(body)));
                    payloads++;
                }
                if (value.hasLongValue()) {
                    check(value.getLongValue() == expectedSize);
                    lengths++;
                }
            }
        }
        check(payloads == (body == null ? 0 : 1));
        check(lengths == (expectedSize < 0 ? 0 : 1));
    }

    private static void exercise(Runner runner, String path, boolean retain) throws Throwable {
        var module = runner.load(path);
        for (int size : new int[]{0, 1024, 10240, 102400, 1048576}) {
            var body = new byte[size];
            new Random(332118L).nextBytes(body);
            var first = (Runner.Waiting) runner.step(module, null, 0);
            verify(first, null, -1);
            var current = (Runner.Waiting) runner.step(module, first, 0, body);
            if (retain) {
                verify(current, body, -1);
                var otherModule = runner.load(path);
                runner.unload(module);
                module = otherModule;
                current = (Runner.Waiting) runner.step(module, current, 1);
                verify(current, body, -1);
                current = (Runner.Waiting) runner.step(module, current, 1);
                verify(current, null, size);
                current = (Runner.Waiting) runner.step(module, current, 1);
            }
            verify(current, null, size);
            check(new Runner.Done(size).equals(runner.step(module, current, 1)));
        }
        runner.unload(module);
    }

    public static void main(String[] args) throws Throwable {
        Runner.withIsolate(runner -> {
            exercise(runner, args[0] + "/retain.rbc", true);
            exercise(runner, args[0] + "/consume.rbc", false);
        });
        System.out.println("Both programs and all five sizes passed full Protobuf content checks.");
    }
}
