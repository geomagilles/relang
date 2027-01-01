package com.relang.worker;

import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConnection;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;

/** JDBC transaction boundary for one worker deployment. See RFC 028. */
public final class WorkerDatabase {
    private static final int VERSION = 1;
    private final DataSource source;

    public WorkerDatabase(DataSource source) {
        this.source = Objects.requireNonNull(source);
    }

    /** Create an empty store or check an existing one. Never adopt unversioned worker tables. */
    public void migrate() throws SQLException {
        run(true, 10000, connection -> null);
    }

    @FunctionalInterface
    public interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    /** The callback borrows the connection. It must leave commit, rollback and close to this method. */
    public <T> T transaction(Work<T> work) throws SQLException {
        return run(false, 10000, Objects.requireNonNull(work));
    }

    // A poll must not wait for the normal writer timeout.
    <T> T tryTransaction(Work<T> work) throws SQLException {
        return run(false, 0, work);
    }

    private <T> T run(boolean migrate, int busyMillis, Work<T> work) throws SQLException {
        try (var connection = source.getConnection()) {
            if (!connection.getAutoCommit()) {
                throw new SQLException("Worker connections must start in auto-commit mode");
            }
            boolean sqlite = switch (connection.getMetaData().getDatabaseProductName()) {
                case "SQLite" -> true;
                case "PostgreSQL" -> false;
                default -> throw new SQLException("Expected a PostgreSQL or SQLite worker database");
            };
            if (sqlite) return runSQLite(connection, migrate, busyMillis, work);
            connection.setAutoCommit(false);
            return execute(connection, migrate, false, busyMillis, work);
        }
    }

    private static <T> T execute(Connection connection, boolean migrate, boolean sqlite, int busyMillis, Work<T> work)
            throws SQLException {
        try {
            try (var sql = connection.createStatement()) {
                // SKIP LOCKED does not cover table locks. PostgreSQL zero disables timeouts.
                if (!sqlite && busyMillis == 0) sql.execute("SET LOCAL lock_timeout = '1ms'");
                if (migrate) initialize(sql, sqlite);
                checkVersion(sql, sqlite);
                if (migrate) {
                    // Refuse a partial restore even when its schema marker survived.
                    sql.executeQuery("SELECT execution_id FROM worker_inbox_owner LIMIT 0").close();
                    sql.executeQuery("SELECT execution_id, record_id, payload, received_at, position, priority, rejected FROM worker_inbox LIMIT 0").close();
                    sql.executeQuery("SELECT execution_id, revision, module, checkpoint FROM worker_execution LIMIT 0").close();
                    sql.executeQuery("SELECT execution_id, kind, record_id, revision, ordinal, payload FROM worker_record LIMIT 0").close();
                }
            }
            var result = work.run(connection);
            connection.commit();
            return result;
        } catch (SQLException | RuntimeException | Error failure) {
            try {
                connection.rollback();
            } catch (SQLException rollback) {
                failure.addSuppressed(rollback);
            }
            throw failure;
        }
    }

    private static <T> T runSQLite(Connection connection, boolean migrate, int busyMillis, Work<T> work) throws SQLException {
        try (var sql = connection.createStatement()) {
            sql.execute("PRAGMA busy_timeout = " + busyMillis);
            sql.execute("PRAGMA foreign_keys = ON");
        }
        // Acquire the writer before the version read. A deferred read-to-write
        // upgrade can deadlock against another process despite busy_timeout.
        var config = connection.unwrap(SQLiteConnection.class).getConnectionConfig();
        var original = config.getTransactionMode();
        config.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
        try {
            try {
                connection.setAutoCommit(false);
            } catch (SQLException failure) {
                // Xerial clears this flag before BEGIN. If BEGIN fails there is
                // no transaction for the pooled handle to roll back on close.
                config.setAutoCommit(true);
                throw failure;
            }
            // The driver starts another transaction after commit or rollback. Avoid
            // competing for a second writer lock after the durable commit.
            config.setTransactionMode(SQLiteConfig.TransactionMode.DEFERRED);
            return execute(connection, migrate, true, busyMillis, work);
        } finally {
            config.setTransactionMode(original);
        }
    }

    private static void checkVersion(Statement sql, boolean sqlite) throws SQLException {
        var query = "SELECT singleton, version FROM worker_schema" + (sqlite ? "" : " FOR SHARE");
        try (var rows = sql.executeQuery(query)) {
            if (!rows.next() || !"1".equals(rows.getString(1))
                    || !Integer.toString(VERSION).equals(rows.getString(2)) || rows.next()) {
                throw new SQLException("Unsupported worker schema version");
            }
        }
    }

    private static void initialize(Statement sql, boolean sqlite) throws SQLException {
        // Serialize first deployment before any PostgreSQL table exists to lock.
        if (!sqlite) sql.execute("SELECT pg_advisory_xact_lock(1919249505, 28)");
        var query = sqlite
                ? "SELECT 1 FROM sqlite_schema WHERE name = 'worker_schema'"
                : "SELECT 1 WHERE to_regclass('worker_schema') IS NOT NULL";
        try (var existing = sql.executeQuery(query)) {
            if (existing.next()) return;
        }

        var bytes = sqlite ? "BLOB" : "BYTEA";
        sql.executeUpdate("""
                CREATE TABLE worker_schema (
                    singleton INTEGER PRIMARY KEY CHECK (singleton = 1),
                    version INTEGER NOT NULL
                )
                """);
        sql.executeUpdate("""
                CREATE TABLE worker_execution (
                    execution_id TEXT NOT NULL PRIMARY KEY,
                    revision BIGINT NOT NULL CHECK (revision > 0),
                    module %1$s NOT NULL,
                    checkpoint %1$s NOT NULL
                )
                """.formatted(bytes));
        sql.executeUpdate("""
                CREATE TABLE worker_record (
                    execution_id TEXT NOT NULL REFERENCES worker_execution(execution_id),
                    kind TEXT NOT NULL,
                    record_id TEXT NOT NULL,
                    revision BIGINT NOT NULL CHECK (revision > 0),
                    ordinal INTEGER NOT NULL CHECK (ordinal >= 0),
                    payload %s NOT NULL,
                    PRIMARY KEY (execution_id, kind, record_id),
                    UNIQUE (execution_id, kind, revision, ordinal)
                )
                """.formatted(bytes));
        sql.executeUpdate("""
                CREATE TABLE worker_inbox_owner (
                    execution_id TEXT NOT NULL PRIMARY KEY
                )
                """);
        sql.executeUpdate("""
                CREATE TABLE worker_inbox (
                    execution_id TEXT NOT NULL REFERENCES worker_inbox_owner(execution_id),
                    record_id TEXT NOT NULL,
                    payload %s NOT NULL,
                    received_at BIGINT NOT NULL,
                    priority INTEGER NOT NULL CHECK (priority IN (0, 1)),
                    rejected INTEGER NOT NULL DEFAULT 0 CHECK (rejected IN (0, 1)),
                    position BIGINT NOT NULL CHECK (position > 0),
                    PRIMARY KEY (execution_id, record_id),
                    UNIQUE (execution_id, position)
                )
                """.formatted(bytes));
        sql.executeUpdate("INSERT INTO worker_schema (singleton, version) VALUES (1, " + VERSION + ")");
    }
}
