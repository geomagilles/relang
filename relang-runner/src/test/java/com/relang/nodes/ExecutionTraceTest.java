package com.relang.nodes;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.relang.execution.ExecutionProtocol.*;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionTraceTest {
    private static final String TIMER = "await timer(1ms); await timer(2ms);";
    private static final String REQUEST = "await request(\"secretName\", \"secretArg\", 2, 10s);";
    @TempDir Path dir;
    private final AtomicLong time = new AtomicLong(100);
    private final List<JsonObject> lines = new ArrayList<>();

    private DurableWorker worker(CheckpointStore store, String code) {
        return new DurableWorker(store, Source.create("relang", code), "secretBinding", time::get, ignored -> {});
    }

    private void capture(String line) {
        assertFalse(line.contains("secret"), line);
        lines.add(JsonParser.parseString(line).getAsJsonObject());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void matchesCommittedBatchesAndPreservesSavedBytes(String format) throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), format);
        var host = worker(store, TIMER);
        var root = host.withTrace(this::capture).run(null);
        var line = lines.getFirst();
        assertEquals("commit", line.get("phase").getAsString());
        assertEquals("start", line.get("eventId").getAsString());
        assertEquals(100, line.get("timestamp").getAsLong());
        assertEquals("Wait", line.getAsJsonArray("blockers").get(0).getAsString());
        assertEquals(root.state().getAwaitedHandleId(), line.getAsJsonArray("waitIds").get(0).getAsString());
        var copy = new CheckpointStore(dir.resolve("copy"), format);
        store.copyTo(root.revision(), copy);
        var event = new Envelope(root.revision().executionId(), "secretId", 102,
                new TimerFired(root.state().getAwaitedHandleId(), 101));
        var plain = host.deliver("secretProducer", 101, event);
        assertEquals(1, lines.size());
        var traced = worker(copy, TIMER).withTrace(this::capture);
        assertEquals(plain.revision(), traced.deliver("secretProducer", 101, event).revision());
        assertEquals(102, lines.getLast().get("timestamp").getAsLong());
        assertEquals("TimerFired", lines.getLast().get("event").getAsString());
        assertEquals(root.state().getAwaitedHandleId(), lines.getLast().get("operationId").getAsString());
        var id = lines.getLast().get("eventId");
        assertEquals(plain.revision(), traced.deliver("secretProducer", 150, event).revision());
        assertEquals("duplicate", lines.getLast().get("phase").getAsString());
        assertEquals(id, lines.getLast().get("eventId"));
        assertTrue(lines.getLast().getAsJsonArray("commands").isEmpty());
        for (var suffix : List.of("", ".inbox")) {
            assertArrayEquals(Files.readAllBytes(dir.resolve("state" + suffix)),
                    Files.readAllBytes(dir.resolve("copy" + suffix)));
        }
        time.set(110);
        assertEquals(new ReLangTimestamp(110), traced.fireTimers().state().terminalResult());
        assertEquals("Completed", lines.getLast().get("state").getAsString());
    }

    @Test
    void pendingTicketsFromTheStoreAlsoRedactProducerIds() throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), "json");
        var host = worker(store, TIMER);
        var start = new Envelope("secretCustomer", "start", 100,
                new Start("secretCustomer", List.of(), List.of(), false));
        var build = ResumableState.codeVersion(ResumableState.computeSourceHash(TIMER), "secretBinding");
        store.admit(null, new CheckpointStore.Ticket("start", 100, start, build, false));
        var root = host.withTrace(this::capture).run(null);
        var execution = "sha256:" + ResumableState.computeSourceHash("secretCustomer");
        assertEquals(execution, lines.removeFirst().get("executionId").getAsString());
        var event = new Envelope(root.revision().executionId(), "secretId", 102,
                new TimerFired(root.state().getAwaitedHandleId(), 101));
        store.admit(root.revision(), new CheckpointStore.Ticket("secretProducer", 101, event,
                root.state().header().getCodeVersion(), false));
        host.withTrace(this::capture).run(root);
        assertEquals(execution, lines.getFirst().get("executionId").getAsString());
        assertEquals("sha256:" + ResumableState.computeSourceHash("secretId"),
                lines.getFirst().get("eventId").getAsString());
        assertEquals(102, lines.getFirst().get("timestamp").getAsLong());
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void dispatchOrderIsIndependentOfTheCommittedBatch(boolean reversed) throws Exception {
        var code = """
                let a = request("secretFirst", 21, 1, 10s)
                let b = request("secretSecond", 22, 1, 10s)
                await [a, b]
                """;
        for (boolean tracing : List.of(false, true)) {
            var store = new CheckpointStore(dir.resolve("pair" + tracing), "protobuf");
            var host = worker(store, code);
            if (tracing) host = host.withTrace(this::capture);
            var root = host.run(null);
            var batch = store.commands();
            assertEquals(2, batch.size());
            var order = reversed ? batch.reversed() : batch;
            for (var issued : order) {
                var id = issued.command().operationId();
                host.dispatch(id, DurableWorker.Request::argument);
                if (tracing) {
                    assertEquals("Confirmed", lines.getLast().get("event").getAsString());
                    assertEquals(id, lines.getLast().get("operationId").getAsString());
                    var attempt = lines.get(lines.size() - 2);
                    assertEquals("dispatch", attempt.get("phase").getAsString());
                    assertEquals(id, attempt.get("operationId").getAsString());
                }
            }
            assertEquals(new ReLangList(List.of(21L, 22L)), host.load().state().terminalResult());
            if (!tracing) {
                assertTrue(lines.isEmpty());
                continue;
            }
            assertEquals(5, lines.size());
            var first = lines.getFirst();
            assertEquals(root.revision().executionId(), first.get("executionId").getAsString());
            assertEquals("Suspended", lines.get(2).get("state").getAsString());
            assertEquals("Completed", lines.getLast().get("state").getAsString());
            var commands = first.getAsJsonArray("commands");
            assertEquals(batch.size(), commands.size());
            for (int i = 0; i < batch.size(); i++) {
                var item = commands.get(i).getAsJsonObject();
                assertEquals(batch.get(i).id(), new CommandId(first.get("executionId").getAsString(),
                        first.get("eventId").getAsString(), item.get("commandIndex").getAsInt()));
                assertEquals("Dispatch", item.get("kind").getAsString());
                assertEquals(batch.get(i).command().operationId(), item.get("operationId").getAsString());
            }
        }
    }

    @Test
    void retriesHaveDistinctAttemptsAndOneLogicalDispatch() throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), "json");
        var host = worker(store, REQUEST).withTrace(this::capture);
        var id = host.run(null).state().getAwaitedHandleId();
        var calls = new ArrayList<DurableWorker.Request>();
        assertThrows(IOException.class, () -> host.dispatch(id, request -> {
            calls.add(request);
            throw new IOException("secretLost");
        }));
        var recovered = worker(store, REQUEST).withTrace(this::capture);
        recovered.invalidate(id, new DurableWorker.Invalidation(calls.getFirst().attemptId(), "secretProof", true, true));
        recovered.dispatch(id, request -> {
            calls.add(request);
            return request.argument();
        });
        assertEquals("secretArg", recovered.load().state().terminalResult());
        assertEquals(calls.getFirst().commandKey(), calls.getLast().commandKey());
        assertNotEquals(calls.getFirst().attemptId(), calls.getLast().attemptId());
        var attempts = lines.stream().filter(line -> line.get("phase").getAsString().equals("dispatch"))
                .map(line -> line.get("attemptId").getAsString()).toList();
        assertEquals(calls.stream().map(DurableWorker.Request::attemptId).toList(), attempts);
        assertEquals(1, lines.stream().filter(line -> line.has("commands"))
                .mapToInt(line -> line.getAsJsonArray("commands").size()).sum());
    }

    @Test
    void throwingSinkCannotChangeDispatchOrCancellation() throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), "json");
        var host = worker(store, REQUEST).withTrace(line -> { throw new IllegalStateException("broken"); });
        var id = host.run(null).state().getAwaitedHandleId();
        assertThrows(IOException.class, () -> host.dispatch(id, request -> { throw new IOException("lost"); }));
        var reopened = worker(store, REQUEST).withTrace(this::capture);
        reopened.cancel();
        assertEquals("Canceled", lines.getLast().get("state").getAsString());
        assertEquals("Cancel", lines.getLast().get("event").getAsString());
        assertThrows(IllegalStateException.class, () -> reopened.dispatch(id, request -> fail("resent")));
    }

    @ParameterizedTest @ValueSource(strings = {"after-prepare", "after-checkpoint"})
    void interruptedPublicationNeverInventsACommit(String fault) throws Exception {
        var store = new CheckpointStore(dir.resolve("state"), "protobuf");
        var host = worker(store, TIMER);
        var root = host.run(null);
        GoldenRecoveryTest.run(Probe.class, dir, "protobuf", fault, 86);
        assertFalse(Files.readString(dir.resolve("worker.log")).contains("\"phase\""));
        time.set(200);
        var recovered = host.withTrace(this::capture);
        var current = recovered.load();
        if (fault.equals("after-prepare")) {
            assertEquals(root.revision(), current.revision());
            current = recovered.run(current);
            assertEquals(101, lines.getFirst().get("timestamp").getAsLong());
            assertEquals(1, lines.getFirst().getAsJsonArray("commands").size());
        }
        assertEquals(2, current.revision().version());
        assertEquals(2, store.commands().size());
        var duplicate = new Envelope(root.revision().executionId(), "secretId", 200,
                new TimerFired(root.state().getAwaitedHandleId(), 101));
        recovered.deliver("secretProducer", 200, duplicate);
        assertEquals("duplicate", lines.getLast().get("phase").getAsString());
        assertFalse(lines.getLast().has("timestamp"));
        assertEquals(fault.equals("after-prepare") ? 2 : 1, lines.size());
        assertEquals(2, store.consumedCount());
    }

    public static class Probe {
        public static void main(String[] args) throws IOException {
            var store = new CheckpointStore(Path.of(args[0], "state"), args[1], phase -> {
                if (phase.equals(args[2])) Runtime.getRuntime().halt(86);
            });
            var host = new DurableWorker(store, Source.create("relang", TIMER), "secretBinding",
                    () -> 101, ignored -> {}).withTrace(System.out::println);
            var root = host.load();
            host.deliver("secretProducer", 101, new Envelope(root.revision().executionId(), "secretId", 101,
                    new TimerFired(root.state().getAwaitedHandleId(), 101)));
        }
    }
}
