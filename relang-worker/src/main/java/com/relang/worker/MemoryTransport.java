package com.relang.worker;

import com.google.protobuf.ByteString;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Deterministic, process-local delivery fixture. It provides no crash durability. */
public final class MemoryTransport implements Transport {
    private final int capacity;
    private final ArrayDeque<ByteString> ready = new ArrayDeque<>();
    private final LinkedHashSet<Attempt> active = new LinkedHashSet<>();
    private boolean closed;

    public MemoryTransport(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("Expected positive in-flight limit");
        this.capacity = capacity;
    }

    private void checkOpen() throws IOException {
        if (closed) throw new IOException("Transport closed");
    }

    @Override
    public synchronized void publish(String executionId, ByteString frame) throws IOException {
        checkOpen();
        WorkerStore.checkId(executionId);
        ready.addLast(Objects.requireNonNull(frame));
        notifyAll();
    }

    @Override
    public synchronized Optional<Delivery> poll(Duration timeout) throws IOException {
        checkOpen();
        if (timeout.isNegative()) throw new IllegalArgumentException("Negative poll timeout");
        long start = System.nanoTime();
        long budget = timeout.toNanos();
        while (ready.isEmpty() && active.size() < capacity) {
            long remaining = budget - (System.nanoTime() - start);
            if (remaining <= 0) return Optional.empty();
            try {
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("Poll interrupted", stopped);
            }
            checkOpen();
        }
        if (active.size() == capacity) return Optional.empty();
        var attempt = new Attempt(ready.removeFirst());
        active.add(attempt);
        return Optional.of(attempt);
    }

    /** Simulate a lost consumer without waiting on the clock. */
    public synchronized void expire() {
        for (var attempt : active) ready.addLast(attempt.frame);
        active.clear();
        notifyAll();
    }

    @Override
    public synchronized void close() {
        closed = true;
        expire();
    }

    private final class Attempt implements Delivery {
        private final ByteString frame;

        Attempt(ByteString frame) { this.frame = frame; }

        @Override public ByteString frame() { return frame; }
        @Override public void ack() throws IOException { settle(false); }
        @Override public void retry() throws IOException { settle(true); }

        private void settle(boolean retry) throws IOException {
            synchronized (MemoryTransport.this) {
                checkOpen();
                if (!active.remove(this)) throw new IOException("Stale delivery");
                if (retry) ready.addLast(frame);
                MemoryTransport.this.notifyAll();
            }
        }
    }
}
