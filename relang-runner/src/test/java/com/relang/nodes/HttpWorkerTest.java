package com.relang.nodes;

import com.google.gson.JsonParser;
import com.relang.module.ModuleBundle;
import com.relang.nodes.PaymentBinding.Policy;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.relang.nodes.PaymentBinding.withPolicies;
import static com.relang.nodes.ResumableState.DEFAULT_BINDINGS;
import static org.junit.jupiter.api.Assertions.*;

class HttpWorkerTest {
    private static final String ENTRY = "fetch.load";
    private static final String URL = "https://example.test/ok";
    private static final Path EXAMPLES = Path.of("../examples/bindings").toAbsolutePath().normalize();

    @TempDir Path temp;

    private static ModuleBundle fetch() throws IOException {
        return ModuleBundle.load(EXAMPLES, EXAMPLES.resolve("fetch.relang"), Map.of());
    }

    private CheckpointStore store(String format) {
        return new CheckpointStore(temp.resolve("state"), format);
    }

    private DurableWorker open(String format, long time) throws IOException {
        return DurableWorker.open(store(format), fetch(), DEFAULT_BINDINGS, () -> time);
    }

    private String start(String format, String url) throws IOException {
        return DurableWorker.start(store(format), fetch(), ENTRY, "[\"" + url + "\"]", DEFAULT_BINDINGS, () -> 1000);
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void replaysTypedResponseWithoutAnotherSend(String format) throws Exception {
        var execution = start(format, URL);
        var trace = new ArrayList<String>();
        var worker = open(format, 1000).withTrace(trace::add);
        var waiting = worker.resume(execution);
        var id = waiting.state().getAwaitedHandleId();
        var action = store(format).manifest().getAsJsonArray("actions").get(0).getAsJsonObject();
        assertEquals("http", action.get("actionType").getAsString());
        assertEquals("http-v1/http.get", action.get("bindingId").getAsString());
        assertFalse(trace.toString().contains(URL));
        var command = JsonParser.parseString(trace.getLast()).getAsJsonObject()
                .getAsJsonArray("commands").get(0).getAsJsonObject();
        assertEquals("http-v1", command.get("binding").getAsString());
        var calls = new AtomicInteger();
        var done = open(format, 1010).dispatch(id, request -> {
            calls.incrementAndGet();
            assertEquals("http.get", request.name());
            assertEquals(URL, request.argument());
            return HttpBinding.fixture(execution, id, 1010, (String) request.argument());
        });
        var original = assertInstanceOf(ReLangRecord.class, done.state().terminalResult());
        assertEquals("http.HttpResponse", original.getTypeName());
        assertEquals(200L, original.getField("status"));
        assertEquals("OK", original.getField("statusText"));
        var body = assertInstanceOf(ReLangBytes.class, original.getField("body"));
        assertArrayEquals("hello".getBytes(java.nio.charset.StandardCharsets.UTF_8), body.getData());
        var headers = assertInstanceOf(ReLangJson.class, original.getField("headers"));
        assertEquals("text/plain", JsonParser.parseString(headers.getJsonText()).getAsJsonObject()
                .get("content-type").getAsString());
        var reopened = open(format, 99000);
        var replay = reopened.resume(execution);
        assertEquals(done.revision(), replay.revision());
        assertEquals(original, replay.state().terminalResult());
        assertThrows(IllegalStateException.class, () -> reopened.dispatch(id, ignored -> calls.incrementAndGet()));
        assertEquals(1, calls.get());

        var saved = replay.state().toProto();
        var changed = saved.getAwaitablesOrThrow(id).toBuilder();
        changed.getOperationBuilder().setArgument(StateValueCodec.toProto("relative"));
        var forged = saved.toBuilder().putAwaitables(id, changed.build()).clearChecksum();
        forged.setChecksum(SnapshotCodec.checksum(forged.build()));
        var refused = assertThrows(SnapshotException.class, () -> ResumableState.fromProto(forged.build()));
        assertTrue(refused.getMessage().contains("Invalid URL outcome"));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void rejectsInvalidUrlWithoutAnAttempt(String format) throws Exception {
        var execution = start(format, "not a URL");
        var done = open(format, 1000).resume(execution);
        var handle = done.state().getAwaitableTable().getAll().values().iterator().next();
        assertTrue(handle.operation().attempts().isEmpty());
        assertThrows(IllegalStateException.class, () -> open(format, 1010).dispatch(handle.getId(), ignored -> fail()));
        assertEquals("InvalidRequest", error(open(format, 1010).load()).getTypeName());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void repairsHttpPolicyAndTimesOutAtTheSavedDeadline(String format) throws Exception {
        var execution = start(format, URL);
        var worker = open(format, 1000);
        assertThrows(PaymentBinding.InvalidPolicy.class, () ->
                withPolicies(Map.of("http", new Policy(1, 0)), () -> worker.resume(execution)));
        var inspection = StateInspection.read(temp.resolve("state"), format);
        var policy = JsonParser.parseString(inspection).getAsJsonObject().getAsJsonObject("policyError");
        assertEquals("http", policy.get("family").getAsString());
        var repaired = withPolicies(Map.of("http.get", new Policy(1, 100)), () -> open(format, 1010).resume(execution));
        var id = repaired.state().getAwaitedHandleId();
        assertEquals(1100, repaired.state().getAwaitableTable().get(id).operation().deadline());
        var expired = open(format, 1100).fireTimer(id);
        assertEquals(ReLangFailure.create("ActionTimedOut", execution, id, 1100, Map.of(
                "actionType", "http", "actionName", "http.get", "timeout", new ReLangDuration(100))),
                expired.state().terminalResult());
        assertThrows(IllegalStateException.class, () -> open(format, 1100).dispatch(id, ignored -> fail()));
    }

    private static ReLangRecord error(CheckpointStore.Loaded done) {
        var failure = assertInstanceOf(ReLangFailure.class, done.state().terminalResult());
        assertEquals("http", failure.member("actionType"));
        assertEquals("http.get", failure.member("actionName"));
        return assertInstanceOf(ReLangRecord.class, failure.member("actionError"));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void preservesUncertaintyUntilVerifiedStatusArrives(String format) throws Exception {
        var url = "https://example.test/missing";
        var execution = start(format, url);
        var worker = open(format, 1000);
        var id = worker.resume(execution).state().getAwaitedHandleId();
        assertThrows(IOException.class, () -> worker.dispatch(id, request -> { throw new IOException("lost"); }));
        var restarted = open(format, 99000);
        var op = restarted.fireTimer(id).state().getAwaitableTable().get(id).operation();
        assertTrue(op.uncertain());
        assertThrows(IllegalStateException.class, () -> restarted.dispatch(id, ignored -> fail()));
        var attempt = op.attempts().getFirst().id();
        var before = store(format).manifest();
        var incomplete = new ReLangRecord("http.HttpResponse", Map.of("status", 404L));
        assertThrows(IllegalArgumentException.class, () -> restarted.confirm(id, attempt, incomplete, "wrong"));
        assertEquals(before, store(format).manifest());
        var status = HttpBinding.fixture(execution, id, 99000, url);
        var done = restarted.confirm(id, attempt, status, "verified");
        assertEquals("HttpStatus", error(done).getTypeName());
        assertEquals(404L, error(done).getField("status"));
        assertEquals(status, open(format, 99001).load().state().terminalResult());
    }
}
