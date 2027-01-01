package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.StepRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class SqliteTransportTest extends TransportContract {
    private static final ByteString FRAME = event("job", "A");
    private static final Duration LEASE = Duration.ofSeconds(30);
    @TempDir Path work;
    private WorkerDatabase db;
    private String url;

    @BeforeEach
    void prepare() throws SQLException {
        url = "jdbc:sqlite:" + work.resolve("worker.db").toAbsolutePath();
        db = database(url);
        db.migrate();
    }

    private static WorkerDatabase database(String url) {
        return new WorkerDatabase(DatabaseFixture.source(url, ""));
    }

    @Override
    SqliteTransport open() throws SQLException {
        return new SqliteTransport(db, "events", LEASE, 1);
    }

    @Test
    void reclaimsTheUnacknowledgedFrameAfterConsumerDeath() throws Exception {
        try (var publisher = open()) {
            publisher.publish("job", FRAME);
        }
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), SqliteTransportTest.class.getName(), url)
                .inheritIO().start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS));
            assertEquals(86, process.exitValue());
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
        try (var reopened = new SqliteTransport(database(url), "events", LEASE, 1)) {
            assertTrue(reopened.poll(Duration.ZERO).isEmpty());
            var reclaimed = receive(reopened);
            assertEquals(FRAME, reclaimed.frame());
            reclaimed.ack();
        }
        try (var reopened = open()) {
            assertTrue(reopened.poll(Duration.ZERO).isEmpty());
        }
    }

    public static void main(String[] args) throws Exception {
        var consumer = new SqliteTransport(database(args[0]), "events", Duration.ofSeconds(2), 1);
        assertEquals(FRAME, receive(consumer).frame());
        Runtime.getRuntime().halt(86);
    }

    @Test
    void refusesAdjacentVersionsAndPartialRestores() throws Exception {
        try (var transport = open(); var connection = DatabaseFixture.source(url, "").getConnection();
             var sql = connection.createStatement()) {
            transport.publish("job", FRAME);
            for (int version : List.of(0, 2)) {
                assertEquals(1, sql.executeUpdate("UPDATE worker_queue_schema SET version = " + version));
                assertThrows(SQLException.class, this::open);
                assertThrows(IOException.class, () -> transport.poll(Duration.ZERO));
            }
            assertEquals(1, sql.executeUpdate("UPDATE worker_queue_schema SET version = 1"));
            var original = receive(transport);
            assertEquals(FRAME, original.frame());
            original.ack();
            sql.execute("DROP TABLE worker_queue");
            assertThrows(SQLException.class, this::open);
        }
    }

    @Test
    void refusesUnversionedQueues() throws Exception {
        try (var connection = DatabaseFixture.source(url, "").getConnection(); var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE worker_queue (id INTEGER PRIMARY KEY)");
            assertThrows(SQLException.class, this::open);
        }
    }

    @Test
    void onlyOnePollerClaimsTheReadyFrame() throws Exception {
        try (var a = open(); var b = open(); var pool = Executors.newFixedThreadPool(2)) {
            a.publish("job", FRAME);
            var start = new CyclicBarrier(2);
            var first = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return a.poll(Duration.ofMillis(200));
            });
            var second = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return b.poll(Duration.ofMillis(200));
            });
            var left = first.get(5, TimeUnit.SECONDS);
            var right = second.get(5, TimeUnit.SECONDS);
            assertNotEquals(left.isPresent(), right.isPresent());
            var winner = left.or(() -> right).orElseThrow();
            assertEquals(FRAME, winner.frame());
            winner.ack();
            assertTrue(a.poll(Duration.ZERO).isEmpty());
        }
    }

    @Test
    void retryAllowsOtherReadyExecutionsToProgress() throws Exception {
        try (var transport = open()) {
            var other = event("other", "B");
            db.transaction(connection -> {
                var now = System.currentTimeMillis();
                transport.enqueue(connection, "job", FRAME, now);
                transport.enqueue(connection, "other", other, now);
                return null;
            });
            var first = receive(transport);
            assertEquals(FRAME, first.frame());
            first.retry();
            var next = receive(transport);
            assertEquals(other, next.frame());
            next.ack();
            var repeated = receive(transport);
            assertEquals(FRAME, repeated.frame());
            repeated.ack();
        }
    }

    @Test
    void expiredAcknowledgmentCannotRemoveAReclaimedFrame() throws Exception {
        try (var first = new SqliteTransport(db, "events", Duration.ofMillis(300), 1);
             var second = open()) {
            first.publish("job", FRAME);
            var stale = receive(first);
            var replacement = receive(second);
            assertEquals(FRAME, replacement.frame());
            assertThrows(IOException.class, stale::ack);
            replacement.retry();
            var last = receive(second);
            assertEquals(FRAME, last.frame());
            last.ack();
        }
    }

    @Test
    void delayedFrameDoesNotBlockReadyWorkOrLeakAcrossQueues() throws Exception {
        try (var events = open(); var commands = new SqliteTransport(db, "commands", LEASE, 1)) {
            var due = System.currentTimeMillis() + 1000;
            db.transaction(connection -> {
                events.enqueue(connection, "job", FRAME, due);
                return null;
            });
            var ready = event("job", "B");
            events.publish("job", ready);
            assertTrue(commands.poll(Duration.ZERO).isEmpty());
            var immediate = events.poll(Duration.ZERO).orElseThrow();
            assertEquals(ready, immediate.frame());
            immediate.ack();
            assertTrue(events.poll(Duration.ZERO).isEmpty());
            var delayed = receive(events);
            assertTrue(System.currentTimeMillis() >= due);
            assertEquals(FRAME, delayed.frame());
            events.publish("job", ready);
            assertTrue(events.poll(Duration.ZERO).isEmpty(), "Capacity includes unacknowledged deliveries");
            delayed.ack();
            receive(events).ack();
        }
    }

    @Test
    void contendedPollReturnsReusablePhysicalConnection() throws Exception {
        var source = new org.sqlite.javax.SQLiteConnectionPoolDataSource();
        source.setUrl(url);
        var pooled = source.getPooledConnection();
        var reusable = new WorkerDatabase(new org.sqlite.SQLiteDataSource() {
            @Override
            public java.sql.Connection getConnection() throws SQLException {
                return pooled.getConnection();
            }
        });
        try (var transport = new SqliteTransport(reusable, "events", LEASE, 1)) {
            transport.publish("job", FRAME);
            db.transaction(connection -> {
                assertTrue(assertDoesNotThrow(() -> transport.poll(Duration.ZERO)).isEmpty());
                assertTrue(assertDoesNotThrow(() -> transport.poll(Duration.ZERO)).isEmpty());
                return null;
            });
            var claimed = transport.poll(Duration.ZERO).orElseThrow();
            assertEquals(FRAME, claimed.frame());
            claimed.ack();
        } finally {
            pooled.close();
        }
    }

    @Test
    void contendedPollReturnsPromptlyAndRecoversAfterWriterCommits() throws Exception {
        try (var transport = open()) {
            transport.publish("job", FRAME);
            db.transaction(connection -> {
                assertTimeout(Duration.ofSeconds(2), () -> assertTrue(transport.poll(Duration.ofMillis(100)).isEmpty()));
                return null;
            });
            var delivery = transport.poll(Duration.ZERO).orElseThrow();
            assertEquals(FRAME, delivery.frame());
            delivery.ack();
        }
    }

    @Test
    void shutdownInterruptsLongPollEvenWhenTheDatabaseIsBusy() throws Exception {
        try (var transport = open(); var pool = Executors.newSingleThreadExecutor()) {
            db.transaction(connection -> {
                assertTimeout(Duration.ofSeconds(3), () -> {
                    var poll = pool.submit(() -> assertThrows(IOException.class,
                            () -> transport.poll(Duration.ofSeconds(20))));
                    assertThrows(java.util.concurrent.TimeoutException.class, () -> poll.get(100, TimeUnit.MILLISECONDS));
                    transport.close();
                    poll.get(2, TimeUnit.SECONDS);
                });
                return null;
            });
            assertThrows(IOException.class, () -> transport.publish("job", FRAME));
            assertThrows(IOException.class, () -> transport.poll(Duration.ZERO));
        }
    }

    @Test
    void queueAndCheckpointCommitAndRollBackTogether() throws Exception {
        var module = StepProgram.compile("await dispatch(\"echo\", 42)");
        var request = StepRequest.newBuilder().setStart("job").setNowMillis(100).build();
        var result = WorkerEngine.load(module).step(request);
        assertTrue(result.getState().hasCheckpoint());
        var command = result.getCommands(0);
        var frame = new Envelope(Envelope.Kind.COMMAND, "job", "echo", command.getOperationId(),
                command.toByteString()).encode();
        var commit = new WorkerStore.Commit(0, ByteString.copyFrom(module), result.getState(),
                new WorkerStore.Entry("start", request.toByteString()), List.of(),
                List.of(new WorkerStore.Entry("echo", frame)));
        var store = new WorkerStore(db);
        try (var commands = new SqliteTransport(db, "commands", LEASE, 1)) {
            WorkerDatabase.Work<Void> save = connection -> {
                assertTrue(store.commit(connection, commit));
                commands.enqueue(connection, "job", frame, 0);
                return null;
            };
            var abort = new SQLException("abort");
            assertSame(abort, assertThrows(SQLException.class, () -> db.transaction(connection -> {
                save.run(connection);
                throw abort;
            })));
            assertTrue(store.load("job").isEmpty());
            assertTrue(commands.poll(Duration.ZERO).isEmpty());
            db.transaction(save);
        }
        try (var commands = new SqliteTransport(database(url), "commands", LEASE, 1)) {
            assertEquals(result.getState(), store.load("job").orElseThrow().state());
            var delivery = receive(commands);
            assertEquals(frame, delivery.frame());
            delivery.ack();
            assertTrue(commands.poll(Duration.ZERO).isEmpty());
        }
    }
}
