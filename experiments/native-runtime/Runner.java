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
public final class Runner implements AutoCloseable {
    static final int ABI = 3;

    private final Arena arena;
    private final SymbolLookup library;
    private final MemorySegment thread;
    private final MethodHandle close, load, unload, step, stepResult, validate, lastError;
    private final String version;
    private final String semantics;
    final long libraryNanos;
    final long isolateNanos;
    private Benchmark benchmark;
    private long shortBufferRetries;

    long shortBufferRetries() {
        return shortBufferRetries;
    }

    private MethodHandle bind(String name, FunctionDescriptor descriptor) {
        return Linker.nativeLinker().downcallHandle(library.findOrThrow(name), descriptor);
    }

    // Every symbol, including isolate management, must come from this particular library.
    Runner(Path path) throws Throwable {
        if (Thread.currentThread().isVirtual()) throw new IllegalStateException("Use a platform thread");
        arena = Arena.ofConfined();
        try {
            var begin = System.nanoTime();
            library = SymbolLookup.libraryLookup(path.toAbsolutePath(), arena);
            libraryNanos = System.nanoTime() - begin;
            var create = bind("graal_create_isolate", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
            close = bind("graal_tear_down_isolate", FunctionDescriptor.of(JAVA_INT, ADDRESS));
            var abi = bind("relang_abi_version", FunctionDescriptor.of(JAVA_INT, ADDRESS));
            var slot = arena.allocate(ADDRESS);
            var isolate = arena.allocate(ADDRESS);
            begin = System.nanoTime();
            if ((int) create.invokeExact(NULL, isolate, slot) != 0) {
                throw new IllegalStateException("Isolate startup failed");
            }
            isolateNanos = System.nanoTime() - begin;
            thread = slot.get(ADDRESS, 0);
            try {
                int supported = (int) abi.invokeExact(thread);
                if (supported != ABI) throw new IllegalArgumentException("Unsupported runtime ABI " + supported);
                version = readVersion("relang_runtime_version");
                semantics = readVersion("relang_runtime_semantics");
                validate = bind("relang_validate", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS, JAVA_INT));
                load = bind("relang_load", FunctionDescriptor.of(JAVA_LONG, ADDRESS, ADDRESS, JAVA_INT));
                unload = bind("relang_unload", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG));
                step = bind("relang_step", FunctionDescriptor.of(JAVA_INT,
                        ADDRESS, JAVA_LONG, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
                stepResult = bind("relang_step_result", FunctionDescriptor.of(JAVA_INT,
                        ADDRESS, JAVA_LONG, ADDRESS, JAVA_INT));
                lastError = bind("relang_last_error", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));
            } catch (Throwable problem) {
                tearDown();
                throw problem;
            }
        } catch (Throwable problem) {
            arena.close();
            throw problem;
        }
    }

    private String readVersion(String symbol) throws Throwable {
        var query = bind(symbol, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT));
        int size = (int) query.invokeExact(thread, NULL, 0);
        if (size <= 0 || size > 4096) throw new IllegalArgumentException("Invalid runtime version length");
        var data = arena.allocate(size);
        if ((int) query.invokeExact(thread, data, size) != size) throw new IllegalStateException("Version changed");
        var label = new String(data.toArray(JAVA_BYTE), StandardCharsets.UTF_8);
        if (label.isBlank()) throw new IllegalArgumentException("Empty runtime version");
        return label;
    }

    String version() {
        return version;
    }

    String semantics() {
        return semantics;
    }

    void validate(long handle, byte[] state) throws Throwable {
        try (var buffer = Arena.ofConfined()) {
            var input = state.length == 0 ? NULL : buffer.allocateFrom(JAVA_BYTE, state);
            int code = (int) validate.invokeExact(thread, handle, input, state.length);
            if (code != 0) throw new Rejection(code, "Step state rejected (" + code + "): " + lastError());
        }
    }

    private void tearDown() throws Throwable {
        if ((int) close.invokeExact(thread) != 0) throw new IllegalStateException("Isolate shutdown failed");
    }

    @Override
    public void close() {
        if (!arena.scope().isAlive()) return;
        try {
            tearDown();
        } catch (Throwable problem) {
            throw new IllegalStateException("Closing runtime " + version, problem);
        }
        arena.close();
    }

    // Resolve these optional symbols only when running the benchmark adapters.
    private final class Benchmark {
        final MethodHandle integer = bind("relang_step_long", FunctionDescriptor.of(JAVA_INT,
                ADDRESS, JAVA_LONG, ADDRESS, JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS, JAVA_INT));
        final MethodHandle bytes = bind("relang_step_bytes", FunctionDescriptor.of(JAVA_INT,
                ADDRESS, JAVA_LONG, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
    }

    long load(String path) throws Throwable {
        return load(Files.readAllBytes(Path.of(path)));
    }

    long load(byte[] data) throws Throwable {
        try (var buffer = Arena.ofConfined()) {
            var handle = (long) load.invokeExact(thread, buffer.allocateFrom(JAVA_BYTE, data), data.length);
            if (handle <= 0) throw new Rejection((int) handle, "Module rejected by runtime " + version + ": " + lastError());
            return handle;
        }
    }

    void unload(long handle) throws Throwable {
        if ((int) unload.invokeExact(thread, handle) != 0) throw new IllegalStateException("Unknown handle");
    }

    /** The codes are listed with the C entry points in relang-native/README.md. */
    static final class Rejection extends IllegalArgumentException {
        final int code;

        Rejection(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    private String lastError() throws Throwable {
        try (var arena = Arena.ofConfined()) {
            int size = (int) lastError.invokeExact(thread, NULL, 0);
            var data = arena.allocate(Math.max(size, 1));
            if ((int) lastError.invokeExact(thread, data, size) != size) throw new IllegalStateException("Error changed");
            return new String(data.asSlice(0, size).toArray(JAVA_BYTE), StandardCharsets.UTF_8);
        }
    }

    // RLS3 StepRequest -> StepResponse. Read a larger response without evaluating a second time.
    byte[] step(long handle, byte[] request) throws Throwable {
        try (var arena = Arena.ofConfined()) {
            var in = arena.allocateFrom(JAVA_BYTE, request);
            // A retained reply can fill the request plus new command and frame metadata.
            int capacity = Math.max(Math.addExact(request.length, 4096), 8192);
            var out = arena.allocate(capacity);
            int n = (int) step.invokeExact(thread, handle, in, request.length, out, capacity);
            if (n <= 0) throw new Rejection(n, "Step rejected (" + n + "): " + lastError());
            if (n > capacity) {
                shortBufferRetries++;
                out = arena.allocate(n);
                if ((int) stepResult.invokeExact(thread, handle, out, n) != n) {
                    throw new IllegalStateException("Buffered step response changed");
                }
            }
            return out.asSlice(0, n).toArray(JAVA_BYTE);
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
        if (benchmark == null) benchmark = new Benchmark();
        try (var arena = Arena.ofConfined()) {
            var in = event == null ? NULL : arena.allocateFrom(JAVA_BYTE, event.snapshot());
            var op = event == null ? NULL : arena.allocateFrom(event.operationId());
            // The test programs keep at most one body. Include room for metadata.
            int len = (int) in.byteSize();
            int capacity = Math.max(65536, 1024 + Math.max(len, body == null ? 0 : body.length));
            var out = arena.allocate(capacity);
            int n;
            if (body == null) {
                n = (int) benchmark.integer.invokeExact(thread, handle, in, len, op, value, out, capacity);
            } else {
                var payload = body.length == 0 ? NULL : arena.allocateFrom(JAVA_BYTE, body);
                n = (int) benchmark.bytes.invokeExact(thread, handle, in, len, op, payload, body.length, out, capacity);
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
        try (var runner = new Runner(Path.of(System.mapLibraryName("relang")))) {
            session.run(runner);
        }
    }

    public static void main(String[] args) throws Throwable {
        withIsolate(Runner::run);
    }
}
