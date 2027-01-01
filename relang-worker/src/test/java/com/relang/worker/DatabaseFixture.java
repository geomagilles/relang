package com.relang.worker;

import org.postgresql.ds.PGSimpleDataSource;
import org.sqlite.SQLiteDataSource;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** An isolated, reconnectable database for one test, including child JVMs. */
final class DatabaseFixture implements AutoCloseable {
    enum Backend { SQLITE, POSTGRES }

    private final Path directory;
    private final String container = "relang-test-" + UUID.randomUUID();
    private final String password = UUID.randomUUID().toString();
    private String url;
    private boolean started;
    private boolean volumeCreated;

    private DatabaseFixture(Path directory) {
        this.directory = directory;
    }

    static DatabaseFixture open(Backend backend, Path directory) throws Exception {
        if (backend == Backend.SQLITE) {
            var fixture = new DatabaseFixture(directory);
            fixture.url = "jdbc:sqlite:" + directory.resolve("worker.db").toAbsolutePath();
            return fixture;
        }
        return postgres(directory, "postgres:17");
    }

    static DatabaseFixture pgmq(Path directory) throws Exception {
        return postgres(directory, "ghcr.io/pgmq/pg17-pgmq:v1.8.1");
    }

    private static DatabaseFixture postgres(Path directory, String image) throws Exception {
        var fixture = new DatabaseFixture(directory);
        try {
            fixture.docker("volume", "create", fixture.container);
            fixture.volumeCreated = true;
            fixture.started = true;
            fixture.docker("run", "--detach", "--rm", "--name", fixture.container,
                    "--volume", fixture.container + ":/var/lib/postgresql/data",
                    "--publish", "127.0.0.1::5432", "--env", "POSTGRES_PASSWORD", image);
            var endpoint = fixture.docker("port", fixture.container, "5432/tcp");
            fixture.url = "jdbc:postgresql://" + endpoint + "/postgres";
            fixture.awaitStartup();
            return fixture;
        } catch (Exception failure) {
            try {
                fixture.close();
            } catch (Exception cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    DataSource source() {
        return source(url, password);
    }

    static DataSource source(String url, String password) {
        if (url.startsWith("jdbc:sqlite:")) {
            var sqlite = new SQLiteDataSource();
            sqlite.setUrl(url);
            return sqlite;
        }
        var postgres = new PGSimpleDataSource();
        postgres.setUrl(url);
        postgres.setUser("postgres");
        postgres.setPassword(password);
        postgres.setConnectTimeout(3);
        return postgres;
    }

    void configureChild(ProcessBuilder process) {
        process.environment().put("WORKER_TEST_URL", url);
        process.environment().put("WORKER_TEST_PASSWORD", password);
    }

    private void awaitStartup() throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        var dataSource = source();
        while (true) {
            try (var connection = dataSource.getConnection()) {
                if (connection.isValid(2)) return;
            } catch (SQLException failure) {
                if (System.nanoTime() >= deadline) throw failure;
            }
            if (System.nanoTime() >= deadline) throw new IOException("PostgreSQL startup timed out");
            Thread.sleep(150);
        }
    }

    private String docker(String... args) throws Exception {
        var output = directory.resolve("docker.log");
        var builder = new ProcessBuilder("docker");
        builder.command().addAll(java.util.List.of(args));
        builder.environment().put("POSTGRES_PASSWORD", password);
        var process = builder.redirectError(ProcessBuilder.Redirect.INHERIT).redirectOutput(output.toFile()).start();
        try {
            if (!process.waitFor(120, TimeUnit.SECONDS)) throw new IOException("Docker timed out");
            if (process.exitValue() != 0) throw new IOException("Docker failed running " + args[0]);
            return Files.readString(output).strip();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    @Override
    public void close() throws Exception {
        try {
            if (started) docker("rm", "--force", "--volumes", container);
        } finally {
            if (volumeCreated) docker("volume", "rm", container);
        }
    }
}
