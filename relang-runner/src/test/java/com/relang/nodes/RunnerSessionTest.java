package com.relang.nodes;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.relang.RuntimeIdentity;
import com.relang.conformance.EventScenario;
import com.relang.proto.ResumableStateProtos.LocalValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class RunnerSessionTest {
    private static final String REQUEST = "await request(\"echo\", 42, 2, 1h);";
    @TempDir Path temp;

    private JsonObject options(String script) {
        var open = new JsonObject();
        open.addProperty("abi", 3);
        open.add("integerProfile", SnapshotCodec.profile(IntegerLimits.defaults()));
        open.addProperty("semantics", RuntimeIdentity.VERSION);
        open.addProperty("path", temp.resolve("state").toString());
        open.addProperty("source", script);
        open.addProperty("bindings", "echo-v1");
        return open;
    }

    private static byte[] bytes(JsonObject json) { return json.toString().getBytes(UTF_8); }

    private static JsonObject call(RunnerSession session, JsonObject request) {
        return JsonParser.parseString(new String(session.call(bytes(request)), UTF_8)).getAsJsonObject();
    }

    private static JsonObject op(String name, JsonObject state) {
        var request = new JsonObject();
        request.addProperty("op", name);
        if (state != null) {
            request.add("executionId", state.get("executionId"));
            request.add("revision", state.get("revision"));
        }
        return request;
    }

    private static JsonObject poll(JsonObject state, int index) {
        var request = op("poll", state);
        request.add("operationId", state.getAsJsonArray("requests").get(index).getAsJsonObject().get("operationId"));
        return request;
    }

    private static JsonObject reply(String name, JsonObject polled) {
        var request = op(name, polled);
        var work = polled.getAsJsonObject("work");
        for (var field : List.of("operationId", "attemptId", "commandKey")) request.add(field, work.get(field));
        request.addProperty("evidence", "receipt");
        if (name.equals("success")) request.add("value", work.get("argument"));
        return request;
    }

    private static void fault(int code, Executable action) {
        var failure = assertThrows(RunnerSession.Fault.class, action);
        assertEquals(code, failure.code(), failure.getMessage());
    }

    private static LinkedHashMap<Long, String> pending(JsonObject state) throws Exception {
        var map = new LinkedHashMap<Long, String>();
        for (var element : state.getAsJsonArray("requests")) {
            var item = element.getAsJsonObject();
            assertFalse(item.has("attemptId"));
            var argument = LocalValue.parseFrom(Base64.getDecoder().decode(item.get("argument").getAsString()));
            assertNull(map.put(argument.getLongValue(), item.get("commandKey").getAsString()));
        }
        return map;
    }

    @Test
    void dispatchLimitOnlyOffersReservedOperationsAfterReopen() throws Exception {
        var config = bytes(options("""
                [1, 2].map { request("echo", it, 1, 1h) }.concurrency(1)
                42
                """));
        var state = call(RunnerSession.open(config), op("start", null));
        assertEquals(List.of(1L), List.copyOf(pending(state).keySet()));
        var loaded = new CheckpointStore(temp.resolve("state"), "protobuf").read();
        var members = loaded.state().getAwaitableTable().dispatchLimits().groups().getFirst().members();
        var early = poll(state, 0);
        early.addProperty("operationId", members.getLast());
        fault(-4, () -> call(RunnerSession.open(config), early));
        var sent = call(RunnerSession.open(config), poll(state, 0));
        var next = call(RunnerSession.open(config), reply("success", sent));
        assertEquals(List.of(2L), List.copyOf(pending(next).keySet()));
        assertEquals(next, call(RunnerSession.open(config), op("status", null)));
        assertEquals(RunnerJson.encode(42L), next.get("result").getAsString());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void replaysSharedEchoTraceAfterEachReply(int order) throws Exception {
        var fixture = EventScenario.discover(Path.of("../conformance/events")).stream()
                .filter(s -> s.id().equals("queued")).findFirst().orElseThrow();
        var config = bytes(options(Files.readString(fixture.directory().resolve("worker.re"))));
        var session = RunnerSession.open(config);
        var state = call(session, op("start", null));
        var keys = pending(state);
        assertEquals(fixture.initial(), List.copyOf(keys.keySet()));
        var sent = new HashSet<String>();
        for (var event : fixture.orders().get(order)) {
            var polled = call(session, poll(state, List.copyOf(keys.keySet()).indexOf(event.deliver())));
            var key = polled.getAsJsonObject("work").get("commandKey").getAsString();
            assertEquals(keys.remove(event.deliver()), key);
            assertTrue(sent.add(key));
            state = call(session, reply("success", polled));
            session = RunnerSession.open(config);
            assertEquals(state, call(session, op("status", null)));
            var remaining = pending(state);
            assertEquals(event.pending(), List.copyOf(remaining.keySet()));
            assertTrue(remaining.entrySet().containsAll(keys.entrySet()));
            keys = remaining;
        }
        assertEquals(3, sent.size());
        assertEquals("COMPLETED", state.get("lifecycle").getAsString());
        assertEquals(RunnerJson.encode(705L), state.get("result").getAsString());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void exitsOnEachFailedEchoAfterRestart(int index) throws Exception {
        var config = bytes(options(Files.readString(Path.of("../conformance/events/queued/worker.re"))));
        var state = call(RunnerSession.open(config), op("start", null));
        for (int i = 0; i < index; i++) {
            var work = call(RunnerSession.open(config), poll(state, 0));
            state = call(RunnerSession.open(config), reply("success", work));
        }
        var work = call(RunnerSession.open(config), poll(state, 0));
        assertEquals(RunnerJson.encode(List.of(7L, 5L, 700L).get(index)), work.getAsJsonObject("work").get("argument").getAsString());
        var failed = reply("failure", work);
        failed.addProperty("message", "unavailable");
        var done = call(RunnerSession.open(config), failed);
        assertEquals("FAILED", done.get("lifecycle").getAsString());
        var failure = assertInstanceOf(ReLangFailure.class, StateValueCodec.fromProto(
                LocalValue.parseFrom(Base64.getDecoder().decode(done.get("result").getAsString())), null));
        assertEquals(failed.get("operationId").getAsString(), failure.sourceId());
    }

    private static final class Interrupted extends RuntimeException {}

    private static RunnerSession interruptAt(byte[] config, String phase) {
        return RunnerSession.open(config, hook -> {
            if (phase.equals(hook)) throw new Interrupted();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"before-admit", "after-admit", "before-prepare", "after-prepare",
            "before-checkpoint", "after-checkpoint", "before-finalize", "after-finalize"})
    void interruptedStartKeepsAdmittedIdentityAndClock(String phase) {
        var config = bytes(options(REQUEST));
        var start = op("start", null);
        assertThrows(Interrupted.class, () -> call(interruptAt(config, phase), start));
        var recovered = RunnerSession.open(config);
        var status = op("status", null);
        if (phase.equals("before-admit")) {
            fault(-4, () -> call(recovered, status));
            call(recovered, start);
        }
        var state = call(recovered, status);
        if (state.get("lifecycle").getAsString().equals("STARTING")) {
            assertEquals("START", state.get("recovery").getAsString());
            var resumed = call(recovered, start);
            assertEquals(state.get("executionId"), resumed.get("executionId"));
            assertEquals(state.get("createdAt"), resumed.get("createdAt"));
            state = resumed;
        }
        assertEquals("WAITING", state.get("lifecycle").getAsString());
        assertEquals(1, state.getAsJsonArray("requests").size());
        fault(-4, () -> call(recovered, start));
    }

    @ParameterizedTest
    @ValueSource(strings = {"before-admit", "after-admit", "before-prepare", "after-prepare",
            "before-checkpoint", "after-checkpoint", "before-finalize", "after-finalize",
            "before-acknowledge", "after-acknowledge"})
    void interruptedConfirmationNeverResends(String phase) {
        var config = bytes(options(REQUEST));
        var session = RunnerSession.open(config);
        var polled = call(session, poll(call(session, op("start", null)), 0));
        var success = reply("success", polled);
        assertThrows(Interrupted.class, () -> call(interruptAt(config, phase), success));
        var recovered = RunnerSession.open(config);
        var state = call(recovered, op("status", null));
        assertFalse(state.has("work"));
        if (!state.has("result")) {
            assertEquals(polled.get("requests"), state.get("requests"));
            if (!phase.equals("before-admit")) assertEquals("RESUME", state.get("recovery").getAsString());
            var resend = poll(state, 0);
            fault(-4, () -> call(recovered, resend));
            state = call(recovered, phase.equals("before-admit") ? success : op("resume", state));
        }
        assertEquals(RunnerJson.encode(42L), state.get("result").getAsString());
        assertTrue(state.getAsJsonArray("requests").isEmpty());
        fault(-4, () -> call(recovered, success));
        success.add("revision", state.get("revision"));
        assertEquals(state, call(recovered, success));
        success.addProperty("evidence", "unrelated");
        fault(-4, () -> call(recovered, success));
        success.addProperty("evidence", "receipt");
        success.addProperty("value", RunnerJson.encode(41L));
        fault(-4, () -> call(recovered, success));
    }

    @Test
    void recoversLazyBackupAfterCrashingOnPrimaryFailure() {
        var config = bytes(options("""
                fn read(n: Int): !Int = await request("echo", n, 1, 1h)
                2 + (read(1) catch read(40) catch 0)
                """));
        var session = RunnerSession.open(config);
        var started = call(session, op("start", null));
        assertEquals(1, started.getAsJsonArray("requests").size());
        var primary = call(session, poll(started, 0));
        var failure = reply("failure", primary);
        failure.addProperty("message", "unavailable");
        assertThrows(Interrupted.class, () -> call(interruptAt(config, "after-admit"), failure));
        var recovered = RunnerSession.open(config);
        var pending = call(recovered, failure);
        assertEquals(1, pending.getAsJsonArray("requests").size());
        var backup = call(RunnerSession.open(config), poll(pending, 0));
        var success = reply("success", backup);
        assertNotEquals(failure.get("operationId"), success.get("operationId"));
        assertEquals(RunnerJson.encode(40L), success.get("value").getAsString());
        var done = call(RunnerSession.open(config), success);
        assertEquals("COMPLETED", done.get("lifecycle").getAsString());
        assertEquals(RunnerJson.encode(42L), done.get("result").getAsString());
        assertTrue(done.getAsJsonArray("requests").isEmpty());
    }

    @Test
    void retriesAdmittedFailureAfterRestartWithoutChangingItsObservationTime() {
        var config = bytes(options(REQUEST));
        var session = RunnerSession.open(config);
        var polled = call(session, poll(call(session, op("start", null)), 0));
        var failure = reply("failure", polled);
        failure.addProperty("message", "unavailable");
        assertThrows(Interrupted.class, () -> call(interruptAt(config, "after-admit"), failure));

        var recovered = RunnerSession.open(config);
        for (var field : List.of("message", "evidence")) {
            var conflict = failure.deepCopy();
            conflict.addProperty(field, "different");
            fault(-4, () -> call(recovered, conflict));
        }
        var done = call(recovered, failure);
        assertEquals("FAILED", done.get("lifecycle").getAsString());
        assertTrue(done.getAsJsonArray("requests").isEmpty());
        failure.add("revision", done.get("revision"));
        assertEquals(done, call(RunnerSession.open(config), failure));
    }

    @Test
    void manualHoldAllowsAdmittedReceiptRecoveryAndAcknowledgment() throws Exception {
        var config = bytes(options(REQUEST));
        var session = RunnerSession.open(config);
        var polled = call(session, poll(call(session, op("start", null)), 0));
        var store = new CheckpointStore(temp.resolve("state"), "protobuf");
        var worker = new DurableWorker(store, org.graalvm.polyglot.Source.create("relang", REQUEST),
                "echo-v1", System::currentTimeMillis, ignored -> {});
        worker.suspend(polled.get("executionId").getAsString(), DurableWorker.HostBlocker.ResourceLimit);
        var held = call(session, op("status", null));
        var success = reply("success", polled);
        success.add("revision", held.get("revision"));
        assertThrows(Interrupted.class, () -> call(interruptAt(config, "after-admit"), success));

        var reopened = RunnerSession.open(config);
        var pending = call(reopened, op("status", null));
        assertEquals("RESUME", pending.get("recovery").getAsString());
        var settled = call(reopened, op("resume", pending));
        assertEquals("SUSPENDED", settled.get("lifecycle").getAsString());
        assertFalse(settled.has("result"));
        assertFalse(settled.has("recovery"));
        assertTrue(settled.getAsJsonArray("requests").isEmpty());
        assertTrue(store.acknowledged(worker.load().revision(), success.get("operationId").getAsString()));
    }

    @Test
    void replaysLateReceiptAfterCancelAndLostAcknowledgment() throws Exception {
        var config = bytes(options(REQUEST));
        var session = RunnerSession.open(config);
        var polled = call(session, poll(call(session, op("start", null)), 0));
        var canceled = call(session, op("cancel", polled));
        assertEquals("CANCELED", canceled.get("lifecycle").getAsString());
        var reply = reply("success", polled);
        reply.add("revision", canceled.get("revision"));
        assertThrows(Interrupted.class, () -> call(interruptAt(config, "after-checkpoint"), reply));
        var reopened = RunnerSession.open(config);
        var saved = call(reopened, op("status", null));
        assertEquals("CANCELED", saved.get("lifecycle").getAsString());
        assertTrue(saved.getAsJsonArray("requests").isEmpty());
        reply.add("revision", saved.get("revision"));
        var store = new CheckpointStore(temp.resolve("state"), "protobuf");
        var revision = store.read().revision();
        var id = reply.get("operationId").getAsString();
        assertFalse(store.acknowledged(revision, id));
        assertEquals(saved, call(reopened, reply));
        assertTrue(store.acknowledged(revision, id));
        reply.addProperty("value", RunnerJson.encode(99L));
        fault(-4, () -> call(reopened, reply));
    }

    @Test
    void validatesNestedValuesAgainstScriptDeclarationsBeforeSettling() {
        var session = RunnerSession.open(bytes(options("type Item { n: Int }\n" + REQUEST)));
        var polled = call(session, poll(call(session, op("start", null)), 0));
        var success = reply("success", polled);
        for (var invalid : List.of(new ReLangRecord("Item", java.util.Map.of("n", "wrong")),
                new ReLangRecord("Unknown", java.util.Map.of("n", 42L)), ReLangFailure.host("e", "h", 1, "read", "hidden"))) {
            success.addProperty("value", RunnerJson.encode(new ReLangList(List.of(invalid))));
            fault(-2, () -> call(session, success));
        }
        var values = new ReLangList(List.of(new ReLangRecord("Item", java.util.Map.of("n", 42L))));
        success.addProperty("value", RunnerJson.encode(values));
        assertEquals(success.get("value"), call(session, success).get("result"));
    }

    @Test
    void rejectsInactiveNontransferableAlternativesBeforeAdmittingAReply() {
        var config = bytes(options("""
                type Choice = Good | Bad
                type Good { n: Int }
                type Bad { job: *Int }
                type Envelope { choice: Choice }
                """ + REQUEST));
        var session = RunnerSession.open(config);
        var polled = call(session, poll(call(session, op("start", null)), 0));
        var success = reply("success", polled);
        var good = new ReLangRecord("Good", java.util.Map.of("n", 7L));
        var envelope = new ReLangRecord("Envelope", java.util.Map.of("choice", good));
        success.addProperty("value", RunnerJson.encode(envelope));
        fault(-2, () -> call(session, success));
        success.addProperty("value", RunnerJson.encode(42L));
        assertEquals(success.get("value"), call(RunnerSession.open(config), success).get("result"));
    }

    @Test
    void rejectsInvalidNestedMapRepliesBeforeCommitAndRestoresTypedKeys() {
        var config = bytes(options("type Item { n: Int }\n" + REQUEST));
        var session = RunnerSession.open(config);
        var polled = call(session, poll(call(session, op("start", null)), 0));
        var success = reply("success", polled);
        var map = ReLangMap.empty(ReLangMap.KeyKind.INT).put(-1L, ReLangNone.SINGLETON);
        for (var invalid : List.of(new ReLangRecord("Item", java.util.Map.of("n", "wrong")),
                new ReLangRecord("Unknown", java.util.Map.of("n", 42L)), ReLangFailure.host("e", "h", 1, "read", "hidden"))) {
            success.addProperty("value", RunnerJson.encode(map.put(1L, invalid)));
            fault(-2, () -> call(session, success));
        }
        var result = RunnerJson.encode(map.put(1L, new ReLangRecord("Item", java.util.Map.of("n", 42L))));
        success.addProperty("value", result);
        var completed = call(RunnerSession.open(config), success);
        assertEquals(result, completed.get("result").getAsString());
        assertEquals(completed, call(RunnerSession.open(config), op("status", null)));
    }

    @Test
    void requiresFencedProofAndKeepsKeyAcrossRetry() {
        var config = bytes(options(REQUEST));
        var session = RunnerSession.open(config);
        var start = call(session, op("start", null));
        var polled = call(session, poll(start, 0));
        assertEquals(start.getAsJsonArray("requests").get(0).getAsJsonObject().get("deadline"), start.get("nextWakeAt"));
        assertFalse(polled.has("nextWakeAt"));
        var reopened = RunnerSession.open(config);
        fault(-4, () -> call(reopened, poll(start, 0)));
        fault(-4, () -> call(reopened, op("cancel", start)));
        fault(-4, () -> call(reopened, poll(polled, 0)));
        var proof = reply("reconcile", polled);
        proof.addProperty("noEffect", true);
        proof.addProperty("fenced", false);
        fault(-2, () -> call(reopened, proof));
        proof.addProperty("fenced", true);
        var eligible = call(reopened, proof);
        proof.add("revision", eligible.get("revision"));
        assertEquals(eligible, call(RunnerSession.open(config), proof));
        proof.addProperty("evidence", "unrelated");
        fault(-4, () -> call(reopened, proof));
        var retry = call(reopened, poll(eligible, 0));
        for (var kind : List.of("success", "failure")) {
            var stale = reply(kind, polled);
            stale.add("revision", retry.get("revision"));
            if (kind.equals("failure")) stale.addProperty("message", "old failure");
            fault(-4, () -> call(reopened, stale));
        }
        assertEquals(retry.get("revision"), call(reopened, op("status", null)).get("revision"));
        var failure = reply("failure", retry);
        assertEquals(proof.get("commandKey"), failure.get("commandKey"));
        assertNotEquals(proof.get("attemptId"), failure.get("attemptId"));
        failure.addProperty("message", "unavailable");
        var done = call(reopened, failure);
        assertEquals("FAILED", done.get("lifecycle").getAsString());
        assertTrue(done.getAsJsonArray("requests").isEmpty());
        failure.add("revision", done.get("revision"));
        assertEquals(done, call(RunnerSession.open(config), failure));
        failure.addProperty("message", "another error");
        fault(-4, () -> call(reopened, failure));
    }

    private static String nested(int depth) {
        var value = LocalValue.newBuilder().setLongValue(1).build();
        for (int i = 0; i < depth; i++) {
            var wrapper = LocalValue.newBuilder();
            wrapper.getListValueBuilder().addElements(value);
            value = wrapper.build();
        }
        return Base64.getEncoder().encodeToString(value.toByteArray());
    }

    @Test
    void overdeepReceiptCannotPoisonTheStore() throws Exception {
        var config = bytes(options(REQUEST));
        var session = RunnerSession.open(config);
        var polled = call(session, poll(call(session, op("start", null)), 0));
        var success = reply("success", polled);
        var before = call(session, op("status", null));
        var checkpoint = Files.readAllBytes(temp.resolve("state"));
        var inbox = Files.readAllBytes(temp.resolve("state.inbox"));
        for (int depth : List.of(49, 50)) {
            success.addProperty("value", nested(depth));
            fault(-2, () -> call(session, success));
            assertArrayEquals(checkpoint, Files.readAllBytes(temp.resolve("state")));
            assertArrayEquals(inbox, Files.readAllBytes(temp.resolve("state.inbox")));
            assertEquals(before, call(RunnerSession.open(config), op("status", null)));
        }
        success.addProperty("value", nested(48));
        var done = call(session, success);
        assertEquals(nested(48), done.get("result").getAsString());
        assertEquals(done, call(RunnerSession.open(config), op("status", null)));
    }

    @Test
    void guestWrappingAReceiptKeepsEvidenceButDiscardsSpeculativeCommands() {
        var config = bytes(options("""
                let x = await request("echo", 42, 2, 1h);
                request("later", 7, 1, 1h);
                [[x]];
                """));
        var session = RunnerSession.open(config);
        var polled = call(session, poll(call(session, op("start", null)), 0));
        var success = reply("success", polled);
        success.addProperty("value", nested(48));
        fault(-6, () -> call(session, success));
        var reopened = RunnerSession.open(config);
        var ready = call(reopened, op("status", null));
        assertEquals("RESUME", ready.get("recovery").getAsString());
        assertTrue(ready.getAsJsonArray("requests").isEmpty());
        fault(-6, () -> call(reopened, op("resume", ready)));
        var parked = call(RunnerSession.open(config), op("status", null));
        assertEquals("CANCEL", parked.get("recovery").getAsString());
        assertTrue(parked.getAsJsonArray("requests").isEmpty());
        var canceled = call(reopened, op("cancel", parked));
        assertEquals("CANCELED", canceled.get("lifecycle").getAsString());
    }

    @Test
    void overdeepFirstResultDoesNotLeaveAClaim() {
        var config = bytes(options("[".repeat(50) + "1" + "]".repeat(50) + ";"));
        var session = RunnerSession.open(config);
        fault(-6, () -> call(session, op("start", null)));
        assertFalse(Files.exists(temp.resolve("state")));
        assertFalse(Files.exists(temp.resolve("state.inbox")));
        fault(-4, () -> call(RunnerSession.open(config), op("status", null)));
    }

    @Test
    void lateReceiptAfterCancellationDoesNotRebuildAnOversizedJoin() {
        var config = bytes(options("""
                let a = request("a", 1, 1, 1h);
                let b = request("b", 2, 1, 1h);
                await (a and b);
                """));
        var session = RunnerSession.open(config);
        var first = call(session, poll(call(session, op("start", null)), 0));
        var second = call(session, poll(call(session, reply("success", first)), 0));
        var success = reply("success", second);
        success.addProperty("value", nested(48));
        fault(-2, () -> call(session, success));
        var waiting = call(RunnerSession.open(config), op("status", null));
        assertEquals(second.get("revision"), waiting.get("revision"));
        var canceled = call(session, op("cancel", waiting));
        success.add("revision", canceled.get("revision"));
        var late = call(RunnerSession.open(config), success);
        assertEquals("CANCELED", late.get("lifecycle").getAsString());
        assertTrue(late.getAsJsonArray("requests").isEmpty());
        success.add("revision", late.get("revision"));
        assertEquals(late, call(RunnerSession.open(config), success));
    }

    @Test
    void deepestSupportedJoinAfterSuccessfulClosurePreservesLosingRequests() {
        var config = bytes(options("""
                let a = request("a", 1, 1, 1h);
                let b = request("b", 2, 1, 1h);
                let c = request("c", 3, 1, 1h);
                let d = request("d", 4, 1, 1h);
                let race = (a and b) or (c and d);
                42;
                """));
        var session = RunnerSession.open(config);
        var first = call(session, poll(call(session, op("start", null)), 0));
        var second = call(session, poll(call(session, reply("success", first)), 0));
        var success = reply("success", second);
        success.addProperty("value", nested(48));
        fault(-2, () -> call(session, success));
        assertEquals(second.get("revision"), call(RunnerSession.open(config), op("status", null)).get("revision"));
        success.addProperty("value", nested(47));
        var late = call(session, success);
        assertEquals(2, late.getAsJsonArray("requests").size());
        assertEquals(second.get("result"), late.get("result"));
        var reopened = RunnerSession.open(config);
        assertEquals(late, call(reopened, op("status", null)));
        var losingPoll = poll(second, 1);
        losingPoll.add("revision", late.get("revision"));
        assertEquals("c", call(reopened, losingPoll).getAsJsonObject("work").get("name").getAsString());
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void positionalWaitReservesDepthBeforeAcceptingAReply(boolean joined) throws Exception {
        var config = bytes(options("""
                let a = request("x", 1, 1, 1h)
                let r = await [%s]
                await timer(1ms)
                r
                """.formatted(joined ? "a and a" : "a")));
        var session = RunnerSession.open(config);
        var polled = call(session, poll(call(session, op("start", null)), 0));
        var checkpoint = Files.readAllBytes(temp.resolve("state"));
        var inbox = Files.readAllBytes(temp.resolve("state.inbox"));
        var success = reply("success", polled);
        int limit = joined ? 46 : 47;
        success.addProperty("value", nested(limit + 1));
        fault(-2, () -> call(session, success));
        assertArrayEquals(checkpoint, Files.readAllBytes(temp.resolve("state")));
        assertArrayEquals(inbox, Files.readAllBytes(temp.resolve("state.inbox")));
        success.addProperty("value", nested(limit));
        var waiting = call(RunnerSession.open(config), success);
        assertTrue(waiting.has("nextWakeAt"));
        assertTrue(waiting.getAsJsonArray("requests").isEmpty());
        assertEquals(waiting, call(RunnerSession.open(config), op("status", null)));
    }

    @Test
    void threeWayJoinReservesDepthForEachProjectedPair() {
        var config = bytes(options("""
                let a = request("a", 1, 1, 1h);
                let b = request("b", 2, 1, 1h);
                let c = request("c", 3, 1, 1h);
                await (a and b and c);
                """));
        var state = call(RunnerSession.open(config), op("start", null));
        for (int limit : List.of(46, 46, 47)) {
            var session = RunnerSession.open(config);
            var polled = call(session, poll(state, 0));
            var success = reply("success", polled);
            success.addProperty("value", nested(limit + 1));
            fault(-2, () -> call(session, success));
            assertEquals(polled.get("revision"), call(RunnerSession.open(config), op("status", null)).get("revision"));
            success.addProperty("value", nested(limit));
            state = call(session, success);
        }
        assertEquals("COMPLETED", state.get("lifecycle").getAsString());
        assertEquals(state, call(RunnerSession.open(config), op("status", null)));
    }

    @Test
    void reserveSpaceForSharedJoinsBeforeTheFirstChildSettles() {
        var config = bytes(options("""
                let a = request("a", 1, 1, 1h);
                let b = request("b", 2, 1, 1h);
                let c = request("c", 3, 1, 1h);
                let d = request("d", 4, 1, 1h);
                let z = request("z", 5, 1, 1h);
                let pair = a and b;
                let gate = b or z;
                let race = (gate and c) or d;
                42;
                """));
        var session = RunnerSession.open(config);
        var intent = call(session, poll(call(session, op("start", null)), 1));
        var success = reply("success", intent);
        success.addProperty("value", nested(48));
        fault(-2, () -> call(session, success));
        success.addProperty("value", nested(47));
        call(session, success);
        var reopened = RunnerSession.open(config);
        var waiting = call(reopened, op("status", null));
        assertEquals(4, waiting.getAsJsonArray("requests").size());
        var c = call(reopened, poll(waiting, 1));
        assertEquals("c", c.getAsJsonObject("work").get("name").getAsString());
        var after = call(reopened, reply("success", c));
        assertEquals(3, after.getAsJsonArray("requests").size());
        assertEquals("a", after.getAsJsonArray("requests").get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test
    void laterJoinCannotPublishWorkWhoseResultWouldBeImpossibleToSave() {
        var config = bytes(options("""
                let a = request("a", 1, 1, 1h);
                await a;
                let b = request("b", 2, 1, 1h);
                let pair = a and b;
                42;
                """));
        var session = RunnerSession.open(config);
        var intent = call(session, poll(call(session, op("start", null)), 0));
        var success = reply("success", intent);
        success.addProperty("value", nested(48));
        fault(-6, () -> call(session, success));
        var reopened = RunnerSession.open(config);
        var state = call(reopened, op("status", null));
        assertEquals("RESUME", state.get("recovery").getAsString());
        assertTrue(state.getAsJsonArray("requests").isEmpty());
        fault(-6, () -> call(reopened, op("resume", state)));
        var parked = call(reopened, op("status", null));
        assertEquals("CANCEL", parked.get("recovery").getAsString());
        assertTrue(parked.getAsJsonArray("requests").isEmpty());
    }

    @ParameterizedTest @ValueSource(strings = {"bits", "snapshot"})
    void firstStepRetainsQuotaAndOriginalStartAcrossProfileChange(String kind) throws Exception {
        var config = options("request(\"discard\", 1, 1, 1h); let n = 7; n + 1;");
        var profile = IntegerLimits.defaults().toBuilder();
        if (kind.equals("bits")) profile.setMagnitudeBits(3);
        else profile.setSnapshotBytes(1);
        config.add("integerProfile", SnapshotCodec.profile(profile.build()));
        var session = RunnerSession.open(bytes(config));
        var state = call(session, op("start", null));
        assertEquals("SUSPENDED", state.get("lifecycle").getAsString());
        assertEquals("0", state.get("revision").getAsString());
        assertTrue(state.getAsJsonArray("requests").isEmpty());
        assertFalse(state.has("recovery"));
        var diagnostic = state.getAsJsonArray("blockers").get(0).getAsJsonObject().getAsJsonObject("diagnostic");
        assertEquals(kind, diagnostic.get("kind").getAsString());
        assertEquals(kind.equals("bits") ? "3" : "1", diagnostic.get("bound").getAsString());
        var reopened = RunnerSession.open(bytes(config));
        assertEquals(state, call(reopened, op("status", null)));
        assertEquals(state, call(reopened, op("resume", state)));
        fault(-4, () -> call(reopened, op("start", null)));
        assertFalse(Files.exists(temp.resolve("state")));
        var store = new CheckpointStore(temp.resolve("state"), "protobuf", ignored -> {}, profile.build());
        var manifest = store.manifest();
        assertTrue(manifest.get("checkpoint").isJsonNull());
        var generation = manifest.get("generation").getAsLong();
        var id = state.get("executionId").getAsString();
        assertThrows(SnapshotException.class, () -> store.migrateProfile(id, generation - 1, IntegerLimits.defaults()));
        store.migrateProfile(id, generation, IntegerLimits.defaults());
        fault(-3, () -> call(reopened, op("status", null)));
        config.add("integerProfile", SnapshotCodec.profile(IntegerLimits.defaults()));
        var repaired = RunnerSession.open(bytes(config));
        var done = call(repaired, op("start", null));
        assertEquals(state.get("createdAt"), done.get("createdAt"));
        assertEquals(state.get("executionId"), done.get("executionId"));
        assertEquals(state.get("blockers"), done.get("archived"));
        assertEquals(RunnerJson.encode(8L), done.get("result").getAsString());
    }

    @Test
    void blockedReceiptNeverResendsAndReplaysOriginalEmissionTimeAfterMigration() throws Exception {
        var config = options("let n: Int = await request(\"echo\", 7, 1, 1h); n + 1;");
        var limited = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        config.add("integerProfile", SnapshotCodec.profile(limited));
        var session = RunnerSession.open(bytes(config));
        var sent = call(session, poll(call(session, op("start", null)), 0));
        var saved = call(session, reply("success", sent));
        assertEquals("SUSPENDED", saved.get("lifecycle").getAsString());
        assertEquals(sent.get("revision"), saved.get("revision"));
        assertFalse(saved.has("recovery"));
        fault(-4, () -> call(session, poll(saved, 0)));
        assertEquals(saved, call(RunnerSession.open(bytes(config)), op("resume", saved)));
        var store = new CheckpointStore(temp.resolve("state"), "protobuf", ignored -> {}, limited);
        var manifest = store.manifest();
        var input = manifest.getAsJsonArray("inputs").get(0).getAsJsonObject();
        assertEquals("pending", input.get("state").getAsString());
        store.migrateProfile(saved.get("executionId").getAsString(), manifest.get("generation").getAsLong(), IntegerLimits.defaults());
        config.add("integerProfile", SnapshotCodec.profile(IntegerLimits.defaults()));
        var repaired = RunnerSession.open(bytes(config));
        var status = call(repaired, op("status", null));
        assertEquals("RESUME", status.get("recovery").getAsString());
        var done = call(repaired, op("resume", status));
        assertEquals(RunnerJson.encode(8L), done.get("result").getAsString());
        var restored = new CheckpointStore(temp.resolve("state"), "protobuf");
        assertEquals(input.get("emittedAt").getAsLong(), restored.read().state().header().getCapturedAt());
        assertEquals(1, restored.commands().size());
        var consumed = restored.manifest().getAsJsonArray("inputs").get(0).getAsJsonObject();
        for (var field : List.of("eventId", "emittedAt", "acceptedAt", "deliveryId", "body")) {
            assertEquals(input.get(field), consumed.get(field));
        }
    }

    @Test
    void retainedTimerDoesNotHideAnotherDeadlineOrAdvertiseItself() throws Exception {
        var config = options("let first = timer(0ms); let later = timer(100ms); await first; let n = 7; let x = n + 1; await later; x;");
        config.getAsJsonObject("integerProfile").addProperty("magnitudeBits", "3");
        var session = RunnerSession.open(bytes(config));
        var root = call(session, op("start", null));
        var blocked = call(session, op("resume", root));
        assertEquals("SUSPENDED", blocked.get("lifecycle").getAsString());
        assertEquals(root.get("createdAt").getAsLong() + 100, blocked.get("nextWakeAt").getAsLong());
        long deadline = blocked.get("nextWakeAt").getAsLong();
        Thread.sleep(Math.max(0, deadline - System.currentTimeMillis() + 1));
        var retained = call(RunnerSession.open(bytes(config)), op("resume", blocked));
        assertEquals(blocked.get("blockers"), retained.get("blockers"));
        assertFalse(retained.has("nextWakeAt"));
        assertEquals(retained, call(RunnerSession.open(bytes(config)), op("resume", retained)));
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var store = new CheckpointStore(temp.resolve("state"), "protobuf", ignored -> {}, profile);
        var manifest = store.manifest();
        var inputs = manifest.getAsJsonArray("inputs");
        assertEquals(2, inputs.size());
        for (var input : inputs) assertEquals("pending", input.getAsJsonObject().get("state").getAsString());
        store.migrateProfile(root.get("executionId").getAsString(), manifest.get("generation").getAsLong(), IntegerLimits.defaults());
        config.add("integerProfile", SnapshotCodec.profile(IntegerLimits.defaults()));
        var repaired = RunnerSession.open(bytes(config));
        var first = call(repaired, op("resume", call(repaired, op("status", null))));
        assertEquals("RESUME", first.get("recovery").getAsString());
        assertEquals(RunnerJson.encode(8L), call(repaired, op("resume", first)).get("result").getAsString());
    }

    @Test
    void cancelBeforeFirstCheckpointArchivesTheQuota() {
        var config = options("42;");
        config.getAsJsonObject("integerProfile").addProperty("snapshotBytes", "1");
        var session = RunnerSession.open(bytes(config));
        var blocked = call(session, op("start", null));
        var closed = call(session, op("cancel", blocked));
        assertEquals("CANCELED", closed.get("lifecycle").getAsString());
        assertEquals(blocked.get("blockers"), closed.get("archived"));
        assertTrue(closed.getAsJsonArray("blockers").isEmpty());
        assertEquals(closed, call(RunnerSession.open(bytes(config)), op("status", null)));
    }

    @Test
    void panicIsASuccessfulStableResponseWithoutWorkOrResult() {
        var script = "request(\"discard\", 1, 1, 1h); let n = 0; 1 / n;";
        var config = bytes(options(script));
        var state = call(RunnerSession.open(config), op("start", null));
        assertEquals("PANICKED", state.get("lifecycle").getAsString());
        var panic = state.getAsJsonObject("panic");
        assertEquals(5, panic.size());
        assertEquals("INTEGER_ZERO_DIVISOR", panic.get("code").getAsString());
        assertEquals("module.re", panic.get("module").getAsString());
        assertEquals(script.indexOf('/'), panic.get("startUtf16").getAsInt());
        assertEquals(script.indexOf('/') + 1, panic.get("endUtf16").getAsInt());
        for (var field : List.of("requests", "blockers", "archived")) assertTrue(state.getAsJsonArray(field).isEmpty());
        for (var field : List.of("work", "result", "nextWakeAt", "recovery")) assertFalse(state.has(field));
        var reopened = RunnerSession.open(config);
        assertEquals(state, call(reopened, op("status", null)));
        assertEquals(state, call(reopened, op("resume", state)));
        assertEquals(state, call(reopened, op("cancel", state)));
    }

    @Test
    void guestFailureBeforeFirstCheckpointLeavesNoExecution() {
        var session = RunnerSession.open(bytes(options("var probe = request(\"probe\", 1, 1, 1s).value(); probe = \"bad\"; let bad: Int = probe!; bad;")));
        var error = assertThrows(RunnerSession.Fault.class, () -> call(session, op("start", null)));
        assertEquals(-6, error.code());
        assertTrue(error.getMessage().contains("RL3001"));
        fault(-4, () -> call(session, op("status", null)));
        assertFalse(Files.exists(temp.resolve("state.inbox")));
    }

    @Test
    void receiptSurvivesGuestFailureAndParkedInputAllowsCancellation() {
        var config = bytes(options("""
                let b = request("b", 2, 2, 1h);
                let x: Int = await request("a", 1, 2, 1h);
                x + (await b);
                """));
        var session = RunnerSession.open(config);
        var polled = call(session, poll(call(session, op("start", null)), 1));
        var success = reply("success", polled);
        success.addProperty("value", RunnerJson.encode("oops"));
        var error = assertThrows(RunnerSession.Fault.class, () -> call(session, success));
        assertEquals(-6, error.code());
        assertTrue(error.getMessage().contains("receipt may already have committed"));
        var reopened = RunnerSession.open(config);
        var ready = call(reopened, op("status", null));
        assertEquals("3", ready.get("revision").getAsString());
        assertEquals("RESUME", ready.get("recovery").getAsString());
        assertFalse(ready.has("nextWakeAt"));
        assertEquals(1, ready.getAsJsonArray("requests").size());
        fault(-4, () -> call(reopened, poll(ready, 0)));
        fault(-6, () -> call(reopened, op("resume", ready)));
        var parked = call(RunnerSession.open(config), op("status", null));
        assertEquals("CANCEL", parked.get("recovery").getAsString());
        assertFalse(parked.has("nextWakeAt"));
        assertEquals(ready.get("revision"), parked.get("revision"));
        for (var input : List.of(op("resume", parked), poll(parked, 0))) {
            var rejected = assertThrows(RunnerSession.Fault.class, () -> call(reopened, input));
            assertEquals(-4, rejected.code());
            assertTrue(rejected.getMessage().contains("Cancel"));
        }
        success.add("revision", parked.get("revision"));
        assertEquals(parked, call(reopened, success));
        var canceled = call(reopened, op("cancel", parked));
        assertEquals("CANCELED", canceled.get("lifecycle").getAsString());
        assertFalse(canceled.has("recovery"));
        assertFalse(canceled.has("nextWakeAt"));
    }

    @Test
    void parkedTimerFencesAPollThatAlreadyReadTheSameRevision() throws Exception {
        var script = "let h = request(\"b\", 2, 2, 1h); await timer(0ms); var probe = request(\"probe\", 1, 1, 1s).value(); probe = \"bad\"; let bad: Int = probe!; bad;";
        var session = RunnerSession.open(bytes(options(script)));
        var state = call(session, op("start", null));
        var store = new CheckpointStore(temp.resolve("state"), "protobuf");
        var worker = new DurableWorker(store, org.graalvm.polyglot.Source.create("relang", script),
                "echo-v1", System::currentTimeMillis, boundary -> {
                    if (boundary == DurableWorker.Boundary.BEFORE_INTENT) {
                        fault(-6, () -> call(session, op("resume", state)));
                    }
                });
        var loaded = store.read();
        var id = poll(state, 0).get("operationId").getAsString();
        assertThrows(CheckpointStore.Occupied.class, () -> worker.beginPoll(loaded, id));
        assertEquals(loaded.revision(), store.read().revision());
        var parked = call(session, op("status", null));
        assertEquals("CANCEL", parked.get("recovery").getAsString());
        assertEquals(state.get("requests"), parked.get("requests"));
    }

    @Test
    void earlyResumeKeepsEarliestDeadlineAcrossRestart() {
        var config = bytes(options("timer(2h); await timer(1h); 1;"));
        var session = RunnerSession.open(config);
        var state = call(session, op("start", null));
        assertEquals(Long.toString(state.get("createdAt").getAsLong() + 3_600_000),
                state.get("nextWakeAt").getAsString());
        assertFalse(state.has("recovery"));
        assertEquals(state, call(session, op("resume", state)));
        assertEquals(state, call(RunnerSession.open(config), op("status", null)));
        assertFalse(call(session, op("cancel", state)).has("nextWakeAt"));
    }

    @Test
    void uncertainRequestStillLetsTheRaceTimerWin() {
        var config = bytes(options("let h = request(\"pay\", 1, 2, 1h); timer(2h); await (h or timer(0ms)); 42;"));
        var session = RunnerSession.open(config);
        var start = call(session, op("start", null));
        var polled = call(session, poll(start, 0));
        assertEquals(start.get("createdAt"), polled.get("nextWakeAt"));
        var reopened = RunnerSession.open(config);
        assertEquals(polled.get("nextWakeAt"), call(reopened, op("status", null)).get("nextWakeAt"));
        var won = call(reopened, op("resume", polled));
        assertNotEquals(polled.get("revision"), won.get("revision"));
        assertFalse(won.has("nextWakeAt"));
        assertFalse(won.has("result"));
        assertEquals(won, call(reopened, op("resume", won)));
    }

    @Test
    void successfulCloseReleasesLocalTimerButKeepsExternalDeadline() {
        var config = bytes(options("timer(0ms); request(\"later\", 1, 2, 1h); 42;"));
        var session = RunnerSession.open(config);
        var state = call(session, op("start", null));
        assertEquals("COMPLETED", state.get("lifecycle").getAsString());
        assertEquals(state.getAsJsonArray("requests").get(0).getAsJsonObject().get("deadline"), state.get("nextWakeAt"));
        var polled = call(session, poll(state, 0));
        assertFalse(polled.has("nextWakeAt"));
        var done = call(session, reply("success", polled));
        assertFalse(done.has("nextWakeAt"));
        assertFalse(done.has("recovery"));
    }

    @Test
    void neverNormalizesAnAmbiguousDirectoryIntoAnotherStore() throws Exception {
        var nested = Files.createDirectories(temp.resolve("other/nested"));
        var link = Files.createSymbolicLink(temp.resolve("alias"), nested);
        var config = options("42;");
        for (var entry : List.of(temp.resolve("missing"), link)) {
            config.addProperty("path", entry.resolve("../state").toString());
            fault(-5, () -> RunnerSession.open(bytes(config)));
        }
        assertFalse(Files.exists(temp.resolve("state.lock")));
        assertFalse(Files.exists(temp.resolve("other/state.lock")));
    }

    @Test
    void rejectsSpawnBeforeOpeningAStoreWithoutChildScheduling() {
        var code = "fn child() = 42\nawait spawn child()";
        fault(-3, () -> RunnerSession.open(bytes(options(code))));
        assertFalse(Files.exists(temp.resolve("state.lock")));
    }

    @Test
    void rejectsSignalIngressAtOpenEvenInsideAnInterpolation() {
        var declaration = "signal Go { n: Int }\n";
        for (var body : List.of("await receive<Go>();", "await timer(0ms); await receive<Go>();",
                "\"${(await receive<Go>() catch return).n}\";")) {
            fault(-3, () -> RunnerSession.open(bytes(options(declaration + body))));
        }
        assertFalse(Files.exists(temp.resolve("state.lock")));
        var session = RunnerSession.open(bytes(options("let receiver = \"receive<Go>()\"; receiver;")));
        assertEquals("COMPLETED", call(session, op("start", null)).get("lifecycle").getAsString());
    }

    @Test
    void rejectsMalformedInputsAndWrongBuildBeforeMutation() throws Exception {
        var config = options(REQUEST);
        var session = RunnerSession.open(bytes(config));
        var start = call(session, op("start", null));
        var polled = call(session, poll(start, 0));
        var checkpoint = Files.readAllBytes(temp.resolve("state"));
        var journal = Files.readAllBytes(temp.resolve("state.inbox"));
        for (var malformed : List.of("{\"op\":\"start\",\"op\":\"status\"}", "{\"op\":\"status\",\"extra\":false}",
                "{\"op\":\"status\"}{}", "{\"op\":\"\\ud800\"}", "{'op':'status'}")) {
            fault(-2, () -> session.call(malformed.getBytes(UTF_8)));
        }
        fault(-2, () -> session.call(new byte[]{(byte) 0xff}));
        var reply = reply("success", polled);
        var flat = LocalValue.newBuilder();
        for (int i = 1; i <= 3; i++) flat.getProductValueBuilder().addComponentsBuilder().setLongValue(i);
        var triple = Base64.getEncoder().encodeToString(flat.build().toByteArray());
        for (var invalid : List.of(triple, "", "?", "CCo", "CCp=", "CCoIKA==", "AA==",
                "agQKAAoA", "ggECCgA=", "cg0KBEl0ZW0SBQoBbhIA", RunnerJson.encode(ReLangFailure.host("e", "h", 1, "read", "bad")))) {
            reply.addProperty("value", invalid);
            fault(-2, () -> call(session, reply));
        }
        reply.addProperty("value", "CCo=");
        for (var key : List.of("executionId", "operationId", "attemptId", "commandKey")) {
            var wrong = reply.deepCopy();
            wrong.addProperty(key, "other");
            fault(-4, () -> call(session, wrong));
        }
        for (var key : List.of("source", "bindings", "semantics")) {
            var wrong = config.deepCopy();
            wrong.addProperty(key, "42;");
            fault(-3, () -> RunnerSession.open(bytes(wrong)));
        }
        for (int abi : List.of(0, 1, 2, 4)) {
            var wrong = config.deepCopy();
            wrong.addProperty("abi", abi);
            fault(-3, () -> RunnerSession.open(bytes(wrong)));
        }
        var missing = config.deepCopy();
        missing.remove("integerProfile");
        fault(-2, () -> RunnerSession.open(bytes(missing)));
        var mismatch = config.deepCopy();
        mismatch.getAsJsonObject("integerProfile").addProperty("magnitudeBits", "99");
        fault(-3, () -> RunnerSession.open(bytes(mismatch)));
        mismatch.getAsJsonObject("integerProfile").addProperty("magnitudeBits", "099");
        fault(-2, () -> RunnerSession.open(bytes(mismatch)));
        config.addProperty("path", temp.resolve("state/invalid").toString());
        fault(-5, () -> RunnerSession.open(bytes(config)));
        assertArrayEquals(checkpoint, Files.readAllBytes(temp.resolve("state")));
        assertArrayEquals(journal, Files.readAllBytes(temp.resolve("state.inbox")));
    }
}
