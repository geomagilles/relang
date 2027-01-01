package com.relang.worker;

import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HandoffTest {
    private static final Envelope.Kind EVENT = Envelope.Kind.EVENT;

    @Test
    void receiptOrderSurvivesLostAcknowledgmentAndConflictingDuplicates() throws Exception {
        var retained = new LinkedHashMap<String, Envelope>();
        var rejected = new ArrayList<ByteString>();
        var sink = new Handoff.Sink() {
            @Override
            public void accept(Envelope input) throws IOException {
                var old = retained.putIfAbsent(input.messageId(), input);
                if (old != null && !input.equals(old)) throw new Handoff.Conflict("Conflicting input");
            }

            @Override public void quarantine(ByteString bytes, String reason) { rejected.add(bytes); }
        };
        var first = new Envelope(EVENT, "job", "A", "operation", ByteString.EMPTY);
        var second = new Envelope(EVENT, "job", "B", "operation", ByteString.EMPTY);
        var conflict = new Envelope(EVENT, "job", "A", "operation", ByteString.copyFromUtf8("changed"));
        var command = new Envelope(Envelope.Kind.COMMAND, "job", "C", "operation", ByteString.EMPTY);
        try (var queue = new MemoryTransport(1)) {
            queue.publish("job", first.encode());
            queue.publish("job", second.encode());
            var lost = queue.poll(Duration.ZERO).orElseThrow();
            queue.expire();
            assertThrows(IOException.class, () -> Handoff.receive(lost, EVENT, sink));
            assertEquals(first, retained.get("A"));
            queue.publish("job", conflict.encode());
            queue.publish("job", command.encode());
            queue.publish("job", ByteString.EMPTY);
            for (int i = 0; i < 5; i++) Handoff.receive(queue.poll(Duration.ZERO).orElseThrow(), EVENT, sink);
            assertEquals(List.of(first, second), new ArrayList<>(retained.values()));
            assertEquals(List.of(conflict.encode(), command.encode(), ByteString.EMPTY), rejected);
            assertTrue(queue.poll(Duration.ZERO).isEmpty());
        }
    }

    @Test
    void failedHandoffNeverAcknowledgesEvenMalformedFrames() throws Exception {
        var offline = new Handoff.Sink() {
            @Override public void accept(Envelope input) throws IOException { throw new IOException("offline"); }
            @Override public void quarantine(ByteString bytes, String reason) throws IOException { throw new IOException("offline"); }
        };
        var event = new Envelope(EVENT, "job", "A", "", ByteString.EMPTY);
        for (var bytes : List.of(event.encode(), ByteString.EMPTY)) {
            try (var queue = new MemoryTransport(1)) {
                queue.publish("job", bytes);
                var attempt = queue.poll(Duration.ZERO).orElseThrow();
                assertThrows(IOException.class, () -> Handoff.receive(attempt, EVENT, offline));
                assertThrows(IOException.class, attempt::ack);
                assertEquals(bytes, queue.poll(Duration.ZERO).orElseThrow().frame());
            }
        }
    }

    @Test
    void newProcessReplaysAfterDurableHandoffBeforeAcknowledgment(
            @org.junit.jupiter.api.io.TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(DatabaseFixture.Backend.SQLITE, work)) {
            var database = new WorkerDatabase(fixture.source());
            database.migrate();
            var store = new WorkerStore(database);
            for (var phase : List.of("crash", "retry")) {
                var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp", System.getProperty("relang.test.classpath"), HandoffTest.class.getName(), phase);
                fixture.configureChild(process);
                var child = process.inheritIO().start();
                if (!child.waitFor(60, TimeUnit.SECONDS)) {
                    child.destroyForcibly();
                    fail("Handoff timed out");
                }
                assertEquals(phase.equals("crash") ? 86 : 0, child.exitValue());
                var pending = store.pending("job");
                assertEquals(1, pending.size());
                assertEquals(100L, pending.getFirst().receivedAt());
            }
        }
    }

    public static void main(String[] args) throws Exception {
        var source = DatabaseFixture.source(System.getenv("WORKER_TEST_URL"), System.getenv("WORKER_TEST_PASSWORD"));
        var store = new WorkerStore(new WorkerDatabase(source));
        var crash = args[0].equals("crash");
        var frame = new Envelope(EVENT, "job", "A", "", ByteString.EMPTY).encode();
        try (var queue = new MemoryTransport(1)) {
            queue.publish("job", frame);
            Handoff.receive(queue.poll(Duration.ZERO).orElseThrow(), EVENT, new Handoff.Sink() {
                @Override public void accept(Envelope input) throws IOException {
                    assertEquals(crash, Handoff.admitEvent(store, input, crash ? 100 : 200));
                    if (crash) Runtime.getRuntime().halt(86);
                }
                @Override public void quarantine(ByteString bytes, String reason) { fail(reason); }
            });
        }
    }

    @Test
    void changedFrameGoesToQuarantineAndOriginalSurvives(@org.junit.jupiter.api.io.TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(DatabaseFixture.Backend.SQLITE, work);
             var queue = new MemoryTransport(1)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var store = new WorkerStore(db);
            var first = new Envelope(EVENT, "job", "A", "", ByteString.EMPTY);
            var changed = new Envelope(EVENT, "job", "A", "", ByteString.copyFromUtf8("changed"));
            assertTrue(Handoff.admitEvent(store, first, 100));
            var rejected = new ArrayList<ByteString>();
            queue.publish("job", changed.encode());
            Handoff.receive(queue.poll(Duration.ZERO).orElseThrow(), EVENT, new Handoff.Sink() {
                @Override public void accept(Envelope input) throws IOException { Handoff.admitEvent(store, input, 101); }
                @Override public void quarantine(ByteString bytes, String reason) { rejected.add(bytes); }
            });
            assertEquals(List.of(changed.encode()), rejected);
            assertTrue(queue.poll(Duration.ZERO).isEmpty());
            assertEquals(first.encode(), store.pending("job").getFirst().input().payload());
        }
    }
}
