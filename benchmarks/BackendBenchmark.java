import com.relang.nodes.SuspendedResult;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Compiles against the distribution under test, including the unmodified Phase 4 distribution. */
public final class BackendBenchmark {
    private static String bindings(String value) {
        return IntStream.range(0, 48).mapToObj(i -> "let x" + i + " = " + value + ";\n").collect(Collectors.joining());
    }

    private static String program(String name) {
        return switch (name) {
            case "recursive" -> """
                    fn sum(n: Int): Int {
                        if (n == 0) { checkpoint; now(); return 1; }
                        return n + sum(n - 1);
                    }
                    sum(48);
                    """;
            case "loop" -> """
                    let n = 0;
                    while (n < 5000) { n = n + 1; }
                    checkpoint;
                    now();
                    n;
                    """;
            case "range" -> """
                    let total = 0;
                    for i in 0..5000 { total = total + i; }
                    checkpoint;
                    now();
                    total;
                    """;
            case "handles" -> bindings("pending()") + "checkpoint; now(); " +
                    IntStream.range(0, 48).mapToObj(i -> "x" + i + ".isResolved()").collect(Collectors.joining(" or ")) + ";";
            case "calls" -> "fn inc(x: Int): Int = x + 1; let n = 0; " + "n = inc(n); ".repeat(48) + "checkpoint; now(); n;";
            case "dispatch" -> "if (false) { checkpoint; } ".repeat(96) + "checkpoint; now(); 42;";
            case "branches" -> "let n = 96; " + IntStream.range(0, 96)
                    .mapToObj(i -> "if (n == " + i + ") { checkpoint; } ").collect(Collectors.joining())
                    + "checkpoint; now(); n;";
            case "locals" -> bindings("42") + "checkpoint; now(); x47;";
            default -> throw new IllegalArgumentException(name);
        };
    }

    public static void main(String[] args) throws Exception {
        var backend = args[0];
        var name = args[1];
        var samples = Integer.parseInt(args[2]);
        var file = Path.of(args[3]);
        var source = Source.create("relang", program(name));
        try (var context = Context.newBuilder("relang").allowAllAccess(true)
                .option("engine.WarnInterpreterOnly", "false").option("relang.Backend", backend).build()) {
            SuspendedResult paused = context.eval(source).asHostObject();
            var state = paused.state();
            var frames = state.framesInnermostFirst();
            var slots = frames.stream().mapToInt(frame -> frame.getLocals().size()).sum();
            Files.write(file, paused.toProtoBytes());
            // Time executions to checkpoint separately from storage, context creation and compilation.
            for (int i = 0; i < 80; i++) context.eval(source);
            var start = System.nanoTime();
            for (int i = 0; i < samples; i++) context.eval(source);
            double rate = samples * 1e9 / (System.nanoTime() - start);
            var elapsed = new long[samples];
            var bindings = context.getPolyglotBindings();
            for (int i = -40; i < samples; i++) {
                long[] reached = {0};
                var begin = System.nanoTime();
                var restored = SuspendedResult.fromProtoBytes(Files.readAllBytes(file));
                // now() is the first guest operation after every checkpoint. Its clock
                // records entry before the automatic observation barrier performs any I/O.
                restored.state().getAwaitableTable().manage(() -> {
                    if (reached[0] == 0) reached[0] = System.nanoTime();
                    return 1000;
                });
                bindings.putMember("resumeState", restored);
                SuspendedResult observed = context.eval(source).asHostObject();
                if (reached[0] == 0 || !observed.state().automatic()) throw new AssertionError("Missing resumed clock read");
                if (i >= 0) elapsed[i] = reached[0] - begin;
            }
            Arrays.sort(elapsed);
            System.out.printf(java.util.Locale.ROOT, "%s,%s,%d,%d,%d,%.1f,%.1f%n", backend, name, frames.size(), slots,
                    Files.size(file), rate, elapsed[(int) Math.ceil(samples * .95) - 1] / 1000.0);
        }
    }
}
