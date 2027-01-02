import com.google.protobuf.ByteString;
import com.relang.RuntimeIdentity;
import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepWire;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** Exercise the actual C ABI and compare each serialized transition with the core API. */
public class CheckEvents {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static StepResponse step(Runner runner, long handle, StepProgram program, StepRequest request)
            throws Throwable {
        var input = StepWire.request(request);
        var output = runner.step(handle, input);
        check(Arrays.equals(StepWire.step(program, input), output));
        var response = StepWire.response(output);
        var state = response.getState().toByteArray();
        runner.validate(handle, state);
        program.validate(state);
        check(Arrays.equals(response.getState().toByteArray(), state));
        return response;
    }

    private static StepRequest complete(StepState state, String id, LocalValue value) {
        return StepRequest.newBuilder().setState(state).setCompletion(
                Completion.newBuilder().setOperationId(id).setValue(value)).build();
    }

    private static void rejected(Runner runner, long handle, StepRequest request, int code) throws Throwable {
        try {
            runner.step(handle, StepWire.request(request));
            throw new AssertionError("Expected rejection");
        } catch (Runner.Rejection expected) {
            check(expected.code == code && !expected.getMessage().endsWith(": "));
        }
    }

    private static void rejectedState(Runner runner, long handle, byte[] state, int code) throws Throwable {
        var before = state.clone();
        try {
            runner.validate(handle, state);
            throw new AssertionError("Invalid state passed native validation");
        } catch (Runner.Rejection expected) {
            check(expected.code == code && !expected.getMessage().endsWith(": "));
            check(Arrays.equals(before, state));
        }
    }

    private static void exercise(Runner runner, Path directory) throws Throwable {
        check(runner.semantics().equals(RuntimeIdentity.VERSION));
        dispatchLimit(runner);
        var path = directory.resolve("events.rbc");
        var program = StepProgram.load(Files.readAllBytes(path));
        var foreign = Files.readAllBytes(path);
        var offset = java.nio.ByteBuffer.wrap(foreign).getShort() + 2 * Short.BYTES;
        foreign[offset] = (byte) (foreign[offset] == '0' ? '1' : '0');
        try {
            runner.load(foreign);
            throw new AssertionError("Loaded a module with a different compiler identity");
        } catch (Runner.Rejection expected) {
            check(expected.code == -1 && expected.getMessage().contains("IncompatibleCode: compiled build changed"));
        }
        var handle = runner.load(path.toString());
        var start = StepRequest.newBuilder().setStart("order-123").setNowMillis(1).build();
        var first = step(runner, handle, program, start);
        check(first.getCommandsCount() == 2);
        rejectedState(runner, handle, new byte[0], -2);
        rejectedState(runner, handle, new byte[]{1}, -2);
        var corrupt = first.getState().toBuilder();
        corrupt.getCheckpointBuilder().clearFrames();
        rejectedState(runner, handle, corrupt.build().toByteArray(), -2);
        var a = first.getCommands(0);
        var b = first.getCommands(1);
        check(a.getAction().equals("fetch") && a.getArgument().getStringValue().equals("/items"));
        check(b.getAction().equals("fetch") && b.getArgument().getStringValue().equals("/prices"));

        var prices = LocalValue.newBuilder().setBytesValue(ByteString.copyFrom(new byte[1024 * 1024])).build();
        var early = step(runner, handle, program, complete(first.getState(), b.getOperationId(), prices));
        check(early.getCommandsCount() == 0);
        check(early.getState().getCheckpoint().getAwaitedHandleId().equals(a.getOperationId()));
        var duplicate = step(runner, handle, program, complete(early.getState(), b.getOperationId(), prices));
        check(early.getState().equals(duplicate.getState()) && duplicate.getCommandsCount() == 0
                && duplicate.getSettledActionsCount() == 0);
        var items = LocalValue.newBuilder().setStringValue("items").build();
        var conflict = StepWire.request(complete(early.getState(), b.getOperationId(), items));
        var refused = StepWire.response(runner.step(handle, conflict));
        check(refused.getEventRefused().equals("REJECTED_COMPLETION") && !refused.hasState());
        rejected(runner, handle, StepRequest.getDefaultInstance(), -2);

        runner.unload(handle);
        // Resume from Java-produced state after eviction. The 1 MiB result makes the output grow
        // beyond the initial FFM buffer when the store command also carries the payload.
        var javaState = program.step(complete(first.getState(), b.getOperationId(), prices)).getState();
        var next = complete(javaState, a.getOperationId(), items);
        rejected(runner, handle, next, -1);
        rejectedState(runner, handle, javaState.toByteArray(), -1);
        var wrong = runner.load(directory.resolve("quote.rbc").toString());
        rejected(runner, wrong, next, -3);
        rejectedState(runner, wrong, javaState.toByteArray(), -3);
        runner.unload(wrong);
        handle = runner.load(path.toString());
        var store = step(runner, handle, program, next);
        check(store.getCommandsCount() == 1 && store.getCommands(0).getAction().equals("store"));
        var args = store.getCommands(0).getArgument().getProductValue();
        check(args.getComponents(0).equals(items) && args.getComponents(1).equals(prices));

        var failure = com.relang.nodes.StateValueCodec.toProto(com.relang.nodes.ReLangFailure.dispatch(
                store.getState().getExecutionId(), store.getCommands(0).getOperationId(), 0, "store", "store failed"));
        var done = step(runner, handle, program, complete(store.getState(), store.getCommands(0).getOperationId(), failure));
        check(done.getState().getResult().equals(failure) && done.getCommandsCount() == 0);
        rejectedState(runner, handle, done.getState().toBuilder()
                .setResult(LocalValue.getDefaultInstance()).build().toByteArray(), -2);
        runner.unload(handle);
    }

    private static void dispatchLimit(Runner runner) throws Throwable {
        var bytes = StepProgram.compile("""
                let jobs = [1, 2].map { dispatch("echo", it) }.concurrency(1)
                await jobs
                """);
        var program = StepProgram.load(bytes);
        var handle = runner.load(bytes);
        var first = step(runner, handle, program, StepRequest.newBuilder().setStart("limited").build());
        check(first.getCommandsCount() == 1 && first.getState().getOperations(1).getQueued());
        var invalid = first.getState().toBuilder();
        invalid.getOperationsBuilder(1).clearQueued();
        rejectedState(runner, handle, invalid.build().toByteArray(), -2);
        runner.unload(handle);
        handle = runner.load(bytes);
        var a = first.getCommands(0);
        var second = step(runner, handle, program, complete(first.getState(), a.getOperationId(), a.getArgument()));
        check(second.getCommandsCount() == 1 && !second.getState().getOperations(1).getQueued());
        var b = second.getCommands(0);
        check(b.equals(first.getState().getOperations(1).getCommand()));
        var done = step(runner, handle, program, complete(second.getState(), b.getOperationId(), b.getArgument()));
        check(done.getState().getResult().getListValue().getElementsList()
                .equals(java.util.List.of(a.getArgument(), b.getArgument())));
        runner.unload(handle);
    }

    public static void main(String[] args) throws Throwable {
        Runner.withIsolate(runner -> exercise(runner, Path.of(args[0])));
        System.out.println("Java and native event transitions matched byte for byte.");
    }
}
