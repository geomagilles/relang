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
