import com.google.protobuf.ByteString;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;
import java.util.Random;

import static java.lang.foreign.MemorySegment.NULL;
import static java.lang.foreign.ValueLayout.*;

public class CheckBody {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void verify(Runner.Waiting wait, byte[] body, int expectedSize) throws Exception {
        var state = ResumableStateProto.parseFrom(wait.snapshot());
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
        var library = SymbolLookup.libraryLookup(Path.of(System.mapLibraryName("relang")).toAbsolutePath(), Arena.global());
        var linker = Linker.nativeLinker();
        var create = linker.downcallHandle(library.findOrThrow("graal_create_isolate"),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        var close = linker.downcallHandle(library.findOrThrow("graal_tear_down_isolate"),
                FunctionDescriptor.of(JAVA_INT, ADDRESS));
        try (var arena = Arena.ofConfined()) {
            var isolate = arena.allocate(ADDRESS);
            var slot = arena.allocate(ADDRESS);
            check((int) create.invokeExact(NULL, isolate, slot) == 0);
            var thread = slot.get(ADDRESS, 0);
            try {
                var runner = new Runner(thread);
                exercise(runner, args[0] + "/retain.rbc", true);
                exercise(runner, args[0] + "/consume.rbc", false);
            } finally {
                check((int) close.invokeExact(thread) == 0);
            }
        }
        System.out.println("Both programs and all five sizes passed full Protobuf content checks.");
    }
}
