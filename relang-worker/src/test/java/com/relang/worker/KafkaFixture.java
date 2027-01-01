package com.relang.worker;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Single-node KRaft broker exposed only on an ephemeral loopback port. */
final class KafkaFixture implements AutoCloseable {
    private final String container = "relang-kafka-" + UUID.randomUUID();
    private final Path directory;
    private String bootstrap;
    private Admin admin;

    private KafkaFixture(Path directory) {
        this.directory = directory;
    }

    static KafkaFixture open(Path directory) throws Exception {
        var fixture = new KafkaFixture(directory);
        try {
            fixture.start();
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

    private void start() throws Exception {
        // Let Docker allocate the host port before advertising it in broker metadata.
        docker("run", "--detach", "--rm", "--name", container, "--publish", "127.0.0.1::9092",
                "--env", "KAFKA_NODE_ID=1",
                "--env", "KAFKA_PROCESS_ROLES=broker,controller",
                "--env", "KAFKA_CONTROLLER_QUORUM_VOTERS=1@127.0.0.1:9093",
                "--env", "KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER",
                "--env", "KAFKA_INTER_BROKER_LISTENER_NAME=INTERNAL",
                "--env", "KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=EXTERNAL:PLAINTEXT,INTERNAL:PLAINTEXT,CONTROLLER:PLAINTEXT",
                "--env", "KAFKA_LISTENERS=EXTERNAL://:9092,CONTROLLER://127.0.0.1:9093,INTERNAL://127.0.0.1:9094",
                "--env", "KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1",
                "--env", "KAFKA_OFFSETS_TOPIC_NUM_PARTITIONS=1",
                "--env", "KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS=0",
                "--env", "KAFKA_AUTO_CREATE_TOPICS_ENABLE=false",
                "--env", "KAFKA_MESSAGE_MAX_BYTES=68157440",
                "--env", "KAFKA_REPLICA_FETCH_MAX_BYTES=68157440",
                "--env", "KAFKA_REPLICA_FETCH_RESPONSE_MAX_BYTES=68157440",
                "apache/kafka:4.1.1", "sh", "-ec", """
                        until [ -s /tmp/bootstrap ]; do sleep 1; done
                        export KAFKA_ADVERTISED_LISTENERS="EXTERNAL://$(cat /tmp/bootstrap),INTERNAL://127.0.0.1:9094"
                        exec /etc/kafka/docker/run
                        """);
        bootstrap = docker("port", container, "9092/tcp");
        docker("exec", container, "sh", "-ec", "echo \"$1\" > /tmp/bootstrap", "sh", bootstrap);
        admin = Admin.create(Map.of("bootstrap.servers", bootstrap));
        admin.describeCluster().clusterId().get(60, TimeUnit.SECONDS);
    }

    String bootstrap() {
        return bootstrap;
    }

    void topic(String name, int partitions) throws Exception {
        admin.createTopics(List.of(new NewTopic(name, partitions, (short) 1))).all().get(30, TimeUnit.SECONDS);
    }

    private String docker(String... args) throws Exception {
        var output = directory.resolve("kafka-docker.log");
        var builder = new ProcessBuilder("docker");
        builder.command().addAll(List.of(args));
        var process = builder.redirectOutput(output.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            if (!process.waitFor(120, TimeUnit.SECONDS)) throw new IOException("Docker timed out on " + args[0]);
            if (process.exitValue() != 0) throw new IOException("Docker failed running " + args[0]);
            return Files.readString(output).strip();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    @Override
    public void close() throws Exception {
        try {
            if (admin != null) admin.close(Duration.ofSeconds(5));
        } finally {
            docker("rm", "--force", "--volumes", container);
        }
    }
}
