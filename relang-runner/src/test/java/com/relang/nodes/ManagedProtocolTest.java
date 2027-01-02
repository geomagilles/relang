package com.relang.nodes;

import com.relang.conformance.EventScenario;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.module.ModuleBundle;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static com.relang.nodes.ManagedProtocol.project;
import static com.relang.nodes.StateValueCodec.toProto;
import static org.junit.jupiter.api.Assertions.*;

class ManagedProtocolTest {
    @TempDir Path temp;
    private final AtomicLong time = new AtomicLong(100);

    private DurableWorker worker(String code, CheckpointStore store) {
        return new DurableWorker(store, Source.create("relang", code), "v1", time::get, ignored -> {});
    }

    private static ResumableStateProto snapshot(CheckpointStore.Loaded loaded) {
        return loaded.state().toProto();
    }

    private static ResumableStateProto interrupted(DurableWorker worker, String id) throws IOException {
        assertThrows(IOException.class, () -> worker.dispatch(id, request -> { throw new IOException("lost reply"); }));
        return snapshot(worker.load());
    }

    private static String attempt(ResumableStateProto state, String id) {
        return state.getAwaitablesOrThrow(id).getOperation().getAttemptsList().getLast().getId();
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void projectsOnlyNewIntentsInBothReplyOrders(String format) throws Exception {
        for (var scenario : EventScenario.discover(Path.of("../conformance/events"))) {
            var code = Files.readString(scenario.directory().resolve("worker.re"));
            for (int i = 0; i < scenario.orders().size(); i++) {
                var file = temp.resolve(scenario.id() + i);
                var store = new CheckpointStore(file, format);
                var state = snapshot(worker(code, store).run(null));
                var execution = state.getHeader().getExecutionId();
                Confirmed previous = null;
                int registered = 0;
                for (var step : scenario.trace(i, execution)) {
                    // The managed journal registers even queued work at creation.
                    // Step dispatches are emitted only when a slot is reserved.
                    var operations = step.response().getState().getOperationsList();
                    var commands = operations.stream().skip(registered).map(op -> op.getCommand()).map(d ->
                            new Dispatch(d.getOperationId(), d.getAction(), d.getArgument(), new Managed("v1", 1, 10100))).toList();
                    registered = operations.size();
                    var reply = step.request().getCompletion();
                    var host = worker(code, store);
                    if (step.request().hasStart()) {
                        var start = new Start(execution, List.of(), List.of(), false);
                        assertEquals(start, ManagedProtocol.start(state));
                        assertEquals(new Applied<>(state, List.copyOf(commands)), project(null, start, state));
                        assertInstanceOf(Rejected.class, project(state, start, state));
                    } else {
                        var id = reply.getOperationId();
                        var intent = interrupted(host, id);
                        Object outcome = reply.getValue().hasFailure()
                                ? ReLangFailure.host(execution, id, time.get(), "echo", "offline")
                                : reply.getValue().getLongValue();
                        var event = new Confirmed(id, attempt(intent, id), toProto(outcome), "receipt");
                        state = snapshot(host.confirm(id, event.attemptId(), outcome, event.receipt()));
                        assertEquals(new Applied<>(state, List.copyOf(commands)), project(intent, event, state));
                        // A fresh worker must acknowledge an identical receipt without rewriting the store.
                        var committed = Files.readAllBytes(file);
                        var duplicate = worker(code, store).confirm(id, event.attemptId(), outcome, event.receipt());
                        assertEquals(state, snapshot(duplicate));
                        assertArrayEquals(committed, Files.readAllBytes(file));
                        assertEquals(new Applied<>(state, List.of()), project(state, event, snapshot(store.read())));
                        if (previous != null) assertInstanceOf(Rejected.class, project(intent, previous, state));
                        previous = event;
                        assertInstanceOf(Rejected.class, project(intent, new Resume(), state));
                        assertInstanceOf(Rejected.class, project(intent, new SetBlockers(List.of()), state));
                        assertInstanceOf(Rejected.class, project(intent, new Cancel(), state));
                        var conflict = new Confirmed(id, event.attemptId(), toProto(-1L), event.receipt());
                        assertThrows(IllegalStateException.class, () -> host.confirm(id, event.attemptId(), -1L, event.receipt()));
                        assertArrayEquals(committed, Files.readAllBytes(file));
                        assertInstanceOf(Rejected.class, project(state, conflict, snapshot(store.read())));
                    }
                    assertEquals(state, snapshot(store.read()));
                    assertInstanceOf(Rejected.class, project(state, new Completion("unknown", toProto(1L)), state));
                }
                assertEquals(toProto(scenario.orders().get(i).getLast().result()), state.getTerminalResult());
            }
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void guestFailureConsumesOnlyVerifiedEvidence(String format) throws Exception {
        var store = new CheckpointStore(temp.resolve("state"), format);
        var code = """
                let reply: Int | Failure = await request("echo", 7, 1, 10s);
                let n = reply catch return;
                request("speculative", n, 1, 10s);
                var probe = request("probe", 1, 1, 1s).value(); probe = "bad"; let bad: Int = probe!; bad;
                """;
        var host = worker(code, store);
        var id = host.run(null).state().getAwaitedHandleId();
        var intent = interrupted(host, id);
        var event = new Confirmed(id, attempt(intent, id), toProto(7L), "receipt");
        var failure = assertThrows(PolyglotException.class, () -> host.confirm(id, event.attemptId(), 7L, "receipt"));
        var diagnostic = failure.getMessage();
        assertTrue(diagnostic.contains("RL3001"));
        var reopened = worker(code, store);
        var saved = snapshot(reopened.load());
        assertEquals(intent.getFramesList(), saved.getFramesList());
        assertEquals(1, saved.getAwaitablesCount());
        assertEquals(new EvidenceCommitted<>(saved, diagnostic), ManagedProtocol.guestError(intent, event, saved, diagnostic));
        var unrelated = new Confirmed(id, "other", toProto(7L), event.receipt());
        assertFalse(ManagedProtocol.guestError(intent, unrelated, saved, diagnostic).consumesInput());
        assertFalse(ManagedProtocol.guestError(saved, event, saved, diagnostic).consumesInput());
        reopened.acknowledge(id, request -> fail("resent"));
        assertThrows(IllegalStateException.class, () -> reopened.dispatch(id, request -> fail("resent")));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void separatesAdmissionBlockersAndResume(String format) throws Exception {
        var store = new CheckpointStore(temp.resolve("state"), format);
        var bundle = new ModuleBundle("app", Map.of("app", "fn main(x: String): String = x"));
        var id = DurableWorker.start(store, bundle, "app.main", "[\"secret\"]", "v1", time::get,
                DurableWorker.HostBlocker.InvalidPolicy, DurableWorker.HostBlocker.ResourceLimit);
        var root = snapshot(store.read());
        var start = new Start(id, List.of(toProto("secret")), List.of("InvalidPolicy", "ResourceLimit"), true);
        assertEquals(new Applied<>(root, List.of()), project(null, start, root));
        assertInstanceOf(Rejected.class, project(null, new Envelope(id, "start", 200, start), root));
        time.set(200);
        var host = DurableWorker.open(store, bundle, "v1", time::get);
        var blocked = snapshot(host.revalidatePolicy(id));
        assertEquals(new Applied<>(blocked, List.of()), project(root, new SetBlockers(List.of("ResourceLimit")), blocked));
        assertEquals(new Applied<>(blocked, List.of()), project(blocked, new Resume(), snapshot(host.resume(id))));
        assertInstanceOf(Rejected.class, project(root, new Resume(), blocked));
        var canceled = snapshot(host.cancel());
        assertInstanceOf(Rejected.class, project(blocked, new SetBlockers(List.of()), canceled));
        assertInstanceOf(Rejected.class, project(blocked, new Resume(), canceled));
        assertFalse(host.describe(id).toString().contains("secret"));
        assertEquals(100, host.describe(id).createdAt());
        assertEquals("app.main", blocked.getHeader().getStartEntry());
        assertEquals(root.getHeader().getStartArguments(), blocked.getHeader().getStartArguments());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void checksCreationTimeEvenWhenScriptCreatesNoHandles(String format) throws Exception {
        var store = new CheckpointStore(temp.resolve("state"), format);
        var root = snapshot(worker("self.createdAt;", store).run(null));
        assertEquals(0, root.getAwaitablesCount());
        var id = root.getHeader().getExecutionId();
        var start = ManagedProtocol.start(root);
        assertEquals(new Applied<>(root, List.of()), project(null, new Envelope(id, "start", 100, start), root));
        assertInstanceOf(Rejected.class, project(null, new Envelope(id, "start", 200, start), root));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void acceptsReorderedNestedFieldsOnDuplicateSignal(String format) throws Exception {
        var store = new CheckpointStore(temp.resolve("state"), format);
        var host = worker("""
                type Pair { x: Int, y: Int }
                signal Go { pair: Pair }
                await receive<Go>();
                """, store);
        host.run(null);
        var fields = new LinkedHashMap<String, Object>();
        fields.put("x", 1L);
        fields.put("y", 2L);
        var original = new ReLangRecord("Go", Map.of("pair", new ReLangRecord("Pair", fields)));
        var duplicate = new ReLangRecord("Go", Map.of("pair", new ReLangRecord("Pair", fields.reversed())));
        assertNotEquals(toProto(original), toProto(duplicate));
        var queued = snapshot(host.signal("A", "Go", original));
        var replay = snapshot(host.signal("A", "Go", duplicate));
        var event = new SignalAccepted("A", "Go", toProto(duplicate));
        assertEquals(new Applied<>(queued, List.of()), project(queued, event, replay));
        var malformed = toProto(duplicate).toBuilder();
        malformed.getRecordValueBuilder().getFieldsBuilder(0).getValueBuilder()
                .getListValueBuilder().addElements(LocalValue.getDefaultInstance());
        assertInstanceOf(Rejected.class, project(queued, new SignalAccepted("A", "Go", malformed.build()), replay));
        fields.put("x", 3L);
        var conflict = new ReLangRecord("Go", Map.of("pair", new ReLangRecord("Pair", fields)));
        assertThrows(IllegalArgumentException.class, () -> host.signal("A", "Go", conflict));
        assertInstanceOf(Rejected.class, project(queued, new SignalAccepted("A", "Go", toProto(conflict)), replay));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void registersSignalsAndTimersThenReleasesOnlyLiveWork(String format) throws Exception {
        var store = new CheckpointStore(temp.resolve("state"), format);
        var host = worker("""
                signal Go { n: Int }
                let first = receive<Go>();
                timer(2s);
                request("send", 7, 1, 10s);
                await first;
                await receive<Go>();
                """, store);
        var root = host.run(null);
        var initial = snapshot(root);
        var handles = List.copyOf(root.state().getAwaitableTable().getAll().keySet());
        var first = handles.getFirst();
        var timer = handles.get(1);
        var request = handles.get(2);
        assertEquals(new Applied<>(initial, List.of(new RegisterReceive(first, "Go"), new RegisterTimer(timer, 2100),
                        new Dispatch(request, "send", toProto(7L), new Managed("v1", 1, 10100)))),
                project(null, ManagedProtocol.start(initial), initial));
        var payload = new ReLangRecord("Go", Map.of("n", 7L));
        var ingress = new SignalAccepted("A", "Go", toProto(payload));
        var queued = snapshot(host.signal("A", "Go", payload));
        assertEquals(new Applied<>(queued, List.of()), project(initial, ingress, queued));
        assertEquals(new Applied<>(queued, List.of()), project(queued, ingress, snapshot(host.signal("A", "Go", payload))));
        var matched = snapshot(host.run(host.load()));
        var second = matched.getAwaitedHandleId();
        assertNotEquals(first, second);
        assertEquals(new Applied<>(matched, List.of(new RegisterReceive(second, "Go"))),
                project(queued, new SignalMatched(first, "A"), matched));
        assertInstanceOf(Rejected.class, project(queued, new SignalMatched(second, "A"), matched));
        assertInstanceOf(Rejected.class, project(queued, ingress, matched));
        assertInstanceOf(Rejected.class, project(queued, new TimerFired(timer, time.get()), matched));
        assertInstanceOf(Rejected.class, project(queued, new Resume(), matched));
        var canceled = snapshot(host.cancel());
        assertEquals(new Applied<>(canceled, List.of(new Release(timer), new RequestCancellation(request),
                new Release(second))), project(matched, new Cancel(), canceled));
        assertEquals(new Applied<>(canceled, List.of()), project(canceled, new Cancel(), snapshot(host.cancel())));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void correlatesFiringsInvalidationsAndProviderCompletions(String format) throws Exception {
        var host = worker("await timer(1s); await request(\"send\", 7, 2, 10s); 42;",
                new CheckpointStore(temp.resolve("state"), format));
        var waiting = snapshot(host.run(null));
        var timer = waiting.getAwaitedHandleId();
        var early = snapshot(host.fireTimer(timer));
        assertEquals(waiting, early);
        assertInstanceOf(Rejected.class, project(waiting, new TimerFired(timer, time.get()), early));
        time.set(1100);
        var fired = snapshot(host.fireTimer(timer));
        var request = fired.getAwaitablesMap().values().stream()
                .filter(h -> h.getOperation().getKind().equals("REQUEST")).findFirst().orElseThrow().getId();
        assertEquals(new Applied<>(fired, List.of(new Dispatch(request, "send", toProto(7L), new Managed("v1", 2, 11100)))),
                project(waiting, new TimerFired(timer, time.get()), fired));
        assertInstanceOf(Rejected.class, project(waiting, new TimerFired(request, time.get()), fired));
        assertInstanceOf(Rejected.class, project(waiting, new TimerFired(timer, 1101), fired));
        var intent = interrupted(host, request);
        var proof = new DurableWorker.Invalidation(attempt(intent, request), "fenced", true, true);
        var invalidated = snapshot(host.invalidate(request, proof));
        var event = new Invalidated(request, proof.attemptId(), proof.evidence(), true, true);
        assertEquals(new Applied<>(invalidated, List.of()), project(intent, event, invalidated));
        var retry = interrupted(host, request);
        var attempt = attempt(retry, request);
        var done = snapshot(host.confirm(request, attempt, 3L, "receipt"));
        assertEquals(new Applied<>(done, List.of()), project(retry, new Confirmed(request, attempt, toProto(3L), "receipt"), done));
        assertEquals(toProto(42L), done.getTerminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void separatesRequestTimeoutFromProviderEvidenceAndLateReceipt(String format) throws Exception {
        var code = "await request(\"echo\", 7, 1, 1s); 42;";
        for (var verdict : List.of("timeout", "confirmed", "invalidated", "canceled")) {
            time.set(100);
            var host = worker(code, new CheckpointStore(temp.resolve(verdict), format));
            var root = snapshot(host.run(null));
            var id = root.getAwaitedHandleId();
            var timer = new TimerFired(id, 1100);
            if (verdict.equals("timeout")) {
                time.set(1100);
                var expired = snapshot(host.fireTimer(id));
                assertEquals(new Applied<>(expired, List.of()), project(root, timer, expired));
                continue;
            }
            var intent = interrupted(host, id);
            var attempt = attempt(intent, id);
            time.set(1100);
            assertInstanceOf(Rejected.class, project(intent, timer, snapshot(host.fireTimer(id))));
            if (verdict.equals("invalidated")) {
                var proof = new DurableWorker.Invalidation(attempt, "fenced", true, true);
                var expired = snapshot(host.invalidate(id, proof));
                assertEquals("ActionTimedOut", expired.getAwaitablesOrThrow(id).getResult().getFailure().getTypeName());
                assertInstanceOf(Rejected.class, project(intent, timer, expired));
                assertEquals(new Applied<>(expired, List.of()), project(intent,
                        new Invalidated(id, attempt, "fenced", true, true), expired));
            } else {
                var before = verdict.equals("canceled") ? snapshot(host.cancel()) : intent;
                var confirmed = snapshot(host.confirm(id, attempt, 7L, "receipt"));
                assertEquals(new Applied<>(confirmed, List.of()), project(before,
                        new Confirmed(id, attempt, toProto(7L), "receipt"), confirmed));
                assertInstanceOf(Rejected.class, project(before, timer, confirmed));
                assertInstanceOf(Rejected.class, project(confirmed, timer, confirmed));
                assertInstanceOf(Rejected.class, project(before, new Cancel(), confirmed));
                assertInstanceOf(Rejected.class, project(before, new Resume(), confirmed));
            }
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void publishesOnlyIntentsSurvivingSameStepClosure(String format) throws Exception {
        var code = "request(\"notify\", 7, 1, 10s); ";
        var host = worker("let failure = await request(\"pay\", 1, 1, 10s); " + code + "failure;",
                new CheckpointStore(temp.resolve("failure"), format));
        var idToFail = host.run(null).state().getAwaitedHandleId();
        var intent = interrupted(host, idToFail);
        var failure = ReLangFailure.host(intent.getHeader().getExecutionId(), idToFail, time.get(), "pay", "offline");
        var attempt = attempt(intent, idToFail);
        var failed = snapshot(host.confirm(idToFail, attempt, failure, "receipt"));
        assertEquals("FAILED", failed.getHeader().getLifecycle());
        var event = new Confirmed(idToFail, attempt, toProto(failure), "receipt");
        assertEquals(new Applied<>(failed, List.of()), project(intent, event, failed));
        var done = snapshot(worker(code + "42;", new CheckpointStore(temp.resolve("success"), format)).run(null));
        var id = done.getAwaitablesMap().keySet().iterator().next();
        assertEquals(new Applied<>(done, List.of(new Dispatch(id, "notify", toProto(7L), new Managed("v1", 1, 10100)))),
                project(null, ManagedProtocol.start(done), done));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void verdictPreservesLosersWhenTheGuestFails(String format) throws Exception {
        for (var sibling : List.of("request(\"b\", 5, 1, 10s)", "timer(1s)", "receive<Go>()")) {
            var code = """
                    signal Go { n: Int }
                    let a = request("a", 7, 1, 10s);
                    let b = %s;
                    await (a or b);
                    request("speculative", 9, 1, 10s);
                    var probe = request("probe", 1, 1, 1s).value(); probe = "bad"; let bad: Int = probe!; bad;
                    """.formatted(sibling);
            var store = new CheckpointStore(Files.createTempDirectory(temp, "race").resolve("state"), format);
            var host = worker(code, store);
            var handles = List.copyOf(host.run(null).state().getAwaitableTable().getAll().keySet());
            var winner = handles.getFirst();
            var loser = handles.get(1);
            var intent = interrupted(host, winner);
            var event = new Confirmed(winner, attempt(intent, winner), toProto(7L), "receipt");
            var error = assertThrows(PolyglotException.class, () -> host.confirm(winner, event.attemptId(), 7L, "receipt"));
            assertTrue(error.getMessage().contains("RL3001"));
            var reopened = worker(code, store);
            var saved = snapshot(reopened.load());
            assertEquals(intent.getAwaitablesMap().keySet(), saved.getAwaitablesMap().keySet());
            assertFalse(saved.getAwaitablesOrThrow(loser).getCancellationRequested());
            Command cleanup = sibling.startsWith("request") ? new RequestCancellation(loser) : new Release(loser);
            var input = new Envelope(saved.getHeader().getExecutionId(), "receipt", time.get(), event);
            var projected = ManagedProtocol.guestError(intent, input, saved, error.getMessage());
            assertEquals(new EvidenceCommitted<>(saved, error.getMessage(), List.of()), projected);
            assertEquals(List.of(),
                    com.relang.execution.ExecutionProtocol.commands(input, projected));
            var foreign = new Envelope("other", "receipt", time.get(), event);
            assertInstanceOf(Rejected.class, ManagedProtocol.guestError(intent, foreign, saved, error.getMessage()));
            var canceled = snapshot(reopened.cancel());
            assertEquals(new Applied<>(canceled, List.of(cleanup)), project(saved, new Cancel(), canceled));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void senderWithdrawalWakesAResolvedWaitWithoutSending(String format) throws Exception {
        for (boolean guestError : List.of(false, true)) {
            var code = """
                    request("a", 7, 2, 10s);
                    await timer(0ms);
                    """ + (guestError ? "request(\"c\", 9, 1, 10s); var probe = request(\"probe\", 1, 1, 1s).value(); probe = \"bad\"; let bad: Int = probe!; bad;" : "await request(\"c\", 9, 1, 10s);");
            var store = new CheckpointStore(temp.resolve("state-" + guestError), format);
            var host = worker(code, store);
            var root = host.run(null).state();
            var id = root.getAwaitableTable().getAll().keySet().iterator().next();
            var local = root.getAwaitedHandleId();
            // The first attempt has a durable verdict. Only the provisional second attempt may disappear.
            var first = interrupted(host, id);
            host.invalidate(id, new DurableWorker.Invalidation(attempt(first, id), "fenced", true, true));
            var raced = new AtomicReference<ResumableStateProto>();
            var sender = new DurableWorker(store, Source.create("relang", code), "v1", time::get, boundary -> {
                if (boundary == DurableWorker.Boundary.BEFORE_DISPATCH) {
                    raced.set(assertDoesNotThrow(() -> snapshot(host.fireTimer(local))));
                }
            });
            var error = assertThrows(RuntimeException.class, () -> sender.dispatch(id, req -> fail("stale send")));
            var before = raced.get();
            var saved = snapshot(worker(code, store).load());
            var event = new Withdrawn(id, attempt(before, id));
            assertEquals(first.getAwaitablesOrThrow(id).getOperation().getAttemptsCount(),
                    saved.getAwaitablesOrThrow(id).getOperation().getAttemptsCount());
            assertInstanceOf(Rejected.class, project(before, new Withdrawn(id, attempt(first, id)), saved));
            assertInstanceOf(Rejected.class, project(before, new Withdrawn(local, event.attemptId()), saved));
            assertInstanceOf(Rejected.class, project(before, new Resume(), saved));
            assertInstanceOf(Rejected.class, project(before, new Completion(local, toProto(3L)), saved));
            if (guestError) {
                assertInstanceOf(PolyglotException.class, error);
                assertTrue(error.getMessage().contains("RL3001"));
                assertEquals(new EvidenceCommitted<>(saved, error.getMessage()),
                        ManagedProtocol.guestError(before, event, saved, error.getMessage()));
            } else {
                assertInstanceOf(SnapshotException.class, error);
                var fresh = saved.getAwaitablesMap().values().stream()
                        .filter(h -> h.getOperation().getName().equals("c")).findFirst().orElseThrow();
                var command = new Dispatch(fresh.getId(), "c", toProto(9L), new Managed("v1", 1, 10100));
                assertEquals(new Applied<>(saved, List.of(command)), project(before, event, saved));
                assertInstanceOf(Rejected.class, project(saved, event, saved));
            }
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restartPreservesLosingTimerWithoutWakingAnotherWait(String format) throws Exception {
        var file = temp.resolve("state");
        var store = new CheckpointStore(file, format);
        var code = "let a = timer(1s); let b = timer(2s); await (a or b); await timer(3s); 42;";
        var host = worker(code, store);
        var initial = host.run(null);
        var ids = List.copyOf(initial.state().getAwaitableTable().getAll().keySet());
        time.set(1100);
        var winner = host.fireTimer(ids.getFirst());
        var reopened = worker(code, new CheckpointStore(file, format));
        time.set(2100);
        var second = reopened.fireTimer(ids.get(1));
        assertEquals(winner.state().getAwaitedHandleId(), second.state().getAwaitedHandleId());
        assertEquals(new ReLangTimestamp(2100), second.state().getAwaitableTable().get(ids.get(1)).getResult());
        var bytes = Files.readAllBytes(file);
        assertEquals(second.revision(), reopened.fireTimers().revision());
        assertArrayEquals(bytes, Files.readAllBytes(file));
        time.set(4100);
        assertEquals(42L, reopened.fireTimers().state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void liveOwnerCanObserveDeadlineOfAnUnsentRequestAfterARace(String format) throws Exception {
        var file = temp.resolve("state");
        var code = "let a = request(\"pay\", 7, 1, 2s); await (a or timer(1s)); await a;";
        var host = worker(code, new CheckpointStore(file, format));
        host.run(null);
        time.set(1100);
        var waiting = host.fireTimers();
        var id = waiting.state().getAwaitedHandleId();
        assertFalse(waiting.state().getAwaitableTable().get(id).cancellationRequested());
        var reopened = worker(code, new CheckpointStore(file, format));
        time.set(2100);
        var done = reopened.fireTimers();
        assertEquals("ActionTimedOut", assertInstanceOf(ReLangFailure.class, done.state().terminalResult()).getMessage());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void resumeCanSettleAnEarlierCompositeThroughItsChildren(String format) throws Exception {
        for (var child : List.of("timer(1s)", "receive<Go>()")) {
            var code = """
                    signal Go { n: Int }
                    let a = %s;
                    let b = %s;
                    let g = a or b;
                    let k = g and timer(9s);
                    let ready = timer(0ms);
                    await ready;
                    await (k or ready);
                    k.cancel();
                    42;
                    """.formatted(child, child);
            var store = new CheckpointStore(Files.createTempDirectory(temp, "resume").resolve("state"), format);
            var host = worker(code, store);
            var initial = host.run(null);
            var id = initial.revision().executionId();
            host.suspend(id, DurableWorker.HostBlocker.InvalidPolicy);
            host.fireTimers();
            var prior = host.revalidatePolicy(id);
            var done = worker(code, store).resume(id);
            assertEquals(42L, worker(code, store).load().state().terminalResult());
            assertInstanceOf(Applied.class, project(snapshot(prior), new Resume(), snapshot(done)));
            var groups = done.state().getAwaitableTable().getAll().values().stream()
                    .filter(h -> h.isFailed() && !h.operation().children().isEmpty())
                    .map(h -> ((ReLangFailure) h.getResult()).getMessage()).toList();
            assertEquals(List.of("OrFailed", "AndFailed"), groups);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void defersMatchingButAcceptsIngressWhenAnUncertainSendBlocksReadyCode(String format) throws Exception {
        var code = """
                signal Go { n: Int }
                request("pay", 7, 1, 10s);
                receive<Go>();
                await timer(1s);
                42;
                """;
        var host = worker(code, new CheckpointStore(temp.resolve("state"), format));
        var initial = host.run(null);
        var ids = List.copyOf(initial.state().getAwaitableTable().getAll().keySet());
        var intent = interrupted(host, ids.getFirst());
        var execution = initial.revision().executionId();
        host.suspend(execution, DurableWorker.HostBlocker.InvalidPolicy);
        time.set(1100);
        host.fireTimers();
        var queued = snapshot(host.signal("A", "Go", new ReLangRecord("Go", Map.of("n", 7L))));
        var event = new Envelope(queued.getHeader().getExecutionId(), "match", 1200, new SignalMatched(ids.get(1), "A"));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(Source.create("relang", code), "v1", queued, event));
        host.confirm(ids.getFirst(), attempt(intent, ids.getFirst()), 7L, "ok");
        var ready = host.revalidatePolicy(execution);
        assertInstanceOf(Rejected.class, ManagedTransition.apply(Source.create("relang", code), "v1", snapshot(ready), event));
        var done = host.resume(execution);
        assertEquals(42L, done.state().terminalResult());
        assertEquals("", snapshot(done).getSignals(0).getConsumedBy());
    }
}
