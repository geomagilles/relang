import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.lang.foreign.MemorySegment.NULL;
import static java.lang.foreign.ValueLayout.*;

// Java 25 with no ReLang dependencies. Each isolate runs on a single platform thread.
public final class Runner {
    private static final SymbolLookup LIB = SymbolLookup.libraryLookup(
            Path.of(System.mapLibraryName("relang")).toAbsolutePath(), Arena.global());
    private static MethodHandle bind(String name, FunctionDescriptor descriptor) {
        return Linker.nativeLinker().downcallHandle(LIB.findOrThrow(name), descriptor);
    }
    private static final MethodHandle CREATE = bind("graal_create_isolate",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle CLOSE = bind("graal_tear_down_isolate",
            FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle LOAD = bind("relang_load",
            FunctionDescriptor.of(JAVA_LONG, ADDRESS, ADDRESS, JAVA_INT));
    private static final MethodHandle UNLOAD = bind("relang_unload",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG));
    private static final MethodHandle STEP_EVENT = bind("relang_step",
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));

    // Resolve these optional symbols only when running the benchmark adapters.
    private static class Benchmark {
        static final MethodHandle STEP = bind("relang_step_long", FunctionDescriptor.of(JAVA_INT,
                ADDRESS, JAVA_LONG, ADDRESS, JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS, JAVA_INT));
        static final MethodHandle STEP_BYTES = bind("relang_step_bytes", FunctionDescriptor.of(JAVA_INT,
                ADDRESS, JAVA_LONG, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
    }

    private final MemorySegment thread;

    Runner(MemorySegment thread) {
        this.thread = thread;
    }

    long load(String path) throws Throwable {
        try (var arena = Arena.ofConfined()) {
            var data = Files.readAllBytes(Path.of(path));
            var handle = (long) LOAD.invokeExact(thread, arena.allocateFrom(JAVA_BYTE, data), data.length);
            if (handle <= 0) throw new IllegalArgumentException("Invalid module " + path);
            System.err.printf("Loaded %s (%d bytes) as handle %d%n", path, data.length, handle);
            return handle;
        }
    }

    void unload(long handle) throws Throwable {
        if ((int) UNLOAD.invokeExact(thread, handle) != 0) throw new IllegalStateException("Unknown handle");
    }

    // Opaque Protobuf StepRequest -> StepResponse. Retrying an identical input is side-effect free.
    byte[] step(long handle, byte[] request) throws Throwable {
        try (var arena = Arena.ofConfined()) {
            var in = arena.allocateFrom(JAVA_BYTE, request);
            int capacity = Math.max(request.length, 4096);
            while (true) {
                var out = arena.allocate(capacity);
                int n = (int) STEP_EVENT.invokeExact(thread, handle, in, request.length, out, capacity);
                if (n <= 0) throw new IllegalArgumentException("Step rejected (" + n + ")");
                if (n <= capacity) return out.asSlice(0, n).toArray(JAVA_BYTE);
                capacity = n;
            }
        }
    }

    sealed interface Transition permits Waiting, Done, Rejected {}
    record Waiting(String operationId, byte[] snapshot) implements Transition {}
    record Done(long value) implements Transition {}
    record Rejected(int code) implements Transition {}

    Transition step(long handle, Waiting event, long value) throws Throwable {
        return step(handle, event, value, null);
    }

    Transition step(long handle, Waiting event, long value, byte[] body) throws Throwable {
        try (var arena = Arena.ofConfined()) {
            var in = event == null ? NULL : arena.allocateFrom(JAVA_BYTE, event.snapshot());
            var op = event == null ? NULL : arena.allocateFrom(event.operationId());
            // The test programs keep at most one body. Include room for metadata.
            int len = (int) in.byteSize();
            int capacity = Math.max(65536, 1024 + Math.max(len, body == null ? 0 : body.length));
            var out = arena.allocate(capacity);
            int n;
            if (body == null) {
                n = (int) Benchmark.STEP.invokeExact(thread, handle, in, len, op, value, out, capacity);
            } else {
                var payload = body.length == 0 ? NULL : arena.allocateFrom(JAVA_BYTE, body);
                n = (int) Benchmark.STEP_BYTES.invokeExact(thread, handle, in, len, op, payload, body.length, out, capacity);
            }
            if (n <= 0) return new Rejected(n);
            var data = out.asSlice(0, n).asByteBuffer();
            return switch (data.get()) {
                case 0 -> new Done(data.getLong());
                case 1 -> {
                    var uuid = new byte[36];
                    data.get(uuid);
                    var snapshot = new byte[data.remaining()];
                    data.get(snapshot);
                    yield new Waiting(new String(uuid, StandardCharsets.US_ASCII), snapshot);
                }
                default -> throw new IllegalArgumentException("Unexpected tag");
            };
        }
    }

    private static void expect(Transition result, Transition expected) {
        if (!result.equals(expected)) throw new AssertionError("Unexpected transition " + result);
        System.out.println(result);
    }

    private void run() throws Throwable {
        var v1 = load("quote.rbc");
        var first = (Waiting) step(v1, null, 0L);
        System.out.println("v1 suspended at " + first.operationId());

        // Deploy v2 without disturbing v1. The layouts match, but the code differs.
        var v2 = load("quote-v2.rbc");
        var second = (Waiting) step(v2, null, 0L);
        expect(step(v2, first, 4L), new Rejected(-2));
        var b = (Waiting) step(v2, second, 4L);
        expect(step(v2, b, 2L), new Done(18));
        unload(v2);
        unload(v1);

        // A persisted module ID can locate the immutable bytes again after eviction.
        var restored = load("quote.rbc");
        var a = (Waiting) step(restored, first, 4L);
        expect(step(restored, a, 2L), new Done(14));
        unload(restored);
    }

    interface Session {
        void run(Runner runner) throws Throwable;
    }

    static void withIsolate(Session session) throws Throwable {
        try (var arena = Arena.ofConfined()) {
            var isolate = arena.allocate(ADDRESS);
            var slot = arena.allocate(ADDRESS);
            if ((int) CREATE.invokeExact(NULL, isolate, slot) != 0) throw new IllegalStateException("Isolate startup failed");
            var thread = slot.get(ADDRESS, 0);
            try {
                System.out.println("PID " + ProcessHandle.current().pid() + ", isolate " + isolate.get(ADDRESS, 0));
                session.run(new Runner(thread));
            } finally {
                if ((int) CLOSE.invokeExact(thread) != 0) throw new IllegalStateException("Isolate shutdown failed");
            }
        }
    }

    public static void main(String[] args) throws Throwable {
        withIsolate(Runner::run);
    }
}
