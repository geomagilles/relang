package com.relang.worker;

import com.relang.bytecode.StepProgram;
import com.relang.nodes.ActionRunner;
import com.relang.proto.StepProtos.StepRequest;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static com.relang.worker.TransportContract.receive;
import static org.junit.jupiter.api.Assertions.*;

/** Two independent publishers overlap at lease expiry. Their clocks are controlled by the test. */
class WorkerCompetitionTest {
    private static final String JOB = "competition";
    private static final long CLAIM = 200;
    private static final long EXPIRY = CLAIM + 30_000;

    @ParameterizedTest
    @EnumSource(WorkerProfile.class)
    void expiredPublisherCannotSkipTheHeadOrRepeatProviderWork(WorkerProfile profile, @TempDir Path work)
            throws Exception {
        var module = StepProgram.compileModule("http", """
                type HttpResponse { status: Int, statusText: String, headers: Json, body: Bytes }
                fn get(url: String): *HttpResponse = boundAction("http.get", url)
                fn run(): Int {
                    let first = get("https://example.test/first")
                    let second = get("https://example.test/second")
                    await first
                    await second
                    42
                }
                """, "http.run");
        Files.write(work.resolve("module"), module);
        try (var deployment = profile.open(work)) {
            var endpoint = deployment.endpoint();
            var original = new WorkerLoop(endpoint.database(), module);
            try (var events = endpoint.open("events")) {
                var start = WorkerLoop.event(JOB, "start", StepRequest.newBuilder().setStart(JOB).build());
                events.publish(JOB, start.encode());
                original.receive(receive(events), 100);
            }
            var started = original.advance(JOB, 101).orElseThrow();
            assertEquals(2, started.getCommandsCount());
            var store = new WorkerStore(endpoint.database());
            var intents = store.records(JOB, WorkerStore.Kind.INTENT);
            assertEquals(2, intents.size());
            compete(deployment, work);

            var recovered = new WorkerLoop(new WorkerDatabase(deployment.fixture().source()), module);
            assertEquals(List.of(JOB), recovered.pendingExecutions());
            try (var commands = endpoint.open("commands")) {
                // The first publish reached the broker. Its replacement failed before sending.
                assertTrue(recovered.relay(JOB, commands, EXPIRY + 1));
                assertTrue(recovered.relay(JOB, commands, EXPIRY + 2));
                assertFalse(recovered.relay(JOB, commands, EXPIRY + 3));
                int delivery = 0;
                for (int index : List.of(0, 0, 1)) {
                    var message = receive(commands);
                    assertEquals(intents.get(index).payload(), message.frame());
                    assertEquals(delivery != 1, recovered.actions().receive(message, EXPIRY + 4 + delivery));
                    delivery++;
                }
                assertTrue(commands.poll(Duration.ofMillis(200)).isEmpty());
            }

            var keys = new ArrayList<String>();
            var provider = ActionRunner.http((request, uri) -> {
                assertEquals(started.getCommands(keys.size()), request.command());
                keys.add(request.commandKey());
                return new ActionRunner.HttpResponse(200, "OK", "{}", new byte[0], EXPIRY + 10, uri.getPath());
            });
            assertTrue(recovered.actions().run(JOB, provider, EXPIRY + 10));
            assertTrue(recovered.actions().run(JOB, provider, EXPIRY + 10));
            assertFalse(recovered.actions().run(JOB, provider, EXPIRY + 10));
            assertEquals(intents.stream().map(WorkerStore.Entry::id).toList(), keys);
            assertEquals(2, store.pending(JOB).size());
            assertTrue(recovered.advance(JOB, EXPIRY + 11).orElseThrow().getState().hasCheckpoint());
            var done = recovered.advance(JOB, EXPIRY + 12).orElseThrow().getState();
            assertEquals(42, done.getResult().getLongValue());
            assertEquals(2, done.getResolutionCount());
            assertEquals(3, store.load(JOB).orElseThrow().revision());
            assertEquals(intents, store.records(JOB, WorkerStore.Kind.INTENT));
            assertTrue(recovered.pendingExecutions().isEmpty());
        }
    }

    private static void compete(WorkerProfile.Deployment deployment, Path work) throws Exception {
        var processes = new ArrayList<Process>();
        try {
            for (String role : List.of("first", "replacement")) {
                var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp", System.getProperty("relang.test.classpath"), WorkerCompetitionTest.class.getName(),
                        work.toString(), role).inheritIO();
                deployment.configureChild(process);
                processes.add(process.start());
            }
            for (var process : processes) {
                assertTrue(process.waitFor(90, TimeUnit.SECONDS), "Publisher timed out");
                assertEquals(0, process.exitValue());
            }
        } finally {
            for (var process : processes) if (process.isAlive()) process.destroyForcibly();
            for (var process : processes) assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        }
    }

    private static void await(Path file) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        while (!Files.exists(file)) {
            if (System.nanoTime() >= deadline) throw new IOException("Timed out waiting for " + file);
            try {
                Thread.sleep(20);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException(stopped);
            }
        }
    }

    @FunctionalInterface
    private interface Publisher extends Transport {
        default Optional<Delivery> poll(Duration timeout) { throw new UnsupportedOperationException(); }
        default void close() {}
    }

    public static void main(String[] args) throws Exception {
        var work = Path.of(args[0]);
        var endpoint = WorkerProfile.Endpoint.fromEnvironment();
        var loop = new WorkerLoop(endpoint.database(), Files.readAllBytes(work.resolve("module")));
        var published = work.resolve("published");
        var reclaimed = work.resolve("reclaimed");
        var fenced = work.resolve("fenced");
        try (var commands = endpoint.open("commands")) {
            if (args[1].equals("first")) {
                Publisher delayed = (execution, frame) -> {
                    commands.publish(execution, frame);
                    Files.createFile(published);
                    await(reclaimed);
                };
                assertFalse(loop.relay(JOB, delayed, CLAIM), "Stale publisher confirmed a newer claim");
                Files.createFile(fenced);
            } else {
                await(published);
                assertFalse(loop.relay(JOB, commands, EXPIRY - 1), "Second command skipped a leased head");
                Publisher replacement = (execution, frame) -> {
                    Files.createFile(reclaimed);
                    await(fenced);
                    throw new IOException("Publication unavailable");
                };
                var failure = assertThrows(IOException.class, () -> loop.relay(JOB, replacement, EXPIRY));
                assertEquals("Publication unavailable", failure.getMessage());
            }
        }
    }
}
