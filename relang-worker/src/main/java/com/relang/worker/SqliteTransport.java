package com.relang.worker;

import com.google.protobuf.ByteString;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** RFC 030. A named destination in a migrated, file-backed worker database. */
public final class SqliteTransport implements Transport {
    private final WorkerDatabase database;
    private final String queue;
    private final long visibility;
    private final int capacity;
    private final Set<Attempt> active = new HashSet<>();
    private volatile boolean closed;

    public SqliteTransport(WorkerDatabase database, String queue, Duration visibility, int capacity)
            throws SQLException {
        WorkerStore.checkId(queue);
        if (visibility.toMillis() < 1 || visibility.getNano() % 1_000_000 != 0 || capacity < 1) {
            throw new IllegalArgumentException("Invalid visibility or capacity");
        }
        this.database = database;
        this.queue = queue;
        this.visibility = visibility.toMillis();
        this.capacity = capacity;
        database.transaction(connection -> {
            if (!"SQLite".equals(connection.getMetaData().getDatabaseProductName())) {
                throw new SQLException("Expected SQLite");
            }
            try (var sql = connection.createStatement()) {
                boolean install;
                try (var rows = sql.executeQuery("SELECT 1 FROM sqlite_schema WHERE name = 'worker_queue_schema'")) {
                    install = !rows.next();
                }
                if (install) {
                    sql.executeUpdate("""
                            CREATE TABLE worker_queue_schema (
                                singleton INTEGER PRIMARY KEY CHECK (singleton = 1),
                                version INTEGER NOT NULL
                            )
                            """);
                    sql.executeUpdate("""
                            CREATE TABLE worker_queue (
                                id INTEGER PRIMARY KEY,
                                queue TEXT NOT NULL,
                                frame BLOB NOT NULL,
                                available_at INTEGER NOT NULL,
                                lease TEXT
                            )
                            """);
                    sql.executeUpdate("CREATE INDEX worker_ready ON worker_queue(queue, available_at, id)");
                    sql.executeUpdate("INSERT INTO worker_queue_schema VALUES (1, 1)");
                }
                checkVersion(connection);
                sql.executeQuery("SELECT id, queue, frame, available_at, lease FROM worker_queue LIMIT 0").close();
            }
            return null;
        });
    }

    private static void checkVersion(Connection connection) throws SQLException {
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT singleton, version FROM worker_queue_schema")) {
            if (!rows.next() || !"1".equals(rows.getString(1)) || !"1".equals(rows.getString(2)) || rows.next()) {
                throw new SQLException("Unsupported SQLite queue version");
            }
        }
    }

    /** Borrow the same WorkerDatabase transaction as the checkpoint. Its commit confirms publication. */
    public void enqueue(Connection connection, String executionId, ByteString frame, long availableAtMillis)
            throws SQLException {
        WorkerStore.checkId(executionId);
        if (closed || connection.getAutoCommit()) throw new SQLException("Queue closed or outside a transaction");
        checkVersion(connection);
        try (var insert = connection.prepareStatement(
                "INSERT INTO worker_queue(queue, frame, available_at) VALUES (?, ?, ?)")) {
            insert.setString(1, queue);
            insert.setBytes(2, frame.toByteArray());
            insert.setLong(3, availableAtMillis);
            insert.executeUpdate();
        }
    }

    @Override
    public void publish(String executionId, ByteString frame) throws IOException {
        checkOpen();
        try {
            database.transaction(connection -> {
                enqueue(connection, executionId, frame, System.currentTimeMillis());
                return null;
            });
        } catch (SQLException failure) {
            throw new IOException("SQLite publish failed", failure);
        }
    }

    private void checkOpen() throws IOException {
        if (closed) throw new IOException("Transport closed");
    }

    @Override
    public synchronized Optional<Delivery> poll(Duration timeout) throws IOException {
        if (timeout.isNegative()) throw new IllegalArgumentException("Negative poll timeout");
        long start = System.nanoTime();
        long budget = timeout.toNanos();
        while (true) {
            checkOpen();
            long now = System.currentTimeMillis();
            active.removeIf(attempt -> attempt.expiry <= now);
            if (active.size() >= capacity) return Optional.empty();
            try {
                var attempt = database.tryTransaction(this::claim);
                if (attempt != null) {
                    active.add(attempt);
                    return Optional.of(attempt);
                }
            } catch (SQLException failure) {
                // SQLITE_BUSY including extended result codes.
                if ((failure.getErrorCode() & 255) != 5) throw new IOException("SQLite claim failed", failure);
            }
            long remaining = budget - (System.nanoTime() - start);
            if (remaining <= 0) return Optional.empty();
            try {
                TimeUnit.NANOSECONDS.timedWait(this, Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(25)));
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException("Poll interrupted", stopped);
            }
        }
    }

    private Attempt claim(Connection connection) throws SQLException {
        checkVersion(connection);
        long now = System.currentTimeMillis();
        long expiry = Math.addExact(now, visibility);
        String lease = UUID.randomUUID().toString();
        try (var sql = connection.prepareStatement("""
                UPDATE worker_queue SET lease = ?, available_at = ?
                WHERE id = (SELECT id FROM worker_queue WHERE queue = ? AND available_at <= ?
                            ORDER BY available_at, id LIMIT 1)
                RETURNING id, frame
                """)) {
            sql.setString(1, lease);
            sql.setLong(2, expiry);
            sql.setString(3, queue);
            sql.setLong(4, now);
            try (var row = sql.executeQuery()) {
                if (!row.next()) return null;
                return new Attempt(row.getLong(1), lease, expiry, ByteString.copyFrom(row.getBytes(2)));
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
        private final String lease;
        private final long expiry;
        private final ByteString frame;

        Attempt(long id, String lease, long expiry, ByteString frame) {
            this.id = id;
            this.lease = lease;
            this.expiry = expiry;
            this.frame = frame;
        }

        public ByteString frame() { return frame; }
        public void ack() throws IOException { settle(true); }
        public void retry() throws IOException { settle(false); }

        private void settle(boolean ack) throws IOException {
            synchronized (SqliteTransport.this) {
                checkOpen();
                if (!active.remove(this)) throw new IOException("Inactive delivery");
            }
            try {
                database.transaction(connection -> {
                    checkVersion(connection);
                    String operation = ack ? "DELETE FROM worker_queue"
                            : "UPDATE worker_queue SET lease = NULL, available_at = ?";
                    try (var sql = connection.prepareStatement(operation + " WHERE id = ? AND lease = ? AND available_at > ?")) {
                        int index = 1;
                        long now = System.currentTimeMillis();
                        // Keep retries behind ready work, even within the same clock tick.
                        if (!ack) sql.setLong(index++, now + 1);
                        sql.setLong(index++, id);
                        sql.setString(index++, lease);
                        sql.setLong(index, now);
                        if (sql.executeUpdate() != 1) throw new SQLException("Stale SQLite delivery");
                    }
                    return null;
                });
            } catch (SQLException failure) {
                throw new IOException("SQLite settlement failed", failure);
            }
        }
    }
}
