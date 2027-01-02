package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.Dispatch;
import com.relang.execution.ExecutionProtocol.RegisterTimer;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.management.ExecutionListener;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class FoldSortRecoveryTest {
    @TempDir Path temp;

    private static Source orders() {
        return Source.create("relang", """
                type Order { id: Int, key: Int }
                let input = [Order(id: 11, key: 2), Order(id: 12, key: 1), Order(id: 13, key: 2)]
                var visits = 0
                let ordered = input.sortedBy { order ->
                    visits = visits * 100 + order.id
                    request("audit", order.id, 1, 10s)
                    order.key
                }
                await timer(1ms)
                if visits == 111213 and ordered == [input[1], input[0], input[2]] { 42 } else { 0 }
                """);
    }

    static class Crash {
        public static void main(String[] args) throws Exception {
            var store = new CheckpointStore(Path.of(args[0], "state"), args[1]);
            var worker = new DurableWorker(store, orders(), "v1", () -> 1000, ignored -> {});
            // Stop after queuing audit two, before the next key or any wait.
            var keys = new AtomicInteger();
            try (var engine = Engine.create();
                 var listener = ExecutionListener.newBuilder().statements(true).onEnter(event -> {
                     if (event.getLocation().getCharacters().toString().strip().equals("order.key")
                             && keys.incrementAndGet() == 2) Runtime.getRuntime().halt(86);
                 }).attach(engine)) {
                worker.run(null, Context.newBuilder("relang").engine(engine));
            }
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void publishesAuditsOnceInInputOrderAtTheNextWait(String format) throws Exception {
        GoldenRecoveryTest.run(Crash.class, temp, format, "second", 86);
        var path = temp.resolve("state");
        var store = new CheckpointStore(path, format);
        assertFalse(Files.exists(path));
        assertTrue(store.commands().isEmpty());
        assertEquals(0, store.consumedCount());
        var source = orders();
        var worker = new DurableWorker(store, source, "v1", () -> 1001, ignored -> {});
        var waiting = worker.run(null);
        var commands = store.commands();
        assertEquals(4, commands.size());
        assertInstanceOf(RegisterTimer.class, commands.getLast().command());
        assertEquals(1, store.consumedCount());
        var audits = new ArrayList<String>();
        var keys = new HashSet<String>();
        for (var issued : commands) {
            if (issued.command() instanceof Dispatch audit) {
                assertEquals("audit", audit.action());
                assertEquals(11L + audits.size(), audit.argument().getLongValue());
                audits.add(audit.operationId());
                assertTrue(keys.add(store.commandKey(waiting.revision(), audit.operationId())));
            }
        }
        assertEquals(3, audits.size());
        var done = new DurableWorker(new CheckpointStore(path, format), source, "v1", () -> 1003, ignored -> {});
        assertEquals(42L, done.fireTimers().state().terminalResult());
        var sent = new ArrayList<Object>();
        for (var id : audits) {
            done.dispatch(id, request -> {
                assertTrue(keys.remove(request.commandKey()));
                sent.add(request.argument());
                return request.argument();
            });
        }
        assertEquals(List.of(11L, 12L, 13L), sent);
        assertTrue(keys.isEmpty());
    }
}
