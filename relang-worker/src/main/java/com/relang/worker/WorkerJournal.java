package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.proto.StepProtos.ResourceDiagnostic;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HexFormat;

/** RFC 034. Emission survives even when evaluation or its commit fails. */
final class WorkerJournal {
    private final WorkerDatabase db;

    WorkerJournal(WorkerDatabase db) throws SQLException {
        this.db = db;
        db.transaction(connection -> {
            boolean sqlite = connection.getMetaData().getDatabaseProductName().equals("SQLite");
            try (var sql = connection.createStatement()) {
                if (!sqlite) sql.execute("SELECT pg_advisory_xact_lock(1919249505, 34)");
                boolean install;
                try (var rows = sql.executeQuery(sqlite
                        ? "SELECT 1 FROM sqlite_schema WHERE name = 'worker_loop_schema'"
                        : "SELECT 1 WHERE to_regclass('worker_loop_schema') IS NOT NULL")) {
                    install = !rows.next();
                }
                if (install) {
                    sql.executeUpdate("""
                            CREATE TABLE worker_loop_schema (
                                singleton INTEGER PRIMARY KEY CHECK (singleton = 1),
                                version INTEGER NOT NULL, module_id TEXT
                            )
                            """);
                    sql.executeUpdate("""
                            CREATE TABLE worker_emission (
                                execution_id TEXT NOT NULL, record_id TEXT NOT NULL,
                                emitted_at BIGINT NOT NULL, received_at BIGINT NOT NULL,
                                position BIGINT NOT NULL, priority INTEGER NOT NULL,
                                PRIMARY KEY (execution_id, record_id)
                            )
                            """);
                    sql.executeUpdate("""
                            CREATE TABLE worker_quarantine (
                                digest TEXT PRIMARY KEY, frame %s NOT NULL, reason TEXT NOT NULL
                            )
                            """.formatted(sqlite ? "BLOB" : "BYTEA"));
                    sql.executeUpdate("""
                            CREATE TABLE worker_limit (
                                execution_id TEXT NOT NULL REFERENCES worker_execution(execution_id),
                                record_id TEXT NOT NULL, diagnostic %s NOT NULL, active INTEGER NOT NULL,
                                PRIMARY KEY(execution_id, record_id)
                            )
                            """.formatted(sqlite ? "BLOB" : "BYTEA"));
                    WorkerOutbox.create(sql);
                    WorkerTimers.create(sql);
                    WorkerActions.create(sql);
                    WorkerChildren.install(sql);
                    WorkerSignals.install(sql, sqlite);
                    sql.executeUpdate("""
                            CREATE TABLE worker_policy (
                                execution_id TEXT PRIMARY KEY, diagnostic %1$s, linked %1$s, children %1$s,
                                echo_timeout BIGINT NOT NULL CHECK (echo_timeout >= 0)
                            )
                            """.formatted(sqlite ? "BLOB" : "BYTEA"));
                    sql.executeUpdate("INSERT INTO worker_loop_schema(singleton, version) VALUES (1, 5)");
                }
                check(connection);
                sql.executeQuery("SELECT execution_id, record_id, emitted_at, received_at, position, priority FROM worker_emission LIMIT 0").close();
                sql.executeQuery("SELECT digest, frame, reason FROM worker_quarantine LIMIT 0").close();
                sql.executeQuery("SELECT execution_id, record_id, diagnostic, active FROM worker_limit LIMIT 0").close();
                WorkerOutbox.verify(sql);
                WorkerTimers.verify(sql);
                WorkerActions.verify(sql);
                WorkerChildren.verify(sql);
                WorkerSignals.verify(sql);
                sql.executeQuery("SELECT execution_id, diagnostic, linked, children, echo_timeout FROM worker_policy LIMIT 0").close();
            }
            return null;
        });
    }

    void bind(String module) throws SQLException {
        db.transaction(connection -> {
            try (var bind = connection.prepareStatement("""
                    UPDATE worker_loop_schema SET module_id = ?
                    WHERE version = 5 AND (module_id IS NULL OR module_id = ?)
                    """)) {
                bind.setString(1, module);
                bind.setString(2, module);
                if (bind.executeUpdate() != 1) throw new SQLException("Incompatible worker deployment");
            }
            return null;
        });
    }

    static void check(Connection connection) throws SQLException {
        try (var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT singleton, version FROM worker_loop_schema")) {
            if (!rows.next() || !"1".equals(rows.getString(1)) || !"5".equals(rows.getString(2)) || rows.next()) {
                throw new SQLException("Unsupported worker loop schema");
            }
        }
    }

    static void retain(Connection c, String execution, String id, ResourceDiagnostic diagnostic, boolean active) throws SQLException {
        try (var sql = c.prepareStatement("INSERT INTO worker_limit VALUES(?,?,?,?) ON CONFLICT DO NOTHING")) {
            sql.setString(1, execution);
            sql.setString(2, id);
            sql.setBytes(3, diagnostic.toByteArray());
            sql.setInt(4, active ? 1 : 0);
            sql.executeUpdate();
        }
    }

    static void retireLimit(Connection c, String execution) throws SQLException {
        try (var sql = c.prepareStatement("UPDATE worker_limit SET active=0 WHERE execution_id=? AND active=1")) {
            sql.setString(1, execution);
            sql.executeUpdate();
        }
    }

    static java.util.Optional<ResourceDiagnostic> limit(Connection c, String execution) throws SQLException {
        try (var sql = c.prepareStatement("SELECT diagnostic FROM worker_limit WHERE execution_id=? AND active=1")) {
            sql.setString(1, execution);
            try (var row = sql.executeQuery()) {
                return !row.next() ? java.util.Optional.empty()
                        : java.util.Optional.of(ResourceDiagnostic.parseFrom(row.getBytes(1)));
            } catch (com.google.protobuf.InvalidProtocolBufferException malformed) {
                throw new SQLException("Malformed resource diagnostic", malformed);
            }
        }
    }

    static void pin(Connection connection, String execution, String id, long time) throws SQLException {
        try (var sql = connection.prepareStatement("""
                INSERT INTO worker_emission(execution_id, record_id, emitted_at, received_at, position, priority)
                SELECT execution_id, record_id, ?, received_at, position, priority FROM worker_inbox
                WHERE execution_id = ? AND record_id = ? ON CONFLICT (execution_id, record_id) DO NOTHING
                """)) {
            sql.setLong(1, time);
            sql.setString(2, execution);
            sql.setString(3, id);
            sql.executeUpdate();
        }
    }

    static long emission(Connection connection, String execution, String id) throws SQLException {
        try (var sql = connection.prepareStatement(
                "SELECT emitted_at FROM worker_emission WHERE execution_id = ? AND record_id = ?")) {
            sql.setString(1, execution);
            sql.setString(2, id);
            try (var row = sql.executeQuery()) {
                if (!row.next()) throw new SQLException("Missing worker emission");
                return row.getLong(1);
            }
        }
    }

    static void quarantine(Connection connection, ByteString frame, String reason) throws SQLException {
        try (var sql = connection.prepareStatement("""
                INSERT INTO worker_quarantine(digest, frame, reason) VALUES (?, ?, ?)
                ON CONFLICT (digest) DO NOTHING
                """)) {
            sql.setString(1, digest(frame));
            sql.setBytes(2, frame.toByteArray());
            sql.setString(3, reason);
            sql.executeUpdate();
        }
    }

    static String digest(ByteString bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
