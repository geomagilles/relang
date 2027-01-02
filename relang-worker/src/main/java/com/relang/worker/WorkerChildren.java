package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProtocol;
import com.relang.proto.StepProtos.ChildReported;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepState;
import com.relang.worker.WorkerStore.Entry;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

/** RFC 037. When touching two owners, always acquire the ancestor before the descendant. */
public final class WorkerChildren {
    private final WorkerDatabase db;
    private final WorkerStore store;
    private final WorkerEngine engine;
    private final ByteString module;

    WorkerChildren(WorkerDatabase db, WorkerStore store, WorkerEngine engine, ByteString module) {
        this.db = db;
        this.store = store;
        this.engine = engine;
        this.module = module;
    }

    static void install(Statement sql) throws SQLException {
        sql.executeUpdate("""
                CREATE TABLE worker_spawn (
                    parent_id TEXT NOT NULL REFERENCES worker_execution(execution_id),
                    child_id TEXT PRIMARY KEY, ordinal BIGINT NOT NULL, deadline BIGINT,
                    status TEXT NOT NULL CHECK(status IN ('WAITING','RUNNING','PREVENTED','REPORTED','CLOSED')),
                    cancel_sent INTEGER NOT NULL DEFAULT 0, UNIQUE(parent_id,ordinal)
                )
                """);
        sql.executeUpdate("""
                CREATE TABLE worker_child_fault (
                    execution_id TEXT NOT NULL REFERENCES worker_execution(execution_id),
                    record_id TEXT NOT NULL, child_id TEXT NOT NULL, reason TEXT NOT NULL,
                    PRIMARY KEY(execution_id, record_id)
                )
                """);
        sql.executeUpdate("""
                CREATE TABLE worker_child_terminal (
                    child_id TEXT PRIMARY KEY REFERENCES worker_execution(execution_id),
                    closed_at BIGINT NOT NULL
                )
                """);
    }

    static void verify(Statement sql) throws SQLException {
        sql.executeQuery("SELECT parent_id,child_id,ordinal,deadline,status,cancel_sent FROM worker_spawn LIMIT 0").close();
        sql.executeQuery("SELECT execution_id,record_id,child_id,reason FROM worker_child_fault LIMIT 0").close();
        sql.executeQuery("SELECT child_id,closed_at FROM worker_child_terminal LIMIT 0").close();
    }

    public record Failure(String recordId, String childId, String reason) {}

    /** Permanent input faults. The corresponding original frame remains in quarantine. */
    public List<Failure> failures(String execution) throws SQLException {
        WorkerStore.checkId(execution);
        return db.transaction(c -> {
            WorkerJournal.check(c);
            var faults = new java.util.ArrayList<Failure>();
            try (var sql = c.prepareStatement("""
                    SELECT record_id,child_id,reason FROM worker_child_fault WHERE execution_id=? ORDER BY record_id
                    """)) {
                sql.setString(1, execution);
                try (var rows = sql.executeQuery()) {
                    while (rows.next()) faults.add(new Failure(rows.getString(1), rows.getString(2), rows.getString(3)));
                }
            }
            return List.copyOf(faults);
        });
    }

    static void fault(Connection c, String execution, Entry input, StepRequest request, String reason) throws SQLException {
        var child = request.hasChildReported() ? request.getChildReported().getOperationId() : execution;
        update(c, "INSERT INTO worker_child_fault VALUES(?,?,?,?)", execution, input.id(), child, reason);
    }

    static boolean reservedId(String id) {
        try {
            var uuid = UUID.fromString(id);
            return uuid.version() == 3 && uuid.toString().equalsIgnoreCase(id);
        } catch (IllegalArgumentException ordinaryName) {
            return false;
        }
    }

    private static int update(Connection c, String statement, Object... args) throws SQLException {
        try (var sql = c.prepareStatement(statement)) {
            for (int i = 0; i < args.length; i++) sql.setObject(i + 1, args[i]);
            return sql.executeUpdate();
        }
    }

    private static void enqueue(Connection c, String execution, StepRequest request, long now) throws SQLException {
        var event = WorkerLoop.event(execution, "child-" + UUID.randomUUID(), request);
        WorkerInbox.admit(c, execution, new Entry(event.messageId(), event.encode()), now, request.hasCancel());
    }

    private static void outcome(Connection c, String parent, ChildReported.Builder report, long now) throws SQLException {
        enqueue(c, parent, StepRequest.newBuilder().setChildReported(report).build(), now);
    }

    private static Long closedAt(Connection c, String child) throws SQLException {
        try (var sql = c.prepareStatement("SELECT closed_at FROM worker_child_terminal WHERE child_id=?")) {
            sql.setString(1, child);
            try (var rows = sql.executeQuery()) {
                return rows.next() ? rows.getLong(1) : null;
            }
        }
    }

    /** Project only committed operations. A child never updates the parent during its own step. */
    static void project(Connection c, StepState state, long now) throws SQLException {
        String parent = state.getExecutionId();
        if (state.hasChild() && (state.hasCanceled() || state.hasPanic() || state.hasResult())) {
            update(c, "INSERT INTO worker_child_terminal VALUES (?,?) ON CONFLICT DO NOTHING", parent, now);
        }
        for (var op : state.getOperationsList()) {
            var command = op.getCommand();
            if (!command.getIsSpawn()) continue;
            var child = command.getOperationId();
            update(c, """
                    INSERT INTO worker_spawn(parent_id,child_id,ordinal,deadline,status)
                    VALUES (?,?,?,?,'WAITING') ON CONFLICT(parent_id,ordinal) DO NOTHING
                    """, parent, child, op.getOrdinal(), command.hasDeadlineMillis() ? command.getDeadlineMillis() : null);
            if (op.getCancellationRequested()) {
                if (update(c, "UPDATE worker_spawn SET status='PREVENTED' WHERE child_id=? AND status='WAITING'", child) == 1) {
                    if (op.getReplyDigest().isEmpty()) {
                        outcome(c, parent, ChildReported.newBuilder().setOperationId(child).setCanceledAt(now), now);
                    }
                } else if (update(c, """
                        UPDATE worker_spawn SET cancel_sent=1 WHERE child_id=? AND status='RUNNING' AND cancel_sent=0
                        """, child) == 1) {
                    WorkerInbox.lock(c, child);
                    if (closedAt(c, child) == null) {
                        enqueue(c, child, StepRequest.newBuilder().setCancel(Continue.getDefaultInstance())
                                .setCanceledByParent(true).build(), now);
                    }
                }
            }
            if (!op.getReplyDigest().isEmpty()) {
                update(c, "UPDATE worker_spawn SET status='CLOSED' WHERE child_id=? AND status<>'PREVENTED'", child);
            }
        }
    }

    static java.util.Set<String> prevented(Connection c, String parent) throws SQLException {
        var result = new java.util.TreeSet<String>();
        try (var sql = c.prepareStatement("SELECT child_id FROM worker_spawn WHERE parent_id=? AND status='PREVENTED'")) {
            sql.setString(1, parent);
            try (var rows = sql.executeQuery()) {
                while (rows.next()) result.add(rows.getString(1));
            }
        }
        return result;
    }

    public boolean create(String parent, String child, long now) throws SQLException {
        WorkerStore.checkId(parent);
        WorkerStore.checkId(child);
        return db.transaction(c -> {
            WorkerJournal.check(c);
            WorkerInbox.lock(c, parent);
            if (WorkerSignals.stalled(c, parent) || WorkerJournal.limit(c, parent).isPresent()) return false;
            if (update(c, """
                    UPDATE worker_spawn SET status='RUNNING' WHERE parent_id=? AND child_id=?
                    AND status='WAITING' AND (deadline IS NULL OR deadline>?)
                    """, parent, child, now) == 0) return false;
            WorkerInbox.lock(c, child);
            var owner = store.load(c, parent).orElseThrow().state();
            var start = StepProtocol.childStart(owner, child, now).toBuilder().setDeferStart(true).build();
            var admission = engine.step(start);
            if (!admission.getState().hasStart()) throw new SQLException("Child admission cannot be retained");
            var input = new Entry("creation-" + UUID.randomUUID(), start.toByteString());
            var change = new WorkerStore.Commit(0, module, admission.getState(), input,
                    List.of(new Entry(input.id(), admission.toByteString())), List.of());
            if (!store.commit(c, change)) throw new SQLException("Unexpected existing child");
            enqueue(c, child, StepRequest.newBuilder().setResume(Continue.getDefaultInstance()).build(), now);
            return true;
        });
    }

    /** Consume no guest instruction. The parent applies the report in its own advance. */
    public boolean report(String parent, String child, long now) throws SQLException {
        WorkerStore.checkId(parent);
        WorkerStore.checkId(child);
        return db.transaction(c -> {
            WorkerJournal.check(c);
            WorkerInbox.lock(c, parent);
            var closed = closedAt(c, child);
            if (closed == null || update(c, """
                    UPDATE worker_spawn SET status='REPORTED' WHERE parent_id=? AND child_id=? AND status='RUNNING'
                    """, parent, child) == 0) return false;
            WorkerInbox.lock(c, child);
            var terminal = store.load(c, child).orElseThrow().state();
            var report = ChildReported.newBuilder().setOperationId(child);
            if (terminal.hasCanceled()) report.setCanceledAt(closed);
            else if (terminal.hasPanic()) report.setPanicId(terminal.getPanic().getPanicId());
            else if (terminal.hasResult()) report.setValue(terminal.getResult());
            else throw new SQLException("Missing child outcome");
            outcome(c, parent, report, now);
            return true;
        });
    }

    /** Select one eligible intent. The write transaction rechecks it against other workers. */
    public boolean poll(String parent, long now) throws SQLException {
        WorkerStore.checkId(parent);
        record Candidate(String child, boolean waiting) {}
        var next = db.transaction(c -> {
            WorkerJournal.check(c);
            try (var sql = c.prepareStatement("""
                    SELECT child_id,status FROM worker_spawn s LEFT JOIN worker_child_terminal t USING(child_id)
                    WHERE parent_id=? AND ((status='WAITING' AND (deadline IS NULL OR deadline>?))
                       OR (status='RUNNING' AND t.child_id IS NOT NULL)) ORDER BY ordinal LIMIT 1
                    """)) {
                sql.setString(1, parent);
                sql.setLong(2, now);
                try (var row = sql.executeQuery()) {
                    return row.next() ? new Candidate(row.getString(1), "WAITING".equals(row.getString(2))) : null;
                }
            }
        });
        if (next == null) return false;
        return next.waiting() ? create(parent, next.child(), now) : report(parent, next.child(), now);
    }
}
