package com.relang.nodes;

import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static com.relang.nodes.GoldenRecoveryTest.run;
import static java.nio.file.StandardOpenOption.*;
import static org.junit.jupiter.api.Assertions.*;

class QueuedWorkerRecoveryTest {
    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void retryNeedsEvidenceAndPreservesTheLogicalKeyThroughLostReplyAndAck(String format, @TempDir Path dir)
            throws Exception {
        run(Sender.class, dir, format, "before-effect", 86);
        assertFalse(Files.exists(dir.resolve("effect")));
        run(Sender.class, dir, format, "after-effect", 86);
        var effect = Files.readString(dir.resolve("effect"));
        assertFalse(acknowledged(dir));
        run(Sender.class, dir, format, "after-ack", 86);
        assertFalse(acknowledged(dir));
        run(Sender.class, dir, format, "finish", 0);
        assertTrue(acknowledged(dir));
        assertEquals(effect, Files.readString(dir.resolve("effect")));
        var sends = Files.readAllLines(dir.resolve("sends"));
        assertEquals(2, sends.size());
        assertNotEquals(sends.getFirst(), sends.getLast());
        var key = Files.readString(dir.resolve("key"));
        assertEquals(List.of(key, key), Files.readAllLines(dir.resolve("deliveries")));
        assertEquals(List.of(key, key), Files.readAllLines(dir.resolve("acks")));
    }

    @ParameterizedTest @ValueSource(strings = {"protobuf", "json"})
    void reopensOnBothSidesOfTheAcknowledgmentWrite(String format, @TempDir Path temp) throws Exception {
        for (var boundary : List.of("before-acknowledge", "after-acknowledge")) {
            var dir = Files.createDirectory(temp.resolve(boundary));
            run(Sender.class, dir, format, boundary, 86);
            var committed = boundary.equals("after-acknowledge");
            assertEquals(committed, acknowledged(dir));
            var state = Files.readAllBytes(dir.resolve("state"));
            var key = Files.readString(dir.resolve("key"));
            assertEquals(List.of(key), Files.readAllLines(dir.resolve("acks")));

            run(Sender.class, dir, format, "recover-ack", 0);
            assertTrue(acknowledged(dir));
            assertArrayEquals(state, Files.readAllBytes(dir.resolve("state")));
            assertEquals(committed ? List.of(key) : List.of(key, key), Files.readAllLines(dir.resolve("acks")));
            assertEquals(List.of(key), Files.readAllLines(dir.resolve("deliveries")));
            assertEquals(1, Files.readAllLines(dir.resolve("sends")).size());
        }
    }

    private static boolean acknowledged(Path dir) throws IOException {
        var ledger = ManagedInbox.decode(Files.readAllBytes(dir.resolve("state.inbox"))).getPrevious();
        return ledger.getConsumed(0).getCommands(0).getAcknowledged();
    }

    static class Sender {
        public static void main(String[] args) throws Exception {
            var dir = Path.of(args[0]);
            var phase = args[2];
            var store = new CheckpointStore(dir.resolve("state"), args[1], boundary -> {
                if (boundary.equals(phase)) Runtime.getRuntime().halt(86);
            });
            var source = Source.create("relang", "let h = request(\"pay\", 42, 2, 10s); await h;");
            var worker = new DurableWorker(store, source, "provider-v1", () -> 1000, ignored -> {});
            var first = phase.equals("before-effect") || phase.equals("before-acknowledge")
                    || phase.equals("after-acknowledge");
            var snapshot = first ? worker.run(null) : worker.load();
            var handle = snapshot.state().getAwaitableTable().getAll().values().iterator().next();
            var id = handle.getId();
            var key = store.commandKey(snapshot.revision(), id);
            if (first) Files.writeString(dir.resolve("key"), key, CREATE_NEW);
            assertEquals(Files.readString(dir.resolve("key")), key);

            var provider = new DurableWorker.Provider() {
                @Override public Object send(DurableWorker.Request request) throws IOException {
                    assertEquals(key, request.commandKey());
                    assertEquals(id, request.operationId());
                    assertEquals("pay", request.name());
                    assertEquals(42L, request.argument());
                    Files.writeString(dir.resolve("sends"), request.attemptId() + "\n", CREATE, APPEND);
                    if (phase.equals("before-effect")) Runtime.getRuntime().halt(86);
                    var reply = deliver(request.commandKey(), request.attemptId(), request.argument());
                    if (phase.equals("after-effect")) Runtime.getRuntime().halt(86);
                    return reply;
                }

                // The provider retains the first receipt for this one-command execution.
                long deliver(String commandKey, String attempt, Object argument) throws IOException {
                    if (Files.exists(dir.resolve("fence")) && Files.readString(dir.resolve("fence")).equals(attempt)) {
                        throw new IllegalStateException("Fenced attempt");
                    }
                    Files.writeString(dir.resolve("deliveries"), commandKey + "\n", CREATE, APPEND);
                    var effect = dir.resolve("effect");
                    var receipt = List.of(commandKey, attempt, argument.toString());
                    if (!Files.exists(effect)) Files.write(effect, receipt, CREATE_NEW);
                    var saved = Files.readAllLines(effect);
                    if (!saved.equals(receipt)) throw new IllegalStateException("Conflicting provider delivery");
                    return Long.parseLong(saved.getLast());
                }

                @Override public void acknowledge(String operationId) throws IOException {
                    assertEquals(id, operationId);
                    assertTrue(worker.load().state().getAwaitableTable().get(id).isResolved());
                    Files.writeString(dir.resolve("acks"), key + "\n", CREATE, APPEND);
                    if (phase.equals("after-ack")) Runtime.getRuntime().halt(86);
                }
            };
            if (first) {
                worker.dispatch(id, provider);
                fail("Expected interruption at " + phase);
            }
            assertThrows(IllegalStateException.class, () -> worker.dispatch(id, request -> fail("Blind resend")));
            assertEquals(snapshot.revision(), worker.load().revision());
            var attempt = handle.operation().attempts().getLast().id();
            switch (phase) {
                case "after-effect" -> {
                    assertTrue(handle.operation().uncertain());
                    assertFalse(Files.exists(dir.resolve("effect")));
                    Files.writeString(dir.resolve("fence"), attempt, CREATE_NEW);
                    worker.invalidate(id, new DurableWorker.Invalidation(attempt, "provider fence", true, true));
                    worker.dispatch(id, provider);
                    fail("Expected interruption before receipt");
                }
                case "after-ack" -> {
                    assertTrue(handle.operation().uncertain());
                    assertEquals(2, handle.operation().attempts().size());
                    // The transport redelivers independently. The worker only receives the stored receipt.
                    var reply = provider.deliver(key, attempt, handle.operation().argument());
                    worker.confirm(id, attempt, reply, "provider receipt");
                    worker.acknowledge(id, provider);
                    fail("Expected interruption before the local acknowledgment");
                }
                case "finish", "recover-ack" -> {
                    assertTrue(handle.isResolved());
                    if (!store.acknowledged(snapshot.revision(), id)) worker.acknowledge(id, provider);
                    var result = worker.load().state();
                    assertTrue(result.closed());
                    assertEquals(42L, result.terminalResult());
                    assertEquals(phase.equals("finish") ? 2 : 1, handle.operation().attempts().size());
                }
                default -> fail("Unknown process phase");
            }
        }
    }
}
