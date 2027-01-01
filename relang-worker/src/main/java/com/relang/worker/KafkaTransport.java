package com.relang.worker;

import com.google.protobuf.ByteString;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** RFC 032. Serial consumer operations and independently confirmed sends. */
public final class KafkaTransport implements Transport {
    private static final Duration LIMIT = Duration.ofSeconds(10);
    private static final int REQUEST_BYTES = Envelope.MAX_FRAME_BYTES + 1024 * 1024;
    private final String topic;
    private final int capacity;
    private final KafkaProducer<byte[], byte[]> producer;
    private final KafkaConsumer<byte[], byte[]> consumer;
    private final Map<TopicPartition, ArrayDeque<Attempt>> windows = new HashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean();

    public KafkaTransport(String bootstrap, String topic, String group, int capacity) throws IOException {
        if (capacity < 1 || topic.isBlank() || group.isBlank()) throw new IllegalArgumentException("Invalid subscription");
        this.topic = topic;
        this.capacity = capacity;
        try {
            consumer = new KafkaConsumer<>(Map.of("bootstrap.servers", bootstrap, "group.id", group,
                    "enable.auto.commit", false, "auto.offset.reset", "earliest",
                    "fetch.max.bytes", REQUEST_BYTES, "max.partition.fetch.bytes", REQUEST_BYTES,
                    "allow.auto.create.topics", false, "max.poll.records", 1),
                    new ByteArrayDeserializer(), new ByteArrayDeserializer());
            try {
                consumer.subscribe(List.of(topic), new ConsumerRebalanceListener() {
                    public void onPartitionsRevoked(Collection<TopicPartition> revoked) {
                        revoked.forEach(windows::remove);
                    }

                    public void onPartitionsAssigned(Collection<TopicPartition> assigned) {}
                });
                producer = new KafkaProducer<>(Map.of("bootstrap.servers", bootstrap, "acks", "all",
                        "enable.idempotence", true, "max.block.ms", 10000,
                        "max.request.size", REQUEST_BYTES, "buffer.memory", 2L * REQUEST_BYTES,
                        "request.timeout.ms", 10000, "delivery.timeout.ms", 30000),
                        new ByteArraySerializer(), new ByteArraySerializer());
            } catch (RuntimeException failure) {
                consumer.close(LIMIT);
                throw failure;
            }
        } catch (RuntimeException failure) {
            throw new IOException("Kafka startup failed", failure);
        }
    }

    private void checkOpen() throws IOException {
        if (closed.get()) throw new IOException("Transport closed");
    }

    @Override
    public void publish(String executionId, ByteString frame) throws IOException {
        checkOpen();
        WorkerStore.checkId(executionId);
        try {
            producer.send(new ProducerRecord<>(topic, executionId.getBytes(StandardCharsets.UTF_8),
                    frame.toByteArray())).get();
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted waiting for Kafka confirmation", stopped);
        } catch (ExecutionException | RuntimeException failure) {
            throw new IOException("Kafka send unconfirmed", failure);
        }
    }

    private boolean full() {
        return windows.values().stream().mapToInt(ArrayDeque::size).sum() >= capacity;
    }

    @Override
    public synchronized Optional<Delivery> poll(Duration timeout) throws IOException {
        checkOpen();
        if (timeout.isNegative()) throw new IllegalArgumentException("Negative poll timeout");
        try {
            // Maintain group membership even with a full window.
            boolean pause = full();
            if (pause) consumer.pause(consumer.assignment());
            else consumer.resume(consumer.paused());
            var records = consumer.poll(pause ? Duration.ZERO : timeout);
            checkOpen();
            if (records.isEmpty()) return Optional.empty();
            var record = records.iterator().next();
            var partition = new TopicPartition(topic, record.partition());
            if (full()) {
                // A rebalance can clear pauses during poll.
                consumer.seek(partition, record.offset());
                return Optional.empty();
            }
            var value = record.value() == null ? ByteString.EMPTY : ByteString.copyFrom(record.value());
            var attempt = new Attempt(partition, record.offset(), value);
            windows.computeIfAbsent(partition, ignored -> new ArrayDeque<>()).add(attempt);
            return Optional.of(attempt);
        } catch (RuntimeException failure) {
            throw new IOException("Kafka poll failed", failure);
        }
    }

    @Override
    public void close() throws IOException {
        if (!closed.compareAndSet(false, true)) return;
        try {
            consumer.wakeup();
            synchronized (this) {
                windows.clear();
                consumer.close(LIMIT);
            }
        } catch (RuntimeException failure) {
            throw new IOException("Kafka consumer close failed", failure);
        } finally {
            try {
                producer.close(LIMIT);
            } catch (RuntimeException failure) {
                throw new IOException("Kafka producer close failed", failure);
            }
        }
    }

    private final class Attempt implements Delivery {
        private final TopicPartition partition;
        private final long offset;
        private final ByteString frame;
        private boolean retained;

        Attempt(TopicPartition partition, long offset, ByteString frame) {
            this.partition = partition;
            this.offset = offset;
            this.frame = frame;
        }

        public ByteString frame() { return frame; }
        public void ack() throws IOException { settle(true); }
        public void retry() throws IOException { settle(false); }

        private void settle(boolean ack) throws IOException {
            synchronized (KafkaTransport.this) {
                checkOpen();
                var window = windows.get(partition);
                if (window == null || retained || !window.contains(this)) throw new IOException("Inactive Kafka delivery");
                try {
                    if (!ack) {
                        consumer.seek(partition, offset);
                        window.removeIf(item -> item.offset >= offset);
                        return;
                    }
                    retained = true;
                    if (window.getFirst() != this) return;
                    // Offsets can have broker-side holes. Only delivered records form this prefix.
                    long next = offset;
                    for (var item : window) {
                        if (!item.retained) break;
                        next = item.offset + 1;
                    }
                    consumer.commitSync(Map.of(partition, new OffsetAndMetadata(next)), LIMIT);
                    while (!window.isEmpty() && window.getFirst().retained) window.removeFirst();
                } catch (RuntimeException failure) {
                    // A commit may have succeeded. Replay from the gap with stable identities.
                    windows.remove(partition);
                    try {
                        consumer.seek(partition, window.getFirst().offset);
                    } catch (RuntimeException rewind) {
                        failure.addSuppressed(rewind);
                        KafkaTransport.this.close();
                    }
                    throw new IOException("Kafka settlement failed", failure);
                }
            }
        }
    }
}
