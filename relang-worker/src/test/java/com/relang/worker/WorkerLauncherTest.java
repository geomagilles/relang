package com.relang.worker;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class WorkerLauncherTest {
    @TempDir Path work;

    private String launch(int expected, String... args) throws Exception {
        var bin = Path.of(System.getProperty("relang.worker.install"), "bin", "relang-worker");
        var command = new ArrayList<>(List.of(bin.toString()));
        command.addAll(List.of(args));
        command.addAll(List.of("--database", "sqlite:run.db"));
        var output = work.resolve("stdout");
        var errors = work.resolve("stderr");
        var process = new ProcessBuilder(command).directory(work.toFile())
                .redirectOutput(output.toFile()).redirectError(errors.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Worker timed out");
        }
        assertEquals(expected, process.exitValue(), Files.readString(errors));
        return Files.readString(output);
    }

    @Test
    void rejectsSingleKafkaPollBeforeOpeningConnections() {
        var failure = assertThrows(IllegalArgumentException.class, () -> WorkerLauncher.execute(new String[]{
                "run", "program.re", "--database", "postgresql", "--queue", "kafka", "--once"}));
        assertTrue(failure.getMessage().contains("Kafka requires a continuous listener"));
    }

    @Test
    void refusesChildIdsAndReportsMalformedFrames() throws Exception {
        Files.writeString(work.resolve("ok.re"), "42");
        launch(1, "start", "ok.re", "--id", "00000000-0000-3000-8000-000000000001");
        assertTrue(Files.readString(work.resolve("stderr")).contains("Reserved child execution identity"));
        assertFalse(Files.exists(work.resolve("run.db")));
        launch(0, "run", "ok.re", "--once");
        var db = new WorkerDatabase(DatabaseFixture.source("jdbc:sqlite:" + work.resolve("run.db"), ""));
        try (var events = new SqliteTransport(db, "relang_events", java.time.Duration.ofSeconds(30), 1)) {
            events.publish("job", com.google.protobuf.ByteString.copyFromUtf8("bad frame"));
        }
        launch(0, "run", "ok.re", "--once");
        assertTrue(Files.readString(work.resolve("stderr")).contains("Quarantined frame"));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void reportsResourceLimitsAtStartAndAfterTimer(boolean afterTimer) throws Exception {
        Files.writeString(work.resolve("limit.re"), (afterTimer ? "await timer(1ms)\n" : "") + """
                var n = 2
                var i = 0
                while i < 21 { n = n * n; i += 1 }
                n
                """);
        launch(0, "start", "limit.re", "--id", "job");
        if (afterTimer) launch(0, "run", "limit.re", "--once");
        launch(0, "run", "limit.re", "--once");
        var errors = Files.readString(work.resolve("stderr"));
        assertTrue(errors.contains("ResourceLimit kind="), errors);
        var inspected = launch(0, "inspect", "job");
        assertTrue(inspected.contains(afterTimer ? "status=CHECKPOINT" : "status=START"), inspected);
        var reason = afterTimer ? "ResourceLimit kind=" : "blockers=[ResourceLimit]";
        assertTrue(inspected.contains(reason), inspected);
        assertTrue(errors.contains(reason), errors);
    }

    @Test
    void showsRejectedStartEvenWithoutCheckpoint() throws Exception {
        Files.writeString(work.resolve("bad.re"), "await dispatch(\"price\", 1)");
        launch(0, "start", "bad.re", "--id", "job");
        launch(0, "run", "bad.re", "--once");
        var expected = "job input=start REJECTED Unsupported worker command family";
        assertTrue(Files.readString(work.resolve("stderr")).contains(expected));
        assertTrue(launch(0, "inspect", "job").contains(expected));
    }

    @Test
    void showsStalledInputAlongsideLastCheckpoint() throws Exception {
        Files.writeString(work.resolve("bad.re"), "await timer(1ms); await dispatch(\"price\", 1)");
        launch(0, "start", "bad.re", "--id", "job");
        launch(0, "run", "bad.re", "--once");
        launch(0, "run", "bad.re", "--once");
        assertTrue(Files.readString(work.resolve("stderr")).contains("STALLED UNSUPPORTED_COMMAND"));
        var inspected = launch(0, "inspect", "job");
        assertTrue(inspected.contains("revision=1 status=CHECKPOINT"));
        assertTrue(inspected.contains("STALLED UNSUPPORTED_COMMAND"));
    }

    @ParameterizedTest
    @EnumSource(value = WorkerProfile.class, names = {"PGMQ", "KAFKA", "RABBIT"})
    void listensAcrossProcesses(WorkerProfile profile) throws Exception {
        Files.writeString(work.resolve("order.re"), "await dispatch(\"echo\", 42)");
        try (var deployment = profile.open(work)) {
            if (deployment.broker() instanceof KafkaFixture kafka) {
                kafka.topic("relang_events", 1);
                kafka.topic("relang_commands", 1);
            }
            var log = work.resolve("worker.log");
            var bin = Path.of(System.getProperty("relang.worker.install"), "bin", "relang-worker");
            var queue = switch (profile) {
                case PGMQ -> "pgmq";
                case KAFKA -> "kafka";
                case RABBIT -> "rabbitmq";
                default -> throw new AssertionError();
            };
            var process = new ProcessBuilder().directory(work.toFile()).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
            deployment.fixture().configureChild(process);
            var env = process.environment();
            env.put("RELANG_POSTGRES_URL", env.remove("WORKER_TEST_URL")
                    + "?user=postgres&password=" + env.remove("WORKER_TEST_PASSWORD"));
            env.put("RELANG_KAFKA_BOOTSTRAP", deployment.endpoint().address());
            env.put("RELANG_RABBITMQ_URI", deployment.endpoint().address());
            var worker = process.command(bin.toString(), "run", "order.re", "--database", "postgresql",
                    "--queue", queue, "--echo").start();
            try {
                var submit = process.command(bin.toString(), "start", "order.re", "--database", "postgresql",
                        "--queue", queue, "--id", "job").start();
                try {
                    assertTrue(submit.waitFor(45, TimeUnit.SECONDS));
                    assertEquals(0, submit.exitValue(), () -> log.toString());
                } finally {
                    if (submit.isAlive()) submit.destroyForcibly();
                }
                var store = new WorkerStore(deployment.endpoint().database());
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
                while (worker.isAlive() && System.nanoTime() < deadline) {
                    var job = store.load("job");
                    if (job.isPresent() && job.get().state().hasResult()) {
                        assertEquals(42, job.get().state().getResult().getLongValue());
                        return;
                    }
                    Thread.sleep(100);
                }
                fail(Files.readString(log));
            } finally {
                worker.destroy();
                if (!worker.waitFor(5, TimeUnit.SECONDS)) worker.destroyForcibly();
            }
        }
    }

    @Test
    void recoversQueuedReplyAndTimerInSeparateProcesses() throws Exception {
        Files.writeString(work.resolve("timer.re"), """
                let n = await dispatch("echo", 41)
                await timer(1ms)
                n + 1
                """);
        launch(1, "inspect", "job");
        launch(1, "start", "timer.re");
        assertFalse(Files.exists(work.resolve("run.db")));
        launch(0, "start", "timer.re", "--id", "job");
        launch(0, "run", "timer.re", "--once", "--echo");
        assertTrue(launch(0, "inspect", "job").contains("revision=1 status=CHECKPOINT"));
        launch(0, "run", "timer.re", "--once", "--echo");
        assertTrue(launch(0, "inspect", "job").contains("revision=2 status=CHECKPOINT"));
        launch(0, "run", "timer.re", "--once", "--echo");
        var done = launch(0, "inspect", "job");
        assertTrue(done.contains("revision=3 status=RESULT"));
        assertTrue(done.contains("long_value: 42"));
        launch(0, "start", "timer.re", "--id", "job");
        launch(0, "run", "timer.re", "--once");
        assertEquals(done, launch(0, "inspect", "job"));
    }
}
