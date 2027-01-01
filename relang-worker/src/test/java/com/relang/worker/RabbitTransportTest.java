package com.relang.worker;

import com.google.protobuf.ByteString;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class RabbitTransportTest extends TransportContract {
    private static final ByteString FRAME = event("job", "A");
    private static RabbitFixture broker;
    private final String queue = "events-" + UUID.randomUUID();

    @BeforeAll
    static void start(@TempDir Path work) throws Exception {
        broker = RabbitFixture.open(work);
    }

    @AfterAll
    static void stop() throws Exception {
        if (broker != null) broker.close();
    }

    @Override
    RabbitTransport open() throws IOException {
        return new RabbitTransport(broker.uri(), queue, 1);
    }

    @Test
    void longLivedPublisherLeavesMessagesForAnIndependentConsumer() throws Exception {
        try (var publisher = open()) {
            publisher.publish("job", FRAME);
            try (var consumer = open()) {
                var delivery = consumer.poll(Duration.ofSeconds(3)).orElseThrow();
                assertEquals(FRAME, delivery.frame());
                delivery.ack();
                publisher.publish("job", FRAME);
                consumer.poll(Duration.ofSeconds(3)).orElseThrow().ack();
            }
        }
    }

    @Test
    void prefetchBoundsUnacknowledgedDeliveries() throws Exception {
        try (var transport = open()) {
            transport.publish("job", FRAME);
            transport.publish("other", event("other", "B"));
            var held = receive(transport);
            assertEquals(FRAME, held.frame());
            assertTrue(transport.poll(Duration.ofMillis(200)).isEmpty());
            held.ack();
            var next = receive(transport);
            assertEquals(event("other", "B"), next.frame());
            next.ack();
        }
    }

    @Test
    void oversizedFrameCannotReachTheBroker() throws Exception {
        try (var transport = open()) {
            var large = ByteString.copyFrom(new byte[Envelope.MAX_FRAME_BYTES + 1]);
            assertThrows(IllegalArgumentException.class, () -> transport.publish("job", large));
            transport.publish("job", FRAME);
            assertEquals(FRAME, receive(transport).frame());
        }
    }

    @Test
    void recoversFromFiveConsecutiveStoreFailures() throws Exception {
        try (var transport = open()) {
            transport.publish("job", FRAME);
            var sink = new Handoff.Sink() {
                int calls;
                public void accept(Envelope input) throws IOException {
                    if (++calls <= 5) throw new IOException("Database offline");
                    assertEquals(FRAME, input.encode());
                }
                public void quarantine(ByteString bytes, String reason) { fail(reason); }
            };
            for (int i = 0; i < 5; i++) {
                var delivery = transport.poll(Duration.ofSeconds(2)).orElseThrow();
                assertThrows(IOException.class, () -> Handoff.receive(delivery, Envelope.Kind.EVENT, sink));
            }
            Handoff.receive(receive(transport), Envelope.Kind.EVENT, sink);
            assertEquals(6, sink.calls);
        }
    }

    @Test
    void refusesIncompatibleTopology() throws Exception {
        try (var connection = broker.connect(); var channel = connection.createChannel()) {
            channel.queueDeclare(queue, true, false, false, Map.of("x-queue-type", "classic"));
            assertThrows(IOException.class, this::open);
        }
    }

    @Test
    void missingRouteLeavesTheFrameUnconfirmedForReplay() throws Exception {
        try (var publisher = open(); var connection = broker.connect(); var channel = connection.createChannel()) {
            channel.queueDelete(queue);
            assertThrows(IOException.class, () -> publisher.publish("job", FRAME));
        }
        try (var reopened = open()) {
            reopened.publish("job", FRAME);
            var replay = receive(reopened);
            assertEquals(FRAME, replay.frame());
            replay.ack();
        }
    }

    @Test
    void repeatedRetriesDelayThenRetainThePersistentFrameInTheDeadQueue() throws Exception {
        var pauses = new java.util.ArrayList<Long>();
        try (var transport = new RabbitTransport(broker.uri(), queue, 1, pauses::add); var connection = broker.connect(); var channel = connection.createChannel()) {
            transport.publish("job", FRAME);
            for (int attempt = 1; attempt <= 12; attempt++) {
                var delivery = receive(transport);
                assertEquals(FRAME, delivery.frame());
                delivery.retry();
                assertThrows(IOException.class, delivery::ack);
            }
            assertEquals(java.util.List.of(250L, 500L, 1000L, 2000L, 4000L, 8000L,
                    16000L, 16000L, 16000L, 16000L, 16000L, 16000L), pauses);
            assertTrue(transport.poll(Duration.ofMillis(300)).isEmpty());
            var dead = channel.basicGet(queue + ".dead", false);
            assertNotNull(dead);
            assertEquals(2, dead.getProps().getDeliveryMode().intValue());
            assertArrayEquals(FRAME.toByteArray(), dead.getBody());
            channel.basicAck(dead.getEnvelope().getDeliveryTag(), false);
        }
    }

    @Test
    void losingDeadLetterRouteCannotAcknowledgeTheOriginal() throws Exception {
        try (var transport = new RabbitTransport(broker.uri(), queue, 1, ignored -> {}); var connection = broker.connect(); var channel = connection.createChannel()) {
            transport.publish("job", FRAME);
            for (int i = 0; i < 11; i++) receive(transport).retry();
            var last = receive(transport);
            channel.queueDelete(queue + ".dead");
            assertThrows(IOException.class, last::retry);
        }
        try (var reopened = open()) {
            var replay = receive(reopened);
            assertEquals(FRAME, replay.frame());
            replay.ack();
        }
    }

    @Test
    void losingConsumerAfterDurableAdmissionRedeliversWithoutDuplicatingPostgresInput(@TempDir Path work)
            throws Exception {
        try (var fixture = DatabaseFixture.open(DatabaseFixture.Backend.POSTGRES, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            try (var publisher = open()) {
                publisher.publish("job", FRAME);
            }
            haltChild(fixture, "consume");
            var store = new WorkerStore(db);
            assertEquals(1, store.pending("job").size());
            try (var reopened = open()) {
                var replay = receive(reopened);
                assertEquals(FRAME, replay.frame());
                assertFalse(Handoff.admitEvent(store, Envelope.decode(replay.frame()), 200));
                replay.ack();
            }
            var pending = store.pending("job");
            assertEquals(1, pending.size());
            assertEquals(100L, pending.getFirst().receivedAt());
            assertEquals(FRAME, pending.getFirst().input().payload());
        }
    }

    @Test
    void publisherDiesBeforeRecordingConfirmationAndReplaysSameIdentity(@TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(DatabaseFixture.Backend.POSTGRES, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var store = new WorkerStore(db);
            haltChild(fixture, "publish");
            try (var reopened = open()) {
                reopened.publish("job", FRAME);
                for (int i = 0; i < 2; i++) {
                    var item = receive(reopened);
                    assertEquals(FRAME, item.frame());
                    assertEquals(i == 0, Handoff.admitEvent(store, Envelope.decode(item.frame()), 100 + i));
                    item.ack();
                }
                assertEquals(1, store.pending("job").size());
            }
        }
    }

    private void haltChild(DatabaseFixture fixture, String operation) throws Exception {
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), RabbitTransportTest.class.getName(), operation, queue);
        builder.environment().put("WORKER_RABBIT_URI", broker.uri());
        fixture.configureChild(builder);
        var child = builder.inheritIO().start();
        try {
            assertTrue(child.waitFor(60, TimeUnit.SECONDS));
            assertEquals(86, child.exitValue());
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    public static void main(String[] args) throws Exception {
        var transport = new RabbitTransport(System.getenv("WORKER_RABBIT_URI"), args[1], 1);
        if (args[0].equals("publish")) {
            transport.publish("job", FRAME);
        } else {
            var source = DatabaseFixture.source(System.getenv("WORKER_TEST_URL"), System.getenv("WORKER_TEST_PASSWORD"));
            var store = new WorkerStore(new WorkerDatabase(source));
            var delivery = receive(transport);
            assertEquals(FRAME, delivery.frame());
            assertTrue(Handoff.admitEvent(store, Envelope.decode(delivery.frame()), 100));
        }
        Runtime.getRuntime().halt(86);
    }
}
