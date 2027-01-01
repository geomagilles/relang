package com.relang.worker;

import com.google.protobuf.ByteString;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** RFC 033. One connection lifetime fences all delivery tags. Reopen after failure. */
public final class RabbitTransport implements Transport {
    private static final String RETRIES = "relang-retries";
    private static final int LAST_RETRY = 12;
    private final Delay delay;
    private final String queue;
    private final Connection connection;
    private final Channel sender;
    private final Channel receiver;
    private final ArrayDeque<Attempt> ready = new ArrayDeque<>();
    private final AtomicBoolean returned = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile boolean stopped;
    private boolean consuming;

    public RabbitTransport(String uri, String queue, int capacity) throws IOException {
        this(uri, queue, capacity, Thread::sleep);
    }

    @FunctionalInterface
    interface Delay {
        void pause(long millis) throws InterruptedException;
    }

    RabbitTransport(String uri, String queue, int capacity, Delay delay) throws IOException {
        this.delay = delay;
        if (!queue.matches("[A-Za-z0-9_-]{1,200}") || capacity < 1 || capacity > 65535) {
            throw new IllegalArgumentException("Invalid RabbitMQ destination or prefetch");
        }
        this.queue = queue;
        connection = connect(uri);
        try {
            sender = connection.createChannel();
            receiver = connection.createChannel();
            var options = Map.<String, Object>of("x-queue-type", "quorum", "x-delivery-limit", -1);
            sender.queueDeclare(queue, true, false, false, options);
            sender.queueDeclare(queue + ".dead", true, false, false, options);
            sender.confirmSelect();
            sender.addReturnListener(message -> returned.set(true));
            receiver.basicQos(capacity);
            receiver.addShutdownListener(cause -> stop());
        } catch (IOException | RuntimeException failure) {
            connection.abort(1000);
            throw new IOException("RabbitMQ startup failed", failure);
        }
    }

    // An outbound publisher must never prefetch from the runner's queue.
    private void subscribe() throws IOException {
        synchronized (receiver) {
            checkOpen();
            if (consuming) return;
            try {
                receiver.basicConsume(queue, false, (tag, delivery) -> {
                    var headers = delivery.getProperties().getHeaders();
                    Object count = headers == null ? null : headers.get(RETRIES);
                    int retries = count instanceof Integer n && n >= 0 ? n : 0;
                    var attempt = new Attempt(delivery.getEnvelope().getDeliveryTag(),
                            ByteString.copyFrom(delivery.getBody()), retries);
                    synchronized (ready) {
                        if (!stopped) ready.add(attempt);
                        ready.notifyAll();
                    }
                }, tag -> stop());
                consuming = true;
            } catch (IOException | RuntimeException failure) {
                close();
                throw new IOException("RabbitMQ subscription failed", failure);
            }
        }
    }

    private static Connection connect(String uri) throws IOException {
        var factory = new ConnectionFactory();
        try {
            var address = new URI(uri);
            factory.setUri(address);
            if ("amqps".equalsIgnoreCase(address.getScheme())) {
                factory.useSslProtocol(SSLContext.getDefault());
                factory.enableHostnameVerification();
            }
        } catch (URISyntaxException | GeneralSecurityException | IllegalArgumentException invalid) {
            throw new IOException("Invalid RabbitMQ connection settings");
        }
        factory.setAutomaticRecoveryEnabled(false);
        factory.setConnectionTimeout(10000);
        factory.setHandshakeTimeout(10000);
        factory.setMaxInboundMessageBodySize(Envelope.MAX_FRAME_BYTES + 1024);
        try {
            return factory.newConnection();
        } catch (TimeoutException failure) {
            throw new IOException("RabbitMQ connection timed out", failure);
        }
    }

    private void stop() {
        synchronized (ready) {
            stopped = true;
            ready.clear();
            ready.notifyAll();
        }
    }

    private void checkOpen() throws IOException {
        if (stopped || closed.get() || !connection.isOpen() || !receiver.isOpen()) {
            throw new IOException("RabbitMQ transport closed or disconnected");
        }
    }

    @Override
    public void publish(String executionId, ByteString frame) throws IOException {
        WorkerStore.checkId(executionId);
        if (frame.size() > Envelope.MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("RabbitMQ frame exceeds 64 MiB");
        }
        send(queue, frame, 0);
    }

    private synchronized void send(String destination, ByteString frame, int retries) throws IOException {
        checkOpen();
        var properties = new AMQP.BasicProperties.Builder().deliveryMode(2)
                .headers(Map.of(RETRIES, retries)).build();
        try {
            // RabbitMQ sends basic.return before the confirm for an unroutable mandatory publish.
            returned.set(false);
            sender.basicPublish("", destination, true, properties, frame.toByteArray());
            sender.waitForConfirmsOrDie(10000);
            if (returned.get()) throw new IOException("Unroutable RabbitMQ publication");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            close();
            throw new IOException("Interrupted awaiting RabbitMQ confirmation", stopped);
        } catch (TimeoutException | IOException | RuntimeException failure) {
            close();
            throw new IOException("RabbitMQ publication unconfirmed", failure);
        }
    }

    @Override
    public Optional<Delivery> poll(Duration timeout) throws IOException {
        if (timeout.isNegative()) throw new IllegalArgumentException("Negative poll timeout");
        long start = System.nanoTime();
        long budget = timeout.toNanos();
        subscribe();
        synchronized (ready) {
            while (true) {
                checkOpen();
                if (!ready.isEmpty()) return Optional.of(ready.remove());
                long remaining = budget - (System.nanoTime() - start);
                if (remaining <= 0) return Optional.empty();
                try {
                    TimeUnit.NANOSECONDS.timedWait(ready, remaining);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("RabbitMQ poll interrupted", interrupted);
                }
            }
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        stop();
        connection.abort(1000);
    }

    private final class Attempt implements Delivery {
        private final long tag;
        private final ByteString frame;
        private final int retries;
        private final AtomicBoolean used = new AtomicBoolean();

        Attempt(long tag, ByteString frame, int retries) {
            this.tag = tag;
            this.frame = frame;
            this.retries = retries;
        }

        public ByteString frame() { return frame; }
        public void ack() throws IOException { settle(false); }
        public void retry() throws IOException { settle(true); }

        private void settle(boolean retry) throws IOException {
            if (!used.compareAndSet(false, true)) throw new IOException("Inactive RabbitMQ delivery");
            checkOpen();
            try {
                if (retry) {
                    delay.pause(250L << Math.min(6, retries));
                    int next = Math.min(LAST_RETRY - 1, retries) + 1;
                    send(next == LAST_RETRY ? queue + ".dead" : queue, frame, next);
                }
                synchronized (receiver) {
                    checkOpen();
                    receiver.basicAck(tag, false);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                close();
                throw new IOException("RabbitMQ retry interrupted", interrupted);
            } catch (IOException | RuntimeException failure) {
                close();
                throw new IOException("RabbitMQ settlement failed", failure);
            }
        }
    }
}
