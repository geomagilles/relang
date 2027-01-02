package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProgram;
import com.relang.proto.ResumableStateProtos.LocalValue;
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
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.relang.worker.TransportContract.receive;
import static org.junit.jupiter.api.Assertions.*;

/** The 045 portable map fixture retains the left operand of += across the fourth dispatch. */
class WorkerMapRecoveryTest {
    private static final String JOB = "map";
    private static final StepRequest START = StepRequest.newBuilder().setStart(JOB).build();

    @ParameterizedTest
    @EnumSource(WorkerProfile.class)
    void fourthReplyRedeliversWithoutRepeatingTheAddition(WorkerProfile profile, @TempDir Path work) throws Exception {
        var module = StepProgram.compile(Files.readString(Path.of("../conformance/events/immediate-map/program.re")));
        var file = Files.write(work.resolve("module"), module);
        var direct = uninterrupted(module);
        try (var deployment = profile.open(work)) {
            crashBeforeFourthAck(deployment, file);
            var endpoint = deployment.endpoint();
            var loop = new WorkerLoop(endpoint.database(), module);
            var store = new WorkerStore(endpoint.database());
            var saved = store.load(JOB).orElseThrow();
            assertEquals(4, saved.revision());
            assertEquals(direct.get(3).getState(), saved.state());
            var checkpoint = saved.state().getCheckpoint();
            var locals = checkpoint.getFrames(0).getLocalsMap();
            assertEquals(16, locals.get("total").getLongValue());
            assertTrue(locals.values().stream().filter(LocalValue::hasListValue)
                    .map(value -> value.getListValue().getElementsList().stream().map(LocalValue::getLongValue).toList())
                    .anyMatch(List.of(11L, 13L, 16L)::equals));
            assertEquals(4, checkpoint.getFrames(1).getLocalsOrThrow("n").getLongValue());
            var fourth = direct.get(3).getCommands(0);
            assertEquals(fourth.getOperationId(), checkpoint.getAwaitedHandleId());
            var inbox = store.pending(JOB);
            assertEquals(1, inbox.size());
            var original = inbox.getFirst().input().payload();
            assertEquals(fourth.getOperationId(), Envelope.decode(original).operationId());

            try (var events = endpoint.open("events")) {
                var retry = redelivery(events);
                assertEquals(original, retry.frame());
                loop.receive(retry, 200);
                assertEquals(inbox, store.pending(JOB));
                assertEquals(saved, store.load(JOB).orElseThrow());
                var done = loop.advance(JOB, 201).orElseThrow();
                assertEquals(direct.getLast(), done);
                assertEquals(20, done.getState().getResult().getLongValue());
                assertEquals(4, done.getState().getResolutionCount());
                assertEquals(1, done.getSettledActionsCount());
                assertEquals(fourth.getOperationId(), done.getSettledActions(0).getOperationId());
                assertEquals(0, done.getCommandsCount());

                // A late duplicate after the winning commit cannot create a sixth revision.
                events.publish(JOB, original);
                loop.receive(receive(events), 202);
                assertTrue(loop.advance(JOB, 203).isEmpty());
                assertEquals(5, store.load(JOB).orElseThrow().revision());
                assertEquals(done.getState(), store.load(JOB).orElseThrow().state());
                assertTrue(loop.pendingExecutions().isEmpty());
            }
            var intents = store.records(JOB, WorkerStore.Kind.INTENT);
            var evidence = store.records(JOB, WorkerStore.Kind.EVIDENCE);
            assertEquals(4, intents.size());
            assertEquals(direct.size(), evidence.size());
            for (int i = 0; i < direct.size(); i++) {
                assertEquals(direct.get(i), StepResponse.parseFrom(evidence.get(i).payload()));
                if (i < intents.size()) {
                    var envelope = Envelope.decode(intents.get(i).payload());
                    assertEquals(direct.get(i).getCommands(0), Dispatch.parseFrom(envelope.payload()));
                }
            }
        }
    }

    private static List<StepResponse> uninterrupted(byte[] module) throws IOException {
        var program = StepProgram.load(module);
        var trace = new ArrayList<StepResponse>();
        trace.add(program.step(START.toBuilder().setNowMillis(100).build()));
        for (int n = 1; n <= 4; n++) {
            var waiting = trace.getLast();
            assertEquals(1, waiting.getCommandsCount());
            var command = waiting.getCommands(0);
            assertEquals(n, command.getArgument().getLongValue());
            var reply = Completion.newBuilder().setOperationId(command.getOperationId()).setValue(command.getArgument());
            trace.add(program.step(StepRequest.newBuilder().setState(waiting.getState())
                    .setCompletion(reply).setNowMillis(n == 4 ? 201 : 100 + n).build()));
        }
        return trace;
    }

    private static void crashBeforeFourthAck(WorkerProfile.Deployment deployment, Path file) throws Exception {
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), WorkerMapRecoveryTest.class.getName(),
                file.toString()).inheritIO();
        deployment.configureChild(process);
        var child = process.start();
        try {
            assertTrue(child.waitFor(90, TimeUnit.SECONDS));
            assertEquals(88, child.exitValue());
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    /** Kafka may have to expire the crashed member before assigning its partition. */
    private static Transport.Delivery redelivery(Transport events) throws IOException {
        var deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
        do {
            var next = events.poll(Duration.ofMillis(500));
            if (next.isPresent()) return next.get();
        } while (System.nanoTime() < deadline);
        return fail("Fourth reply was never redelivered");
    }

    public static void main(String[] args) throws Exception {
        var endpoint = WorkerProfile.Endpoint.fromEnvironment();
        var loop = new WorkerLoop(endpoint.database(), Files.readAllBytes(Path.of(args[0])));
        try (var events = endpoint.open("events"); var commands = endpoint.open("commands")) {
            events.publish(JOB, WorkerLoop.event(JOB, "start", START).encode());
            loop.receive(receive(events), 100);
            for (int n = 1; n <= 4; n++) {
                var step = loop.advance(JOB, 99 + n).orElseThrow();
                assertEquals(n, step.getCommands(0).getArgument().getLongValue());
                assertTrue(loop.relay(JOB, commands, 100 + n));
                var delivery = receive(commands);
                var echo = WorkerLoop.echo(Envelope.decode(delivery.frame()));
                events.publish(JOB, echo.encode());
                delivery.ack();
                var reply = receive(events);
                if (n == 4) {
                    loop.receive(new Transport.Delivery() {
                        public ByteString frame() { return reply.frame(); }
                        public void ack() { Runtime.getRuntime().halt(88); }
                        public void retry() { fail("Expected a durable handoff"); }
                    }, 104);
                } else {
                    loop.receive(reply, 100 + n);
                }
            }
        }
        fail("Missing fourth handoff");
    }
}
