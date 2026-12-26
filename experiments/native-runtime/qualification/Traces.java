import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProgram;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;

/** Generate checked wire transcripts once on the JVM. Each response supplies the next state. */
public final class Traces {
    private static void write(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void trace(String name, int size) throws IOException {
        var module = Files.readAllBytes(Path.of("old", name + ".rbc"));
        var program = StepProgram.load(module);
        var loop = name.equals("loop");
        var events = loop ? 1000 : 3;
        var ids = new HashSet<String>();
        var request = StepRequest.newBuilder().setStart("bench").build();
        var key = name + "-" + size;
        try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(Path.of(key))))) {
            write(out, module);
            out.writeInt(events + 1);
            for (int i = 0; i <= events; i++) {
                var response = program.step(request);
                var state = response.getState();
                var handles = state.getCheckpoint().getAwaitablesCount();
                var bytes = state.getSerializedSize();
                check(state.getModuleId().equals(program.id()) && state.getExecutionId().equals("bench"));
                write(out, request.toByteArray());
                write(out, response.toByteArray());
                System.out.printf("%s,%d,%d,%d,%d,%d%n", key, i, module.length,
                        request.getState().getSerializedSize(), bytes, handles);
                if (i == events) {
                    check(response.getCommandsCount() == 0 && handles == 0);
                    check(state.getResult().hasLongValue() && state.getResult().getLongValue() == (loop ? events : size));
                    break;
                }
                check(response.getCommandsCount() == 1 && handles == 1);
                var command = response.getCommands(0);
                var id = command.getOperationId();
                check(ids.add(id) && state.getCheckpoint().containsAwaitables(id));
                check(state.getCheckpoint().getAwaitedHandleId().equals(id));
                var action = loop ? (i % 2 == 0 ? "left" : "right") : (i == 0 ? "http" : "wait");
                check(command.getAction().equals(action) && command.getArgument().hasLongValue()
                        && command.getArgument().getLongValue() == i);
                int kept = name.equals("retain") && i > 0 ? size : 0;
                check(bytes > kept && bytes < kept + 1024);
                var value = LocalValue.newBuilder();
                if (!loop && i == 0) value.setBytesValue(ByteString.copyFrom(new byte[size]));
                else value.setLongValue(1);
                request = StepRequest.newBuilder().setState(state).setNowMillis(i + 1)
                        .setCompletion(Completion.newBuilder().setOperationId(id).setValue(value)).build();
            }
        }
    }

    public static void main(String[] args) throws IOException {
        System.out.println("trace,event,module_bytes,state_in,state_out,handles");
        trace("loop", 0);
        for (int size : new int[]{0, 1024, 10240, 102400, 1048576}) {
            for (var name : List.of("retain", "consume")) trace(name, size);
        }
    }
}
