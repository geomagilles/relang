package com.relang.nodes;

import org.graalvm.polyglot.Source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.junit.jupiter.api.Assertions.*;

/** Separate process so no in-memory state, locks or shutdown hooks survive a forced crash. */
public final class RecoveryProcess {
    private static final String CODE = """
            signal Approval { amount: Int }
            fn pay(n: Int): Int {
                let h = request("pay", n + 1, 2, 1s);
                let alias = h;
                return await alias;
            }
            let proof = ((2 & 3) & pay(40));
            let approval = receive<Approval>();
            let ready = timer(0ms);
            let vote = await approval catch return;
            // Advancing from one existing wait to the next exercises the continuation-only commit.
            await ready;
            let ((left & right) & receipt) = proof;
            (left & (right & (receipt + vote.amount)));
            """;

    public static void main(String[] args) throws Exception {
        var dir = Path.of(args[0]);
        var file = dir.resolve("state");
        var store = new CheckpointStore(file, args[1]);
        var worker = new DurableWorker(store, Source.create("relang", CODE), "test-binding", () -> 1000, event -> {
            if (event.name().equals(args[2])) Runtime.getRuntime().halt(86);
        });
        var sends = dir.resolve("sends");
        var effects = dir.resolve("effects");
        var ack = dir.resolve("ack");
        var provider = new DurableWorker.Provider() {
            @Override public Object send(DurableWorker.Request request) throws IOException {
                var durable = worker.load().state();
                var handle = durable.getAwaitableTable().get(request.operationId());
                assertTrue(handle.isPending());
                assertTrue(handle.operation().uncertain());
                assertEquals(2, durable.getFrameCount());
                assertEquals(41L, request.argument());
                assertEquals(2000L, request.deadline());
                assertFalse(Files.exists(dir.resolve(request.attemptId())));
                Files.writeString(sends, request.attemptId() + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                Files.writeString(effects, request.operationId() + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                return request.argument();
            }

            @Override public void acknowledge(String id) throws IOException {
                assertTrue(worker.load().state().getAwaitableTable().get(id).isResolved());
                Files.writeString(ack, id);
            }
        };
        var snapshot = Files.exists(file) ? worker.load() : null;
        // An admitted verdict is already durable even when the checkpoint still shows an uncertain send.
        if (snapshot != null && store.pending(snapshot.revision(), snapshot.state().header().getCodeVersion()) != null) {
            snapshot = worker.run(snapshot);
        }
        for (int step = 0; step < 12; step++) {
            if (snapshot != null) {
                var table = snapshot.state().getAwaitableTable();
                var request = table.getAll().values().stream()
                        .filter(h -> h.operation().kind() == Operation.Kind.REQUEST).findFirst().orElseThrow();
                var id = request.getId();
                if (table.blocked()) {
                    assertEquals(snapshot.revision(), worker.run(snapshot).revision());
                    var attempt = request.operation().attempts().getLast().id();
                    if (Files.exists(effects)) {
                        assertEquals(id, Files.readString(effects).trim());
                        snapshot = worker.confirm(id, attempt, 41L, "receipt");
                    } else {
                        // This controlled provider fences the old token before attesting absence.
                        Files.createFile(dir.resolve(attempt));
                        snapshot = worker.invalidate(id, new DurableWorker.Invalidation(attempt, "fenced", true, true));
                    }
                    continue;
                }
                if (request.isResolved() && !Files.exists(ack)) worker.acknowledge(id, provider);
                if (snapshot.state().closed()) {
                    assertEquals(ReLangProduct.combine(2L, ReLangProduct.combine(3L, 42L)),
                            snapshot.state().terminalResult());
                    assertEquals(snapshot.revision(), worker.run(worker.load()).revision());
                    assertEquals(id, Files.readString(ack));
                    assertEquals(1, table.signals().size());
                    assertEquals(3, table.getAll().size());
                    return;
                }
                if (snapshot.state().getAwaitedHandleId() != null
                        && table.get(snapshot.state().getAwaitedHandleId()).isPending()) {
                    if (request.isPending()) snapshot = worker.dispatch(id, provider);
                    else if (table.signals().isEmpty()) {
                        snapshot = worker.signal("approval", "Approval",
                                new ReLangRecord("Approval", java.util.Map.of("amount", 1L)));
                    } else snapshot = worker.run(snapshot);
                    continue;
                }
            }
            snapshot = worker.run(snapshot);
        }
        fail("No terminal checkpoint");
    }
}
