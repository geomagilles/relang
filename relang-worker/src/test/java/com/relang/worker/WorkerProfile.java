package com.relang.worker;

import java.nio.file.Path;
import java.time.Duration;

/** Isolated database and broker pairs, reopenable by the crash-test JVMs. */
enum WorkerProfile {
    SQLITE, PGMQ, KAFKA, RABBIT;

    Deployment open(Path work) throws Exception {
        var fixture = switch (this) {
            case SQLITE -> DatabaseFixture.open(DatabaseFixture.Backend.SQLITE, work);
            case PGMQ -> DatabaseFixture.pgmq(work);
            case KAFKA, RABBIT -> DatabaseFixture.open(DatabaseFixture.Backend.POSTGRES, work);
        };
        try {
            if (this == PGMQ) {
                try (var connection = fixture.source().getConnection(); var sql = connection.createStatement()) {
                    sql.execute("CREATE EXTENSION IF NOT EXISTS pgmq");
                }
            }
            var database = new WorkerDatabase(fixture.source());
            database.migrate();
            if (this == KAFKA) {
                var kafka = KafkaFixture.open(work);
                try {
                    kafka.topic("events", 1);
                    kafka.topic("commands", 1);
                    return new Deployment(fixture, kafka, new Endpoint(this, database, kafka.bootstrap()));
                } catch (Exception failure) {
                    kafka.close();
                    throw failure;
                }
            }
            if (this == RABBIT) {
                var rabbit = RabbitFixture.open(work);
                return new Deployment(fixture, rabbit, new Endpoint(this, database, rabbit.uri()));
            }
            return new Deployment(fixture, () -> {}, new Endpoint(this, database, ""));
        } catch (Exception failure) {
            fixture.close();
            throw failure;
        }
    }

    record Deployment(DatabaseFixture fixture, AutoCloseable broker, Endpoint endpoint) implements AutoCloseable {
        void configureChild(ProcessBuilder process) {
            fixture.configureChild(process);
            process.environment().put("WORKER_TEST_PROFILE", endpoint.profile.name());
            process.environment().put("WORKER_TEST_BROKER", endpoint.address);
        }

        @Override
        public void close() throws Exception {
            try {
                broker.close();
            } finally {
                fixture.close();
            }
        }
    }

    record Endpoint(WorkerProfile profile, WorkerDatabase database, String address) {
        static Endpoint fromEnvironment() {
            var source = DatabaseFixture.source(System.getenv("WORKER_TEST_URL"), System.getenv("WORKER_TEST_PASSWORD"));
            return new Endpoint(valueOf(System.getenv("WORKER_TEST_PROFILE")),
                    new WorkerDatabase(source), System.getenv("WORKER_TEST_BROKER"));
        }

        Transport open(String destination) throws Exception {
            return switch (profile) {
                case SQLITE -> new SqliteTransport(database, destination, Duration.ofSeconds(1), 8);
                case PGMQ -> new PgmqTransport(database, destination, Duration.ofSeconds(1), 8);
                case KAFKA -> new KafkaTransport(address, destination, destination + "-group", 8);
                case RABBIT -> new RabbitTransport(address, destination, 8);
            };
        }
    }
}
