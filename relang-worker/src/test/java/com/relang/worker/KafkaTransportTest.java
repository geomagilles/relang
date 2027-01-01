package com.relang.worker;

import com.google.protobuf.ByteString;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class KafkaTransportTest extends TransportContract {
    private static KafkaFixture broker;
    private final String topic = "frames-" + UUID.randomUUID();
    private final String group = "workers-" + UUID.randomUUID();

    @BeforeAll
    static void start(@TempDir Path work) throws Exception {
        broker = KafkaFixture.open(work);
    }

    @AfterAll
    static void stop() throws Exception {
        if (broker != null) broker.close();
    }

    @BeforeEach
    void createTopic() throws Exception {
        broker.topic(topic, 1);
    }

    @Override
    KafkaTransport open() throws IOException {
        return new KafkaTransport(broker.bootstrap(), topic, group, 3);
    }

    @Test
    void liveRebalanceFencesOldGapAndRedeliversBeforeLaterSuccess() throws Exception {
        var two = topic + "-live";
        broker.topic(two, 2);
        Map<String, Object> settings = Map.of("bootstrap.servers", broker.bootstrap());
        var gaps = new java.util.HashMap<ByteString, Transport.Delivery>();
        try (var publisher = new KafkaProducer<>(settings, new StringSerializer(), new ByteArraySerializer());
             var first = new KafkaTransport(broker.bootstrap(), two, group, 4)) {
            for (int partition = 0; partition < 2; partition++) {
                var key = "job" + partition;
                for (String id : List.of("A", "B")) {
                    publisher.send(new ProducerRecord<>(two, partition, key, event(key, id).toByteArray()))
                            .get(10, TimeUnit.SECONDS);
                }
            }
            for (int i = 0; i < 4; i++) {
                var item = receive(first);
                if (Envelope.decode(item.frame()).messageId().equals("A")) gaps.put(item.frame(), item);
                else item.ack();
            }
            assertEquals(2, gaps.size());
            try (var joining = new KafkaTransport(broker.bootstrap(), two, group, 4)) {
                long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
                while (System.nanoTime() < deadline) {
                    first.poll(Duration.ofMillis(100));
                    var replay = joining.poll(Duration.ofMillis(100));
                    if (replay.isEmpty()) continue;
                    var previous = gaps.get(replay.get().frame());
                    assertNotNull(previous);
                    assertThrows(IOException.class, previous::ack);
                    replay.get().ack();
                    var next = receive(joining);
                    assertEquals("B", Envelope.decode(next.frame()).messageId());
                    next.ack();
                    return;
                }
                fail("No partition transferred to the joining consumer");
            }
        }
    }

    @Test
    void closingAfterSendStopsTheProducerNetworkThread() throws Exception {
        var existing = Thread.getAllStackTraces().keySet();
        List<Thread> started;
        try (var transport = open()) {
            transport.publish("job", event("job", "A"));
            started = Thread.getAllStackTraces().keySet().stream()
                    .filter(t -> t.getName().startsWith("kafka-producer-network-thread") && !existing.contains(t))
                    .toList();
            assertFalse(started.isEmpty());
        }
        for (var thread : started) assertTrue(thread.join(Duration.ofSeconds(2)));
    }

    @Test
    void reassignmentRedeliversAnUnretainedGapEvenAfterLaterSuccess() throws Exception {
        var a = event("job", "A");
        var b = event("other", "B");
        Transport.Delivery gap;
        try (var first = open()) {
            first.publish("job", a);
            first.publish("other", b);
            gap = receive(first);
            assertEquals(a, gap.frame());
            var later = receive(first);
            assertEquals(b, later.frame());
            later.ack();
            assertCommitted(0);
        }
        try (var replacement = open()) {
            var replay = receive(replacement);
            assertEquals(a, replay.frame());
            assertThrows(IOException.class, gap::ack);
            var later = receive(replacement);
            assertEquals(b, later.frame());
            later.ack();
            assertCommitted(0);
            replay.ack();
            assertCommitted(2);
        }
    }

    private void assertCommitted(long expected) throws Exception {
        try (var admin = Admin.create(Map.of("bootstrap.servers", broker.bootstrap()))) {
            var offsets = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata()
                    .get(10, TimeUnit.SECONDS);
            var committed = offsets.get(new TopicPartition(topic, 0));
            assertEquals(expected, committed == null ? 0 : committed.offset());
        }
    }

    @Test
    void retryRewindsAndInvalidatesLaterAttempts() throws Exception {
        try (var transport = open()) {
            var a = event("job", "A");
            var b = event("job", "B");
            transport.publish("job", a);
            transport.publish("job", b);
            var first = receive(transport);
            var later = receive(transport);
            first.retry();
            assertThrows(IOException.class, later::ack);
            assertThrows(IOException.class, later::retry);
            var again = receive(transport);
            assertEquals(a, again.frame());
            again.ack();
            var next = receive(transport);
            assertEquals(b, next.frame());
            next.ack();
            assertCommitted(2);
        }
    }

    @Test
    void capacityLimitsUncommittedWorkAcrossAGap() throws Exception {
        try (var transport = new KafkaTransport(broker.bootstrap(), topic, group, 2)) {
            for (var id : List.of("A", "B", "C")) transport.publish("job", event("job", id));
            var gap = receive(transport);
            receive(transport).ack();
            assertTimeout(Duration.ofSeconds(2), () -> assertTrue(transport.poll(Duration.ofMillis(100)).isEmpty()));
            gap.ack();
            var next = receive(transport);
            assertEquals(event("job", "C"), next.frame());
            next.ack();
            assertCommitted(3);
        }
    }

    @Test
    void poisonGapCannotBlockAnotherPartitionsCommit() throws Exception {
        var two = topic + "-split";
        broker.topic(two, 2);
        var good = event("other", "A");
        Map<String, Object> settings = Map.of("bootstrap.servers", broker.bootstrap());
        try (var publisher = new KafkaProducer<>(settings, new StringSerializer(), new ByteArraySerializer());
             var transport = new KafkaTransport(broker.bootstrap(), two, group, 2);
             var admin = Admin.create(settings)) {
            publisher.send(new ProducerRecord<>(two, 0, "job", null)).get(10, TimeUnit.SECONDS);
            var poison = receive(transport);
            assertEquals(ByteString.EMPTY, poison.frame());
            publisher.send(new ProducerRecord<>(two, 1, "other", good.toByteArray())).get(10, TimeUnit.SECONDS);
            var next = receive(transport);
            assertEquals(good, next.frame());
            next.ack();
            var offsets = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata()
                    .get(10, TimeUnit.SECONDS);
            assertEquals(1, offsets.get(new TopicPartition(two, 1)).offset());
            var gap = offsets.get(new TopicPartition(two, 0));
            assertTrue(gap == null || gap.offset() == 0);
            poison.retry();
            assertEquals(ByteString.EMPTY, receive(transport).frame());
        }
    }

    @Test
    void largeEnvelopeRoundTripsAboveKafkaDefaults() throws Exception {
        var frame = new Envelope(Envelope.Kind.EVENT, "job", "large", "op",
                ByteString.copyFrom(new byte[2 * 1024 * 1024])).encode();
        try (var transport = open()) {
            transport.publish("job", frame);
            var received = receive(transport);
            assertEquals(frame, received.frame());
            received.ack();
        }
    }

    @Test
    void brokerReceivesTheExecutionKeyAndUnchangedFrame() throws Exception {
        var frame = event("job", "A");
        try (var transport = open()) {
            transport.publish("job", frame);
        }
        Map<String, Object> settings = Map.of("bootstrap.servers", broker.bootstrap(), "enable.auto.commit", false);
        try (var reader = new KafkaConsumer<>(settings, new StringDeserializer(), new ByteArrayDeserializer())) {
            var partition = new TopicPartition(topic, 0);
            reader.assign(List.of(partition));
            reader.seek(partition, 0);
            var records = reader.poll(Duration.ofSeconds(15));
            assertEquals(1, records.count());
            var record = records.iterator().next();
            assertEquals("job", record.key());
            assertArrayEquals(frame.toByteArray(), record.value());
        }
    }

    @Test
    void publisherDiesBeforeRecordingConfirmationAndPostgresAdmitsOnlyOnce(@TempDir Path work) throws Exception {
        var child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), KafkaTransportTest.class.getName(),
                broker.bootstrap(), topic, group).inheritIO().start();
        try {
            assertTrue(child.waitFor(60, TimeUnit.SECONDS));
            assertEquals(86, child.exitValue());
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
        try (var fixture = DatabaseFixture.open(DatabaseFixture.Backend.POSTGRES, work);
             var transport = open()) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var store = new WorkerStore(db);
            var frame = event("job", "A");
            transport.publish("job", frame);
            for (var time : List.of(100L, 200L)) {
                var delivery = receive(transport);
                assertEquals(frame, delivery.frame());
                Handoff.receive(delivery, Envelope.Kind.EVENT, new Handoff.Sink() {
                    public void accept(Envelope input) throws IOException {
                        assertEquals(time == 100L, Handoff.admitEvent(store, input, time));
                    }

                    public void quarantine(ByteString bytes, String reason) { fail(reason); }
                });
            }
            assertCommitted(2);
            var pending = store.pending("job");
            assertEquals(1, pending.size());
            assertEquals(100L, pending.getFirst().receivedAt());
            assertEquals(frame, pending.getFirst().input().payload());
        }
    }

    public static void main(String[] args) throws Exception {
        try (var publisher = new KafkaTransport(args[0], args[1], args[2], 1)) {
            publisher.publish("job", event("job", "A"));
            Runtime.getRuntime().halt(86);
        }
    }
}
