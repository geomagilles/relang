package com.relang.worker;

import com.google.protobuf.InvalidProtocolBufferException;
import com.relang.proto.StepProtos.PolicyError;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;

/** Deployment defaults are pinned. A manual repair overrides future deadlines for this execution only. */
final class WorkerPolicy {
    private WorkerPolicy() {}

    static Optional<PolicyError> error(Connection connection, String execution) throws SQLException {
        try (var sql = connection.prepareStatement("SELECT diagnostic FROM worker_policy WHERE execution_id = ?")) {
            sql.setString(1, execution);
            try (var row = sql.executeQuery()) {
                if (!row.next()) return Optional.empty();
                var bytes = row.getBytes(1);
                return bytes == null ? Optional.empty() : Optional.of(PolicyError.parseFrom(bytes));
            } catch (InvalidProtocolBufferException invalid) {
                throw new SQLException("Malformed policy diagnostic", invalid);
            }
        }
    }

    static long timeout(Connection connection, String execution, long fallback) throws SQLException {
        try (var sql = connection.prepareStatement("SELECT echo_timeout FROM worker_policy WHERE execution_id = ?")) {
            sql.setString(1, execution);
            try (var row = sql.executeQuery()) {
                return row.next() ? row.getLong(1) : fallback;
            }
        }
    }

    static void block(Connection connection, String execution, PolicyError error, long timeout) throws SQLException {
        try (var sql = connection.prepareStatement("""
                INSERT INTO worker_policy(execution_id, diagnostic, echo_timeout) VALUES (?, ?, ?)
                ON CONFLICT (execution_id) DO UPDATE SET diagnostic = excluded.diagnostic
                """)) {
            sql.setString(1, execution);
            sql.setBytes(2, error.toByteArray());
            sql.setLong(3, timeout);
            sql.executeUpdate();
        }
    }

    static void clear(Connection connection, String execution, long timeout) throws SQLException {
        try (var sql = connection.prepareStatement("""
                UPDATE worker_policy SET diagnostic = NULL, echo_timeout = ?
                WHERE execution_id = ? AND diagnostic IS NOT NULL
                """)) {
            sql.setLong(1, timeout);
            sql.setString(2, execution);
            if (sql.executeUpdate() == 0) throw new SQLException("Execution has no policy blocker");
        }
    }
}
