import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

public final class Measure {
    private record Call(byte[] request, byte[] response) {
        long time(Runner runner, long handle) throws Throwable {
            var start = System.nanoTime();
            var actual = runner.step(handle, request);
            var elapsed = System.nanoTime() - start;
            if (runner.shortBufferRetries() != 0) {
                throw new AssertionError("Step retried for " + request.length + " -> " + response.length + " bytes");
            }
            if (!Arrays.equals(actual, response)) throw new AssertionError("Unexpected response");
            return elapsed;
        }
    }

    private static byte[] read(DataInputStream in) throws IOException {
        var bytes = new byte[in.readInt()];
        in.readFully(bytes);
        return bytes;
    }

    private static void measure(Runner runner, String key, boolean first) throws Throwable {
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(Path.of(key))))) {
            var module = read(in);
            var calls = new Call[in.readInt()];
            for (int i = 0; i < calls.length; i++) calls[i] = new Call(read(in), read(in));
            var start = System.nanoTime();
            var handle = runner.load(module);
            var load = System.nanoTime() - start;
            if (first) {
                System.out.println("load,0,0," + load);
                System.out.println("execute,0,0," + calls[0].time(runner, handle));
                for (int i = 0; i < 40; i++) {
                    start = System.nanoTime();
                    var copy = runner.load(module);
                    var elapsed = System.nanoTime() - start;
                    runner.unload(copy);
                    System.out.println("reload," + i + ",0," + elapsed);
                }
            }
            var warmup = first ? 1 : 10;
            var samples = first ? 1 : 40;
            var rows = new StringBuilder();
            for (int cycle = -warmup; cycle < samples; cycle++) {
                for (int i = 0; i < calls.length; i++) {
                    var elapsed = calls[i].time(runner, handle);
                    if (cycle >= 0) rows.append(key).append(',').append(cycle).append(',')
                            .append(i).append(',').append(elapsed).append('\n');
                }
            }
            System.out.print(rows);
            runner.unload(handle);
        }
    }

    public static void main(String[] args) throws Throwable {
        try (var runner = new Runner(Path.of("patch", System.mapLibraryName("relang")))) {
            System.out.println("library,0,0," + runner.libraryNanos);
            System.out.println("isolate,0,0," + runner.isolateNanos);
            for (int i = 0; i < args.length; i++) measure(runner, args[i], i == 0);
        }
    }
}
