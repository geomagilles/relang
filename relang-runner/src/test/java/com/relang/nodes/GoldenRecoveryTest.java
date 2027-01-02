package com.relang.nodes;

import com.relang.conformance.EventScenario;
import com.relang.execution.ExecutionProtocol.Confirmed;
import com.relang.execution.ExecutionProtocol.Dispatch;
import com.relang.execution.ExecutionProtocol.Envelope;
import com.relang.execution.ExecutionProtocol.Start;
import com.relang.execution.ReplayRandom;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class GoldenRecoveryTest {
    @TempDir Path temp;

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void retriesUncommittedDrawAtTheSamePositionInANewProcess(String format) throws Exception {
        var id = "draws";
        var start = new Envelope(id, "start", 1000, new Start(id, List.of(), List.of(), false));
        var control = randomWorker(Files.createDirectory(temp.resolve("control")), format, false);
        var first = control.runExplicit(null, start, ManagedTransition.contextBuilder());
        var result = control.fireTimer(first.state().getAwaitedHandleId()).state().terminalResult();
        assertEquals(new ReLangList(List.of(ReplayRandom.draw(id, 0), ReplayRandom.draw(id, 1))), result);

        var worker = randomWorker(temp, format, false);
        var waiting = worker.runExplicit(null, start, ManagedTransition.contextBuilder());
        assertEquals(1, waiting.state().header().getRandomCounter());
        assertEquals(ReplayRandom.draw(id, 0), waiting.state().peekFrame().getLocals().get("saved"));
        run(RandomProcess.class, temp, format, "interrupt", 86);
        assertEquals(waiting.revision(), worker.load().revision());
        run(RandomProcess.class, temp, format, "retry", 0);
        var done = worker.load();
        assertEquals(result, done.state().terminalResult());
        assertEquals(2, done.state().header().getRandomCounter());
        assertEquals(done.revision(), worker.fireTimer(waiting.state().getAwaitedHandleId()).revision());
    }

    private static DurableWorker randomWorker(Path dir, String format, boolean interrupt) {
        var source = Source.create("relang", "let saved = random(); await timer(1ms); [saved, random()]");
        return new DurableWorker(new CheckpointStore(dir.resolve("state"), format), source,
                "test-binding", () -> 1001, boundary -> {
                    if (interrupt && boundary == DurableWorker.Boundary.BEFORE_TERMINAL) Runtime.getRuntime().halt(86);
                });
    }

    static class RandomProcess {
        public static void main(String[] args) throws Exception {
            var worker = randomWorker(Path.of(args[0]), args[1], args[2].equals("interrupt"));
            worker.fireTimer(worker.load().state().getAwaitedHandleId());
        }
    }

    @TestFactory
    Stream<DynamicTest> compareUninterruptedAndCrashedWorkers() throws IOException {
        var rows = Files.readAllLines(Path.of("src/test/resources/recovery/golden-v1.tsv")).stream()
                .filter(row -> !row.startsWith("#")).map(row -> row.split("\\s+")).toList();
        assertEquals(Stream.concat(Stream.of("NONE"), Arrays.stream(DurableWorker.Boundary.values()).map(Enum::name))
                .sorted().toList(), rows.stream().map(row -> row[0]).sorted().toList());
        return rows.stream().flatMap(row -> Stream.of("protobuf", "json").map(format ->
                DynamicTest.dynamicTest(row[0] + " " + format, () -> {
            var dir = Files.createDirectory(temp.resolve(row[0] + "-" + format));
            if (!row[0].equals("NONE")) run(RecoveryProcess.class, dir, format, row[0], 86);
            run(RecoveryProcess.class, dir, format, "NONE", 0);
            var state = new CheckpointStore(dir.resolve("state"), format).read().state();
            assertEquals("COMPLETED", state.header().getLifecycle());
            var trace = List.of(Files.readAllLines(dir.resolve("sends")).size(),
                    Files.readAllLines(dir.resolve("effects")).size(),
                    state.getAwaitableTable().getAll().values().stream()
                            .filter(h -> h.operation().kind() == Operation.Kind.REQUEST)
                            .mapToInt(h -> Math.toIntExact(h.observations())).sum());
            assertEquals(Arrays.stream(row).skip(1).map(Integer::parseInt).toList(), trace);
        })));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void replaysEveryQueuedEchoOrder(String format) throws Exception {
        var scenarios = EventScenario.discover(Path.of("../conformance/events"));
        assertTrue(scenarios.stream().map(EventScenario::id).toList().containsAll(List.of("queued", "positional-await")));
        for (var scenario : scenarios) {
            for (int order = 0; order < scenario.orders().size(); order++) {
                System.out.printf("worker %s %s order %d%n", format, scenario.id(), order);
                var dir = Files.createDirectory(temp.resolve(scenario.id() + "-" + order));
                Files.copy(scenario.directory().resolve("worker.re"), dir.resolve("worker.re"));
                run(EchoProcess.class, dir, format, "start", 0);
                var store = new CheckpointStore(dir.resolve("state"), format);
                var initial = store.read();
                assertEquals(1, initial.revision().version());
                var trace = scenario.trace(order, initial.revision().executionId());
                var namespace = ManagedInbox.decode(Files.readAllBytes(dir.resolve("state.inbox"))).getNamespace();
                var keys = new HashMap<String, String>();
                var sent = new java.util.ArrayList<String>();
                for (var step : trace) {
                    var request = step.request();
                    if (request.hasCompletion()) {
                        var id = request.getCompletion().getOperationId();
                        var failed = request.getCompletion().getValue().hasFailure();
                        run(EchoProcess.class, dir, format, failed ? "fail:" + id : id, 0);
                        sent.add(id);
                        assertEquals(sent, Files.readAllLines(dir.resolve("sends")));
                        assertEquals(sent, Files.readAllLines(dir.resolve("effects")));
                        assertEquals(sent, Files.readAllLines(dir.resolve("acks")));
                        assertEquals(sent.stream().map(keys::get).toList(), Files.readAllLines(dir.resolve("keys")));
                    }
                    var loaded = store.read();
                    var state = loaded.state();
                    var table = state.getAwaitableTable();
                    var handles = table.getAll().values().stream()
                            .filter(h -> h.operation().kind() == Operation.Kind.REQUEST).toList();
                    var created = step.response().getState().getOperationsList().stream()
                            .map(op -> op.getCommand().getOperationId()).toList();
                    var inbox = ManagedInbox.decode(Files.readAllBytes(dir.resolve("state.inbox")));
                    assertEquals(namespace, inbox.getNamespace());
                    var dispatches = new java.util.ArrayList<String>();
                    for (var entry : inbox.getPrevious().getConsumedList()) {
                        for (var publication : entry.getCommandsList()) {
                            var issued = JournalCodec.issued(publication.getIssued());
                            if (!(issued.command() instanceof Dispatch dispatch)) continue;
                            var id = dispatch.operationId();
                            dispatches.add(id);
                            assertEquals(sent.contains(id), publication.getAcknowledged());
                            var key = store.commandKey(loaded.revision(), id);
                            assertTrue(key.startsWith(namespace + "."));
                            assertEquals(keys.computeIfAbsent(id, ignored -> key), key);
                        }
                    }
                    assertEquals(created, dispatches);
                    assertEquals(created.size(), new HashSet<>(keys.values()).size());
                    assertEquals(created, handles.stream().map(AwaitableHandle::getId).toList());
                    var admitted = handles.stream().filter(AwaitableHandle::isPending)
                            .filter(handle -> table.dispatchLimits().admitted(handle.getId())).toList();
                    assertEquals(step.pending().stream().map(command -> command.getOperationId()).toList(),
                            admitted.stream().map(AwaitableHandle::getId).toList());
                    assertEquals(step.pending().stream().map(command -> command.getArgument().getLongValue()).toList(),
                            admitted.stream().map(h -> h.operation().argument()).toList());
                    for (int i = 0; i < handles.size(); i++) {
                        var handle = handles.get(i);
                        assertEquals(i + 1, handle.sequence());
                        assertEquals(sent.indexOf(handle.getId()) + 1, handle.resolutionOrder());
                        assertEquals(handle.isPending() ? 0 : 1, handle.operation().attempts().size());
                        if (handle.isResolved()) assertEquals(handle.operation().argument(), handle.getResult());
                        if (handle.isFailed()) {
                            assertEquals(ReLangFailure.host(table.executionId(), handle.getId(), 0, "echo", "offline"),
                                    handle.getResult());
                        }
                    }
                    var expected = step.response().getState();
                    assertEquals(handles.size() + expected.getJoinsCount(), table.getAll().size());
                    for (var join : expected.getJoinsList()) {
                        var group = table.get(join.getId());
                        assertNotNull(group);
                        assertEquals(join.getRace() ? Operation.Kind.OR : Operation.Kind.AND, group.operation().kind());
                        assertEquals(join.getOrdinal() + 1, group.sequence());
                        assertEquals(join.getChildrenList(), group.operation().children());
                        assertEquals(join.getResolutionOrder(), group.resolutionOrder());
                        assertEquals(join.getWinner(), group.operation().winner());
                        if (group.isResolved() && join.getRace()) {
                            assertEquals(sent.getFirst(), join.getWinner());
                            assertEquals(table.get(join.getWinner()).getResult(), group.getResult());
                        } else if (group.isResolved()) {
                            assertEquals(ReLangProduct.fold(join.getChildrenList().stream()
                                    .map(id -> table.get(id).getResult()).toList()), group.getResult());
                        }
                    }
                    assertEquals(expected.hasResult(), state.closed());
                    if (scenario.id().equals("positional-await")) {
                        assertEquals(2, handles.size());
                        assertEquals(0, expected.getJoinsCount());
                        var a = handles.getFirst();
                        var b = handles.getLast();
                        assertEquals(List.of(21L, 22L), handles.stream().map(h -> h.operation().argument()).toList());
                        assertEquals(sent.contains(b.getId()), b.isFailed());
                        assertEquals(a.isResolved() ? 2 : 0, a.observations());
                        assertEquals(state.closed() ? 1 : 0, b.observations());
                        if (!state.closed()) {
                            var locals = state.peekFrame().getLocals();
                            assertEquals(new ReLangList(List.of(a, a, b)), locals.get("$positions"));
                            assertEquals(a.isResolved() ? 2L : 0L, locals.get("$position"));
                        }
                    }
                    if (state.closed()) {
                        assertEquals(expected.getResult().getLongValue(), state.terminalResult());
                        if (scenario.id().equals("queued")) {
                            assertEquals(705L, state.terminalResult());
                            assertEquals(3, keys.size());
                        }
                        if (scenario.id().equals("direct-race")) {
                            assertEquals(2, handles.size());
                            assertEquals(2, expected.getJoinsCount());
                            assertEquals(1, expected.getJoinsList().stream().filter(j -> j.getRace()).count());
                            for (var group : expected.getJoinsList()) {
                                assertEquals(group.getRace() ? 3 : 1, table.get(group.getId()).observations());
                            }
                            assertTrue(handles.stream().allMatch(h -> h.observations() == 0));
                        } else if (scenario.id().equals("direct-join")) {
                            assertEquals(1, expected.getJoinsCount());
                            assertEquals(2, table.get(expected.getJoins(0).getId()).observations());
                            assertTrue(handles.stream().allMatch(h -> h.observations() == 0));
                        } else if (scenario.id().equals("wait-await")) {
                            assertEquals(List.of(2L, 1L), handles.stream().map(AwaitableHandle::observations).toList());
                        } else if (!scenario.id().equals("positional-await")) {
                            assertTrue(handles.stream().allMatch(h -> h.observations() == 1));
                        }
                    } else {
                        assertEquals(expected.getCheckpoint().getAwaitedHandleId(), state.getAwaitedHandleId());
                    }
                }
            }
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void explicitWithdrawalBeforeListCollectionPreservesBothAliasPositions(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                let a = request("echo", 21, 1, 10s)
                let b = request("echo", 22, 1, 10s)
                a.cancel()
                await [a, a, b]
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var saved = store.read().state();
        var handles = List.copyOf(saved.getAwaitableTable().getAll().values());
        assertEquals(2, handles.size());
        var a = handles.getFirst();
        var b = handles.getLast();
        assertEquals("requested", a.cancellationReason());
        assertEquals(a.canceledFailure(0), a.getResult());
        assertEquals(2, a.observations());
        assertEquals(0, b.observations());
        assertEquals(b.getId(), saved.getAwaitedHandleId());
        assertEquals(2L, saved.peekFrame().getLocals().get("$position"));
        assertEquals(1, store.commands().size());
        assertFalse(Files.exists(temp.resolve("sends")));
        run(EchoProcess.class, temp, format, b.getId(), 0);
        var done = store.read().state();
        assertEquals("COMPLETED", done.header().getLifecycle());
        assertEquals(new ReLangList(List.of(a.getResult(), a.getResult(), 22L)), done.terminalResult());
        var table = done.getAwaitableTable();
        assertTrue(table.get(a.getId()).operation().attempts().isEmpty());
        assertEquals(1, table.get(b.getId()).operation().attempts().size());
        assertEquals(2, table.get(a.getId()).observations());
        assertEquals(1, table.get(b.getId()).observations());
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(List.of(b.getId()), Files.readAllLines(temp.resolve(trace)));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void nestedRaceSelectsTheDirectJoinThenTheRetainedInnerWinner(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                let a = request("echo", 1, 1, 10s)
                let b = request("echo", 2, 1, 10s)
                let c = request("echo", 3, 1, 10s)
                let d = request("echo", 4, 1, 10s)
                let inner = c or d
                let joined = b and inner
                let outer = a or joined
                let selected = wait outer catch return
                let nested = wait inner catch return
                let value = await outer catch return
                (selected.id & nested.id & value)
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var ids = List.copyOf(store.read().state().getAwaitableTable().getAll().keySet());
        assertEquals(7, ids.size());
        var inner = ids.get(4);
        var joined = ids.get(5);
        var outer = ids.getLast();
        run(EchoProcess.class, temp, format, ids.get(2), 0);
        var partial = store.read().state();
        assertEquals(ids.get(2), partial.getAwaitableTable().get(inner).operation().winner());
        assertEquals(outer, partial.getAwaitedHandleId());
        run(EchoProcess.class, temp, format, ids.get(1), 0);
        var expected = ReLangProduct.fold(List.of(joined, ids.get(2), ReLangProduct.combine(2L, 3L)));
        assertEquals(expected, store.read().state().terminalResult());
        for (var late : List.of(ids.getFirst(), ids.get(3))) {
            run(EchoProcess.class, temp, format, late, 0);
            var done = store.read().state();
            assertEquals(expected, done.terminalResult());
            var table = done.getAwaitableTable();
            assertEquals(ids, List.copyOf(table.getAll().keySet()));
            assertTrue(table.get(late).isResolved());
            assertEquals(joined, table.get(outer).operation().winner());
            assertEquals(ids.get(2), table.get(inner).operation().winner());
            assertEquals(2, table.get(outer).observations());
            assertEquals(1, table.get(inner).observations());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresRecursiveCallersAcrossASuspendedDefaultFallback(String format) throws Exception {
        Files.copy(Path.of("../conformance/events/transitive-calls/worker.re"), temp.resolve("worker.re"));
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var start = store.read().state();
        var first = start.getAwaitedHandleId();
        assertEquals(4L, start.getAwaitableTable().get(first).operation().argument());
        run(EchoProcess.class, temp, format, "fail:" + first, 0);
        var saved = store.read().state();
        var backup = saved.getAwaitedHandleId();
        assertEquals(14L, saved.getAwaitableTable().get(backup).operation().argument());
        var frames = saved.framesInnermostFirst();
        assertEquals(6, frames.size());
        assertEquals(List.of(0L, 1L, 2L),
                frames.subList(2, 5).stream().map(f -> f.getLocals().get("depth")).toList());
        run(EchoProcess.class, temp, format, backup, 0);
        var resumed = store.read().state();
        assertEquals(4, resumed.getFrameCount());
        var last = resumed.getAwaitedHandleId();
        assertEquals(16L, resumed.getAwaitableTable().get(last).operation().argument());
        run(EchoProcess.class, temp, format, last, 0);
        assertEquals(52L, store.read().state().terminalResult());
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(List.of(first, backup, last), Files.readAllLines(temp.resolve(trace)));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void queuedFailureReturnsBeforeIssuingTheThirdEcho(String format) throws Exception {
        Files.copy(Path.of("../conformance/events/queued/worker.re"), temp.resolve("worker.re"));
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var before = store.read();
        var ids = List.copyOf(before.state().getAwaitableTable().getAll().keySet());
        assertEquals(2, ids.size());
        var first = ids.getFirst();
        assertEquals(first, before.state().getAwaitedHandleId());
        var failure = ReLangFailure.host(before.revision().executionId(), first, 0, "echo", "offline");
        run(EchoProcess.class, temp, format, "fail:" + first, 0);
        var done = store.read().state();
        assertEquals("FAILED", done.header().getLifecycle());
        assertEquals(failure, done.terminalResult());
        assertEquals(ids, List.copyOf(done.getAwaitableTable().getAll().keySet()));
        assertEquals(0, done.getAwaitableTable().get(ids.getLast()).observations());
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(List.of(first), Files.readAllLines(temp.resolve(trace)));
        }
    }

    static class CancelCrash {
        public static void main(String[] args) throws Exception {
            var dir = Path.of(args[0]);
            var worker = new DurableWorker(new CheckpointStore(dir.resolve("state"), args[1]),
                    Source.create("relang", Files.readString(dir.resolve("worker.re"))), "v1", () -> 1001,
                    boundary -> {
                        if (boundary.name().equals(args[2])) Runtime.getRuntime().halt(86);
                    });
            if (args[2].equals("AFTER_TERMINAL")) worker.fireTimers();
            else {
                var operations = worker.load().state().getAwaitableTable().getAll();
                var id = operations.values().stream().filter(h -> h.operation().kind() == Operation.Kind.REQUEST
                        && h.isPending()).findFirst().orElseThrow().getId();
                worker.dispatch(id, request -> {
                    Files.writeString(dir.resolve("sent"), request.operationId(), java.nio.file.StandardOpenOption.CREATE_NEW);
                    return request.argument();
                });
            }
            fail("Missed " + args[2]);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void crashesOnCompletedWithdrawalThenAfterSendingTheSurvivingNotification(String format) throws Exception {
        var code = """
                let b = request("b", 7, 2, 1h)
                await timer(1ms)
                b.cancel()
                request("notify", 42, 3, 10s)
                5
                """;
        Files.writeString(temp.resolve("worker.re"), code);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var source = Source.create("relang", code);
        var host = new DurableWorker(store, source, "v1", () -> 1000, ignored -> {});
        var root = host.run(null);
        var b = root.state().getAwaitableTable().getAll().keySet().iterator().next();
        run(CancelCrash.class, temp, format, "AFTER_TERMINAL", 86);
        var done = store.read().state();
        assertEquals(5L, done.terminalResult());
        var withdrawn = done.getAwaitableTable().get(b);
        assertEquals("requested", withdrawn.cancellationReason());
        assertEquals(withdrawn.canceledFailure(1001), withdrawn.getResult());
        assertEquals(List.of(), withdrawn.operation().attempts());
        assertThrows(IllegalStateException.class, () -> host.dispatch(b, req -> fail("sent")));
        assertFalse(Files.exists(temp.resolve("sent")));
        var notify = List.copyOf(done.getAwaitableTable().getAll().values()).getLast();
        var id = notify.getId();
        assertEquals("notify", notify.operation().name());
        assertEquals(11001, notify.operation().deadline());
        assertEquals(3, notify.operation().maxAttempts());
        run(CancelCrash.class, temp, format, "AFTER_DISPATCH", 86);
        assertEquals(id, Files.readString(temp.resolve("sent")));
        var reopened = new DurableWorker(store, source, "v1", () -> 1002, ignored -> {});
        var saved = reopened.load();
        assertEquals(saved.revision(), reopened.run(saved).revision());
        var uncertain = saved.state().getAwaitableTable().get(id);
        assertTrue(uncertain.operation().uncertain());
        assertThrows(IllegalStateException.class, () -> reopened.dispatch(id, req -> fail("resent")));
        var receipt = reopened.confirm(id, uncertain.operation().attempts().getFirst().id(), 42L, "ok");
        assertEquals(5L, receipt.state().terminalResult());
        var delivered = receipt.state().getAwaitableTable().get(id);
        assertEquals(42L, delivered.getResult());
        assertEquals(0, delivered.observations());
        assertEquals(1, delivered.operation().attempts().size());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void queuedSuccessSurvivesCancellationWhenItsSendWasAlreadyInFlight(String format) throws Exception {
        var code = """
                let b = request("b", 7, 2, 1h)
                await timer(1ms)
                b.cancel()
                await b
                """;
        Files.writeString(temp.resolve("worker.re"), code);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var source = Source.create("relang", code);
        var root = new DurableWorker(store, source, "v1", () -> 1000, ignored -> {}).run(null);
        var b = root.state().getAwaitableTable().getAll().keySet().iterator().next();
        run(CancelCrash.class, temp, format, "AFTER_DISPATCH", 86);
        assertEquals(b, Files.readString(temp.resolve("sent")));
        var host = new DurableWorker(store, source, "v1", () -> 1002, ignored -> {});
        var paused = host.fireTimers().state();
        var pending = paused.getAwaitableTable().get(b);
        assertTrue(pending.isPending());
        assertTrue(pending.operation().uncertain());
        assertTrue(paused.getAwaitableTable().get(paused.getAwaitedHandleId()).isResolved());
        var attempt = pending.operation().attempts().getFirst().id();
        var done = host.confirm(b, attempt, 7L, "queued-success");
        assertEquals(done.revision(), host.confirm(b, attempt, 7L, "queued-success").revision());
        assertEquals(7L, done.state().terminalResult());
        var result = done.state().getAwaitableTable().get(b);
        assertFalse(result.cancellationRequested());
        assertEquals(1, result.observations());
        assertEquals(1, result.operation().attempts().size());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void commitsTheBoundFailureAndBackupTogether(String format) throws Exception {
        var code = """
                fn load(): !Int = await request("echo", 1, 1, 1h)
                load() catch { original ->
                    await request("echo", 2, 1, 1h)
                    original
                }
                """;
        for (var phase : List.of("before-checkpoint", "after-checkpoint")) {
            var dir = Files.createDirectory(temp.resolve(phase));
            Files.writeString(dir.resolve("program.re"), code);
            var path = dir.resolve("state");
            var store = new CheckpointStore(path, format);
            var source = Source.create("relang", code);
            var worker = new DurableWorker(store, source, "v1", () -> 1000, ignored -> {});
            var start = worker.run(null);
            var id = start.revision().executionId();
            var primary = start.state().getAwaitedHandleId();
            var intent = worker.beginPoll(start, primary);
            var attempt = intent.state().getAwaitableTable().get(primary).operation().attempts().getFirst();
            var uncertain = new DurableWorker(new CheckpointStore(path, format), source, "v1", () -> 1900, ignored -> {});
            assertTrue(uncertain.describe(id).blockers().contains("OutcomeUnknown"));
            assertEquals(intent.revision(), uncertain.resume(id).revision());
            assertEquals(1, store.commands().size(), "No backup before a verified failure");
            var failure = ReLangFailure.host(id, primary, 2000, "echo", "offline");
            var receipt = new Confirmed(primary, attempt.id(), StateValueCodec.toProto(failure), "provider");
            var event = new Envelope(id, "receipt", 2000, receipt);
            store.admit(intent.revision(), new CheckpointStore.Ticket("external/provider", 1900, event,
                    intent.state().header().getCodeVersion(), false));

            run(WorkerPanicTest.Crash.class, dir, format, phase, 86);
            var reopened = new CheckpointStore(path, format);
            var recovered = new DurableWorker(reopened, source, "v1", () -> 2000, ignored -> {});
            var pending = recovered.run(recovered.load());
            var backup = pending.state().getAwaitedHandleId();
            assertNotEquals(primary, backup);
            assertEquals(2L, pending.state().getAwaitableTable().get(backup).operation().argument());
            assertEquals(failure, pending.state().peekFrame().getLocals().get("original"));
            assertEquals(pending.revision(), recovered.deliver("provider", 1900, event).revision());
            assertEquals(2, reopened.commands().size());
            assertEquals(2, reopened.consumedCount());
            var done = recovered.dispatch(backup, request -> request.argument());
            assertEquals(failure, done.state().terminalResult());
            assertEquals(2, reopened.commands().size());
        }
    }

    @ParameterizedTest
    @CsvSource({"json,true", "protobuf,true", "json,false", "protobuf,false"})
    void unwrapPreservesSuccessOrFailureAcrossAnotherWait(String format, boolean failed) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                let reply: !(Int?) = await request("echo", 2, 1, 1h);
                let preserved = reply!;
                let base: Int = await request("echo", 40, 1, 1h) catch return;
                base + (preserved catch 3)
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var first = store.read();
        var primary = first.state().getAwaitedHandleId();
        run(EchoProcess.class, temp, format, failed ? "fail:" + primary : primary, 0);
        var saved = store.read().state();
        var gate = saved.getAwaitedHandleId();
        assertNotEquals(primary, gate);
        Object expected = failed ? ReLangFailure.host(first.revision().executionId(), primary, 0, "echo", "offline") : 2L;
        assertEquals(expected, saved.peekFrame().getLocals().get("preserved"));
        run(EchoProcess.class, temp, format, gate, 0);
        assertEquals(failed ? 43L : 42L, store.read().state().terminalResult());
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(List.of(primary, gate), Files.readAllLines(temp.resolve(trace)));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresTheSameFailureInEachSuspendedHandler(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                fn load(): !Int = await request("echo", 1, 1, 1h)
                fn recover(): !Int {
                    let n = load()
                        catch { original ->
                            let alias = original;
                            await request("echo", 2, 1, 1h);
                            alias
                        }
                        catch { again ->
                            await request("echo", 3, 1, 1h);
                            return again
                        };
                    request("echo", 99, 1, 1h);
                    n
                }
                recover()
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var start = store.read();
        var primary = start.state().getAwaitedHandleId();
        var failure = ReLangFailure.host(start.revision().executionId(), primary, 0, "echo", "offline");
        run(EchoProcess.class, temp, format, "fail:" + primary, 0);
        var first = store.read().state();
        var secondId = first.getAwaitedHandleId();
        assertEquals(2L, first.getAwaitableTable().get(secondId).operation().argument());
        assertEquals(failure, first.peekFrame().getLocals().get("alias"));
        run(EchoProcess.class, temp, format, secondId, 0);
        var second = store.read().state();
        var thirdId = second.getAwaitedHandleId();
        assertEquals(3L, second.getAwaitableTable().get(thirdId).operation().argument());
        assertEquals(failure, second.peekFrame().getLocals().get("again"));
        run(EchoProcess.class, temp, format, thirdId, 0);
        var done = store.read().state();
        assertEquals("FAILED", done.header().getLifecycle());
        assertEquals(failure, done.terminalResult());
        var ids = List.of(primary, secondId, thirdId);
        assertEquals(ids, List.copyOf(done.getAwaitableTable().getAll().keySet()));
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(ids, Files.readAllLines(temp.resolve(trace)));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresSelectedBackupInFreshProcesses(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                fn backup(): !Int = await request("echo", 40, 1, 1h)
                let primary = request("echo", 1, 1, 1h)
                let recovered: Int = await primary catch backup() catch 0;
                2 + recovered
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var initial = store.read().state();
        var primary = initial.getAwaitedHandleId();
        assertEquals(1, initial.getAwaitableTable().getAll().size());
        run(EchoProcess.class, temp, format, "fail:" + primary, 0);
        var suspended = store.read().state();
        var backup = suspended.getAwaitedHandleId();
        assertNotEquals(primary, backup);
        assertTrue(suspended.getAwaitableTable().get(primary).isFailed());
        assertEquals(40L, suspended.getAwaitableTable().get(backup).operation().argument());
        run(EchoProcess.class, temp, format, backup, 0);
        var done = store.read().state();
        assertEquals(42L, done.terminalResult());
        assertEquals(2, done.getAwaitableTable().getAll().size());
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(List.of(primary, backup), Files.readAllLines(temp.resolve(trace)));
        }
    }

    @ParameterizedTest
    @CsvSource({"json,true", "protobuf,true", "json,false", "protobuf,false"})
    void restoresInferredCatchResultAcrossAnotherWait(String format, boolean failed) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                let primary = request("echo", 7, 1, 1h);
                let data = await primary catch 42;
                await request("echo", 2, 1, 1h);
                data
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var primary = store.read().state().getAwaitedHandleId();
        run(EchoProcess.class, temp, format, failed ? "fail:" + primary : primary, 0);
        var saved = store.read().state();
        var gate = saved.getAwaitedHandleId();
        assertNotEquals(primary, gate);
        var expected = failed ? 42L : 7L;
        assertEquals(expected, saved.framesInnermostFirst().getFirst().getLocals().get("data"));
        run(EchoProcess.class, temp, format, gate, 0);
        assertEquals(expected, store.read().state().terminalResult());
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(List.of(primary, gate), Files.readAllLines(temp.resolve(trace)));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresEarlierProductOperandsBeforeTheLastReply(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                type Pair = Int & Int
                fn read(n: Int): Int = await request("echo", n, 1, 1h);
                let earlier: Pair = (read(3) & 3);
                let ((a & b) & c) = (earlier & read(7));
                (a & (b & c))
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var first = store.read().state().getAwaitedHandleId();
        run(EchoProcess.class, temp, format, first, 0);
        var second = store.read().state().getAwaitedHandleId();
        assertNotEquals(first, second);
        run(EchoProcess.class, temp, format, second, 0);
        var result = store.read().state().terminalResult();
        assertEquals(ReLangProduct.combine(3L, ReLangProduct.combine(3L, 7L)), result);
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(List.of(first, second), Files.readAllLines(temp.resolve(trace)));
        }
        assertEquals(2, new HashSet<>(Files.readAllLines(temp.resolve("keys"))).size());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresRawJsonAndDecodedRecords(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                type Item { id: Int, price: Float }
                type Order { items: [Item], tag: String? }
                let input = json("{\\"items\\":[{\\"id\\":184467440737095516170e-1,\\"price\\":-1e-400}]}");
                let bad = json("{\\"items\\":[{\\"id\\":1.00000000000000001,\\"price\\":1.0}]}");
                let before = input as Order;
                let rejected = (bad as? Order) == none;
                await request("echo", 1, 1, 1h);
                let after = input as Order;
                rejected and (bad as? Order) == none and before == after and after.tag == none
                    and after.items[0].id == 18446744073709551617 and 1.0 / after.items[0].price < 0.0
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var id = store.read().state().getAwaitedHandleId();
        run(EchoProcess.class, temp, format, id, 0);
        assertEquals(true, store.read().state().terminalResult());
        assertEquals(List.of(id), Files.readAllLines(temp.resolve("effects")));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresStructuralAndNumericComparisons(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                let next = 9007199254740993;
                let cursor = 9007199254740992.0;
                let a: Map<Int,Int> = { 9007199254740993: 9007199254740992, 9007199254740992: next };
                let b: Map<Int,Int> = { 9007199254740992: next, 9007199254740993: 9007199254740992 };
                let raw = json("1.00000000000000001");
                let one = json("1e0");
                let before = a == b and raw != one and one == json("1.0")
                    and not ((next as Float) > cursor) and next > (cursor as Int);
                await request("echo", 1, 1, 1h);
                before and b == a and b != a.put(next, next) and one != raw and json("1") == one
                    and not ((next as Float) > cursor) and next > (cursor as Int)
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var id = store.read().state().getAwaitedHandleId();
        run(EchoProcess.class, temp, format, id, 0);
        assertEquals(true, store.read().state().terminalResult());
        assertEquals(List.of(id), Files.readAllLines(temp.resolve("effects")));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresMapConstructionAndLookup(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                fn read(n: Int): Int = await request("echo", n, 1, 1h)
                let m: Map<Int,Int> = { 1: 0, 2: read(20) };
                let updated = m.put(read(2), read(42));
                let hit = updated[read(2)];
                let miss = updated[read(9)];
                let safeHit = updated?[read(2)];
                let safeMiss = updated?[read(9)];
                if miss == none and safeMiss == none and (safeHit ?? 0) == 42 { hit ?? 0 } else { 0 }
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var ids = new java.util.ArrayList<String>();
        for (int i = 0; i < 7; i++) {
            var id = store.read().state().getAwaitedHandleId();
            ids.add(id);
            run(EchoProcess.class, temp, format, id, 0);
        }
        assertEquals(7, new java.util.HashSet<>(ids).size());
        assertEquals(42L, store.read().state().terminalResult());
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(ids, Files.readAllLines(temp.resolve(trace)));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresTheUpperBoundAfterAnAbsentLowerBound(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                fn lo(): Int? = none
                fn hi(): Int = await request("echo", 1, 1, 1h)
                let xs: [Int]? = [10, 20];
                xs?[lo()..hi()]
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var id = store.read().state().getAwaitedHandleId();
        run(EchoProcess.class, temp, format, id, 0);
        assertEquals(ReLangNone.SINGLETON, store.read().state().terminalResult());
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(List.of(id), Files.readAllLines(temp.resolve(trace)));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresAnOptionalGuardAndSuspendedFallback(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                type Box { value: Int? }
                fn load(): Box? = Box(await request("echo", 40, 1, 1h))
                fn fallback(n: Int): Int = await request("echo", n, 1, 1h)
                let saved: Int? = load()?.value ?? fallback(99);
                let absent: Box? = none;
                if saved != none {
                    let delta = absent?.value ?? fallback(2);
                    saved + delta
                } else { 0 }
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var first = store.read().state().getAwaitedHandleId();
        run(EchoProcess.class, temp, format, first, 0);
        var second = store.read().state().getAwaitedHandleId();
        assertNotEquals(first, second);
        run(EchoProcess.class, temp, format, second, 0);
        assertEquals(42L, store.read().state().terminalResult());
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(List.of(first, second), Files.readAllLines(temp.resolve(trace)));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresSelectedMatchArmWithoutCallingTheSubjectAgain(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                type Decision = Approved | Declined
                type Approved {}
                type Declined { reason: Int }
                fn decide(): Decision = Declined(await request("echo", 40, 1, 1h));
                match decide() {
                    is Approved -> 0,
                    d: Declined -> {
                        let { reason } = d;
                        let delta: Int = await request("echo", 2, 1, 1h);
                        (d & reason + delta)
                    }
                }
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var first = store.read().state().getAwaitedHandleId();
        run(EchoProcess.class, temp, format, first, 0);
        var selected = store.read().state();
        var second = selected.getAwaitedHandleId();
        assertNotEquals(first, second);
        var locals = selected.peekFrame().getLocals();
        var decision = new ReLangRecord("Declined", java.util.Map.of("reason", 40L));
        assertEquals(decision, locals.get("d"));
        assertEquals(40L, locals.get("reason"));
        run(EchoProcess.class, temp, format, second, 0);
        assertEquals(ReLangProduct.combine(decision, 42L), store.read().state().terminalResult());
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(List.of(first, second), Files.readAllLines(temp.resolve(trace)));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresConcreteTagsThroughUnionBindingsInAFreshProcess(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                type S = A | B
                type A {}
                type B { n: Int }
                let empty: S = A();
                let saved: S = B(42);
                await request("echo", 1, 1, 1h);
                (empty & saved)
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var before = store.read().state();
        var id = before.getAwaitedHandleId();
        var a = new ReLangRecord("A", java.util.Map.of());
        var b = new ReLangRecord("B", java.util.Map.of("n", 42L));
        var locals = before.peekFrame().getLocals();
        assertEquals(a, locals.get("empty"));
        assertEquals(b, locals.get("saved"));
        run(EchoProcess.class, temp, format, id, 0);
        assertEquals(ReLangProduct.combine(a, b), store.read().state().terminalResult());
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(List.of(id), Files.readAllLines(temp.resolve(trace)));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresRecordFieldNamesAndOmittedDefaultsAcrossReplies(String format) throws Exception {
        Files.writeString(temp.resolve("worker.re"), """
                type Line { price: Int, quantity: Int, total: Int = load(price * quantity), note: String? }
                fn load(n: Int): Int = await request("echo", n, 1, 1h);
                let line = Line(quantity: 3, price: load(7));
                line
                """);
        run(EchoProcess.class, temp, format, "start", 0);
        var store = new CheckpointStore(temp.resolve("state"), format);
        var first = store.read().state().getAwaitedHandleId();
        run(EchoProcess.class, temp, format, first, 0);
        var second = store.read().state().getAwaitedHandleId();
        assertNotEquals(first, second);
        run(EchoProcess.class, temp, format, second, 0);
        var result = assertInstanceOf(ReLangRecord.class, store.read().state().terminalResult());
        assertEquals("Line", result.getTypeName());
        assertEquals(java.util.Map.of("price", 7L, "quantity", 3L, "total", 21L,
                "note", ReLangNone.SINGLETON), result.getFields());
        for (var trace : List.of("sends", "effects", "acks")) {
            assertEquals(List.of(first, second), Files.readAllLines(temp.resolve(trace)));
        }
        assertEquals(2, new HashSet<>(Files.readAllLines(temp.resolve("keys"))).size());
    }

    /** Reopen in a fresh VM before each delivery, with a durable independent provider trace. */
    static class EchoProcess {
        public static void main(String[] args) throws Exception {
            var dir = Path.of(args[0]);
            var worker = new DurableWorker(new CheckpointStore(dir.resolve("state"), args[1]),
                    Source.create("relang", Files.readString(dir.resolve("worker.re"))), "echo(Int):Int", () -> 0,
                    ignored -> {});
            if (args[2].equals("start")) {
                worker.run(null);
                return;
            }
            boolean fail = args[2].startsWith("fail:");
            var id = fail ? args[2].substring("fail:".length()) : args[2];
            worker.dispatch(id, new DurableWorker.Provider() {
                @Override public Object send(DurableWorker.Request request) throws IOException {
                    assertEquals("echo", request.name());
                    assertEquals(id, request.operationId());
                    var saved = worker.load();
                    var committed = saved.state().getAwaitableTable().get(id);
                    assertTrue(committed.operation().uncertain());
                    assertEquals(committed.operation().attempts().getLast().id(), request.attemptId());
                    append("sends", request.operationId());
                    append("keys", request.commandKey());
                    var result = assertInstanceOf(Long.class, request.argument());
                    append("effects", request.operationId());
                    if (fail) return ReLangFailure.host(saved.revision().executionId(), id, 0, request.name(), "offline");
                    return result;
                }

                @Override public void acknowledge(String id) throws IOException {
                    var handle = worker.load().state().getAwaitableTable().get(id);
                    assertTrue(fail ? handle.isFailed() : handle.isResolved());
                    append("acks", id);
                }

                private void append(String file, String id) throws IOException {
                    Files.writeString(dir.resolve(file), id + "\n", java.nio.file.StandardOpenOption.CREATE,
                            java.nio.file.StandardOpenOption.APPEND);
                }
            });
        }
    }

    private static DurableWorker interpolationWorker(Path dir, String format) throws IOException {
        var program = Files.readString(Path.of("../conformance/durability/interpolation/program.re"));
        return new DurableWorker(new CheckpointStore(dir.resolve("state"), format), Source.create("relang", program));
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "protobuf"})
    void restoresInterpolationPrefixWithoutRepeatingEffects(String format) throws Exception {
        var worker = interpolationWorker(temp, format);
        worker.run(null);
        var saved = worker.load().state();
        assertEquals(2, saved.getFrameCount());
        var caller = saved.framesInnermostFirst().getLast().getLocals();
        assertEquals(1L, caller.get("effects"));
        assertTrue(caller.containsValue("1 + "), caller::toString);
        assertTrue(saved.getAwaitableTable().get(saved.getAwaitedHandleId()).isPending());

        run(InterpolationProcess.class, temp, format, "resume", 0);
        var done = worker.load().state();
        assertTrue(done.closed());
        assertEquals("1 + 2 = 3, count=1", done.terminalResult());
        assertEquals(1, done.getAwaitableTable().getAll().size());
        assertTrue(done.getAwaitableTable().getAll().values().iterator().next().isResolved());

        var control = interpolationWorker(Files.createDirectory(temp.resolve("control")), format);
        assertEquals(done.terminalResult(), control.run(control.run(null)).state().terminalResult());
    }

    static class InterpolationProcess {
        public static void main(String[] args) throws Exception {
            var worker = interpolationWorker(Path.of(args[0]), args[1]);
            worker.run(worker.load());
        }
    }

    private static DurableWorker scalarWorker(Path dir, String format) {
        var source = Source.create("relang", """
                let original = 9_007_199_254_740_992 + 1;
                var evaluations = 0;
                let rounded = (if true { evaluations = evaluations + 1; original } else { 0 }) as Float;
                let cursor = 9007199254740992.0;
                let tiny = 4.9e-32_4;
                let stored = 1e30;
                let exact = stored as Int;
                let absent = tiny as? Int;
                await timer(0ms);
                (original & rounded & cursor & tiny & (rounded > cursor) & evaluations & stored & exact & absent)
                """);
        return new DurableWorker(new CheckpointStore(dir.resolve("state"), format), source);
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "protobuf"})
    void restoresIntegerAndRoundedFloat(String format) throws Exception {
        var worker = scalarWorker(temp, format);
        worker.run(null);
        var saved = worker.load().state();
        var locals = saved.peekFrame().getLocals();
        assertEquals(9_007_199_254_740_993L, locals.get("original"));
        assertEquals(9_007_199_254_740_992.0, locals.get("rounded"));
        assertEquals(Double.MIN_VALUE, locals.get("tiny"));
        var exact = new WideInt(new BigInteger("1000000000000000019884624838656"));
        assertEquals(1e30, locals.get("stored"));
        assertEquals(exact, locals.get("exact"));
        assertSame(ReLangNone.SINGLETON, locals.get("absent"));
        assertEquals(1L, locals.get("evaluations"));
        assertTrue(saved.getAwaitableTable().get(saved.getAwaitedHandleId()).isPending());

        run(ScalarProcess.class, temp, format, "resume", 0);
        var done = worker.load().state();
        assertTrue(done.closed());
        assertEquals(1, done.getAwaitableTable().getAll().size());
        assertTrue(done.getAwaitableTable().getAll().values().iterator().next().isResolved());
        var result = assertInstanceOf(ReLangProduct.class, done.terminalResult());
        assertEquals(ReLangProduct.fold(List.of(9_007_199_254_740_993L, 9_007_199_254_740_992.0,
                9_007_199_254_740_992.0, Double.longBitsToDouble(1), false, 1L, 1e30, exact,
                ReLangNone.SINGLETON)), result);
    }

    static class ScalarProcess {
        public static void main(String[] args) throws Exception {
            var worker = scalarWorker(Path.of(args[0]), args[1]);
            worker.run(worker.load());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresHandleIdentityAcrossSourceAlternatives(String format) throws Exception {
        var worker = identityWorker(temp, format);
        worker.run(null);
        var saved = worker.load().state();
        var handles = List.copyOf(saved.getAwaitableTable().getAll().values());
        assertEquals(2, handles.size());
        var first = handles.getFirst();
        var other = handles.getLast();
        assertNotEquals(first.getId(), other.getId());
        assertEquals(first.getId(), saved.getAwaitedHandleId());
        assertTrue(handles.stream().allMatch(h -> h.isPending() && h.observations() == 0));
        var locals = saved.peekFrame().getLocals();
        for (var name : List.of("task", "extracted", "alias", "hidden", "same", "present")) {
            assertSame(first, locals.get(name), name);
        }
        assertSame(other, locals.get("distinct"));
        assertSame(ReLangNone.SINGLETON, locals.get("absent"));
        var pair = assertInstanceOf(ReLangProduct.class, locals.get("pair"));
        var list = assertInstanceOf(ReLangList.class, locals.get("list"));
        for (int i = 0; i < handles.size(); i++) {
            assertSame(handles.get(i), pair.get(i));
            assertSame(handles.get(i), list.elements().get(i));
        }

        run(IdentityProcess.class, temp, format, "resume", 0);
        var done = worker.load().state();
        assertTrue(done.closed());
        assertEquals(true, done.terminalResult());
        var restored = List.copyOf(done.getAwaitableTable().getAll().values());
        assertEquals(handles.stream().map(AwaitableHandle::getId).toList(),
                restored.stream().map(AwaitableHandle::getId).toList());
        assertEquals(List.of(1L, 2L), restored.stream().map(AwaitableHandle::sequence).toList());
        assertEquals(List.of(1L, 0L), restored.stream().map(AwaitableHandle::observations).toList());
        assertTrue(restored.stream().allMatch(h -> h.getCreatedAt() == 1000));
    }

    private static DurableWorker identityWorker(Path dir, String format) throws IOException {
        var code = Files.readString(Path.of("../conformance/durability/handle-identity/program.re"));
        return new DurableWorker(new CheckpointStore(dir.resolve("state"), format), Source.create("relang", code),
                "test-binding", () -> 1000, ignored -> {});
    }

    static class IdentityProcess {
        public static void main(String[] args) throws Exception {
            var worker = identityWorker(Path.of(args[0]), args[1]);
            worker.run(worker.load());
        }
    }

    @ParameterizedTest
    @CsvSource({"json,1m", "json,1min", "protobuf,1m", "protobuf,1min"})
    void minuteTimerSurvivesRestart(String format, String literal) throws Exception {
        var clock = new AtomicLong(1000);
        var worker = timerWorker(temp, format, literal, clock);
        var waiting = worker.run(null).state();
        var id = waiting.getAwaitedHandleId();
        assertEquals(1, waiting.getAwaitableTable().getAll().size());
        var handle = waiting.getAwaitableTable().get(id);
        assertTrue(handle.isPending());
        assertEquals(Operation.Kind.TIMER, handle.operation().kind());
        assertEquals(1000, handle.getCreatedAt());
        assertEquals(61_000, handle.operation().deadline());

        run(TimerProcess.class, temp, format, literal, 0);
        var done = worker.load().state();
        assertTrue(done.closed());
        assertEquals(1, done.getAwaitableTable().getAll().size());
        assertEquals(1, done.getAwaitableTable().get(id).observations());
        var result = assertInstanceOf(ReLangProduct.class, done.terminalResult());
        assertEquals(ReLangProduct.fold(List.of(new ReLangDuration(600_000), new ReLangTimestamp(61_000),
                new ReLangDuration(600_000))), result);

        var control = timerWorker(Files.createDirectory(temp.resolve("control")), format, "1min", clock);
        var pending = control.run(null);
        clock.set(61_000);
        var completed = control.run(pending).state();
        assertEquals(result, completed.terminalResult());
        assertEquals(1, completed.getAwaitableTable().getAll().size());
    }

    private static DurableWorker timerWorker(Path dir, String format, String literal, AtomicLong clock) {
        var code = """
                let saved = %s;
                let t = timer(%s);
                (saved & (await t) & saved);
                """.formatted(literal.equals("1min") ? "10min" : "1_0m", literal);
        return new DurableWorker(new CheckpointStore(dir.resolve("state"), format), Source.create("relang", code),
                "test-binding", clock::get, ignored -> {});
    }

    static class TimerProcess {
        public static void main(String[] args) throws Exception {
            var clock = new AtomicLong(60_999);
            var worker = timerWorker(Path.of(args[0]), args[1], args[2], clock);
            var waiting = worker.load();
            assertEquals(waiting.revision(), worker.fireTimers().revision());
            clock.incrementAndGet();
            var fired = worker.fireTimers();
            assertNotEquals(waiting.revision(), fired.revision());
            assertEquals(fired.revision(), worker.fireTimers().revision());
            worker.run(fired);
        }
    }

    static void run(Class<?> entry, Path dir, String format, String argument, int expected) throws Exception {
        var out = dir.resolve("worker.log");
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-ea", "-cp", System.getProperty("relang.test.classpath"), entry.getName(),
                dir.toString(), format, argument)
                .redirectErrorStream(true).redirectOutput(out.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Worker stalled at " + argument);
        }
        assertEquals(expected, process.exitValue(), () -> argument + " " + read(out));
    }

    private static String read(Path file) {
        try { return Files.readString(file); }
        catch (IOException e) { return e.getMessage(); }
    }
}
