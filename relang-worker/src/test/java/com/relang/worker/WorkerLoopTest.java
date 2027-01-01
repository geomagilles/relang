package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static com.relang.worker.TransportContract.receive;
import static org.junit.jupiter.api.Assertions.*;

class WorkerLoopTest {
    private static final String JOB = "queued";

    @ParameterizedTest
    @EnumSource(WorkerProfile.class)
    void queuedRecoveryMatchesDirectSteps(WorkerProfile profile, @TempDir Path work) throws Exception {
        var module = StepProgram.compile(Files.readString(Path.of("../conformance/events/queued/program.re")));
        var file = Files.write(work.resolve("module"), module);
        try (var deployment = profile.open(work)) {
            var endpoint = deployment.endpoint();
            var database = endpoint.database();
            var worker = new WorkerLoop(database, module);
            var store = new WorkerStore(database);
            var start = StepRequest.newBuilder().setStart(JOB).build();
            var input = WorkerLoop.event(JOB, "start", start);
            try (var events = endpoint.open("events")) {
                events.publish(JOB, input.encode());
                var attempt = receive(events);
                var lost = new Transport.Delivery() {
                    public ByteString frame() { return attempt.frame(); }
                    public void ack() throws IOException { throw new IOException("lost acknowledgment"); }
                    public void retry() { fail("Admission should already be durable"); }
                };
                assertThrows(IOException.class, () -> worker.receive(lost, 100));
                assertEquals(100, store.pending(JOB).getFirst().receivedAt());
            }
            crash(deployment, file, "prepare");
            failCommit(deployment, worker, store, JOB);
            var recovered = new WorkerLoop(database, module);
            assertEquals(List.of(JOB), recovered.pendingExecutions());
            var expected = StepProgram.load(module).step(start.toBuilder().setNowMillis(500).build());
            assertEquals(expected, recovered.advance(JOB, 700).orElseThrow());
            assertEquals(500, store.load(JOB).orElseThrow().state().getCreatedAt());
            assertEquals(List.of(JOB), recovered.pendingExecutions());

            // The first publish reaches the broker, but its process dies before marking it sent.
            crash(deployment, file, "publish");
            try (var events = endpoint.open("events"); var commands = endpoint.open("commands")) {
                var replay = receive(events);
                assertEquals(input.encode(), replay.frame());
                recovered.receive(replay, 800);
                assertTrue(recovered.advance(JOB, 800).isEmpty());
                assertEquals(1, store.load(JOB).orElseThrow().revision());
                complete(module, recovered, store, events, commands, JOB, expected, true);

                var reverseStart = StepRequest.newBuilder().setStart("reverse").build();
                events.publish("reverse", WorkerLoop.event("reverse", "start", reverseStart).encode());
                recovered.receive(receive(events), 100);
                var direct = StepProgram.load(module).step(reverseStart.toBuilder().setNowMillis(500).build());
                assertEquals(direct, recovered.advance("reverse", 500).orElseThrow());
                complete(module, recovered, store, events, commands, "reverse", direct, false);
            }
        }
    }

    private static void failCommit(WorkerProfile.Deployment deployment, WorkerLoop worker, WorkerStore store,
                                   String job) throws Exception {
        boolean sqlite = deployment.endpoint().profile() == WorkerProfile.SQLITE;
        try (var connection = deployment.fixture().source().getConnection(); var sql = connection.createStatement()) {
            if (sqlite) {
                sql.execute("""
                        CREATE TRIGGER lose_intent BEFORE INSERT ON worker_record
                        WHEN NEW.kind = 'INTENT' BEGIN SELECT RAISE(ABORT, 'crash'); END
                        """);
            } else {
                sql.execute("ALTER TABLE worker_record ADD CONSTRAINT lose_intent CHECK (kind <> 'INTENT')");
            }
            assertThrows(SQLException.class, () -> worker.advance(job, 600));
            assertTrue(store.load(job).isEmpty());
            assertEquals(100, store.pending(job).getFirst().receivedAt());
            for (var kind : WorkerStore.Kind.values()) assertTrue(store.records(job, kind).isEmpty());
            sql.execute(sqlite ? "DROP TRIGGER lose_intent"
                    : "ALTER TABLE worker_record DROP CONSTRAINT lose_intent");
        }
    }

    private static void complete(byte[] module, WorkerLoop loop, WorkerStore store, Transport events,
                                 Transport commands, String job, StepResponse expected, boolean replay)
            throws Exception {
        var core = StepProgram.load(module);
        var pending = new java.util.HashMap<Long, Dispatch>();
        var replies = new java.util.HashMap<Long, Envelope>();
        long time = 32000;
        var order = replay ? List.of(7L, 5L, 700L) : List.of(5L, 7L, 700L);
        for (long value : order) {
            for (var dispatch : expected.getCommandsList()) {
                assertTrue(loop.relay(job, commands, time++));
                var command = receive(commands);
                var envelope = Envelope.decode(command.frame());
                assertEquals(Envelope.Kind.COMMAND, envelope.kind());
                assertEquals(job, envelope.executionId());
                assertEquals(dispatch.getOperationId(), envelope.operationId());
                assertEquals(dispatch, Dispatch.parseFrom(envelope.payload()));
                var key = dispatch.getArgument().getLongValue();
                pending.put(key, dispatch);
                replies.put(key, WorkerLoop.echo(envelope));
                command.ack();
                if (replay && key == 7) {
                    var duplicate = receive(commands);
                    assertEquals(command.frame(), duplicate.frame());
                    var reply = WorkerLoop.echo(Envelope.decode(duplicate.frame()));
                    assertEquals(replies.get(key), reply);
                    events.publish(job, reply.encode());
                    loop.receive(receive(events), time++);
                    duplicate.ack();
                }
            }
            assertFalse(loop.relay(job, commands, time++));
            // Both initial replies are durable before the first is allowed to wake the guest.
            for (long key : order) {
                var reply = replies.remove(key);
                if (reply == null) continue;
                events.publish(job, reply.encode());
                loop.receive(receive(events), time++);
            }
            assertEquals(pending.size(), store.pending(job).size());
            var dispatch = pending.remove(value);
            var input = StepRequest.newBuilder().setState(expected.getState()).setNowMillis(time)
                    .setCompletion(Completion.newBuilder().setOperationId(dispatch.getOperationId())
                            .setValue(dispatch.getArgument())).build();
            expected = core.step(input);
            assertEquals(expected, loop.advance(job, time++).orElseThrow());
            assertEquals(expected.getState(), store.load(job).orElseThrow().state());
        }
        assertTrue(pending.isEmpty());
        assertEquals(705, expected.getState().getResult().getLongValue());
        assertEquals(4, store.load(job).orElseThrow().revision());
        assertEquals(4, store.records(job, WorkerStore.Kind.INPUT).size());
        assertEquals(3, store.records(job, WorkerStore.Kind.INTENT).size());
        assertTrue(loop.advance(job, time).isEmpty());
        assertFalse(loop.relay(job, commands, time));
        assertTrue(loop.pendingExecutions().isEmpty());
    }

    private static void crash(WorkerProfile.Deployment deployment, Path module, String phase) throws Exception {
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), WorkerLoopTest.class.getName(),
                module.toString(), phase).inheritIO();
        deployment.configureChild(process);
        var child = process.start();
        try {
            assertTrue(child.waitFor(60, TimeUnit.SECONDS));
            assertEquals(86, child.exitValue());
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    public static void main(String[] args) throws Exception {
        var endpoint = WorkerProfile.Endpoint.fromEnvironment();
        var loop = new WorkerLoop(endpoint.database(), Files.readAllBytes(Path.of(args[0])));
        if (args[1].equals("prepare")) {
            assertTrue(loop.prepare(JOB, 500));
            Runtime.getRuntime().halt(86);
        }
        try (var commands = endpoint.open("commands")) {
            loop.relay(JOB, new Transport() {
                public void publish(String executionId, ByteString frame) throws IOException {
                    commands.publish(executionId, frame);
                    Runtime.getRuntime().halt(86);
                }
                public Optional<Delivery> poll(Duration timeout) { throw new AssertionError(); }
                public void close() {}
            }, 900);
        }
    }
}
