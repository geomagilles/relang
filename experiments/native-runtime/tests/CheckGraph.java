package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.FrameState;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.ResumableState;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

public class CheckGraph {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void roundTripGraph() throws Exception {
        var a = new AwaitableHandle();
        var b = new AwaitableHandle();
        var c = new AwaitableHandle();
        a.resolve(new ReLangRecord("Nested", Map.of("member", b)));
        b.resolve(new ReLangProduct(new Object[]{a, c}));
        c.fail(new ReLangFailure("failed"));
        var frame = new FrameState(Map.of("a", new ReLangProduct(new Object[]{a, a})), List.of(1));
        var graph = new SnapshotHandles();
        graph.includeFrame(frame);
        var state = new ResumableState();
        state.pushFrame(frame);
        state.setAwaitableTable(graph.finish());
        var decoded = ResumableState.fromProtoBytes(state.toProtoBytes());
        var table = decoded.getAwaitableTable();
        check(table.getAll().size() == 3);
        var aliases = (ReLangProduct) decoded.peekFrame().getLocals().get("a");
        check(aliases.get(0) == aliases.get(1) && aliases.get(0) == table.get(a.getId()));
        var nested = (ReLangRecord) table.get(a.getId()).getResult();
        check(nested.getField("member") == table.get(b.getId()));
        var result = (ReLangProduct) table.get(b.getId()).getResult();
        check(result.get(0) == aliases.get(0) && result.get(1) == table.get(c.getId()));
        check(table.get(c.getId()).isFailed() && c.getResult().equals(table.get(c.getId()).getResult()));
    }

    private static void run(String source, long[] replies, int[] counts, long expected) throws Exception {
        var module = ModuleFile.decode(ModuleFile.encode(BytecodeCompiler.compile(source)));
        var run = new BytecodeProgram(module);
        var state = new ResumableState();
        var result = run.start();
        for (int i = 0; i < replies.length; i++) {
            var wait = run.capture((ContinuationResult) result, state);
            state = ResumableState.fromProtoBytes(wait.toProtoBytes());
            var handles = state.getAwaitableTable();
            check(handles.getAll().size() == counts[i]);
            check(handles.get(state.getAwaitedHandleId()).isPending());
            run = new BytecodeProgram(module);
            result = run.resume(state, replies[i]);
        }
        check(result.equals(expected));
    }

    public static void main(String[] args) throws Exception {
        roundTripGraph();
        // An older frame owns the only reference across two suspensions in the callee.
        run("""
            fn twice() { let x = await pending(); return x + await pending(); }
            let h = pending();
            let a = await h;
            let b = twice();
            a + b + await h;
            """, new long[]{5, 6, 8}, new int[]{1, 2, 2}, 24);
        // Only a spilled argument holds this resolved handle.
        run("""
            fn read(h, x) { return x + await h; }
            read(resolved(41), await pending());
            """, new long[]{1}, new int[]{2}, 42);
        // Aliases must share a resolution, even through a second checkpoint.
        run("""
            let h = pending();
            let alias = h;
            let first = await h;
            let other = await pending();
            first + other + await alias;
            """, new long[]{12, 1}, new int[]{1, 2}, 25);
        // A pending operation with no local survives. A discarded completed one does not.
        run("""
            pending();
            resolved(777);
            let x = await pending();
            x + await pending();
            """, new long[]{1, 2}, new int[]{2, 2}, 3);
        // A referenced result can itself be another handle.
        run("""
            let outer = resolved(resolved(6));
            let x = await pending();
            let inner = await outer;
            x + await inner;
            """, new long[]{1}, new int[]{3}, 7);
        // Two pending operations. The later one can be awaited and resolved independently.
        run("""
            let h = pending();
            let g = pending();
            let x = await g;
            let y = await h;
            x + y;
            """, new long[]{7, 9}, new int[]{2, 2}, 16);
        // A handle stops being a root when its declaring block ends.
        run("""
            let t = 0;
            if (t == 0) { let h = pending(); t = await h; }
            t + await pending();
            """, new long[]{3, 7}, new int[]{1, 1}, 10);
        // Old results must stay out of the checkpoint as the workflow advances.
        var replies = new long[1001];
        var counts = new int[replies.length];
        Arrays.fill(replies, 1L);
        Arrays.fill(counts, 1);
        run("""
            let total = 0;
            while (total < 1001) { total = total + await pending(); }
            total;
            """, replies, counts, 1001);
        System.out.println("Graph round trip and eight bytecode scenarios passed.");
    }
}
