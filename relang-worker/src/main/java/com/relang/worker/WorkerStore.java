package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepException;
import com.relang.proto.StepProtos.StepState;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Durable receipts and intents. Only trusted host code supplies compiled modules. */
public final class WorkerStore {
    /** Permanent identity conflict. Keep the existing bytes and quarantine the changed delivery. */
    public static final class InputConflict extends SQLException {
        InputConflict() { super("Conflicting input identity"); }
    }

    public enum Kind { INPUT, EVIDENCE, INTENT }

    public record Entry(String id, ByteString payload) {
        public Entry {
            checkId(id);
            Objects.requireNonNull(payload);
        }
    }

    static void checkId(String id) {
        if (id.length() > 1024 || id.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 1024) {
            throw new IllegalArgumentException("Worker ID exceeds 1024 UTF-8 bytes");
        }
        if (id.isBlank() || id.indexOf(0) >= 0 || !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(id)) {
            throw new IllegalArgumentException("Expected a nonblank Unicode identifier without NUL");
        }
    }

    public record Pending(Entry input, long receivedAt) {}

    /** Retain the first observation time and position on transport redelivery. */
    public boolean admit(String execution, Entry input, long receivedAt) throws SQLException {
        checkId(execution);
        return database.transaction(connection -> WorkerInbox.admit(connection, execution, input, receivedAt, false));
    }

    /** Trusted host controls such as cancellation and changing blockers precede queued replies. */
    public boolean admitControl(String execution, Entry input, long receivedAt) throws SQLException {
        checkId(execution);
        return database.transaction(connection -> WorkerInbox.admit(connection, execution, input, receivedAt, true));
    }

    /** Permanently reject a malformed head before evaluation. Never reject a temporarily blocked reply. */
    public boolean reject(String execution, Entry input) throws SQLException {
        checkId(execution);
        return database.transaction(connection -> WorkerInbox.reject(connection, execution, input));
    }

    public List<Pending> pending(String execution) throws SQLException {
        checkId(execution);
        return database.transaction(connection -> WorkerInbox.pending(connection, execution, false));
    }

    public record Snapshot(long revision, ByteString module, StepState state) {}

    /** Use revision zero for creation. Supply the entire immutable input envelope as the receipt payload. */
    public record Commit(long expectedRevision, ByteString module, StepState state, Entry input,
                         List<Entry> evidence, List<Entry> intents) {
        public Commit {
            Objects.requireNonNull(module);
            Objects.requireNonNull(state);
            Objects.requireNonNull(input);
            evidence = List.copyOf(evidence);
            intents = List.copyOf(intents);
        }
    }

    private final WorkerDatabase database;

    public WorkerStore(WorkerDatabase database) {
        this.database = Objects.requireNonNull(database);
    }

    public Optional<Snapshot> load(String execution) throws SQLException {
        return database.transaction(connection -> load(connection, execution));
    }

    public Optional<Snapshot> load(Connection connection, String execution) throws SQLException {
        checkId(execution);
        try (var query = connection.prepareStatement("""
                SELECT revision, module, checkpoint FROM worker_execution WHERE execution_id = ?
                """)) {
            query.setString(1, execution);
            try (var row = query.executeQuery()) {
                if (!row.next()) return Optional.empty();
                var module = ByteString.copyFrom(row.getBytes(2));
                var bytes = row.getBytes(3);
                try {
                    var state = StepState.parseFrom(bytes);
                    if (!execution.equals(state.getExecutionId()) || !java.util.Arrays.equals(bytes, state.toByteArray())) {
                        throw new SQLException("Invalid checkpoint identity or encoding");
                    }
                    validate(module, state);
                    return Optional.of(new Snapshot(row.getLong(1), module, state));
                } catch (IOException e) {
                    throw new SQLException("Unreadable checkpoint", e);
                }
            }
        }
    }

    private static void validate(ByteString module, StepState state) throws SQLException {
        try {
            WorkerEngine.load(module.toByteArray()).validate(state);
        } catch (IOException | StepException e) {
            throw new SQLException("Incompatible module or checkpoint", e);
        }
    }

    /** Reconstruct only the append-only prefix committed with this snapshot. */
    public List<Entry> records(Snapshot snapshot, Kind kind) throws SQLException {
        return records(snapshot.state().getExecutionId(), kind, snapshot.revision());
    }

    /** Latest history for inspection, independent of any previous snapshot. */
    public List<Entry> records(String execution, Kind kind) throws SQLException {
        return records(execution, kind, Long.MAX_VALUE);
    }

    private List<Entry> records(String execution, Kind kind, long through) throws SQLException {
        checkId(execution);
        return database.transaction(connection -> {
            try (var query = connection.prepareStatement("""
                    SELECT record_id, payload FROM worker_record
                    WHERE execution_id = ? AND kind = ? AND revision <= ? ORDER BY revision, ordinal
                    """)) {
                query.setString(1, execution);
                query.setString(2, kind.name());
                query.setLong(3, through);
                try (var rows = query.executeQuery()) {
                    var result = new ArrayList<Entry>();
                    while (rows.next()) result.add(new Entry(rows.getString(1), ByteString.copyFrom(rows.getBytes(2))));
                    return List.copyOf(result);
                }
            }
        });
    }

    public boolean commit(Commit change) throws SQLException {
        return database.transaction(connection -> commit(connection, change));
    }

    /** Join a WorkerDatabase transaction. Return false on replay. The owner must roll back on failure. */
    public boolean commit(Connection connection, Commit change) throws SQLException {
        return commit(connection, change, false);
    }

    boolean commit(Connection connection, Commit change, boolean selectedSignal) throws SQLException {
        if (connection.getAutoCommit()) throw new SQLException("Expected a worker transaction");
        long expected = change.expectedRevision();
        if (expected < 0 || expected == Long.MAX_VALUE) throw new SQLException("Invalid expected revision");
        checkId(change.state().getExecutionId());
        validate(change.module(), change.state());
        var execution = change.state().getExecutionId();
        long revision = expected + 1;
        WorkerInbox.lock(connection, execution);
        if (replayed(connection, execution, change)) return false;
        if (selectedSignal) WorkerInbox.consumeSelected(connection, execution, change.input());
        else WorkerInbox.consume(connection, execution, change.input());
        var sql = expected == 0 ? """
                INSERT INTO worker_execution (checkpoint, execution_id, module, revision)
                VALUES (?, ?, ?, 1) ON CONFLICT (execution_id) DO NOTHING
                """ : """
                UPDATE worker_execution SET checkpoint = ?, revision = revision + 1
                WHERE execution_id = ? AND module = ? AND revision = ?
                """;
        try (var write = connection.prepareStatement(sql)) {
            write.setBytes(1, change.state().toByteArray());
            write.setString(2, execution);
            write.setBytes(3, change.module().toByteArray());
            if (expected != 0) write.setLong(4, expected);
            if (write.executeUpdate() == 0) {
                throw new SQLException("Stale revision or changed module");
            }
        }
        append(connection, execution, revision, Kind.INPUT, List.of(change.input()));
        append(connection, execution, revision, Kind.EVIDENCE, change.evidence());
        append(connection, execution, revision, Kind.INTENT, change.intents());
        return true;
    }

    private static boolean replayed(Connection connection, String execution, Commit change) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT payload FROM worker_record JOIN worker_execution USING (execution_id)
                WHERE execution_id = ? AND kind = 'INPUT' AND record_id = ? AND module = ?
                """)) {
            query.setString(1, execution);
            query.setString(2, change.input().id());
            query.setBytes(3, change.module().toByteArray());
            try (var row = query.executeQuery()) {
                if (!row.next()) return false;
                if (!change.input().payload().equals(ByteString.copyFrom(row.getBytes(1)))) {
                    throw new InputConflict();
                }
                return true;
            }
        }
    }

    private static void append(Connection connection, String execution, long revision, Kind kind,
                               List<Entry> entries) throws SQLException {
        if (entries.isEmpty()) return;
        try (var insert = connection.prepareStatement("""
                INSERT INTO worker_record (execution_id, kind, record_id, revision, ordinal, payload)
                VALUES (?, ?, ?, ?, ?, ?)
                """)) {
            insert.setString(1, execution);
            insert.setString(2, kind.name());
            insert.setLong(4, revision);
            int ordinal = 0;
            for (var entry : entries) {
                insert.setString(3, entry.id());
                insert.setInt(5, ordinal++);
                insert.setBytes(6, entry.payload().toByteArray());
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }
}
