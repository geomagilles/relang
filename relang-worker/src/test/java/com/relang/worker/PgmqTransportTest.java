package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.StepRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class PgmqTransportTest extends TransportContract {
    private static final Duration LEASE = Duration.ofSeconds(30);
    private static final ByteString FRAME = event("job", "A");
    private static DatabaseFixture fixture;
    private static WorkerDatabase db;
    private final String queue = "events_" + UUID.randomUUID().toString().replace("-", "");

    @BeforeAll
    static void prepare(@TempDir Path work) throws Exception {
        fixture = DatabaseFixture.pgmq(work);
        try (var connection = fixture.source().getConnection(); var sql = connection.createStatement()) {
            sql.execute("CREATE EXTENSION IF NOT EXISTS pgmq");
        }
        db = new WorkerDatabase(fixture.source());
        db.migrate();
    }

    @AfterAll
    static void stop() throws Exception {
        if (fixture != null) fixture.close();
    }

    @Override
    PgmqTransport open() throws SQLException {
        return new PgmqTransport(db, queue, LEASE, 1);
    }

    @Test
    void refusesAdjacentVersionsAndUnloggedQueues() throws Exception {
        assertThrows(SQLException.class, () -> PgmqTransport.checkVersion("1.8.0"));
        assertThrows(SQLException.class, () -> PgmqTransport.checkVersion("1.8.2"));
        try (var connection = fixture.source().getConnection(); var sql = connection.createStatement()) {
            sql.execute("SELECT pgmq.create_unlogged('" + queue + "')");
        }
        assertThrows(SQLException.class, this::open);
    }

    @Test
    void malformedWrapperIsRetainedForQuarantine() throws Exception {
        try (var transport = open()) {
            try (var connection = fixture.source().getConnection(); var sql = connection.createStatement()) {
                sql.execute("SELECT pgmq.send('" + queue + "', '\"invalid!\"'::jsonb)");
            }
            var poison = receive(transport);
            assertEquals(ByteString.copyFromUtf8("\"invalid!\""), poison.frame());
            assertThrows(IllegalArgumentException.class, () -> Envelope.decode(poison.frame()));
            poison.ack();
        }
    }

    @Test
    void expiredClaimReleasesLocalCapacity() throws Exception {
        try (var transport = new PgmqTransport(db, queue, Duration.ofSeconds(1), 1)) {
            transport.publish("job", FRAME);
            var stale = receive(transport);
            var current = receive(transport);
            assertThrows(IOException.class, stale::retry);
            assertEquals(FRAME, current.frame());
            current.ack();
        }
    }

    @Test
    void expiredAcknowledgmentCannotRemoveAReclaimedFrame() throws Exception {
        try (var first = new PgmqTransport(db, queue, Duration.ofSeconds(1), 1);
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
    void nonOwnerCanOpenAndUseAPrecreatedQueueDuringAnotherSend() throws Exception {
        var source = (org.postgresql.ds.PGSimpleDataSource) fixture.source();
        source.setOptions("-c role=queue_client -c lock_timeout=1500ms");
        try (var owner = open(); var connection = fixture.source().getConnection();
             var sql = connection.createStatement()) {
            sql.execute("CREATE ROLE queue_client");
            sql.execute("GRANT SELECT, UPDATE ON worker_schema TO queue_client");
            sql.execute("GRANT USAGE ON SCHEMA pgmq TO queue_client");
            sql.execute("GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA pgmq TO queue_client");
            sql.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON pgmq.q_" + queue + " TO queue_client");
            sql.execute("GRANT USAGE ON ALL SEQUENCES IN SCHEMA pgmq TO queue_client");
            connection.setAutoCommit(false);
            owner.enqueue(connection, "job", event("job", "uncommitted"));
            try (var client = new PgmqTransport(new WorkerDatabase(source), queue, LEASE, 1)) {
                client.publish("job", FRAME);
                var delivery = receive(client);
                assertEquals(FRAME, delivery.frame());
                delivery.ack();
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void exclusiveLockDoesNotBlockPollOrShutdown() throws Exception {
        try (var pool = Executors.newCachedThreadPool(); var transport = open();
             var connection = fixture.source().getConnection(); var sql = connection.createStatement()) {
            transport.publish("job", FRAME);
            connection.setAutoCommit(false);
            try {
                sql.execute("LOCK TABLE pgmq.q_" + queue + " IN ACCESS EXCLUSIVE MODE");
                var once = pool.submit(() -> transport.poll(Duration.ZERO));
                assertTrue(once.get(2, TimeUnit.SECONDS).isEmpty());
                var waiting = pool.submit(() -> assertThrows(IOException.class,
                        () -> transport.poll(Duration.ofMinutes(1))));
                assertThrows(java.util.concurrent.TimeoutException.class, () -> waiting.get(100, TimeUnit.MILLISECONDS));
                pool.submit(transport::close).get(2, TimeUnit.SECONDS);
                waiting.get(2, TimeUnit.SECONDS);
            } finally {
                connection.rollback();
            }
        }
        try (var reopened = open()) {
            var claimed = receive(reopened);
            assertEquals(FRAME, claimed.frame());
            claimed.ack();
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
        try (var commands = open()) {
            WorkerDatabase.Work<Void> save = connection -> {
                assertTrue(store.commit(connection, commit));
                commands.enqueue(connection, "job", frame);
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
        try (var commands = open()) {
            assertEquals(result.getState(), store.load("job").orElseThrow().state());
            var delivery = receive(commands);
            assertEquals(frame, delivery.frame());
            delivery.ack();
            assertTrue(commands.poll(Duration.ZERO).isEmpty());
        }
    }

    @Test
    void diagnosesMissingExtension(@TempDir Path work) throws Exception {
        try (var plain = DatabaseFixture.open(DatabaseFixture.Backend.POSTGRES, work)) {
            var database = new WorkerDatabase(plain.source());
            database.migrate();
            var failure = assertThrows(SQLException.class, () -> new PgmqTransport(database, queue, LEASE, 1));
            assertTrue(failure.getMessage().toLowerCase(java.util.Locale.ROOT).contains("pgmq"), failure::getMessage);
        }
    }

    @Test
    void isolatesDestinationsAndUsesExtensionSchemaEvenWithShadowTable() throws Exception {
        try (var connection = fixture.source().getConnection(); var sql = connection.createStatement()) {
            sql.execute("CREATE TABLE public.q_" + queue + " (unrelated INTEGER)");
        }
        try (var events = open(); var commands = new PgmqTransport(db, queue + "_cmd", LEASE, 1)) {
            events.publish("job", FRAME);
            assertTrue(commands.poll(Duration.ZERO).isEmpty());
            var event = receive(events);
            assertEquals(FRAME, event.frame());
            event.ack();
            assertTrue(events.poll(Duration.ZERO).isEmpty());
        }
    }

    @Test
    void interruptedBatchRedeliversOnlyTheUnacknowledgedFrame() throws Exception {
        try (var publisher = open()) {
            publisher.publish("job", FRAME);
            publisher.publish("job", event("job", "B"));
        }
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), PgmqTransportTest.class.getName(), queue);
        fixture.configureChild(builder);
        var process = builder.inheritIO().start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS));
            assertEquals(86, process.exitValue());
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
        try (var reopened = open()) {
            var remaining = receive(reopened);
            assertEquals(event("job", "B"), remaining.frame());
            remaining.ack();
            assertTrue(reopened.poll(Duration.ZERO).isEmpty());
        }
    }

    public static void main(String[] args) throws Exception {
        var source = DatabaseFixture.source(System.getenv("WORKER_TEST_URL"), System.getenv("WORKER_TEST_PASSWORD"));
        var consumer = new PgmqTransport(new WorkerDatabase(source), args[0], Duration.ofSeconds(2), 2);
        var first = receive(consumer);
        var second = receive(consumer);
        assertEquals(FRAME, first.frame());
        assertEquals(event("job", "B"), second.frame());
        first.ack();
        Runtime.getRuntime().halt(86);
    }
}
