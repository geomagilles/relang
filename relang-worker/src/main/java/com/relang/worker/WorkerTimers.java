package com.relang.worker;

import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepState;
import com.relang.proto.StepProtos.Tick;
import com.relang.proto.StepProtos.TimerFired;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.UUID;

/** RFC 035. A searchable projection of Core state. Polling only appends explicit inputs. */
final class WorkerTimers {
    private WorkerTimers() {}

    static void create(Statement sql) throws SQLException {
        sql.executeUpdate("""
                CREATE TABLE worker_due (
                    execution_id TEXT NOT NULL REFERENCES worker_execution(execution_id),
                    operation_id TEXT NOT NULL, deadline BIGINT NOT NULL, ordinal BIGINT NOT NULL,
                    kind TEXT NOT NULL CHECK (kind IN ('TIMER', 'ACTION')),
                    PRIMARY KEY (execution_id, operation_id)
                )
                """);
        sql.executeUpdate("CREATE INDEX worker_by_deadline ON worker_due(deadline, execution_id)");
        sql.executeUpdate("""
                CREATE TABLE worker_clock_pending (
                    execution_id TEXT PRIMARY KEY, record_id TEXT NOT NULL,
                    FOREIGN KEY (execution_id, record_id) REFERENCES worker_inbox(execution_id, record_id)
                    ON DELETE CASCADE
                )
                """);
    }

    static void verify(Statement sql) throws SQLException {
        sql.executeQuery("SELECT execution_id, operation_id, deadline, ordinal, kind FROM worker_due LIMIT 0").close();
        sql.executeQuery("SELECT execution_id, record_id FROM worker_clock_pending LIMIT 0").close();
    }

    static void refresh(Connection connection, StepState state) throws SQLException {
        try (var remove = connection.prepareStatement("DELETE FROM worker_due WHERE execution_id = ?")) {
            remove.setString(1, state.getExecutionId());
            remove.executeUpdate();
        }
        try (var insert = connection.prepareStatement("""
                INSERT INTO worker_due(execution_id, operation_id, deadline, ordinal, kind) VALUES (?, ?, ?, ?, ?)
                """)) {
            insert.setString(1, state.getExecutionId());
            for (var timer : state.getTimersList()) {
                if (timer.getWithdrawn() || timer.getResolutionOrder() != 0) continue;
                var command = timer.getCommand();
                add(insert, command.getOperationId(), command.getDeadlineMillis(), timer.getOrdinal(), "TIMER");
            }
            var reserved = WorkerActions.reserved(connection, state.getExecutionId());
            var prevented = WorkerChildren.prevented(connection, state.getExecutionId());
            boolean closed = state.hasCanceled() || state.hasPanic() || state.getResult().hasFailure();
            for (var operation : state.getOperationsList()) {
                var command = operation.getCommand();
                if (!command.hasDeadlineMillis() || !operation.getReplyDigest().isEmpty()
                        || reserved.contains(command.getOperationId()) || closed) continue;
                if (command.getIsSpawn() ? prevented.contains(command.getOperationId())
                        : operation.getCancellationRequested()) continue;
                add(insert, command.getOperationId(), command.getDeadlineMillis(), operation.getOrdinal(), "ACTION");
            }
            insert.executeBatch();
        }
    }

    private static void add(PreparedStatement insert, String id, long deadline, long ordinal, String kind)
            throws SQLException {
        insert.setString(2, id);
        insert.setLong(3, deadline);
        insert.setLong(4, ordinal);
        insert.setString(5, kind);
        insert.addBatch();
    }

    static int enqueueDue(WorkerDatabase db, long now, int limit) throws SQLException {
        if (limit < 1) throw new IllegalArgumentException("Expected a positive scan limit");
        var candidates = db.transaction(connection -> {
            WorkerJournal.check(connection);
            var ids = new ArrayList<String>();
            try (var sql = connection.prepareStatement("""
                    SELECT d.execution_id FROM worker_due d
                    LEFT JOIN worker_clock_pending p USING (execution_id)
                    WHERE d.deadline <= ? AND p.record_id IS NULL
                    GROUP BY d.execution_id ORDER BY MIN(d.deadline), d.execution_id LIMIT ?
                    """)) {
                sql.setLong(1, now);
                sql.setInt(2, limit);
                try (var rows = sql.executeQuery()) {
                    while (rows.next()) ids.add(rows.getString(1));
                }
            }
            return ids;
        });
        int count = 0;
        for (String id : candidates) {
            if (db.transaction(connection -> observe(connection, id, now))) count++;
        }
        return count;
    }

    private static boolean observe(Connection connection, String execution, long now) throws SQLException {
        WorkerJournal.check(connection);
        WorkerInbox.lock(connection, execution);
        var request = StepRequest.newBuilder();
        try (var sql = connection.prepareStatement("""
                SELECT d.kind, d.operation_id FROM worker_due d
                LEFT JOIN worker_clock_pending p USING (execution_id)
                WHERE d.execution_id = ? AND d.deadline <= ? AND p.record_id IS NULL
                ORDER BY d.deadline, d.ordinal LIMIT 1
                """)) {
            sql.setString(1, execution);
            sql.setLong(2, now);
            try (var row = sql.executeQuery()) {
                if (!row.next()) return false;
                if ("TIMER".equals(row.getString(1))) {
                    request.setTimerFired(TimerFired.newBuilder().setOperationId(row.getString(2)).setFiredAt(now));
                } else {
                    request.setTick(Tick.newBuilder().setFiredAt(now));
                }
            }
        }
        String id = "clock-" + UUID.randomUUID();
        var input = WorkerLoop.event(execution, id, request.build());
        WorkerInbox.admit(connection, execution, new WorkerStore.Entry(id, input.encode()), now, false);
        try (var sql = connection.prepareStatement(
                "INSERT INTO worker_clock_pending(execution_id, record_id) VALUES (?, ?)")) {
            sql.setString(1, execution);
            sql.setString(2, id);
            sql.executeUpdate();
        }
        return true;
    }

    static void rejected(Connection connection, String execution, String id) throws SQLException {
        try (var sql = connection.prepareStatement(
                "DELETE FROM worker_clock_pending WHERE execution_id = ? AND record_id = ?")) {
            sql.setString(1, execution);
            sql.setString(2, id);
            sql.executeUpdate();
        }
    }
}
