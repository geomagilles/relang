package com.relang.bytecode;

import com.oracle.truffle.api.source.Source;
import com.relang.bytecode.BytecodePlan.Await;
import com.relang.bytecode.BytecodePlan.Function;
import com.relang.bytecode.BytecodePlan.Site;
import com.relang.nodes.ReLangTimestamp;
import com.relang.nodes.ResumableState;
import com.relang.parser.ReLangTypeChecker;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Isolated compiler experiments. Never load these synthetic checkpoints into the interpreter. */
public final class BytecodeExperiment {
    private static final String CALLS = "fn inc(x: Int): Int = x + 1; var n = 0; " +
            "n = inc(n); ".repeat(48) + "await timer(0ms); n;";
    private static final String LOCALS = IntStream.range(0, 48)
            .mapToObj(i -> "let x" + i + " = " + i + ";\n").collect(Collectors.joining()) + "await timer(0ms); x47;";

    // Only x47 can be read after the single checkpoint in this straight-line fixture.
    // The production compiler retains lexical bindings for debugger inspection.
    private static BytecodePlan pruneFixture(BytecodePlan original) {
        var entry = original.functions().getFirst();
        var body = entry.body().stream().map(op -> {
            if (!(op instanceof Await await)) return op;
            var site = await.site();
            var kept = site.saved().stream().filter(slot -> "x47".equals(slot.name())).toList();
            return new Await(await.target(), await.handle(), new Site(site.id(), site.location(), kept), await.location());
        }).toList();
        return new BytecodePlan(List.of(new Function(entry.name(), entry.parameterCount(), entry.slots(), body, entry.section())));
    }

    public static void main(String[] args) throws Exception {
        var mode = args[0];
        int samples = Integer.parseInt(args[1]);
        if (mode.equals("dispatch")) {
            measureDispatch(samples);
            return;
        }
        boolean calls = mode.startsWith("calls");
        var code = calls ? CALLS : LOCALS;
        var source = Source.newBuilder("relang", code, "experiment.re").build();
        var plan = BytecodeLowering.lower(ReLangTypeChecker.parseAndCheck(source));
        if (mode.equals("locals-live")) plan = pruneFixture(plan);
        var compiled = BytecodeCompiler.compile(null, plan, !mode.equals("calls-yield"));
        var worker = new BytecodeProgram(code, compiled, null);
        var paused = worker.capture(worker.start(), new ResumableState());
        var bytes = paused.toProtoBytes();
        int sites = compiled.points().size();
        int slots = paused.peekFrame().getLocals().size();
        if (sites != (mode.equals("calls-yield") ? 49 : 1) || slots != (mode.equals("locals-all") ? 48 : 1)) {
            throw new AssertionError("Unexpected layout for " + mode);
        }
        var execution = new long[samples];
        var restore = new long[samples];
        for (int i = -100; i < samples; i++) {
            long start = System.nanoTime();
            var run = new BytecodeProgram(code, compiled, null);
            var result = run.start();
            long duration = System.nanoTime() - start;
            if (!(result instanceof com.oracle.truffle.api.bytecode.ContinuationResult)) throw new AssertionError();
            start = System.nanoTime();
            var checkpoint = ResumableState.fromProtoBytes(bytes);
            if (!checkpoint.getAwaitableTable().fireDue()) throw new AssertionError("Missing timer");
            var resumed = new BytecodeProgram(code, compiled, checkpoint.getAwaitableTable()).resume(checkpoint);
            if (!Long.valueOf(calls ? 48 : 47).equals(resumed)) throw new AssertionError(resumed);
            if (i >= 0) {
                execution[i] = duration;
                restore[i] = System.nanoTime() - start;
            }
        }
        Arrays.sort(execution);
        Arrays.sort(restore);
        System.out.printf(java.util.Locale.ROOT, "%s,%d,%d,%d,%.2f,%.2f%n", mode, sites, slots, bytes.length,
                execution[samples / 2] / 1000.0, restore[(int) Math.ceil(samples * .95) - 1] / 1000.0);
    }

    // Measure the generated entry path separately from file I/O and snapshot validation.
    // Each site returns a different literal, so a wrong branch fails the experiment.
    private static void measureDispatch(int samples) {
        int count = 96;
        var code = "fn choose(i: Int): Int { " + IntStream.range(0, count)
                .mapToObj(i -> "if i == " + i + " { await timer(0ms); return " + i + "; }; ")
                .collect(Collectors.joining()) + "return -1; } choose(0);";
        var source = Source.newBuilder("relang", code, "dispatch.re").build();
        var compiled = BytecodeCompiler.compile(null, BytecodeLowering.lower(ReLangTypeChecker.parseAndCheck(source)));
        var root = compiled.roots().get("choose");
        var run = new BytecodeProgram(code, compiled, null);
        var sites = compiled.points().values().stream()
                .filter(point -> point.function().equals("choose") && point.callee() == null)
                .map(BytecodeCompiler.ResumePoint::site).sorted(java.util.Comparator.comparingInt(Site::id)).toList();
        if (sites.size() != count) throw new AssertionError(sites.size());
        var inputs = new Object[count][];
        for (int i = 0; i < count; i++) {
            var site = sites.get(i);
            if (site.saved().size() != 1 || !"i".equals(site.saved().getFirst().key())) throw new AssertionError(site);
            inputs[i] = new Object[]{run, (long) site.id(), (long) i, new ReLangTimestamp(0)};
        }
        var times = new long[samples];
        for (int sample = -200; sample < samples; sample++) {
            long start = System.nanoTime();
            for (int j = 0; j < count; j++) {
                // 37 is coprime to 96. Visit every branch once per sweep.
                int index = (j * 37 + sample + 200) % count;
                if (!Long.valueOf(index).equals(root.call(inputs[index]))) throw new AssertionError(index);
            }
            if (sample >= 0) times[sample] = System.nanoTime() - start;
        }
        Arrays.sort(times);
        System.out.printf(java.util.Locale.ROOT, "dispatch,%d,%.2f%n", count, (double) times[samples / 2] / count);
    }
}
