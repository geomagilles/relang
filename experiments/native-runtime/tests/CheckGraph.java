package com.relang.bytecode;

import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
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
        c.fail(ReLangFailure.host("graph", c.getId(), 1, "fetch", "offline"));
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
        var module = StepProgram.load(StepProgram.compile(source));
        var request = StepRequest.newBuilder().setStart("graph").build();
        for (int i = 0; i < replies.length; i++) {
            var response = StepWire.response(StepWire.step(module, StepWire.request(request)));
            for (var command : response.getCommandsList()) {
                check(command.getAction().equals("read") && command.getArgument().hasLongValue());
                check(command.getArgument().getLongValue() == 1);
            }
            var next = response.getState();
            var state = next.getCheckpoint();
            check(state.getAwaitablesCount() == counts[i]);
            check(state.getAwaitablesOrThrow(state.getAwaitedHandleId()).getStatus().equals("PENDING"));
            request = StepRequest.newBuilder().setState(next).setCompletion(Completion.newBuilder()
                    .setOperationId(state.getAwaitedHandleId())
                    .setValue(LocalValue.newBuilder().setLongValue(replies[i]))).build();
        }
        check(StepWire.response(StepWire.step(module, StepWire.request(request))).getState().getResult().getLongValue() == expected);
    }

    public static void main(String[] args) throws Exception {
        roundTripGraph();
        // An older frame owns the only reference across two suspensions in the callee.
        run("""
            fn twice() { let x = await dispatch("read", 1); return x + (await dispatch("read", 1)); }
            let h = dispatch("read", 1);
            let a = await h;
            let b = twice();
            a + b + (await h);
            """, new long[]{5, 6, 8}, new int[]{1, 2, 2}, 24);
        // Only a spilled operand holds this resolved handle.
        run("""
            fn prepare() {
                let h = dispatch("read", 1);
                await h;
                return h;
            }
            (prepare() & (await dispatch("read", 1)));
            42;
            """, new long[]{41, 1}, new int[]{1, 2}, 42);
        // Aliases must share a resolution, even through a second checkpoint.
        run("""
            let h = dispatch("read", 1);
            let alias = h;
            let first = await h;
            let other = await dispatch("read", 1);
            first + other + (await alias);
            """, new long[]{12, 1}, new int[]{1, 2}, 25);
        // A pending operation with no local survives. A discarded completed one does not.
        run("""
            dispatch("read", 1);
            await dispatch("read", 1);
            let x = await dispatch("read", 1);
            x + (await dispatch("read", 1));
            """, new long[]{777, 1, 2}, new int[]{2, 2, 2}, 3);
        // The returned collection is the only surviving reference to the completed handle.
        run("""
            fn prepare() {
                let h = dispatch("read", 1);
                await h;
                return [h];
            }
            let outer = prepare();
            var x = await dispatch("read", 1);
            for h in outer { x = x + (await h); }
            x;
            """, new long[]{6, 1}, new int[]{1, 2}, 7);
        // Two pending operations. The later one can be awaited and resolved independently.
        run("""
            let h = dispatch("read", 1);
            let g = dispatch("read", 1);
            let x = await g;
            let y = await h;
            x + y;
            """, new long[]{7, 9}, new int[]{2, 2}, 16);
        // A handle stops being a root when its declaring block ends.
        run("""
            var t = 0;
            if (t == 0) { let h = dispatch("read", 1); t = await h; }
            t + (await dispatch("read", 1));
            """, new long[]{3, 7}, new int[]{1, 1}, 10);
        // Old results must stay out of the checkpoint as the workflow advances.
        var replies = new long[1001];
        var counts = new int[replies.length];
        Arrays.fill(replies, 1L);
        Arrays.fill(counts, 1);
        run("""
            var total = 0;
            while (total < 1001) { total = total + (await dispatch("read", 1)); }
            total;
            """, replies, counts, 1001);
        System.out.println("Graph round trip and eight bytecode scenarios passed.");
    }
}
