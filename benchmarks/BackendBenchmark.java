import com.relang.nodes.SuspendedResult;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Run each workload in a fresh process against the installed language. */
public final class BackendBenchmark {
    private static String bindings(String value) {
        return IntStream.range(0, 48).mapToObj(i -> "let x" + i + " = " + value + ";\n").collect(Collectors.joining());
    }

    private static String program(String name) {
        return switch (name) {
            case "recursive" -> """
                    fn sum(n: Int): Int {
                        if (n == 0) { await timer(0ms); now(); return 1; }
                        return n + sum(n - 1);
                    }
                    sum(48);
                    """;
            case "loop" -> """
                    var n = 0;
                    while (n < 5000) { n = n + 1; }
                    await timer(0ms);
                    now();
                    n;
                    """;
            case "range" -> """
                    var total = 0;
                    for i in 0..5000 { total = total + i; }
                    await timer(0ms);
                    now();
                    total;
                    """;
            case "handles" -> bindings("timer(1h)") + "await timer(0ms); now(); " +
                    IntStream.range(0, 48).mapToObj(i -> "x" + i + ".isResolved()").collect(Collectors.joining(" or ")) + ";";
            case "calls" -> "fn inc(x: Int): Int = x + 1; var n = 0; " + "n = inc(n); ".repeat(48) + "await timer(0ms); now(); n;";
            case "dispatch" -> "if (false) { await timer(0ms); }; ".repeat(96) + "await timer(0ms); now(); 42;";
            case "branches" -> "let n = 96; " + IntStream.range(0, 96)
                    .mapToObj(i -> "if (n == " + i + ") { await timer(0ms); }; ").collect(Collectors.joining())
                    + "await timer(0ms); now(); n;";
            case "locals" -> bindings("42") + "await timer(0ms); now(); x47;";
            default -> throw new IllegalArgumentException(name);
        };
    }

    public static void main(String[] args) throws Exception {
        var name = args[0];
        var samples = Integer.parseInt(args[1]);
        var warmup = Integer.parseInt(args[2]);
        var file = Path.of(args[3]);
        var source = Source.create("relang", program(name));
        try (var context = Context.newBuilder("relang").allowAllAccess(true).build()) {
            SuspendedResult paused = context.eval(source).asHostObject();
            var state = paused.state();
            var frames = state.framesInnermostFirst();
            var slots = frames.stream().mapToInt(frame -> frame.getLocals().size()).sum();
            Files.write(file, paused.toProtoBytes());
            for (int i = 0; i < warmup; i++) context.eval(source);
            System.err.println("BEGIN_THROUGHPUT");
            var rates = new double[5];
            for (int block = 0; block < rates.length; block++) {
                var start = System.nanoTime();
                for (int i = 0; i < samples; i++) context.eval(source);
                rates[block] = samples * 1e9 / (System.nanoTime() - start);
            }
            System.err.println("END_THROUGHPUT");
            Arrays.sort(rates);
            var elapsed = new long[samples];
            var bindings = context.getPolyglotBindings();
            for (int i = -warmup; i < samples; i++) {
                if (i == 0) System.err.println("BEGIN_RESTORE");
                long[] reached = {0};
                var begin = System.nanoTime();
                var restored = SuspendedResult.fromProtoBytes(Files.readAllBytes(file));
                if (!restored.state().getAwaitableTable().fireDue()) throw new AssertionError("Missing timer");
                // Stop timing at the first resumed guest operation, before the workload finishes.
                restored.state().getAwaitableTable().manage(() -> {
                    if (reached[0] == 0) reached[0] = System.nanoTime();
                    return 1000;
                });
                bindings.putMember("resumeState", restored);
                var result = context.eval(source);
                if (result.isHostObject() && result.asHostObject() instanceof SuspendedResult) {
                    throw new AssertionError("Unexpected second suspension");
                }
                if (reached[0] == 0) throw new AssertionError("Missing resumed clock read");
                if (i >= 0) elapsed[i] = reached[0] - begin;
            }
            Arrays.sort(elapsed);
            System.out.printf(java.util.Locale.ROOT, "%s,%d,%d,%d,%.1f,%.1f%n", name, frames.size(), slots,
                    Files.size(file), rates[rates.length / 2], elapsed[(int) Math.ceil(samples * .95) - 1] / 1000.0);
        }
    }
}
