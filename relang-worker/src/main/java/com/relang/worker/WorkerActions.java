package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProgram;
import com.relang.nodes.ActionBinding;
import com.relang.nodes.ActionRunner;
import com.relang.nodes.ActionRunner.Request;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.*;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** RFC 036. Only an attempt committed under the execution lock permits provider I/O. */
public final class WorkerActions {
    private final WorkerDatabase db;
    private final WorkerStore store;
    private final WorkerEngine engine;

    WorkerActions(WorkerDatabase db, WorkerStore store, WorkerEngine engine) {
        this.db = db;
        this.store = store;
        this.engine = engine;
    }

    static void create(Statement sql) throws SQLException {
        sql.executeUpdate("""
                CREATE TABLE worker_action (
                    execution_id TEXT NOT NULL, operation_id TEXT NOT NULL, record_id TEXT NOT NULL,
                    received BIGINT NOT NULL, eligible BIGINT NOT NULL, turn BIGINT NOT NULL DEFAULT 0,
                    status TEXT NOT NULL CHECK(status IN ('READY','UNKNOWN','OUTCOME','DONE')),
                    attempt_id TEXT, attempts INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(execution_id, operation_id),
                    FOREIGN KEY(execution_id, record_id) REFERENCES worker_outbox(execution_id, record_id)
                )
                """);
        sql.executeUpdate("""
                CREATE TABLE worker_attempt (
                    attempt_id TEXT PRIMARY KEY, execution_id TEXT NOT NULL, operation_id TEXT NOT NULL,
                    started_at BIGINT NOT NULL, verdict TEXT, evidence TEXT, observed_at BIGINT,
                    FOREIGN KEY(execution_id, operation_id) REFERENCES worker_action(execution_id, operation_id)
                )
                """);
    }

    static void verify(Statement sql) throws SQLException {
        sql.executeQuery("SELECT execution_id, operation_id, record_id, received, eligible, turn, status, attempt_id, attempts FROM worker_action LIMIT 0").close();
        sql.executeQuery("SELECT attempt_id, execution_id, operation_id, started_at, verdict, evidence, observed_at FROM worker_attempt LIMIT 0").close();
    }

    private static int update(Connection c, String statement, Object... args) throws SQLException {
        try (var sql = c.prepareStatement(statement)) {
            for (int i = 0; i < args.length; i++) sql.setObject(i + 1, args[i]);
            return sql.executeUpdate();
        }
    }

    /** Return true only for the first durable acceptance. */
    public boolean receive(Transport.Delivery delivery, long now) throws IOException {
        class Sink implements Handoff.Sink {
            boolean fresh;

            public void accept(Envelope input) throws IOException {
                try {
                    fresh = db.transaction(c -> admit(c, input, now));
                } catch (WrongRoute wrong) {
                    throw new IOException("Route this command to its own handler", wrong);
                } catch (WorkerStore.InputConflict invalid) {
                    throw new Handoff.Conflict("Unrecognized action command");
                } catch (SQLException failure) {
                    throw new IOException(failure);
                }
            }

            public void quarantine(ByteString frame, String reason) throws IOException {
                try {
                    db.transaction(c -> {
                        WorkerJournal.check(c);
                        WorkerJournal.quarantine(c, frame, reason);
                        return null;
                    });
                } catch (SQLException failure) {
                    throw new IOException(failure);
                }
            }
        }
        var sink = new Sink();
        Handoff.receive(delivery, Envelope.Kind.COMMAND, sink);
        return sink.fresh;
    }

    private static final class WrongRoute extends SQLException {}

    private boolean admit(Connection c, Envelope input, long now) throws SQLException {
        WorkerJournal.check(c);
        var execution = input.executionId();
        WorkerInbox.lock(c, execution);
        try (var query = c.prepareStatement("""
                SELECT payload FROM worker_outbox JOIN worker_record USING(execution_id, kind, record_id)
                WHERE execution_id = ? AND record_id = ? AND operation_id = ? AND claimed = 1
                """)) {
            query.setString(1, execution);
            query.setString(2, input.messageId());
            query.setString(3, input.operationId());
            try (var row = query.executeQuery()) {
                if (!row.next() || !input.encode().equals(ByteString.copyFrom(row.getBytes(1)))) {
                    throw new WorkerStore.InputConflict();
                }
            }
        }
        var state = store.load(c, execution).orElseThrow().state();
        var op = operation(state, input.operationId());
        if (op.getQueued() || !linked(op)) throw new WrongRoute();
        if (!op.getReplyDigest().isEmpty() || op.getCancellationRequested()) return false;
        return update(c, """
                INSERT INTO worker_action(execution_id,operation_id,record_id,received,eligible,status)
                VALUES(?,?,?,?,?,'READY') ON CONFLICT DO NOTHING
                """, execution, input.operationId(), input.messageId(), now, now) == 1;
    }

    static boolean linked(StepOperation op) {
        return !op.getCommand().getIsSpawn() && !op.getCommand().getBindingVersion().isEmpty();
    }

    static StepOperation operation(StepState state, String id) {
        return state.getOperationsList().stream().filter(op -> op.getCommand().getOperationId().equals(id))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown action"));
    }

    static Set<String> reserved(Connection c, String execution) throws SQLException {
        var ids = new TreeSet<String>();
        try (var sql = c.prepareStatement("SELECT operation_id FROM worker_action WHERE execution_id=? AND status IN ('UNKNOWN','OUTCOME')")) {
            sql.setString(1, execution);
            try (var rows = sql.executeQuery()) {
                while (rows.next()) ids.add(rows.getString(1));
            }
        }
        return ids;
    }

    private record Work(Request request, boolean reconcile, int count) {}

    boolean run(String execution, ActionRunner.Provider provider, long now) throws SQLException, IOException {
        return run(execution, provider, () -> now);
    }

    /** A crash or IOException leaves UNKNOWN. The next invocation must reconcile, even after closure. */
    public boolean run(String execution, ActionRunner.Provider provider, java.util.function.LongSupplier clock) throws SQLException, IOException {
        WorkerStore.checkId(execution);
        java.util.Objects.requireNonNull(provider);
        var work = db.transaction(c -> reserve(c, execution, clock));
        if (work == null) return false;
        var verdict = ActionRunner.run(provider, work.request(), work.reconcile());
        if (verdict instanceof ActionRunner.Unknown) return false;
        long observed = clock.getAsLong();
        return db.transaction(c -> finish(c, work, verdict, observed));
    }

    private Work reserve(Connection c, String execution, java.util.function.LongSupplier clock) throws SQLException {
        WorkerJournal.check(c);
        WorkerInbox.lock(c, execution);
        var snapshot = store.load(c, execution);
        if (snapshot.isEmpty()) return null;
        var state = snapshot.get().state();
        boolean blocked = state.getBlockersCount() != 0 || state.getReconciliationReady()
                || WorkerSignals.stalled(c, execution) || WorkerPolicy.error(c, execution).isPresent() || WorkerJournal.limit(c, execution).isPresent();
        long now = clock.getAsLong();
        Work selected = null;
        try (var query = c.prepareStatement("""
                SELECT operation_id,record_id,attempt_id,attempts,status FROM worker_action
                WHERE execution_id=? AND (status='UNKNOWN' OR (status='READY' AND eligible<=?))
                ORDER BY turn, received, operation_id
                """)) {
            query.setString(1, execution);
            query.setLong(2, now);
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    var op = operation(state, rows.getString(1));
                    var command = op.getCommand();
                    boolean reconcile = rows.getString(5).equals("UNKNOWN");
                    if (!reconcile && (blocked || op.getCancellationRequested() || command.getDeadlineMillis() <= now)) continue;
                    var attempt = reconcile ? rows.getString(3) : UUID.randomUUID().toString();
                    selected = new Work(new Request(execution, rows.getString(2), attempt, command),
                            reconcile, rows.getInt(4) + (reconcile ? 0 : 1));
                    break;
                }
            }
        }
        if (selected == null) return null;
        var request = selected.request();
        update(c, """
                UPDATE worker_action SET status='UNKNOWN', attempt_id=?, attempts=?,
                turn=(SELECT MAX(turn)+1 FROM worker_action WHERE execution_id=?)
                WHERE execution_id=? AND operation_id=?
                """, request.attemptId(), selected.count(), execution, execution, request.command().getOperationId());
        if (!selected.reconcile()) {
            update(c, """
                    INSERT INTO worker_attempt(attempt_id,execution_id,operation_id,started_at) VALUES(?,?,?,?)
                    """, request.attemptId(), execution, request.command().getOperationId(), now);
            WorkerTimers.refresh(c, state);
        }
        return selected;
    }

    private boolean finish(Connection c, Work work, ActionRunner.Verdict verdict, long now) throws SQLException {
        WorkerJournal.check(c);
        var request = work.request();
        var execution = request.executionId();
        var command = request.command();
        var id = command.getOperationId();
        WorkerInbox.lock(c, execution);
        boolean fenced = verdict instanceof ActionRunner.Fenced;
        String evidence = verdict instanceof ActionRunner.Fenced proof ? proof.evidence()
                : ((ActionRunner.Confirmed) verdict).evidence();
        // Another reconciliation may already have retired this exact attempt.
        if (update(c, """
                UPDATE worker_attempt SET verdict=?, evidence=?, observed_at=?
                WHERE attempt_id=? AND verdict IS NULL
                """, fenced ? "FENCED" : "CONFIRMED", evidence, now, request.attemptId()) == 0) return false;

        var state = store.load(c, execution).orElseThrow().state();
        var op = operation(state, id);
        if (fenced && !op.getCancellationRequested() && work.count() < command.getMaxAttempts()
                && now < command.getDeadlineMillis()) {
            long delay = command.getDelayMillis();
            long eligible = now > Long.MAX_VALUE - delay ? Long.MAX_VALUE : now + delay;
            update(c, "UPDATE worker_action SET status='READY', eligible=? WHERE attempt_id=?", eligible, request.attemptId());
            WorkerTimers.refresh(c, state);
            if (state.getReconciliationReady() && reserved(c, execution).isEmpty()) {
                enqueue(c, execution, StepRequest.newBuilder().setResume(Continue.getDefaultInstance()).build(), now);
            }
        } else {
            var event = StepRequest.newBuilder();
            if (verdict instanceof ActionRunner.Confirmed confirmed) {
                var value = confirmed.value();
                if (state.hasChild() && value.hasFailure()) {
                    var failure = (ReLangFailure) StateValueCodec.fromProto(value, null);
                    value = StateValueCodec.toProto(failure.withParent(state.getChild().getParentId()));
                }
                event.setCompletion(Completion.newBuilder().setOperationId(id).setValue(value));
                engine.validateReply(event.getCompletion(), state);
            } else {
                var failure = ActionBinding.failure(execution, id, now, command.getAction(), "Dispatch attempts exhausted");
                var terminal = StepProgram.noEffectFailure(state, op, now, failure);
                event.setNoEffect(NoEffect.newBuilder().setOperationId(id).setFailure(StateValueCodec.toProto(terminal)));
            }
            update(c, "UPDATE worker_action SET status='OUTCOME' WHERE attempt_id=?", request.attemptId());
            enqueue(c, execution, event.build(), now);
        }
        return true;
    }

    private static void enqueue(Connection c, String execution, StepRequest request, long now) throws SQLException {
        var input = WorkerLoop.event(execution, "action-" + UUID.randomUUID(), request);
        WorkerInbox.admit(c, execution, new WorkerStore.Entry(input.messageId(), input.encode()), now, false);
        if (request.hasNoEffect()) WorkerJournal.pin(c, execution, input.messageId(), now);
    }

    static void retire(Connection c, StepState state) throws SQLException {
        for (var op : state.getOperationsList()) {
            if (!linked(op) || op.getReplyDigest().isEmpty() && !op.getCancellationRequested()) continue;
            update(c, """
                    UPDATE worker_action SET status='DONE'
                    WHERE execution_id=? AND operation_id=? AND (status='READY' OR (status='OUTCOME' AND ?=1))
                    """, state.getExecutionId(), op.getCommand().getOperationId(), op.getReplyDigest().isEmpty() ? 0 : 1);
        }
    }
}
