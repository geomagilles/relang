package com.relang.bytecode;

import com.oracle.truffle.api.source.Source;
import com.relang.bytecode.BytecodePlan.Checkpoint;
import com.relang.bytecode.BytecodePlan.Function;
import com.relang.bytecode.BytecodePlan.Site;
import com.relang.nodes.ResumableState;
import com.relang.parser.ReLangTypeChecker;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Isolated compiler experiments. Never load these synthetic checkpoints into the interpreter. */
public final class BytecodeExperiment {
    private static final String CALLS = "fn inc(x: Int): Int = x + 1; let n = 0; " +
            "n = inc(n); ".repeat(48) + "checkpoint; n;";
    private static final String LOCALS = IntStream.range(0, 48)
            .mapToObj(i -> "let x" + i + " = " + i + ";\n").collect(Collectors.joining()) + "checkpoint; x47;";

    // Only x47 can be read after the single checkpoint in this straight-line fixture.
    // The production compiler retains lexical bindings for debugger inspection.
    private static BytecodePlan pruneFixture(BytecodePlan original) {
        var entry = original.functions().getFirst();
        var body = entry.body().stream().map(op -> {
            if (!(op instanceof Checkpoint checkpoint)) return op;
            var site = checkpoint.site();
            var kept = site.saved().stream().filter(slot -> "x47".equals(slot.name())).toList();
            return new Checkpoint(checkpoint.target(), new Site(site.id(), site.span(), kept), checkpoint.automatic());
        }).toList();
        return new BytecodePlan(List.of(new Function(entry.name(), entry.parameterCount(), entry.slots(), body, entry.section())));
    }

    public static void main(String[] args) throws Exception {
        var mode = args[0];
        int samples = Integer.parseInt(args[1]);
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
}
