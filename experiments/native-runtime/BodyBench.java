import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;

import static java.lang.foreign.MemorySegment.NULL;
import static java.lang.foreign.ValueLayout.*;

public final class BodyBench {
    private static final int[] SIZES = {0, 1024, 10240, 102400, 1048576};
    private static final int[] REPEATS = {5000, 5000, 3000, 1000, 300};
    private final Runner runner;
    private final int run;
    private final long retain;
    private final long consume;
    private final ArrayList<Row> rows = new ArrayList<>(75000);
    private record Row(int bytes, int cycle, String name, int before, int after, long ns) {}

    private BodyBench(Runner runner, int run) throws Throwable {
        this.runner = runner;
        this.run = run;
        retain = runner.load("retain.rbc");
        consume = runner.load("consume.rbc");
    }

    private static byte[] payload(int size) {
        var bytes = new byte[size];
        int seed = 1234567;
        for (int i = 0; i < size; i++) {
            seed = 1664525 * seed + 1013904223;
            bytes[i] = (byte) (seed >>> 24);
        }
        return bytes;
    }

    private Runner.Waiting next(long module, Runner.Waiting previous, String name, int size,
                                int cycle, byte[] reply, boolean kept) throws Throwable {
        var start = System.nanoTime();
        var result = runner.step(module, previous, 1L, reply);
        var ns = System.nanoTime() - start;
        if (!(result instanceof Runner.Waiting next) || previous.operationId().equals(next.operationId())) {
            throw new AssertionError(result);
        }
        int bytes = next.snapshot().length;
        int overhead = bytes - (kept ? size : 0);
        if (overhead <= 0 || overhead > 512) throw new AssertionError(bytes);
        if (cycle >= 0) rows.add(new Row(size, cycle, name, previous.snapshot().length, bytes, ns));
        return next;
    }

    private void finish(long module, Runner.Waiting previous, int size) throws Throwable {
        if (!new Runner.Done(size).equals(runner.step(module, previous, 1L))) throw new AssertionError();
    }

    private void checkBody(byte[] body, Runner.Waiting checkpoint) {
        var state = checkpoint.snapshot();
        int max = state.length - body.length;
        for (int i = 0; i <= max; i++) {
            if (Arrays.equals(state, i, i + body.length, body, 0, body.length)) return;
        }
        throw new AssertionError("Raw body missing from checkpoint");
    }

    private void keep(byte[] body, int cycle) throws Throwable {
        int n = body.length;
        var start = (Runner.Waiting) runner.step(retain, null, 0);
        var a = next(retain, start, "receive", n, cycle, body, true);
        var b = next(retain, a, "carry", n, cycle, null, true);
        var c = next(retain, b, "release", n, cycle, null, false);
        var d = next(retain, c, "after", n, cycle, null, false);
        finish(retain, d, n);
        if (cycle == -1) {
            checkBody(body, a);
            checkBody(body, b);
        }
    }

    private void use(byte[] body, int cycle) throws Throwable {
        var start = (Runner.Waiting) runner.step(consume, null, 0);
        var small = next(consume, start, "consume", body.length, cycle, body, false);
        finish(consume, small, body.length);
    }

    private void cases(int size, int warmup, int count) throws Throwable {
        var body = payload(size);
        for (int i = -warmup; i < count; i++) {
            if ((run + i) % 2 != 0) { keep(body, i); use(body, i); }
            else { use(body, i); keep(body, i); }
        }
    }

    private void measure() throws Throwable {
        cases(1024, 5000, 0);
        for (int j = 0; j < SIZES.length; j++) {
            int i = (j + run - 1) % SIZES.length;
            cases(SIZES[i], REPEATS[i] / 10, REPEATS[i]);
        }
        runner.unload(retain);
        runner.unload(consume);
        for (var r : rows) {
            System.out.println(run+",java,"+r.bytes+","+r.cycle+","+r.name+","+r.before+","+r.after+","+r.ns+",0,0,0,0,0,0");
        }
    }

    public static void main(String[] args) throws Throwable {
        var lib = SymbolLookup.libraryLookup(Path.of(System.mapLibraryName("relang")).toAbsolutePath(), Arena.global());
        var linker = Linker.nativeLinker();
        var create = linker.downcallHandle(lib.findOrThrow("graal_create_isolate"),
                FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        var close = linker.downcallHandle(lib.findOrThrow("graal_tear_down_isolate"),
                FunctionDescriptor.of(JAVA_INT, ADDRESS));
        try (var arena = Arena.ofConfined()) {
            var isolate = arena.allocate(ADDRESS);
            var slot = arena.allocate(ADDRESS);
            if ((int) create.invokeExact(NULL, isolate, slot) != 0) throw new IllegalStateException();
            var thread = slot.get(ADDRESS, 0);
            try {
                new BodyBench(new Runner(thread), Integer.parseInt(args[0])).measure();
            } finally {
                if ((int) close.invokeExact(thread) != 0) throw new IllegalStateException();
            }
        }
    }
}
