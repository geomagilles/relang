package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.proto.StepProtos.StepState;
import com.relang.worker.WorkerStore.Entry;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** Publication status for immutable intents. Only the oldest unconfirmed intent may be claimed. */
final class WorkerOutbox {
    private static final long LEASE_MILLIS = 30_000;
    private final WorkerDatabase database;

    WorkerOutbox(WorkerDatabase database) {
        this.database = database;
    }

    static void create(Statement sql) throws SQLException {
        sql.executeUpdate("""
                CREATE TABLE worker_outbox (
                    execution_id TEXT NOT NULL,
                    kind TEXT NOT NULL DEFAULT 'INTENT' CHECK (kind = 'INTENT'),
                    record_id TEXT NOT NULL,
                    operation_id TEXT NOT NULL,
                    withdrawn INTEGER NOT NULL DEFAULT 0 CHECK (withdrawn IN (0, 1)),
                    claimed INTEGER NOT NULL DEFAULT 0 CHECK (claimed IN (0, 1)),
                    sent INTEGER NOT NULL DEFAULT 0 CHECK (sent IN (0, 1)),
                    lease TEXT,
                    expires_at BIGINT,
                    PRIMARY KEY (execution_id, record_id),
                    FOREIGN KEY (execution_id, kind, record_id)
                        REFERENCES worker_record(execution_id, kind, record_id),
                    CHECK ((lease IS NULL AND expires_at IS NULL)
                        OR (lease IS NOT NULL AND expires_at IS NOT NULL AND sent = 0))
                )
                """);
        sql.executeUpdate("CREATE INDEX worker_unsent ON worker_outbox(execution_id, record_id) WHERE sent = 0");
    }

    static void verify(Statement sql) throws SQLException {
        sql.executeQuery("SELECT execution_id, kind, record_id, operation_id, withdrawn, claimed, sent, lease, expires_at FROM worker_outbox LIMIT 0").close();
    }

    static void append(Connection connection, String execution, List<Entry> intents) throws SQLException {
        if (intents.isEmpty()) return;
        if (connection.getAutoCommit()) throw new SQLException("Expected a worker transaction");
        try (var insert = connection.prepareStatement("INSERT INTO worker_outbox(execution_id, record_id, operation_id) VALUES (?, ?, ?)")) {
            insert.setString(1, execution);
            for (var entry : intents) {
                insert.setString(2, entry.id());
                insert.setString(3, Envelope.decode(entry.payload()).operationId());
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }

    /** The owner lock orders withdrawal against the first claim. Keep any earlier send evidence. */
    static void withdraw(Connection connection, StepState state) throws SQLException {
        try (var update = connection.prepareStatement("""
                UPDATE worker_outbox SET withdrawn = 1
                WHERE execution_id = ? AND operation_id = ? AND sent = 0 AND withdrawn = 0
                  AND (claimed = 0 OR ? = 1)
                """)) {
            update.setString(1, state.getExecutionId());
            for (var operation : state.getOperationsList()) {
                if (!operation.getCancellationRequested() && operation.getReplyDigest().isEmpty()) continue;
                update.setString(2, operation.getCommand().getOperationId());
                // A claimed command may already be in flight. Recover its original
                // delivery for reconciliation until a definitive outcome arrives.
                update.setInt(3, operation.getReplyDigest().isEmpty() && !WorkerActions.linked(operation) ? 0 : 1);
                update.addBatch();
            }
            update.executeBatch();
        }
    }

    static Set<String> unsent(Connection connection, String execution) throws SQLException {
        var ids = new TreeSet<String>();
        try (var sql = connection.prepareStatement("""
                SELECT operation_id FROM worker_outbox
                WHERE execution_id = ? AND claimed = 0 AND sent = 0 AND withdrawn = 0
                """)) {
            sql.setString(1, execution);
            try (var rows = sql.executeQuery()) {
                while (rows.next()) ids.add(rows.getString(1));
            }
        }
        return ids;
    }

    /** Return true only if this publisher confirmed and recorded the send under its own claim. */
    boolean relay(String execution, Transport transport, long nowMillis) throws IOException, SQLException {
        WorkerStore.checkId(execution);
        var claim = database.transaction(connection -> claim(connection, execution, nowMillis));
        if (claim == null) return false;
        try {
            transport.publish(execution, claim.frame());
        } catch (IOException | RuntimeException failure) {
            try {
                settle(claim, false);
            } catch (SQLException release) {
                failure.addSuppressed(release);
            }
            throw failure;
        }
        return settle(claim, true);
    }

    private record Claim(String execution, String id, String token, ByteString frame) {}

    private static Claim claim(Connection connection, String execution, long now) throws SQLException {
        WorkerJournal.check(connection);
        WorkerInbox.lock(connection, execution);
        if (WorkerSignals.stalled(connection, execution)) return null;
        // Check the lease only after selecting the head. Filtering leased rows here would skip a gap.
        Claim head;
        try (var select = connection.prepareStatement("""
                SELECT record_id, payload, expires_at, deadline FROM worker_outbox
                JOIN worker_record USING (execution_id, kind, record_id)
                LEFT JOIN worker_due USING (execution_id, operation_id)
                WHERE execution_id = ? AND sent = 0 AND withdrawn = 0 ORDER BY revision, worker_record.ordinal LIMIT 1
                """)) {
            select.setString(1, execution);
            try (var row = select.executeQuery()) {
                if (!row.next()) return null;
                long expiry = row.getLong(3);
                if (!row.wasNull() && expiry > now) return null;
                long deadline = row.getLong(4);
                if (!row.wasNull() && deadline <= now) return null;
                head = new Claim(execution, row.getString(1), UUID.randomUUID().toString(),
                        ByteString.copyFrom(row.getBytes(2)));
            }
        }
        try (var update = connection.prepareStatement("""
                UPDATE worker_outbox SET claimed = 1, lease = ?, expires_at = ?
                WHERE execution_id = ? AND record_id = ? AND sent = 0 AND (lease IS NULL OR expires_at <= ?)
                """)) {
            update.setString(1, head.token());
            update.setLong(2, now > Long.MAX_VALUE - LEASE_MILLIS ? Long.MAX_VALUE : now + LEASE_MILLIS);
            update.setString(3, execution);
            update.setString(4, head.id());
            update.setLong(5, now);
            return update.executeUpdate() == 1 ? head : null;
        }
    }

    private boolean settle(Claim claim, boolean sent) throws SQLException {
        return database.transaction(connection -> {
            WorkerJournal.check(connection);
            try (var update = connection.prepareStatement("""
                    UPDATE worker_outbox SET sent = ?, lease = NULL, expires_at = NULL
                    WHERE execution_id = ? AND record_id = ? AND lease = ?
                    """)) {
                update.setInt(1, sent ? 1 : 0);
                update.setString(2, claim.execution());
                update.setString(3, claim.id());
                update.setString(4, claim.token());
                return update.executeUpdate() == 1;
            }
        });
    }
}
