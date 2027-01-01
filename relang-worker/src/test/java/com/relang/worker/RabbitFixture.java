package com.relang.worker;

import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Isolated RabbitMQ broker on an ephemeral loopback port. */
final class RabbitFixture implements AutoCloseable {
    private final String container = "relang-rabbit-" + UUID.randomUUID();
    private final String password = UUID.randomUUID().toString();
    private final Path directory;
    private String uri;

    private RabbitFixture(Path directory) {
        this.directory = directory;
    }

    static RabbitFixture open(Path directory) throws Exception {
        var fixture = new RabbitFixture(directory);
        try {
            fixture.docker("run", "--detach", "--rm", "--name", fixture.container,
                    "--publish", "127.0.0.1::5672", "--env", "RABBITMQ_DEFAULT_USER=worker",
                    "--env", "RABBITMQ_DEFAULT_PASS", "rabbitmq:4.2.3");
            var endpoint = fixture.docker("port", fixture.container, "5672/tcp");
            fixture.uri = "amqp://worker:" + fixture.password + "@" + endpoint + "/%2f";
            long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (true) {
                try (var connection = fixture.connect()) {
                    if (connection.isOpen()) return fixture;
                } catch (IOException | TimeoutException failure) {
                    if (System.nanoTime() >= deadline) throw failure;
                }
                if (System.nanoTime() >= deadline) throw new IOException("RabbitMQ startup timed out");
                Thread.sleep(250);
            }
        } catch (Exception failure) {
            try {
                fixture.close();
            } catch (Exception cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    String uri() {
        return uri;
    }

    Connection connect() throws Exception {
        var factory = new ConnectionFactory();
        factory.setUri(uri);
        factory.setAutomaticRecoveryEnabled(false);
        factory.setConnectionTimeout(3000);
        factory.setHandshakeTimeout(3000);
        return factory.newConnection();
    }

    private String docker(String... args) throws Exception {
        var output = directory.resolve("rabbitmq.log");
        var builder = new ProcessBuilder("docker");
        builder.command().addAll(java.util.List.of(args));
        builder.environment().put("RABBITMQ_DEFAULT_PASS", password);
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
        docker("rm", "--force", "--volumes", container);
    }
}
