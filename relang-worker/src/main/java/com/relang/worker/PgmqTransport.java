package com.relang.worker;

import com.google.protobuf.ByteString;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** RFC 031. One dedicated logged queue in the shared pgmq schema. */
public final class PgmqTransport implements Transport {
    private final WorkerDatabase database;
    private final String queue;
    private final int seconds;
    private final int capacity;
    private final Set<Attempt> active = new HashSet<>();
    private volatile boolean closed;
    private boolean claiming;

    public PgmqTransport(WorkerDatabase database, String queue, Duration visibility, int capacity)
            throws SQLException {
        if (!queue.matches("[a-z][a-z0-9_]{0,46}")) throw new IllegalArgumentException("Invalid PGMQ queue name");
        if (visibility.getSeconds() < 1 || visibility.getSeconds() > Integer.MAX_VALUE
                || visibility.getNano() != 0 || capacity < 1) {
            throw new IllegalArgumentException("Expected positive whole seconds and capacity");
        }
        this.database = database;
        this.queue = queue;
        this.seconds = (int) visibility.getSeconds();
        this.capacity = capacity;
        database.transaction(connection -> {
            if (!"PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())) {
                throw new SQLException("PGMQ requires PostgreSQL");
            }
            try (var sql = connection.createStatement();
                 var row = sql.executeQuery("SELECT extversion FROM pg_catalog.pg_extension WHERE extname = 'pgmq'")) {
                checkVersion(row.next() ? row.getString(1) : null);
            }
            // Even IF NOT EXISTS index creation requires ownership and locks out writers.
            try (var lookup = connection.prepareStatement("SELECT 1 WHERE to_regclass(?) IS NULL")) {
                lookup.setString(1, "pgmq.q_" + queue);
                if (lookup.executeQuery().next()) {
                    try (var create = connection.prepareStatement("SELECT pgmq.create(?)")) {
                        create.setString(1, queue);
                        create.execute();
                    }
                }
            }
            try (var sql = connection.prepareStatement("""
                    SELECT 1 FROM pg_catalog.pg_class WHERE oid = to_regclass(?)
                    AND relpersistence = 'p' AND relkind = 'r'
                    """)) {
                sql.setString(1, "pgmq.q_" + queue);
                if (!sql.executeQuery().next()) throw new SQLException("Expected a durable ordinary PGMQ queue");
            }
            return null;
        });
    }

    static void checkVersion(String version) throws SQLException {
        if (!"1.8.1".equals(version)) {
            throw new SQLException("Required PGMQ extension 1.8.1, found " + (version == null ? "none" : version));
        }
    }

    /** Borrow the transaction holding the state update. Commit confirms publication. */
    public void enqueue(Connection connection, String executionId, ByteString frame) throws SQLException {
        WorkerStore.checkId(executionId);
        if (closed || connection.getAutoCommit()) throw new SQLException("Queue closed or outside a transaction");
        try (var sql = connection.prepareStatement("SELECT * FROM pgmq.send(?, to_jsonb(?::text))")) {
            sql.setString(1, queue);
            sql.setString(2, Base64.getEncoder().encodeToString(frame.toByteArray()));
            if (!sql.executeQuery().next()) throw new SQLException("Missing PGMQ message ID");
        }
    }

    @Override
    public void publish(String executionId, ByteString frame) throws IOException {
        try {
            database.transaction(connection -> {
                enqueue(connection, executionId, frame);
                return null;
            });
        } catch (SQLException failure) {
            throw new IOException("PGMQ publication failed", failure);
        }
    }

    private static ByteString unwrap(String json) {
        if (json != null && json.startsWith("\"") && json.endsWith("\"")) {
            String encoded = json.substring(1, json.length() - 1);
            try {
                byte[] bytes = Base64.getDecoder().decode(encoded);
                if (Base64.getEncoder().encodeToString(bytes).equals(encoded)) return ByteString.copyFrom(bytes);
            } catch (IllegalArgumentException malformed) {
                // Unexpected wrappers go to the host's quarantine path.
            }
        }
        return ByteString.copyFromUtf8(json == null ? "null" : json);
    }

    @Override
    public Optional<Delivery> poll(Duration timeout) throws IOException {
        if (timeout.isNegative()) throw new IllegalArgumentException("Negative poll timeout");
        long start = System.nanoTime();
        long budget = timeout.toNanos();
        while (true) {
            Set<Attempt> snapshot;
            synchronized (this) {
                if (closed) throw new IOException("Transport closed");
                if (claiming) return Optional.empty();
                claiming = true;
                snapshot = active.size() == capacity ? Set.copyOf(active) : Set.of();
            }
            // Never make shutdown or settlement wait for a connection.
            var expired = new HashSet<Attempt>();
            Attempt attempt = null;
            try {
                attempt = database.tryTransaction(connection -> {
                    for (var candidate : snapshot) {
                        if (!candidate.live(connection, false)) expired.add(candidate);
                    }
                    if (!snapshot.isEmpty() && expired.isEmpty()) return null;
                    return claim(connection);
                });
            } catch (SQLException failure) {
                if (!"55P03".equals(failure.getSQLState())) throw new IOException("PGMQ claim failed", failure);
            } finally {
                synchronized (this) {
                    active.removeAll(expired);
                    if (!closed && attempt != null) active.add(attempt);
                    claiming = false;
                }
            }
            synchronized (this) {
                if (closed) throw new IOException("Transport closed");
                if (attempt != null) return Optional.of(attempt);
                long remaining = budget - (System.nanoTime() - start);
                if (active.size() == capacity || remaining <= 0) return Optional.empty();
                try {
                    TimeUnit.NANOSECONDS.timedWait(this, Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(50)));
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Poll interrupted", stopped);
                }
            }
        }
    }

    private Attempt claim(Connection connection) throws SQLException {
        try (var sql = connection.prepareStatement("SELECT msg_id, read_ct, message::text FROM pgmq.read(?, ?, 1)")) {
            sql.setString(1, queue);
            sql.setInt(2, seconds);
            try (var rows = sql.executeQuery()) {
                if (!rows.next()) return null;
                return new Attempt(rows.getLong(1), rows.getInt(2), unwrap(rows.getString(3)));
            }
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        active.clear();
        notifyAll();
    }

    private final class Attempt implements Delivery {
        private final long id;
        private final int generation;
        private final ByteString frame;

        Attempt(long id, int generation, ByteString frame) {
            this.id = id;
            this.generation = generation;
            this.frame = frame;
        }

        public ByteString frame() { return frame; }
        public void ack() throws IOException { settle(true); }
        public void retry() throws IOException { settle(false); }

        private boolean live(Connection connection, boolean lock) throws SQLException {
            // Queue names are restricted to lowercase ASCII identifiers at construction.
            String query = "SELECT 1 FROM pgmq.q_" + queue
                    + " WHERE msg_id = ? AND read_ct = ? AND vt > clock_timestamp()"
                    + (lock ? " FOR UPDATE SKIP LOCKED" : "");
            try (var sql = connection.prepareStatement(query)) {
                sql.setLong(1, id);
                sql.setInt(2, generation);
                return sql.executeQuery().next();
            }
        }

        private void settle(boolean ack) throws IOException {
            synchronized (PgmqTransport.this) {
                if (!active.remove(this)) throw new IOException("Inactive PGMQ delivery");
            }
            try {
                database.transaction(connection -> {
                    if (!live(connection, true)) throw new SQLException("Stale PGMQ delivery");
                    String operation = ack ? "SELECT pgmq.delete(?, ?)" : "SELECT true FROM pgmq.set_vt(?, ?, 1)";
                    try (var sql = connection.prepareStatement(operation)) {
                        sql.setString(1, queue);
                        sql.setLong(2, id);
                        try (var rows = sql.executeQuery()) {
                            if (!rows.next() || !rows.getBoolean(1)) throw new SQLException("Missing PGMQ delivery");
                        }
                    }
                    return null;
                });
            } catch (SQLException failure) {
                throw new IOException("PGMQ settlement failed", failure);
            }
        }
    }
}
