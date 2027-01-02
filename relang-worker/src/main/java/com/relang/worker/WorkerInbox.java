package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.worker.WorkerStore.Entry;
import com.relang.worker.WorkerStore.Pending;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Serialize admission with receipt publication, even before an execution has a checkpoint. */
final class WorkerInbox {
    private WorkerInbox() {}

    static void lock(Connection connection, String execution) throws SQLException {
        // SQLite already owns the writer. PostgreSQL holds the conflicting row through commit.
        try (var sql = connection.prepareStatement("""
                INSERT INTO worker_inbox_owner (execution_id) VALUES (?)
                ON CONFLICT (execution_id) DO UPDATE SET execution_id = excluded.execution_id
                """)) {
            sql.setString(1, execution);
            sql.executeUpdate();
        }
    }

    static boolean admit(Connection connection, String execution, Entry input, long time, boolean control) throws SQLException {
        lock(connection, execution);
        if (control) {
            try (var query = connection.prepareStatement("SELECT 1 FROM worker_execution WHERE execution_id = ?")) {
                query.setString(1, execution);
                try (var rows = query.executeQuery()) {
                    if (!rows.next()) throw new SQLException("Control requires a committed start");
                }
            }
        }
        try (var sql = connection.prepareStatement("""
                SELECT payload FROM worker_inbox WHERE execution_id = ? AND record_id = ?
                UNION ALL
                SELECT payload FROM worker_record WHERE execution_id = ? AND record_id = ? AND kind = 'INPUT'
                """)) {
            sql.setString(1, execution);
            sql.setString(2, input.id());
            sql.setString(3, execution);
            sql.setString(4, input.id());
            try (var rows = sql.executeQuery()) {
                if (rows.next()) {
                    if (!input.payload().equals(ByteString.copyFrom(rows.getBytes(1)))) {
                        throw new WorkerStore.InputConflict();
                    }
                    return false;
                }
            }
        }
        try (var sql = connection.prepareStatement("""
                INSERT INTO worker_inbox (execution_id, record_id, payload, received_at, priority, position)
                SELECT ?, ?, ?, ?, ?, COALESCE(MAX(position), 0) + 1 FROM worker_inbox WHERE execution_id = ?
                """)) {
            sql.setString(1, execution);
            sql.setString(2, input.id());
            sql.setBytes(3, input.payload().toByteArray());
            sql.setLong(4, time);
            sql.setInt(5, control ? 1 : 0);
            sql.setString(6, execution);
            sql.executeUpdate();
            return true;
        }
    }

    static List<Pending> pending(Connection connection, String execution, boolean first) throws SQLException {
        var query = """
                SELECT record_id, payload, received_at FROM worker_inbox
                WHERE execution_id = ? AND rejected = 0 ORDER BY priority DESC, position
                """;
        try (var sql = connection.prepareStatement(first ? query + " LIMIT 1" : query)) {
            sql.setString(1, execution);
            try (var rows = sql.executeQuery()) {
                var entries = new ArrayList<Pending>();
                while (rows.next()) {
                    var input = new Entry(rows.getString(1), ByteString.copyFrom(rows.getBytes(2)));
                    entries.add(new Pending(input, rows.getLong(3)));
                }
                return List.copyOf(entries);
            }
        }
    }

    static boolean priority(Connection connection, String execution, Entry input) throws SQLException {
        try (var sql = connection.prepareStatement("""
                SELECT priority FROM worker_inbox WHERE execution_id = ? AND record_id = ?
                """)) {
            sql.setString(1, execution);
            sql.setString(2, input.id());
            try (var row = sql.executeQuery()) {
                if (!row.next()) throw new SQLException("Missing pending input");
                return row.getInt(1) == 1;
            }
        }
    }

    static boolean reject(Connection connection, String execution, Entry input) throws SQLException {
        lock(connection, execution);
        var head = pending(connection, execution, true);
        if (head.isEmpty() || !head.getFirst().input().equals(input)) return false;
        return rejectSelected(connection, execution, input);
    }

    /** Caller holds the owner lock and has rechecked the selected entry. */
    static boolean rejectSelected(Connection connection, String execution, Entry input) throws SQLException {
        try (var sql = connection.prepareStatement("""
                UPDATE worker_inbox SET rejected = 1 WHERE execution_id = ? AND record_id = ?
                """)) {
            sql.setString(1, execution);
            sql.setString(2, input.id());
            return sql.executeUpdate() == 1;
        }
    }

    static void consume(Connection connection, String execution, Entry input) throws SQLException {
        var head = pending(connection, execution, true);
        if (head.isEmpty()) {
            try (var query = connection.prepareStatement("""
                    SELECT 1 FROM worker_inbox WHERE execution_id = ? AND record_id = ?
                    """)) {
                query.setString(1, execution);
                query.setString(2, input.id());
                try (var rows = query.executeQuery()) {
                    if (rows.next()) throw new SQLException("Input was rejected");
                }
            }
            return;
        }
        if (!head.getFirst().input().equals(input)) throw new SQLException("Expected the first pending input");
        consumeSelected(connection, execution, input);
    }

    static void consumeSelected(Connection connection, String execution, Entry input) throws SQLException {
        try (var sql = connection.prepareStatement("""
                DELETE FROM worker_inbox WHERE execution_id = ? AND record_id = ? AND rejected = 0 AND payload = ?
                """)) {
            sql.setString(1, execution);
            sql.setString(2, input.id());
            sql.setBytes(3, input.payload().toByteArray());
            if (sql.executeUpdate() != 1) throw new SQLException("Lost pending input");
        }
    }
}
