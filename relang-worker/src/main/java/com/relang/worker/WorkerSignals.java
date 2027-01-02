package com.relang.worker;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import com.relang.worker.WorkerStore.Entry;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;
import java.util.UUID;

/** RFC 038. Core owns nominal validation, deduplication semantics and FIFO selection. */
final class WorkerSignals {
    private WorkerSignals() {}

    static void install(Statement sql, boolean sqlite) throws SQLException {
        sql.executeUpdate("""
                CREATE TABLE worker_signal_receipt (
                    execution_id TEXT NOT NULL, signal_id TEXT NOT NULL, record_id TEXT NOT NULL,
                    kind TEXT NOT NULL DEFAULT 'EVIDENCE' CHECK(kind='EVIDENCE'),
                    PRIMARY KEY(execution_id,signal_id),
                    FOREIGN KEY(execution_id,kind,record_id) REFERENCES worker_record(execution_id,kind,record_id)
                )
                """);
        sql.executeUpdate("""
                CREATE TABLE worker_signal_replay (
                    execution_id TEXT NOT NULL, record_id TEXT NOT NULL, signal_id TEXT NOT NULL, payload %s NOT NULL,
                    PRIMARY KEY(execution_id,record_id),
                    FOREIGN KEY(execution_id,signal_id) REFERENCES worker_signal_receipt(execution_id,signal_id)
                )
                """.formatted(sqlite ? "BLOB" : "BYTEA"));
        sql.executeUpdate("""
                CREATE TABLE worker_stalled (
                    execution_id TEXT PRIMARY KEY, record_id TEXT NOT NULL, reason TEXT NOT NULL,
                    FOREIGN KEY(execution_id,record_id) REFERENCES worker_inbox(execution_id,record_id) ON DELETE CASCADE
                )
                """);
        sql.executeUpdate("""
                CREATE TABLE worker_match_ready (
                    execution_id TEXT PRIMARY KEY REFERENCES worker_execution(execution_id)
                )
                """);
    }

    static void verify(Statement sql) throws SQLException {
        sql.executeQuery("SELECT execution_id, signal_id, record_id, kind FROM worker_signal_receipt LIMIT 0").close();
        sql.executeQuery("SELECT execution_id, signal_id, record_id, payload FROM worker_signal_replay LIMIT 0").close();
        sql.executeQuery("SELECT execution_id, record_id, reason FROM worker_stalled LIMIT 0").close();
        sql.executeQuery("SELECT execution_id FROM worker_match_ready LIMIT 0").close();
    }

    static Optional<StepResponse> park(Connection c, String execution, Entry input, String reason) throws SQLException {
        try (var sql = c.prepareStatement("INSERT INTO worker_stalled VALUES(?,?,?)")) {
            sql.setString(1, execution);
            sql.setString(2, input.id());
            sql.setString(3, reason);
            sql.executeUpdate();
        }
        return Optional.empty();
    }

    static boolean stalled(Connection c, String execution) throws SQLException {
        try (var sql = c.prepareStatement("SELECT 1 FROM worker_stalled WHERE execution_id=?")) {
            sql.setString(1, execution);
            try (var rows = sql.executeQuery()) {
                return rows.next();
            }
        }
    }

    static void release(Connection c, String execution) throws SQLException {
        try (var sql = c.prepareStatement("DELETE FROM worker_stalled WHERE execution_id=?")) {
            sql.setString(1, execution);
            sql.executeUpdate();
        }
    }

    static Optional<StepResponse> receipt(Connection c, String execution, String signal) throws SQLException {
        try (var sql = c.prepareStatement("""
                SELECT payload FROM worker_signal_receipt JOIN worker_record USING(execution_id,kind,record_id)
                WHERE execution_id=? AND signal_id=?
                """)) {
            sql.setString(1, execution);
            sql.setString(2, signal);
            try (var row = sql.executeQuery()) {
                return !row.next() ? Optional.empty() : Optional.of(StepResponse.parseFrom(row.getBytes(1)));
            } catch (InvalidProtocolBufferException corrupt) {
                throw new SQLException("Malformed signal receipt", corrupt);
            }
        }
    }

    /** Preserve message identity even for valid retries that did not create an execution revision. */
    static boolean replayed(Connection c, Envelope input) throws SQLException {
        try (var sql = c.prepareStatement("SELECT payload FROM worker_signal_replay WHERE execution_id=? AND record_id=?")) {
            sql.setString(1, input.executionId());
            sql.setString(2, input.messageId());
            try (var rows = sql.executeQuery()) {
                if (!rows.next()) return false;
                if (!ByteString.copyFrom(rows.getBytes(1)).equals(input.encode())) throw new WorkerStore.InputConflict();
                return true;
            }
        }
    }

    static StepResponse replay(Connection c, String execution, Entry input, String signal) throws SQLException {
        var original = receipt(c, execution, signal).orElseThrow(() -> new SQLException("Missing signal receipt"));
        try (var sql = c.prepareStatement("INSERT INTO worker_signal_replay VALUES(?,?,?,?)")) {
            sql.setString(1, execution);
            sql.setString(2, input.id());
            sql.setString(3, signal);
            sql.setBytes(4, input.payload().toByteArray());
            sql.executeUpdate();
        }
        WorkerInbox.consumeSelected(c, execution, input);
        return original;
    }

    static void project(Connection c, StepState state, Entry input, StepResponse result) throws SQLException {
        var execution = state.getExecutionId();
        if (!result.getAcceptedSignalId().isEmpty()) {
            try (var sql = c.prepareStatement("""
                    INSERT INTO worker_signal_receipt(execution_id,signal_id,record_id) VALUES(?,?,?)
                    """)) {
                sql.setString(1, execution);
                sql.setString(2, result.getAcceptedSignalId());
                sql.setString(3, input.id());
                sql.executeUpdate();
            }
        }
        try (var sql = c.prepareStatement(StepProgram.nextSignal(state) == null
                ? "DELETE FROM worker_match_ready WHERE execution_id=?"
                : "INSERT INTO worker_match_ready VALUES(?) ON CONFLICT DO NOTHING")) {
            sql.setString(1, execution);
            sql.executeUpdate();
        }
    }

    static boolean enqueue(Connection c, WorkerStore store, String execution, long now) throws SQLException {
        WorkerJournal.check(c);
        WorkerInbox.lock(c, execution);
        if (stalled(c, execution) || WorkerPolicy.error(c, execution).isPresent() || WorkerJournal.limit(c, execution).isPresent()) return false;
        var snapshot = store.load(c, execution);
        if (snapshot.isEmpty()) return false;
        var next = StepProgram.nextSignal(snapshot.get().state());
        if (next == null) return false;
        for (var pending : WorkerInbox.pending(c, execution, false)) {
            if (WorkerLoop.decode(Envelope.decode(pending.input().payload())).hasSignalMatched()) return false;
        }
        var request = StepRequest.newBuilder().setSignalMatched(next).build();
        var event = WorkerLoop.event(execution, "match-" + UUID.randomUUID(), request);
        return WorkerInbox.admit(c, execution, new Entry(event.messageId(), event.encode()), now, false);
    }
}
