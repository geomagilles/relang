package com.relang.nodes;

import com.google.gson.JsonParser;
import com.relang.execution.ExecutionProtocol.Applied;
import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.execution.ExecutionProtocol.RegisterTimer;
import com.relang.execution.ExecutionProtocol.Rejected;
import com.relang.execution.ExecutionProtocol.SetBlockers;
import com.relang.execution.ExecutionProtocol.Start;
import com.relang.execution.ExecutionProtocol.TimerFired;
import com.relang.execution.ExecutionProtocol.Envelope;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import static com.relang.nodes.DurableWorker.Boundary.*;
import static org.junit.jupiter.api.Assertions.*;

class DurableWorkerTest {
    @TempDir Path dir;
    private final AtomicLong time = new AtomicLong(1000);
    private Consumer<DurableWorker.Boundary> fault = ignored -> {};
    private static final String REQUEST = "let h = request(\"pay\", 6 * 7, 2, 10s); await h;";

    private static final String SINGLE_ATTEMPT = "let h = request(\"pay\", 42, 1, 10s); await h;";

    private DurableWorker worker(String code, String format) {
        return new DurableWorker(new CheckpointStore(dir.resolve("state"), format), Source.create("relang", code),
                "provider-v1", time::get, event -> fault.accept(event));
    }

    private static CheckpointStore.Loaded echo(DurableWorker host) throws IOException {
        return host.dispatch(host.load().state().getAwaitedHandleId(), DurableWorker.Request::argument);
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void rejectsCorruptListProgressBeforeContinuing(String format) throws Exception {
        var code = """
                let a = timer(1ms)
                let b = timer(2ms)
                await [a, a, b]
                """;
        var host = worker(code, format);
        var start = host.run(null);
        var a = start.state().getAwaitedHandleId();
        time.set(1001);
        host.fireTimer(a);
        var saved = worker(code, format).load().state().toProto();
        var source = Source.create("relang", code);
        var reply = new Envelope(start.revision().executionId(), "second", 1002,
                new TimerFired(saved.getAwaitedHandleId(), 1002));
        assertEquals(2, saved.getFrames(0).getLocalsOrThrow("$position").getLongValue());
        assertInstanceOf(Applied.class, ManagedTransition.apply(source, "provider-v1", saved, reply));
        for (long cursor : new long[]{-1, 0, 1, 3, Long.MAX_VALUE}) {
            var changed = saved.toBuilder().clearChecksum();
            changed.getFramesBuilder(0).putLocals("$position", StateValueCodec.toProto(cursor));
            var continuation = ResumableStateProto.newBuilder().addAllFrames(changed.getFramesList())
                    .setAwaitedHandleId(saved.getAwaitedHandleId()).build();
            changed.getHeaderBuilder().setContinuationHash(SnapshotCodec.checksum(continuation));
            changed.setChecksum(SnapshotCodec.checksum(changed.build()));
            assertInstanceOf(Rejected.class, ManagedTransition.apply(source, "provider-v1", changed.build(), reply));
        }
        var defer = new Envelope(start.revision().executionId(), "policy", 1002,
                new SetBlockers(List.of("InvalidPolicy")));
        assertInstanceOf(Applied.class, ManagedTransition.apply(source, "provider-v1", saved, defer));
        var missingAlias = saved.toBuilder().clearChecksum();
        missingAlias.putAwaitables(a, saved.getAwaitablesOrThrow(a).toBuilder().setObservations(1).build());
        missingAlias.setChecksum(SnapshotCodec.checksum(missingAlias.build()));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(source, "provider-v1", missingAlias.build(), defer));
        assertInstanceOf(Rejected.class, ManagedTransition.apply(source, "provider-v1", missingAlias.build(), reply));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void collectsBlockedRepliesInInputOrderAfterPolicyRepair(String format) throws Exception {
        var code = """
                let a = request("echo", 21, 1, 10s)
                let b = request("echo", 22, 1, 10s)
                await [a, a, b]
                """;
        var host = worker(code, format);
        var start = host.run(null);
        var execution = start.revision().executionId();
        var ids = List.copyOf(start.state().getAwaitableTable().getAll().keySet());
        host.suspend(execution, DurableWorker.HostBlocker.InvalidPolicy);
        var failure = ReLangFailure.host(execution, ids.getLast(), time.get(), "echo", "offline");
        host.dispatch(ids.getLast(), request -> failure);
        host.dispatch(ids.getFirst(), DurableWorker.Request::argument);
        var restarted = worker(code, format);
        var blocked = restarted.load().state();
        assertFalse(blocked.closed());
        assertEquals(start.state().toProto().getFramesList(), blocked.toProto().getFramesList());
        assertTrue(blocked.getAwaitableTable().getAll().values().stream().allMatch(h -> h.observations() == 0));
        restarted.revalidatePolicy(execution);
        var done = restarted.resume(execution).state();
        assertEquals(new ReLangList(List.of(21L, 21L, failure)), done.terminalResult());
        assertEquals("COMPLETED", done.header().getLifecycle());
        var table = done.getAwaitableTable();
        assertEquals(2, table.get(ids.getFirst()).observations());
        assertEquals(1, table.get(ids.getLast()).observations());
        assertTrue(table.getAll().values().stream().allMatch(h -> h.operation().attempts().size() == 1));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void returnsUnwrappedDynamicParameterAfterRestart(String format) throws Exception {
        var code = """
                type P { a: String }
                fn g(x: String): String | Failure {
                    let l: [String] = [x];
                    let p = P(a: x);
                    let field = p.a;
                    let optional: String? = x;
                    let y = optional!;
                    await timer(0ms);
                    return y;
                }
                g(await request("echo", "dynamic", 1, 10s));
                """;
        var host = worker(code, format);
        host.run(null);
        echo(host);
        assertEquals("dynamic", host.run(host.load()).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void validatesImportedSignalsAgainstTheOriginalClosure(String format) throws Exception {
        var orders = """
                import read from replies
                signal Reply { n: Float }
                fn main(): Int | Failure = read()
                """;
        var replies = """
                signal Reply { n: Int }
                fn read(): Int | Failure {
                    let reply = await receive<Reply>() catch return
                    return reply.n
                }
                """;
        var bundle = new ModuleBundle("orders", Map.of("orders", orders, "replies", replies));
        var source = ModuleLaunch.prepare(bundle, "orders.main", "[]");
        var store = new CheckpointStore(dir.resolve("state"), format);
        var waiting = new DurableWorker(store, source).run(null);
        assertFalse(waiting.state().closed());
        var changed = new ModuleBundle("orders", Map.of("orders", orders, "replies", replies + "// changed"));
        var incompatible = new DurableWorker(store, ModuleLaunch.prepare(changed, "orders.main", "[]"));
        var payload = new ReLangRecord("replies.Reply", Map.of("n", 42L));
        assertThrows(StateCodeMismatchException.class, () -> incompatible.signal("A", "replies.Reply", payload));
        var sender = new DurableWorker(store, source);
        assertThrows(IllegalArgumentException.class, () -> sender.signal("A", "orders.Reply", payload));
        assertEquals(waiting.revision(), sender.load().revision());
        sender.signal("A", "replies.Reply", payload);
        var resumed = new DurableWorker(store, source);
        assertEquals(42L, resumed.run(resumed.load()).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void validatesSignalsAgainstNamedModuleDeclarationsAfterRestart(String format) throws Exception {
        var source = ModuleLaunch.prepare("orders", """
                const OFFSET: Int = 2
                private signal Reply { n: Int }
                private fn total(n: Int): Int = n + OFFSET
                fn main(): Int | Failure {
                    let reply = await receive<Reply>() catch return
                    return total(reply.n)
                }
                """, "orders.main", "[]");
        var store = new CheckpointStore(dir.resolve("state"), format);
        var waiting = new DurableWorker(store, source).run(null);
        assertFalse(waiting.state().closed());

        var sender = new DurableWorker(store, source);
        var invalid = new ReLangRecord("Reply", Map.of("n", 40.0));
        assertThrows(IllegalArgumentException.class, () -> sender.signal("A", "Reply", invalid));
        assertEquals(waiting.revision(), sender.load().revision());
        sender.signal("A", "Reply", new ReLangRecord("Reply", Map.of("n", 40L)));

        var resumed = new DurableWorker(store, source);
        assertEquals(42L, resumed.run(resumed.load()).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void validatesUnionAndProductSignalFields(String format) throws Exception {
        var host = worker("signal Reply { items: [Int | String], pair: Int & String } await receive<Reply>();", format);
        host.run(null);
        var pair = new ReLangProduct(new Object[]{1L, "ok"});
        var items = new ReLangList(List.of(1L, "ok"));
        var reply = new ReLangRecord("Reply", Map.of("items", items, "pair", pair));
        for (var invalid : List.of(
                new ReLangRecord("Reply", Map.of("items", new ReLangList(List.of(false)), "pair", pair)),
                new ReLangRecord("Reply", Map.of("items", items, "pair", new ReLangProduct(new Object[]{"ok", 1L}))),
                new ReLangRecord("Reply", Map.of("items", items, "pair", new ReLangProduct(new Object[]{1L, pair}))))) {
            assertThrows(IllegalArgumentException.class, () -> host.signal("A", "Reply", invalid));
        }
        host.signal("A", "Reply", reply);
        assertEquals(reply, host.run(host.load()).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresDynamicCoordinationAcrossRightOperandSuspension(String format) throws Exception {
        var code = """
                let h = request("echo", 1, 1, 10s);
                await (h and request("echo", await request("echo", 2, 1, 10s), 1, 10s));
                """;
        var first = worker(code, format).run(null);
        var host = worker(code, format);
        var left = first.state().getAwaitableTable().getAll().keySet().iterator().next();
        host.dispatch(left, DurableWorker.Request::argument);
        var next = echo(host).state();
        var children = next.getAwaitableTable().get(next.getAwaitedHandleId()).operation().children();
        var done = host.dispatch(children.getLast(), DurableWorker.Request::argument);
        assertEquals(new ReLangProduct(new Object[]{1L, 2L}), done.state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void observesOneTimerThroughTwoAliasesAfterRestart(String format) throws Exception {
        var code = """
                let t = timer(5s);
                let alias = t;
                let before = alias.isResolved();
                let first = await t;
                (before & alias.isResolved() & first & (await alias))
                """;
        var waiting = worker(code, format).run(null);
        var store = new CheckpointStore(dir.resolve("state"), format);
        var id = waiting.state().getAwaitedHandleId();
        var batch = store.commands();
        assertEquals(1, batch.size());
        assertEquals(new RegisterTimer(id, 6000), batch.getFirst().command());
        time.set(6000);
        var result = worker(code, format).fireTimer(id);
        var fired = new ReLangTimestamp(6000);
        assertEquals(ReLangProduct.fold(List.of(false, true, fired, fired)), result.state().terminalResult());
        assertEquals(2, result.state().getAwaitableTable().get(id).observations());
        assertEquals(result.revision(), worker(code, format).fireTimer(id).revision());
        assertEquals(batch, store.commands());
    }

    @Test
    void acceptsNamedTimestampTimer() throws Exception {
        var host = worker("timer(at: now()); 42;", "protobuf");
        assertEquals(42L, host.run(null).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void resumesATypedEchoRequestThroughTheProvider(String format) throws Exception {
        var code = """
                fn echo(value: Int) = request("echo", value, 1, 10s);
                let result: Int = await echo(7) catch return;
                result * 10;
                """;
        var first = worker(code, format).run(null);
        var id = first.state().getAwaitedHandleId();
        var host = worker(code, format);
        host.dispatch(id, request -> {
            assertEquals(id, request.operationId());
            assertEquals("echo", request.name());
            assertEquals(7L, assertInstanceOf(Long.class, request.argument()));
            return request.argument();
        });
        var restarted = worker(code, format);
        assertEquals(70L, restarted.run(restarted.load()).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void uncertainSendCannotEnterTheHandlerBeforeReconciliation(String format) throws Exception {
        var code = """
                let primary = request("pay", 7, 1, 10s);
                await primary catch { failure -> await request("echo", 42, 1, 1h) }
                """;
        var host = worker(code, format);
        var id = host.run(null).state().getAwaitedHandleId();
        assertThrows(IOException.class, () -> host.dispatch(id, req -> { throw new IOException("lost reply"); }));
        time.set(11001);
        var restored = worker(code, format);
        var pending = restored.fireTimers().state();
        var table = pending.getAwaitableTable();
        assertTrue(table.blocked());
        assertTrue(table.get(id).isPending());
        assertTrue(table.get(id).operation().uncertain());
        assertEquals(id, pending.getAwaitedHandleId());
        assertEquals(1, table.getAll().size());
        var attempt = table.get(id).operation().attempts().getFirst();
        restored.invalidate(id, new DurableWorker.Invalidation(attempt.id(), "provider fence", true, true));
        var selected = restored.run(restored.load()).state();
        assertTrue(selected.getAwaitableTable().get(id).isFailed());
        assertEquals(2, selected.getAwaitableTable().getAll().size());
        var backup = selected.getAwaitableTable().get(selected.getAwaitedHandleId());
        assertEquals(42L, backup.operation().argument());
        assertEquals(42L, echo(restored).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresAnnotatedActionTimeout(String format) throws Exception {
        var code = """
                let result: Int | Failure = await request("pay", 42, 1, 1s);
                await timer(0ms);
                result;
                """;
        var host = worker(code, format);
        host.run(null);
        time.set(2001);
        host.fireTimers();
        host.run(host.load());
        var restarted = worker(code, format);
        var result = restarted.run(restarted.load()).state().terminalResult();
        assertEquals("ActionTimedOut", assertInstanceOf(ReLangFailure.class, result).getMessage());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void acceptsDeclaredVariantsAndBuiltinSignalValues(String format) throws Exception {
        var code = """
                type R = Ok
                type Ok { n: Int }
                type Other { n: Int }
                signal Reply { r: R, error: Failure?, amount: Float, done: Unit, missing: None }
                await receive<Reply>();
                """;
        var host = worker(code, format);
        host.run(null);
        var fields = new java.util.HashMap<String, Object>(Map.of(
                "error", ReLangFailure.host("other", "h", 1, "pay", "failed"), "amount", 1.0,
                "done", ReLangUnit.SINGLETON, "missing", ReLangNone.SINGLETON));
        for (var invalid : List.of(new ReLangRecord("Other", Map.of("n", 1L)),
                new ReLangRecord("Ok", Map.of("n", false)), new ReLangRecord("R", Map.of()))) {
            fields.put("r", invalid);
            assertThrows(IllegalArgumentException.class, () -> host.signal("A", "Reply", new ReLangRecord("Reply", fields)));
        }
        fields.put("r", new ReLangRecord("Ok", Map.of("n", 1L)));
        var reply = new ReLangRecord("Reply", fields);
        host.signal("A", "Reply", reply);
        assertEquals(reply, host.run(host.load()).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void validatesNumericSignalTagsBeforeQueueingAndPreservesThemOnRestart(String format) throws Exception {
        var code = """
                signal Reply { whole: Int, amount: Float, divisor: Float }
                let reply = await receive<Reply>() catch return;
                await timer(0ms);
                (reply.whole & (reply.amount / reply.divisor));
                """;
        var host = worker(code, format);
        var before = host.run(null);
        var path = dir.resolve("state");
        var saved = Files.readAllBytes(path);
        for (var fields : List.of(Map.of("whole", 5L, "amount", 7L, "divisor", 2.0),
                Map.of("whole", 5.0, "amount", 7.0, "divisor", 2.0))) {
            var invalid = new ReLangRecord("Reply", new java.util.HashMap<>(fields));
            assertThrows(IllegalArgumentException.class, () -> host.signal("reply", "Reply", invalid));
            assertArrayEquals(saved, Files.readAllBytes(path));
            assertEquals(before.revision(), host.load().revision());
            assertTrue(host.load().state().getAwaitableTable().signals().isEmpty());
        }

        var valid = new ReLangRecord("Reply", Map.of("whole", 5L, "amount", 7.0, "divisor", 2.0));
        host.signal("reply", "Reply", valid);
        var resumed = worker(code, format);
        resumed.run(resumed.load());
        var restarted = worker(code, format);
        var state = restarted.load();
        var reply = assertInstanceOf(ReLangRecord.class, state.state().peekFrame().getLocals().get("reply"));
        assertInstanceOf(Long.class, reply.getField("whole"));
        assertInstanceOf(Double.class, reply.getField("amount"));
        assertInstanceOf(Double.class, reply.getField("divisor"));
        assertEquals(new ReLangProduct(new Object[]{5L, 3.5}), restarted.run(state).state().terminalResult());
    }

    @ParameterizedTest
    @CsvSource({"json,true", "protobuf,true", "json,false", "protobuf,false"})
    void restoresSelectionForAbsentReplyOrFailure(String format, boolean failed) throws Exception {
        var source = """
                let task = request("stock", 1, 1, 1h)
                let selected = wait task
                await timer(0ms)
                let reply: Int? = await selected catch return
                let saved = selected catch return
                saved == task and reply == none
                """;
        var host = worker(source, format);
        var started = host.run(null);
        var id = started.state().getAwaitedHandleId();
        var failure = ReLangFailure.host(started.revision().executionId(), id, time.get(), "stock", "offline");
        host.dispatch(id, request -> {
            assertEquals(id, request.operationId());
            return failed ? failure : ReLangNone.SINGLETON;
        });

        var restarted = worker(source, format);
        var checkpoint = restarted.load();
        var state = checkpoint.state();
        var task = state.getAwaitableTable().get(id);
        var selected = state.peekFrame().getLocals().get("selected");
        assertEquals(1, task.observations());
        assertEquals(2, state.getAwaitableTable().getAll().size());
        assertEquals(Operation.Kind.TIMER, state.getAwaitableTable().get(state.getAwaitedHandleId()).operation().kind());
        if (failed) assertEquals(failure, selected);
        else assertSame(task, selected);

        var done = restarted.run(checkpoint).state();
        assertTrue(done.closed());
        assertEquals(failed ? failure : Boolean.TRUE, done.terminalResult());
        var completed = done.getAwaitableTable().get(id);
        assertEquals(failed ? 1 : 2, completed.observations());
        assertEquals(1, completed.operation().attempts().size());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresDynamicValuesInTypedSlots(String format) throws Exception {
        var code = """
                fn implicit(): Int { let n = 1; n }
                let n: Int | String = await request("echo", "s", 1, 10s);
                let y: Int | Failure = await request("read", 1, 1, 10s);
                let v = implicit();
                await timer(0ms);
                v;
                """;
        var host = worker(code, format);
        host.run(null);
        var wait = echo(host);
        var saved = host.dispatch(wait.state().getAwaitedHandleId(), req ->
                ReLangFailure.host(wait.revision().executionId(), req.operationId(), time.get(), req.name(), "offline"));
        assertEquals("s", saved.state().peekFrame().getLocals().get("n"));
        assertInstanceOf(ReLangFailure.class, saved.state().peekFrame().getLocals().get("y"));
        assertEquals(1L, host.run(saved).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresNaNThroughCheckpoint(String format) throws Exception {
        var host = worker("let x = 0.0 / 0.0; await timer(0ms); x;", format);
        host.run(null);
        assertEquals(Double.NaN, host.run(host.load()).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void withdrawingLosingReceiveLeavesSignalForNextReceiver(String format) throws Exception {
        var code = """
                signal Go { n: Int }
                let r = receive<Go>();
                let first = await (r or timer(1s));
                r.cancel();
                await receive<Go>();
                """;
        var host = worker(code, format);
        host.run(null);
        time.set(2001);
        host.fireTimers();
        var second = host.run(host.load()).state().getAwaitedHandleId();
        var go = new ReLangRecord("Go", Map.of("n", 42L));
        host.signal("A", "Go", go);
        assertTrue(host.load().state().getAwaitableTable().signals().getFirst().consumedBy().isEmpty());
        assertEquals(go, host.run(host.load()).state().terminalResult());
        assertEquals(second, host.load().state().getAwaitableTable().signals().getFirst().consumedBy());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void receiveCanConsumeBeforeCallerWaitingElsewhereWithdrawsIt(String format) throws Exception {
        var code = """
                signal Go { n: Int }
                let r = receive<Go>()
                let race = r or timer(1ms)
                await timer(2ms)
                r.cancel()
                await r
                """;
        var host = worker(code, format);
        var root = host.run(null).state();
        var ids = List.copyOf(root.getAwaitableTable().getAll().keySet());
        time.incrementAndGet();
        var won = host.fireTimers().state();
        assertEquals(ids.get(1), won.getAwaitableTable().get(ids.get(2)).operation().winner());
        var go = new ReLangRecord("Go", Map.of("n", 42L));
        var accepted = host.signal("go", "Go", go);
        var matched = host.run(accepted).state();
        assertEquals(ids.getFirst(), matched.getAwaitableTable().signals().getFirst().consumedBy());
        time.incrementAndGet();
        var done = worker(code, format).fireTimers().state();
        assertEquals(go, done.terminalResult());
        assertFalse(done.getAwaitableTable().get(ids.getFirst()).cancellationRequested());
        assertEquals(ids.get(1), done.getAwaitableTable().get(ids.get(2)).operation().winner());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void cancelsCommittedAndNewReceivesBeforeTheNextBufferedMatch(String format) throws Exception {
        var code = """
                signal Go { n: Int }
                let committed = receive<Go>()
                await timer(1ms)
                let fresh = receive<Go>();
                [committed, fresh, committed].cancel()
                fresh.cancel()
                await receive<Go>()
                """;
        var host = worker(code, format);
        host.run(null);
        var go = new ReLangRecord("Go", Map.of("n", 42L));
        host.signal("A", "Go", go);
        time.set(1001);
        host.fireTimers();
        var restarted = worker(code, format);
        var waiting = restarted.load();
        var table = waiting.state().getAwaitableTable();
        var receivers = table.getAll().values().stream().filter(h -> h.operation().kind() == Operation.Kind.RECEIVE).toList();
        assertEquals(3, receivers.size());
        for (var canceled : receivers.subList(0, 2)) {
            assertEquals("requested", canceled.cancellationReason());
            assertEquals(canceled.canceledFailure(1001), canceled.getResult());
        }
        assertEquals("", table.signals().getFirst().consumedBy());
        var done = restarted.run(waiting).state();
        assertEquals(go, done.terminalResult());
        assertEquals(receivers.getLast().getId(), done.getAwaitableTable().signals().getFirst().consumedBy());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void explicitWithdrawalOfUnpublishedRaceLoser(String format) throws Exception {
        var code = """
                let x = timer(1ms)
                await x
                let y = request("y", 1, 2, 1h)
                let g = x or y
                y.cancel()
                match y.failure() { f: ActionCanceled -> f.reason.code, _ -> "none" }
                """;
        worker(code, format).run(null);
        time.incrementAndGet();
        worker(code, format).fireTimers();
        var saved = worker(code, format).load().state();
        assertEquals("requested", saved.terminalResult());
        for (var h : saved.getAwaitableTable().getAll().values()) {
            if (h.operation().kind() == Operation.Kind.REQUEST) {
                assertEquals("requested", h.cancellationReason());
                assertEquals(h.canceledFailure(1001), h.getResult());
            }
        }
    }

    @ParameterizedTest @CsvSource({"json,true", "protobuf,true", "json,false", "protobuf,false"})
    void explicitWithdrawalOfRaceLoserCommitsOneRequest(String format, boolean published) throws Exception {
        var code = """
                let x = timer(1ms)
                %s
                let y = request("y", 1, 2, 1h)
                let g = x or y
                await x
                await timer(1ms)
                y.cancel()
                await y
                """.formatted(published ? "" : "await x");
        var store = new CheckpointStore(dir.resolve("state"), format);
        worker(code, format).run(null);
        time.incrementAndGet();
        worker(code, format).fireTimers();
        var prior = store.manifest().getAsJsonArray("ledger");
        var before = worker(code, format).load().state();
        var y = List.copyOf(before.getAwaitableTable().getAll().values()).get(1);
        assertFalse(y.cancellationRequested());
        assertTrue(y.isPending());
        time.incrementAndGet();
        worker(code, format).fireTimers();
        var done = worker(code, format).load();
        var withdrawn = done.state().getAwaitableTable().get(y.getId());
        assertEquals("requested", withdrawn.cancellationReason());
        assertEquals(withdrawn.canceledFailure(time.get()), done.state().terminalResult());
        var ledger = store.manifest().getAsJsonArray("ledger");
        for (int i = 0; i < prior.size(); i++) assertEquals(prior.get(i), ledger.get(i));
        assertEquals(1, ledger.asList().stream().map(item -> item.getAsJsonObject())
                .filter(item -> item.get("kind").getAsString().equals("cancel")
                        && item.get("operationId").getAsString().equals(y.getId())).count());
        var copy = new CheckpointStore(dir.resolve("copy"), format);
        store.copyTo(done.revision(), copy);
        assertEquals(ledger, copy.manifest().getAsJsonArray("ledger"));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void withdrawsUnsentRequestsAndSuppressesNewDispatchOnFailure(String format) throws Exception {
        var code = """
                let withdrawn = request("withdrawn", 1, 2, 1h)
                let other = request("other", 2, 2, 1h)
                await timer(1ms)
                request("fresh", 3, 1, 1h).cancel()
                withdrawn.cancel()
                withdrawn.cancel()
                await withdrawn
                """;
        var host = worker(code, format);
        var root = host.run(null);
        var target = root.state().getAwaitableTable().getAll().keySet().iterator().next();
        time.set(1001);
        // Compete with a sender that has read the prior revision but has not committed its intent.
        fault = event -> {
            if (event == BEFORE_INTENT) assertDoesNotThrow(() -> worker(code, format).fireTimers());
        };
        assertThrows(SnapshotException.class, () -> host.dispatch(target, request -> fail("sent")));
        fault = ignored -> {};
        var restarted = worker(code, format);
        var saved = restarted.load().state();
        var handles = List.copyOf(saved.getAwaitableTable().getAll().values());
        var withdrawn = handles.getFirst();
        assertEquals("FAILED", saved.header().getLifecycle());
        assertEquals("requested", withdrawn.cancellationReason());
        assertEquals(withdrawn.canceledFailure(1001), saved.terminalResult());
        assertEquals("owner", handles.get(1).cancellationReason());
        var description = restarted.describe(saved.header().getExecutionId());
        assertEquals("requested", handles.getLast().cancellationReason());
        for (var handle : List.of(withdrawn, handles.get(1), handles.getLast())) {
            assertEquals("ActionCanceled", description.sourceOperation(handle.getId()).orElseThrow().outcome());
            assertEquals(List.of(), handle.operation().attempts());
            assertThrows(IllegalStateException.class, () -> restarted.dispatch(handle.getId(), request -> fail("sent")));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void acceptsOneLateSuccessAfterCancellationWithoutRestartingTheOwner(String format) throws Exception {
        var host = worker(REQUEST, format);
        var start = host.run(null);
        var id = start.state().getAwaitedHandleId();
        var intent = host.beginPoll(start, id);
        var attempt = intent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        host.cancel();
        var restarted = worker(REQUEST, format);
        var pending = restarted.load().state().getAwaitableTable().get(id);
        assertEquals("owner", pending.cancellationReason());
        assertTrue(pending.isPending());
        assertTrue(pending.operation().uncertain());
        var closed = restarted.confirm(id, attempt, 42L, "queued-success");
        var done = restarted.confirm(id, attempt, 42L, "queued-success");
        assertEquals(closed.revision(), done.revision());
        assertEquals("CANCELED", done.state().header().getLifecycle());
        var handle = done.state().getAwaitableTable().get(id);
        assertEquals(42L, handle.getResult());
        assertEquals("owner", handle.cancellationReason());
        assertEquals(0, handle.observations());
        assertEquals(1, handle.operation().attempts().size());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void deliversNestedRaceLosersAfterSuccessfulClosure(String format) throws Exception {
        var code = """
                let a = request("a", 1, 1, 10s);
                let b = request("b", 2, 1, 10s);
                await ((a and b) or timer(1s));
                """;
        var host = worker(code, format);
        host.run(null);
        time.set(2001);
        host.fireTimers();
        var requests = host.load().state().getAwaitableTable().getAll().values().stream()
                .filter(h -> h.operation().kind() == Operation.Kind.REQUEST).toList();
        assertEquals(2, requests.size());
        for (var request : requests) {
            assertFalse(request.cancellationRequested());
            var result = worker(code, format).dispatch(request.getId(), DurableWorker.Request::argument).state();
            assertEquals(request.operation().argument(), result.getAwaitableTable().get(request.getId()).getResult());
            assertEquals(new ReLangTimestamp(2001), result.terminalResult());
        }
    }

    @Test
    void callerCanWithdrawPrivateLeavesOrCancelTheWholeFailedGraph() {
        for (boolean whole : List.of(false, true)) {
            var table = new AwaitableTable();
            table.beginManaged("job", 1);
            var shared = table.receive("Go");
            var sibling = table.receive("Go");
            var other = table.combine(true, shared, table.receive("More"));
            var nested = table.combine(true, shared, sibling);
            var failure = table.request("pay", 1L, 1, new ReLangDuration(10));
            var join = table.combine(true, failure, nested);
            failure.fail(ReLangFailure.host(table.executionId(), failure.getId(), 1, "pay", "failed"));
            assertTrue(nested.isPending());
            assertFalse(shared.cancellationRequested());
            assertFalse(sibling.cancellationRequested());
            table.cancel(whole ? join : sibling);
            assertEquals("requested", sibling.cancellationReason());
            assertEquals(whole, shared.isFailed());
            assertEquals(whole, other.isFailed());
            assertEquals(failure.getId(), join.operation().winner());
        }
    }

    @Test
    void explicitCancellationTraversesSettledRaceAndNestedReceives() {
        var table = new AwaitableTable();
        var a = table.receive("Go");
        var b = table.receive("Go");
        var winner = table.timer(new ReLangTimestamp(100));
        assertTrue(table.fireDue(winner, 100));
        var race = table.combine(false, table.combine(false, a, b), winner);
        assertFalse(a.cancellationRequested());
        assertFalse(b.cancellationRequested());
        table.cancel(race);
        assertTrue(a.cancellationRequested());
        assertTrue(b.cancellationRequested());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresListAndNestedLoopPosition(String format) throws Exception {
        var source = Files.readString(Path.of("../conformance/durability/list-loop/program.re"));
        var host = worker(source, format);
        for (int i = 0; i < 4; i++) {
            var state = host.run(i == 0 ? null : host.load()).state();
            assertFalse(state.closed());
            assertEquals("WAITING", state.header().getLifecycle());
            assertEquals(i + 1, state.getAwaitableTable().getAll().size());
            assertTrue(state.getAwaitableTable().get(state.getAwaitedHandleId()).isPending());
        }
        var done = host.run(host.load()).state();
        assertTrue(done.closed());
        assertEquals(113L, done.terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresMutableSlotsAcrossShadowing(String format) throws Exception {
        var source = Files.readString(Path.of("../conformance/durability/mutable-slots/program.re"));
        var host = worker(source, format);
        for (int i = 0; i < 2; i++) {
            var state = host.run(i == 0 ? null : host.load()).state();
            assertFalse(state.closed());
            assertEquals("WAITING", state.header().getLifecycle());
            assertEquals(i + 1, state.getAwaitableTable().getAll().size());
            assertTrue(state.getAwaitableTable().get(state.getAwaitedHandleId()).isPending());
        }
        var done = host.run(host.load()).state();
        assertTrue(done.closed());
        assertEquals(12L, done.terminalResult());
    }

    @Test
    void restoresDynamicAssignmentAcrossLoopBackEdge() throws Exception {
        var host = worker("""
                var n: Int | String = 0;
                var i = 0;
                while i < 2 {
                    n = await request("echo", "s", 1, 10s);
                    i = i + 1;
                }
                n;
                """, "protobuf");
        host.run(null);
        echo(host);
        assertEquals("s", echo(host).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresDynamicParametersAndNestedValues(String format) throws Exception {
        var host = worker("""
                type P { a: Int | String }
                fn g(x: Int | String | Failure): Int { await timer(0ms); return 1; }
                let l: [Int | String] = [await request("echo", "s", 1, 10s)];
                let x: String? = await request("echo", "s", 1, 10s);
                let y = x!;
                let p = P(a: await request("echo", "s", 1, 10s));
                let z = p.a;
                g(await request("echo", "s", 1, 10s));
                g(await request("fail", 42, 1, 10s));
                await timer(0ms);
                1;
                """, format);
        host.run(null);
        for (int i = 0; i < 4; i++) echo(host);
        var wait = host.run(host.load());
        host.dispatch(wait.state().getAwaitedHandleId(), req ->
                ReLangFailure.host(wait.revision().executionId(), req.operationId(), time.get(), req.name(), "offline"));
        for (int i = 0; i < 2; i++) {
            var saved = host.load();
            assertEquals("WAITING", saved.state().header().getLifecycle());
            host.run(saved);
        }
        assertEquals(1L, host.load().state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void awaitingCanceledReceiveReturnsFailure(String format) throws Exception {
        var host = worker("""
                signal Go { n: Int }
                let r = receive<Go>();
                let first = await (r or timer(1s));
                r.cancel();
                await r;
                """, format);
        host.run(null);
        time.set(2001);
        host.fireTimers();
        var result = host.run(host.load()).state();
        assertEquals("FAILED", result.header().getLifecycle());
        assertEquals("ActionCanceled", assertInstanceOf(ReLangFailure.class, result.terminalResult()).getMessage());
    }

    @Test
    void timerCancellationSettlesAnEarlierNestedReceiveGroup() throws Exception {
        var host = worker("""
                signal Go { n: Int }
                let group = receive<Go>() and receive<Go>();
                let first = await (group or timer(1s));
                group.cancel();
                await group;
                """, "protobuf");
        host.run(null);
        time.set(2001);
        host.fireTimers();
        var result = host.run(host.load()).state();
        assertEquals("AndFailed", assertInstanceOf(ReLangFailure.class, result.terminalResult()).getMessage());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void restoresMixedListWithInferredElementType(String format) throws Exception {
        var host = worker("""
                let xs = [1, await request("echo", "s", 1, 10s)];
                await timer(0ms);
                xs;
                """, format);
        host.run(null);
        echo(host);
        assertEquals(new ReLangList(List.of(1L, "s")), host.run(host.load()).state().terminalResult());
    }

    private static final class Crash extends RuntimeException {}

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void commitsTheWholeAwakenedContinuationOnce(String format) throws Exception {
        var host = worker("""
                let a = request("echo", 7, 1, 10s);
                let b = request("echo", 5, 1, 10s);
                let seen = b.isResolved();
                let first = await a;
                let c = request("echo", first, 1, 1s);
                (seen & (await b) & (await c))
                """, format);
        var first = host.run(null);
        assertEquals(1, first.revision().version());
        var ids = List.copyOf(first.state().getAwaitableTable().getAll().keySet());
        assertEquals(2, ids.size());
        assertThrows(IOException.class, () -> host.dispatch(ids.getFirst(), req -> { throw new IOException("lost"); }));
        var attempt = host.load().state().getAwaitableTable().get(ids.getFirst()).operation().attempts().getFirst().id();
        var saved = Files.readAllBytes(dir.resolve("state"));
        fault = event -> { if (event == BEFORE_RESOLUTION) throw new Crash(); };
        assertThrows(Crash.class, () -> host.confirm(ids.getFirst(), attempt, 7L, "receipt"));
        assertArrayEquals(saved, Files.readAllBytes(dir.resolve("state")));
        fault = event -> { if (event == AFTER_RESOLUTION) throw new Crash(); };
        assertThrows(Crash.class, () -> host.confirm(ids.getFirst(), attempt, 7L, "receipt"));
        fault = ignored -> {};
        var committed = host.load();
        assertEquals(3, committed.revision().version());
        assertEquals(ids.getLast(), committed.state().getAwaitedHandleId());
        var commands = List.copyOf(committed.state().getAwaitableTable().getAll().values());
        assertEquals(3, commands.size());
        assertEquals(1, commands.getFirst().observations());
        assertEquals(7L, commands.getLast().operation().argument());
        assertEquals(committed.revision(), host.confirm(ids.getFirst(), attempt, 7L, "receipt").revision());
        assertThrows(IllegalStateException.class, () -> host.confirm(ids.getFirst(), attempt, 8L, "receipt"));
        assertEquals(committed.revision(), host.load().revision());
        host.dispatch(ids.getLast(), DurableWorker.Request::argument);
        var done = host.dispatch(commands.getLast().getId(), DurableWorker.Request::argument);
        assertEquals(ReLangProduct.fold(List.of(false, 5L, 7L)), done.state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void retainsReceiptWithoutSpeculativeWorkOnGuestError(String format) throws Exception {
        var code = """
                let h = request("pay", 7, 2, 10s);
                let n: Int = await h catch return;
                request("speculative", n, 1, 10s);
                var probe = request("probe", 1, 1, 1s).value(); probe = "bad"; let bad: Int = probe!; bad;
                """;
        var host = worker(code, format);
        var waiting = host.run(null);
        var id = waiting.state().getAwaitedHandleId();
        var error = assertThrows(PolyglotException.class, () -> host.dispatch(id, DurableWorker.Request::argument));
        assertTrue(error.getMessage().contains("RL3001"), error::getMessage);
        var restarted = worker(code, format);
        var saved = restarted.load();
        assertEquals(waiting.revision().version() + 2, saved.revision().version());
        assertEquals(waiting.state().toProto().getFramesList(), saved.state().toProto().getFramesList());
        assertEquals(id, saved.state().getAwaitedHandleId());
        var table = saved.state().getAwaitableTable();
        assertFalse(table.blocked());
        assertEquals(1, table.getAll().size());
        assertEquals(7L, table.get(id).getResult());
        var attempt = table.get(id).operation().attempts().getLast();
        assertEquals(Operation.Outcome.CONFIRMED, attempt.outcome());
        assertEquals("provider response", attempt.evidence());
        restarted.acknowledge(id, req -> fail("resent"));
        var replay = assertThrows(PolyglotException.class, () -> restarted.run(saved));
        assertEquals(error.getMessage(), replay.getMessage());
        assertEquals(saved.revision(), restarted.load().revision());
    }

    @ParameterizedTest
    @CsvSource({"json,true", "protobuf,true", "json,false", "protobuf,false"})
    void retainsInvalidationOnGuestError(String format, boolean expiresBeforeSend) throws Exception {
        var code = """
                let h = request("pay", 7, 1, 10s);
                let r: Int | Failure = await h;
                request("speculative", 8, 1, 10s);
                var probe = request("probe", 1, 1, 1s).value(); probe = "bad"; let bad: Int = probe!; bad;
                """;
        var host = worker(code, format);
        var waiting = host.run(null);
        var id = waiting.state().getAwaitedHandleId();
        PolyglotException error;
        if (expiresBeforeSend) {
            fault = boundary -> { if (boundary == BEFORE_DISPATCH) time.set(11000); };
            error = assertThrows(PolyglotException.class, () -> host.dispatch(id, req -> fail("sent")));
        } else {
            assertThrows(IOException.class, () -> host.dispatch(id, req -> { throw new IOException("lost"); }));
            var attempt = host.load().state().getAwaitableTable().get(id).operation().attempts().getLast();
            var proof = new DurableWorker.Invalidation(attempt.id(), "provider fence", true, true);
            error = assertThrows(PolyglotException.class, () -> host.invalidate(id, proof));
        }
        assertTrue(error.getMessage().contains("RL3001"), error::getMessage);
        var restarted = worker(code, format);
        var saved = restarted.load();
        assertEquals(waiting.revision().version() + 2, saved.revision().version());
        assertEquals(waiting.state().toProto().getFramesList(), saved.state().toProto().getFramesList());
        assertEquals(id, saved.state().getAwaitedHandleId());
        var table = saved.state().getAwaitableTable();
        assertFalse(table.blocked());
        assertEquals(1, table.getAll().size());
        var handle = table.get(id);
        assertFalse(handle.isPending());
        var failure = assertInstanceOf(ReLangFailure.class, handle.getResult());
        assertEquals(expiresBeforeSend ? "ActionTimedOut" : "ActionFailed", failure.getMessage());
        var attempt = handle.operation().attempts().getLast();
        assertEquals(Operation.Outcome.INVALIDATED, attempt.outcome());
        assertEquals(expiresBeforeSend ? "Expired before provider invocation" : "provider fence", attempt.evidence());
        var replay = assertThrows(PolyglotException.class, () -> restarted.run(saved));
        assertEquals(error.getMessage(), replay.getMessage());
        assertEquals(saved.revision(), restarted.load().revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void deliversSurvivingWorkWithoutReopeningTheOwner(String format) throws Exception {
        var host = worker("request(\"x\", 1, 2, 1s); request(\"echo\", 7, 1, 1s); 42", format);
        var closed = host.run(null);
        assertEquals(42L, closed.state().terminalResult());
        var ids = List.copyOf(closed.state().getAwaitableTable().getAll().keySet());
        var lost = ids.getFirst();
        assertThrows(IOException.class, () -> host.dispatch(lost, req -> { throw new IOException("lost"); }));
        assertThrows(IllegalStateException.class, () -> host.dispatch(lost, req -> fail("resent")));
        var id = ids.getLast();
        var result = host.dispatch(id, DurableWorker.Request::argument);
        assertEquals(42L, result.state().terminalResult());
        var table = host.load().state().getAwaitableTable();
        assertTrue(table.get(lost).operation().uncertain());
        assertEquals(7L, table.get(id).getResult());
        assertThrows(IllegalStateException.class, () -> host.dispatch(id, req -> fail("resent")));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void timesOutSurvivingRequestsWithoutFiringReleasedTimers(String format) throws Exception {
        var host = worker("""
                timer(1s);
                request("echo", 7, 1, 1s);
                request("echo", 8, 1, 1s);
                42
                """, format);
        var closed = host.run(null);
        var ids = List.copyOf(closed.state().getAwaitableTable().getAll().keySet());
        time.set(2000);
        assertEquals(closed.revision(), host.fireTimer(ids.getFirst()).revision());
        var first = host.fireTimers();
        assertEquals(closed.revision().version() + 1, first.revision().version());
        var table = first.state().getAwaitableTable();
        assertTrue(table.get(ids.getFirst()).isPending());
        assertTrue(table.get(ids.getFirst()).cancellationRequested());
        assertTrue(table.get(ids.getLast()).isPending());
        assertEquals("ActionTimedOut", assertInstanceOf(ReLangFailure.class, table.get(ids.get(1)).getResult()).getMessage());
        var second = host.fireTimer(ids.getLast());
        assertEquals(first.revision().version() + 1, second.revision().version());
        assertEquals(second.revision(), host.fireTimers().revision());
        assertEquals(42L, host.load().state().terminalResult());
        assertTrue(host.load().state().getAwaitableTable().get(ids.getLast()).isFailed());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void checksDeadlineImmediatelyBeforeSendAndRetiresTheUnsentAttempt(String format) throws Exception {
        var host = worker(REQUEST, format);
        var id = host.run(null).state().getAwaitedHandleId();
        time.set(10_999);
        fault = event -> { if (event == BEFORE_DISPATCH) time.set(11_000); };
        var done = host.dispatch(id, req -> fail("sent after deadline"));
        assertTrue(done.state().closed());
        var operation = host.load().state().getAwaitableTable().get(id).operation();
        assertFalse(operation.uncertain());
        assertEquals(Operation.Outcome.INVALIDATED, operation.attempts().getLast().outcome());
        assertEquals("ActionTimedOut", assertInstanceOf(ReLangFailure.class, done.state().terminalResult()).getMessage());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void invalidatingAnExpiredRequestLeavesOtherFiringsQueued(String format) throws Exception {
        var host = worker("""
                let timerHandle = timer(1s);
                let result = request("pay", 7, 1, 1s);
                await timerHandle
                """, format);
        var waiting = host.run(null);
        var timerId = waiting.state().getAwaitedHandleId();
        var requestId = List.copyOf(waiting.state().getAwaitableTable().getAll().keySet()).getLast();
        assertThrows(IOException.class, () -> host.dispatch(requestId, req -> { throw new IOException("lost"); }));
        var uncertain = host.load();
        var attempt = uncertain.state().getAwaitableTable().get(requestId).operation().attempts().getFirst();
        time.set(2000);
        var expired = host.invalidate(requestId, new DurableWorker.Invalidation(attempt.id(), "fenced", true, true));
        assertEquals(uncertain.revision().version() + 1, expired.revision().version());
        assertEquals(timerId, expired.state().getAwaitedHandleId());
        var table = expired.state().getAwaitableTable();
        assertTrue(table.get(timerId).isPending());
        assertEquals("ActionTimedOut", assertInstanceOf(ReLangFailure.class, table.get(requestId).getResult()).getMessage());
        assertEquals(new ReLangTimestamp(2000), host.fireTimer(timerId).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void resumesAndRegistersTheNextReceiveBeforeMatchingTheSecondSignal(String format) throws Exception {
        var code = """
                signal Go { n: Int }
                let first = await receive<Go>() catch return;
                let next = receive<Go>();
                let observed = next.isResolved();
                let second = await next catch return;
                (first.n & observed & second.n)
                """;
        var host = worker(code, format);
        var waiting = host.run(null);
        var firstId = waiting.state().getAwaitedHandleId();
        host.signal("A", "Go", new ReLangRecord("Go", Map.of("n", 7L)));
        var queued = host.signal("B", "Go", new ReLangRecord("Go", Map.of("n", 5L)));
        var resumed = host.run(queued);
        assertEquals(queued.revision().version() + 1, resumed.revision().version());
        var secondId = resumed.state().getAwaitedHandleId();
        assertNotEquals(firstId, secondId);
        var table = resumed.state().getAwaitableTable();
        assertTrue(table.get(secondId).isPending());
        assertEquals(firstId, table.signals().getFirst().consumedBy());
        assertTrue(table.signals().getLast().consumedBy().isEmpty());
        var restarted = worker(code, format);
        var terminal = restarted.run(restarted.load());
        assertEquals(resumed.revision().version() + 1, terminal.revision().version());
        assertEquals(secondId, terminal.state().getAwaitableTable().signals().getLast().consumedBy());
        assertEquals(ReLangProduct.fold(List.of(7L, false, 5L)), terminal.state().terminalResult());
    }

    @Test
    void checksForCancellationImmediatelyBeforeSend() throws Exception {
        var host = worker(REQUEST, "protobuf");
        var id = host.run(null).state().getAwaitedHandleId();
        fault = event -> {
            if (event == BEFORE_DISPATCH) assertDoesNotThrow(() -> host.cancel());
        };
        assertThrows(SnapshotException.class, () -> host.dispatch(id, req -> fail("sent after cancellation")));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void policyChangeBeforeInvocationLeavesNoUnknownEffect(String format) throws Exception {
        var host = worker(SINGLE_ATTEMPT, format);
        var waiting = host.run(null);
        var execution = waiting.revision().executionId();
        var id = waiting.state().getAwaitedHandleId();
        fault = event -> {
            if (event == BEFORE_DISPATCH) assertDoesNotThrow(() ->
                    host.suspend(execution, DurableWorker.HostBlocker.InvalidPolicy));
        };
        assertThrows(SnapshotException.class, () -> host.dispatch(id, req -> fail("sent under invalid policy")));
        fault = ignored -> {};
        var restarted = worker(SINGLE_ATTEMPT, format);
        var blocked = restarted.describe(execution);
        assertFalse(blocked.blockers().contains("OutcomeUnknown"));
        assertTrue(blocked.blockers().contains("InvalidPolicy"));
        assertTrue(blocked.outstanding().getFirst().attempts().isEmpty());
        restarted.revalidatePolicy(execution);
        assertEquals(42L, restarted.dispatch(id, DurableWorker.Request::argument).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void policyRepairDuringInvalidationRetiresOnlyUnsentAttempt(String format) throws Exception {
        var host = worker(SINGLE_ATTEMPT, format);
        var waiting = host.run(null);
        var execution = waiting.revision().executionId();
        var id = waiting.state().getAwaitedHandleId();
        var repaired = new AtomicBoolean();
        fault = event -> {
            if (event == BEFORE_DISPATCH) assertDoesNotThrow(() ->
                    host.suspend(execution, DurableWorker.HostBlocker.InvalidPolicy));
            if (event == BEFORE_RESOLUTION && !repaired.getAndSet(true)) {
                assertDoesNotThrow(() -> host.revalidatePolicy(execution));
            }
        };
        assertThrows(SnapshotException.class, () -> host.dispatch(id, req -> fail("sent under invalid policy")));
        assertTrue(repaired.get());
        assertEquals(List.of("Wait"), host.describe(execution).blockers());
        fault = ignored -> {};
        assertEquals(42L, host.dispatch(id, DurableWorker.Request::argument).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void unrelatedSignalBeforeSendCannotExhaustTheOnlyAttempt(String format) throws Exception {
        var code = "signal Go { n: Int }\n" + SINGLE_ATTEMPT;
        var host = worker(code, format);
        var id = host.run(null).state().getAwaitedHandleId();
        fault = event -> {
            if (event == BEFORE_DISPATCH) assertDoesNotThrow(() ->
                    host.signal("A", "Go", new ReLangRecord("Go", Map.of("n", 1L))));
        };
        assertThrows(SnapshotException.class, () -> host.dispatch(id, req -> fail("stale send")));
        fault = ignored -> {};
        var restarted = worker(code, format);
        assertFalse(restarted.load().state().closed());
        assertTrue(restarted.load().state().getAwaitableTable().get(id).operation().attempts().isEmpty(),
                "Losing the command-key fence must retire the unsent attempt");
        var completed = restarted.dispatch(id, req -> {
            assertEquals(id, req.operationId());
            return req.argument();
        });
        assertEquals(42L, completed.state().terminalResult());
        assertEquals(1, completed.state().getAwaitableTable().signals().size());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void hostSuspensionAllowsCommittedSendButDefersContinuation(String format) throws Exception {
        var host = worker(SINGLE_ATTEMPT, format);
        var waiting = host.run(null);
        var execution = waiting.revision().executionId();
        host.suspend(execution, DurableWorker.HostBlocker.InvalidPolicy);
        var blocked = host.dispatch(waiting.state().getAwaitedHandleId(), DurableWorker.Request::argument);
        assertFalse(blocked.state().closed());
        assertEquals(List.of("InvalidPolicy"), host.describe(execution).blockers());
        assertEquals(blocked.revision(), host.resume(execution).revision());
        host.revalidatePolicy(execution);
        assertEquals(42L, host.resume(execution).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void withdrawingTheLastUnsentIntentRechecksACommittedTimer(String format) throws Exception {
        var host = worker("request(\"pay\", 42, 1, 10s); await timer(1s); 7", format);
        var waiting = host.run(null);
        var id = waiting.state().getAwaitableTable().getAll().keySet().iterator().next();
        fault = event -> {
            if (event == BEFORE_DISPATCH) {
                time.set(2000);
                assertDoesNotThrow(() -> host.fireTimer(waiting.state().getAwaitedHandleId()));
            }
        };
        assertThrows(SnapshotException.class, () -> host.dispatch(id, req -> fail("stale send")));
        assertEquals(7L, host.load().state().terminalResult());
        fault = ignored -> {};
        assertEquals(7L, host.dispatch(id, DurableWorker.Request::argument).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void staleSenderPreservesCompetingVerdict(String format) throws Exception {
        var host = worker(REQUEST, format);
        var id = host.run(null).state().getAwaitedHandleId();
        fault = event -> {
            if (event == BEFORE_DISPATCH) assertDoesNotThrow(() -> {
                var operation = host.load().state().getAwaitableTable().get(id).operation();
                host.confirm(id, operation.attempts().getLast().id(), 42L, "reconciled");
            });
        };
        assertThrows(SnapshotException.class, () -> host.dispatch(id, req -> fail("sent after receipt")));
        assertEquals(42L, host.load().state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void cancellationDuringFinalClockReadFencesProviderSend(String format) throws Exception {
        var canceler = worker(REQUEST, format);
        var waiting = canceler.run(null);
        var execution = waiting.revision().executionId();
        var armed = new AtomicBoolean();
        var sender = new DurableWorker(new CheckpointStore(dir.resolve("state"), format),
                Source.create("relang", REQUEST), "provider-v1", () -> {
                    if (armed.getAndSet(false)) assertDoesNotThrow(() -> canceler.cancel(execution));
                    return time.get();
                }, event -> {
                    if (event == BEFORE_DISPATCH) armed.set(true);
                });
        assertThrows(SnapshotException.class, () -> sender.dispatch(waiting.state().getAwaitedHandleId(),
                req -> fail("sent after cancellation during the deadline check")));
        assertEquals("Canceled", canceler.describe(execution).state());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void commitsCreationAndAliasesAndFencesConcurrentWriters(String format) throws Exception {
        var code = """
                fn helper(n: Int): Int {
                    let h = request("echo", 17, 1, 10s);
                    let alias = h;
                    return n + (await h) + (await alias);
                }
                helper(2) + (await request("echo", 6, 1, 10s));
                """;
        var first = worker(code, format).run(null);
        var host = worker(code, format);
        var stale = host.load();
        var id = first.state().getAwaitedHandleId();
        assertNotNull(id);
        var locals = stale.state().framesInnermostFirst().stream().map(FrameState::getLocals)
                .filter(map -> map.containsKey("alias")).findFirst().orElseThrow();
        assertSame(locals.get("h"), locals.get("alias"));
        assertEquals(first.revision(), host.run(host.load()).revision());
        host.dispatch(id, DurableWorker.Request::argument);
        assertEquals(2, host.load().state().getAwaitableTable().get(id).observations());
        assertThrows(SnapshotException.class, () -> host.run(stale));
        assertThrows(SnapshotException.class, () -> host.run(null));
        stale.state().advanceRevision(false);
        var store = new CheckpointStore(dir.resolve("state"), format);
        assertThrows(SnapshotException.class, () -> store.commit(stale.revision(), stale.state()));
        var second = host.run(host.load());
        assertEquals(2, second.state().getAwaitableTable().getAll().size());
        echo(host);
        assertEquals(42L, host.run(host.load()).state().terminalResult());
        assertEquals(42L, worker(code, format).load().state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void correctsAnUnverifiedLocalReplyUnderItsOriginalIdentity(String format) throws Exception {
        // The host protocol still accepts local completions. A storage fixture supplies
        // that operation kind independently of the source language's request binding.
        var code = "let n = await request(\"echo\", 17, 1, 10s); 25 + n;";
        var original = ManagedTransition.apply(Source.create("relang", code), "provider-v1", null,
                new Envelope("job", "start", 1000, new Start("job", List.of(), List.of(), false)));
        var snapshot = ((Applied<ResumableStateProto>) original).state();
        var id = snapshot.getAwaitedHandleId();
        var fixture = snapshot.toBuilder().clearChecksum();
        fixture.putAwaitables(id, snapshot.getAwaitablesOrThrow(id).toBuilder()
                .setOperation(SnapshotCodec.proto(Operation.local())).build());
        fixture.setChecksum(SnapshotCodec.checksum(fixture.build()));
        var store = new CheckpointStore(dir.resolve("state"), format);
        store.commit(null, ResumableState.fromProto(fixture.build()));
        var host = worker(code, format);
        var first = host.load();
        var execution = first.revision().executionId();
        var bad = new Completion(id, StateValueCodec.toProto(false));
        var input = new Envelope(execution, "reply", 1200, bad);
        assertThrows(PolyglotException.class, () -> host.deliver("source", 1100, input));
        var journal = dir.resolve("state.inbox");
        var parked = Files.readAllBytes(journal);
        assertThrows(PolyglotException.class, () -> host.correctNext("reply", new Completion(id, StateValueCodec.toProto(true))));
        assertArrayEquals(parked, Files.readAllBytes(journal));
        var correction = new Completion(id, StateValueCodec.toProto(17L));
        host.suspend(execution, DurableWorker.HostBlocker.InvalidPolicy);
        assertThrows(IllegalStateException.class, () -> host.correctNext("reply", correction));
        host.revalidatePolicy(execution);
        host.correctNext("reply", correction);
        assertEquals(1200, host.load().state().header().getCapturedAt());
        assertEquals(42L, host.load().state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void rejectsForeignReferencesWithoutReplacingCommittedState(String format) throws Exception {
        var host = worker(REQUEST, format);
        var initial = host.run(null);
        var id = initial.state().getAwaitedHandleId();
        assertThrows(IOException.class, () -> host.dispatch(id, req -> { throw new IOException("lost"); }));
        var bytes = Files.readAllBytes(dir.resolve("state"));
        var intent = host.load();
        var attempt = intent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var foreign = new AwaitableTable().timer(new ReLangDuration(10));
        var nested = new ReLangList(List.of(new ReLangRecord("Payload", Map.of("reference", foreign))));
        assertThrows(IllegalArgumentException.class, () -> host.confirm(id, attempt, nested, "receipt"));
        assertArrayEquals(bytes, Files.readAllBytes(dir.resolve("state")));
        assertEquals(intent.revision(), host.load().revision());
        host.confirm(id, attempt, 42L, "receipt");
        assertEquals(42L, host.run(host.load()).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void refusesMismatchedImportedBuildBeforeSendingAndRestoresExactlyOnce(String format) throws Exception {
        var root = "import charge from billing\nfn main(): Int = charge()";
        var billing = "fn charge(): Int { return await request(\"pay\", 42, 1, 10s); }";
        var source = ModuleLaunch.prepare(new ModuleBundle("orders", Map.of(
                "orders", root, "billing", billing)), "orders.main", "[]");
        var changed = ModuleLaunch.prepare(new ModuleBundle("orders", Map.of(
                "orders", root, "billing", billing.replace("42", "41"))), "orders.main", "[]");
        var path = dir.resolve("state");
        var store = new CheckpointStore(path, format);
        var signature = "pay(Int):Int";
        var initial = new DurableWorker(store, source, signature, time::get, ignored -> {}).run(null);
        var id = initial.state().getAwaitedHandleId();
        var bytes = Files.readAllBytes(path);
        var calls = new AtomicInteger();
        DurableWorker.Provider provider = request -> {
            calls.incrementAndGet();
            return request.argument();
        };
        for (var mismatch : List.of(
                new DurableWorker(store, changed, signature, time::get, ignored -> {}),
                new DurableWorker(store, source, "pay(Float):Int", time::get, ignored -> {}))) {
            var error = assertThrows(RuntimeException.class, () -> mismatch.dispatch(id, provider));
            assertTrue(error.getMessage().contains("IncompatibleCode"), error::getMessage);
            assertArrayEquals(bytes, Files.readAllBytes(path));
            assertEquals(0, calls.get());
        }
        var original = new DurableWorker(store, source, signature, time::get, ignored -> {});
        original.dispatch(id, provider);
        var done = original.run(original.load());
        assertEquals(42L, done.state().terminalResult());
        var terminal = Files.readAllBytes(path);
        var restored = new DurableWorker(store, source, signature, time::get, ignored -> {});
        assertEquals(done.revision(), restored.run(restored.load()).revision());
        assertThrows(IllegalStateException.class, () -> restored.dispatch(id, provider));
        assertEquals(1, calls.get());
        assertArrayEquals(terminal, Files.readAllBytes(path));
    }

    @Test
    void refusesFractionalOrOverflowingJsonFormatBeforeDispatch() throws Exception {
        var worker = worker(REQUEST, "json");
        var id = worker.run(null).state().getAwaitedHandleId();
        var path = dir.resolve("state");
        var root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        for (Number version : List.<Number>of(3.5, 4294967299L)) {
            root.getAsJsonObject("header").addProperty("snapshotVersion", version);
            var invalid = root.toString();
            Files.writeString(path, invalid);
            var error = assertThrows(SnapshotException.class, () -> worker.dispatch(id, request -> fail("Sent before verification")));
            assertTrue(error.getMessage().contains("Unsupported snapshot version"));
            assertEquals(invalid, Files.readString(path));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void rejectsLegacyFutureWrongBindingsAndDamagedStateBeforeDispatch(String format) throws Exception {
        var source = "let saved: !(Int?) = none; " + REQUEST + " saved!;";
        var host = worker(source, format);
        var initial = host.run(null);
        assertSame(ReLangNone.SINGLETON, initial.state().peekFrame().getLocals().get("saved"));
        var path = dir.resolve("state");
        var bytes = Files.readAllBytes(path);
        var calls = new AtomicInteger();
        var other = new DurableWorker(new CheckpointStore(path, format), Source.create("relang", source));
        var id = initial.state().getAwaitedHandleId();
        assertThrows(SnapshotException.class, () -> other.dispatch(id, req -> calls.incrementAndGet()));
        assertThrows(StateCodeMismatchException.class, () -> worker(source + " ", format).load());
        assertArrayEquals(bytes, Files.readAllBytes(path));
        var state = initial.state();
        var header = state.header();
        for (var incompatible : List.of(header.toBuilder().setSnapshotVersion(header.getSnapshotVersion() - 1).build(),
                header.toBuilder().setSnapshotVersion(header.getSnapshotVersion() + 1).build(),
                header.toBuilder().setCodeVersion("other").build(),
                header.toBuilder().setFrameLayout("other").build(),
                header.toBuilder().setBackend("ast").build(),
                header.toBuilder().setBackend("ast").setFrameLayout("statement-path-v1").build())) {
            var changed = state.toProto().toBuilder().setHeader(incompatible).clearChecksum();
            boolean future = incompatible.getSnapshotVersion() > header.getSnapshotVersion();
            if (future) {
                var handle = changed.getAwaitablesOrThrow(id).toBuilder().setStatus("PAUSED").build();
                changed.putAwaitables(id, handle);
            }
            changed.setChecksum(SnapshotCodec.checksum(changed.build()));
            if (format.equals("protobuf")) Files.write(path, SnapshotCodec.canonical(changed.build()));
            else {
                var root = JsonParser.parseString(state.toJson()).getAsJsonObject();
                root.add("header", SnapshotCodec.header(incompatible));
                if (future) root.getAsJsonObject("awaitables").getAsJsonObject(id).addProperty("status", "PAUSED");
                root.addProperty("checksum", java.util.HexFormat.of().formatHex(changed.getChecksum().toByteArray()));
                Files.writeString(path, root.toString());
            }
            var invalid = Files.readAllBytes(path);
            var error = assertThrows(SnapshotException.class, () -> host.dispatch(id, req -> calls.incrementAndGet()));
            if (!header.getCodeVersion().equals(incompatible.getCodeVersion())) {
                assertTrue(error.getMessage().contains("IncompatibleCode"), error::getMessage);
            } else if (header.getSnapshotVersion() != incompatible.getSnapshotVersion()) {
                assertTrue(error.getMessage().contains("Unsupported snapshot version"), error::getMessage);
            }
            assertArrayEquals(invalid, Files.readAllBytes(path));
        }
        if (format.equals("json")) Files.writeString(path, "{\"frames\":[]}");
        else Files.write(path, ResumableStateProto.getDefaultInstance().toByteArray());
        assertThrows(SnapshotException.class, host::load);
        Files.write(path, java.util.Arrays.copyOf(bytes, bytes.length / 2));
        assertThrows(IOException.class, host::load);
        assertEquals(0, calls.get());
        Files.write(path, bytes);
        assertEquals(initial.revision(), host.load().revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void raceCreatedAfterRecoveryUsesResolutionOrderEvenWhenClocksTie(String format) throws Exception {
        var host = worker("""
                let a = request("echo", 7, 1, 10s);
                let b = request("echo", 42, 1, 10s);
                await timer(0ms);
                await a or b;
                """, format);
        var handles = host.run(null).state().getAwaitableTable().getAll().keySet().stream().limit(2).toList();
        host.dispatch(handles.getLast(), DurableWorker.Request::argument);
        host.dispatch(handles.getFirst(), DurableWorker.Request::argument);
        var result = host.run(host.load()).state();
        assertEquals(42L, result.terminalResult());
        var table = host.load().state().getAwaitableTable();
        var race = table.getAll().values().stream().filter(h -> h.operation().kind() == Operation.Kind.OR)
                .findFirst().orElseThrow();
        assertEquals(handles.getLast(), race.operation().winner());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void observesGroupedTimerJoinAfterRestart(String format) throws Exception {
        var code = """
                fn pair() = timer(1ms) and timer(2ms)
                let group = pair() and timer(3ms);
                let result = await group;
                [result, group.value()]
                """;
        worker(code, format).run(null);
        var host = worker(code, format);
        time.set(1003);
        for (int i = 1; i < 3; i++) {
            var state = host.fireTimers().state();
            assertFalse(state.closed());
            assertEquals(i, state.getAwaitableTable().getAll().values().stream()
                    .filter(h -> h.operation().kind() == Operation.Kind.TIMER && h.isResolved()).count());
        }
        var results = assertInstanceOf(ReLangList.class, host.run(host.load()).state().terminalResult());
        var joined = assertInstanceOf(ReLangProduct.class, results.elements().getFirst());
        var stamp = new ReLangTimestamp(1003);
        assertEquals(ReLangProduct.combine(ReLangProduct.combine(stamp, stamp), stamp), joined);
        assertEquals(joined, results.elements().get(1));
    }

    @Test
    void checksTypedSiblingOfFlattenedJoin() throws Exception {
        var source = Source.create("relang", """
                fn pair() = timer(1ms) and timer(2ms)
                let h: *Int = await request("local", 1, 1, 10s);
                await (pair() and h)
                """);
        // A local binding can supply an execution-owned handle. External providers cannot
        // transmit handle references. Inject the answer directly and restore through the codec.
        var store = new CheckpointStore(dir.resolve("state"), "protobuf");
        var host = new DurableWorker(store, source, ResumableState.DEFAULT_BINDINGS, time::get, ignored -> {});
        var initial = host.run(null).state();
        var table = initial.getAwaitableTable();
        table.beginManaged(table.executionId(), 1000);
        table.get(initial.getAwaitedHandleId()).resolve(table.timer(new ReLangDuration(3)));
        var state = ResumableState.fromProtoBytes(initial.toProtoBytes());
        try (var context = Context.newBuilder("relang").allowAllAccess(true).build()) {
            state.getAwaitableTable().beginManaged(table.executionId(), 1000);
            context.getPolyglotBindings().putMember("resumeState", new SuspendedResult(state));
            var waiting = ((SuspendedResult) context.eval(source).asHostObject()).state();
            var restored = ResumableState.fromProtoBytes(waiting.toProtoBytes());
            var timers = restored.getAwaitableTable();
            timers.beginManaged(table.executionId(), 1003);
            for (int i = 0; i < 3; i++) assertTrue(timers.fireDue());
            context.getPolyglotBindings().putMember("resumeState", new SuspendedResult(restored));
            var error = assertThrows(PolyglotException.class, () -> context.eval(source));
            assertTrue(error.getMessage().contains("RL3001"), error::getMessage);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void equalTimeTimersFollowTheDeliveredFiringAcrossRestart(String format) throws Exception {
        var code = "let b = timer(1s); let a = timer(1s); await (a or b);";
        for (int index : List.of(1, 0)) {
            var store = new CheckpointStore(dir.resolve("timer-" + index), format);
            var source = Source.create("relang", code);
            var host = new DurableWorker(store, source, "provider-v1", () -> 1000, ignored -> {});
            var waiting = host.run(null);
            var id = waiting.state().getAwaitedHandleId();
            var children = waiting.state().getAwaitableTable().get(id).operation().children();
            var trace = new ArrayList<String>();
            var resumed = new DurableWorker(store, source, "provider-v1", () -> 3000, ignored -> {}).withTrace(trace::add);
            var first = resumed.fireTimer(children.get(index));
            assertEquals(waiting.revision().version() + 1, first.revision().version());
            assertEquals(new ReLangTimestamp(3000), first.state().terminalResult());
            var commands = JsonParser.parseString(trace.getFirst()).getAsJsonObject().getAsJsonArray("commands");
            assertEquals(1, commands.size());
            var release = commands.get(0).getAsJsonObject();
            assertEquals("Release", release.get("kind").getAsString());
            assertEquals(children.get(1 - index), release.get("operationId").getAsString());
            var restarted = new DurableWorker(store, source, "provider-v1", () -> 3000, ignored -> {});
            assertEquals(first.revision(), restarted.fireTimer(children.get(1 - index)).revision());
            var table = restarted.load().state().getAwaitableTable();
            assertEquals(children.get(index), table.get(id).operation().winner());
            var released = table.get(children.get(1 - index));
            assertTrue(released.cancellationRequested());
            assertTrue(released.isPending());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void oneSharedFiringDecidesBothBranchesInSourceOrder(String format) throws Exception {
        var host = worker("""
                let t = timer(1s);
                let b = t and request("echo", 2, 1, 10s);
                let a = t and request("echo", 1, 1, 10s);
                await (a or b)
                """, format);
        var waiting = host.run(null).state();
        var id = waiting.getAwaitedHandleId();
        for (var handle : waiting.getAwaitableTable().getAll().values()) {
            if (handle.operation().kind() == Operation.Kind.REQUEST) host.dispatch(handle.getId(), DurableWorker.Request::argument);
        }
        time.set(2000);
        var result = host.fireTimers().state();
        assertEquals(new ReLangProduct(new Object[]{new ReLangTimestamp(2000), 1L}), result.terminalResult());
        var table = host.load().state().getAwaitableTable();
        var race = table.get(id).operation();
        assertEquals(race.children().getFirst(), race.winner());
        assertEquals(table.get(race.children().getFirst()).resolutionOrder(),
                table.get(race.children().getLast()).resolutionOrder());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void preservesPendingObservationAndCommittedRaceWinner(String format) throws Exception {
        var code = """
                let t = timer(1s);
                let alias = t;
                let id = alias.id;
                let other = timer(2s);
                let race = t or other;
                let observed = t.isResolved();
                let winner = await race;
                (observed & t.isResolved() & id & alias.id & (t & other) & winner);
                """;
        var host = worker(code, format);
        fault = event -> { if (event == AFTER_CREATION) throw new Crash(); };
        assertThrows(Crash.class, () -> host.run(null));
        fault = ignored -> {};
        var read = host.load();
        assertEquals("WAITING", read.state().header().getLifecycle());
        assertEquals(1, read.revision().version());
        time.set(2010);
        host.fireTimers();
        host.run(host.load());
        time.set(4000);
        host.fireTimers();
        var result = (ReLangProduct) host.run(host.load()).state().terminalResult();
        assertEquals(new ReLangTimestamp(2010), result.get(1));
        var prefix = assertInstanceOf(ReLangProduct.class, result.get(0));
        var children = assertInstanceOf(ReLangProduct.class, prefix.get(1));
        var firstId = assertInstanceOf(AwaitableHandle.class, children.get(0)).getId();
        var secondId = assertInstanceOf(AwaitableHandle.class, children.get(1)).getId();
        assertEquals(ReLangProduct.fold(List.of(false, true, firstId, firstId)), prefix.get(0));
        var race = host.load().state().getAwaitableTable().getAll().values().stream()
                .filter(h -> h.operation().kind() == Operation.Kind.OR).findFirst().orElseThrow();
        assertEquals(firstId, race.operation().winner());
        assertEquals(List.of(firstId, secondId), race.operation().children());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void consumesBufferedSignalsExactlyOnceAcrossLeftAndRightCreation(String format) throws Exception {
        var code = "signal Approval { text: String } await timer(0ms); let pair = receive<Approval>() and receive<Approval>(); await pair;";
        var host = worker(code, format);
        host.run(null);
        var a = new ReLangRecord("Approval", Map.of("text", "ok"));
        var b = new ReLangRecord("Approval", Map.of("text", "next"));
        assertThrows(IllegalArgumentException.class, () -> host.signal("A", "Approval", "wrong"));
        var first = host.signal("A", "Approval", a);
        assertEquals(first.revision(), host.signal("A", "Approval", a).revision());
        host.signal("B", "Approval", b);
        fault = event -> { if (event == AFTER_CREATION) throw new Crash(); };
        assertThrows(Crash.class, () -> host.run(host.load()));
        fault = ignored -> {};
        var left = host.load().state().getAwaitableTable().signals();
        assertTrue(left.getFirst().consumedBy().isEmpty());
        assertTrue(left.getLast().consumedBy().isEmpty());
        var registered = host.load();
        assertEquals(4, registered.state().getAwaitableTable().getAll().size());
        var matched = host.run(registered);
        assertEquals(registered.revision().version() + 1, matched.revision().version());
        left = host.load().state().getAwaitableTable().signals();
        assertFalse(left.getFirst().consumedBy().isEmpty());
        assertTrue(left.getLast().consumedBy().isEmpty());
        var done = host.run(host.load());
        assertEquals(new ReLangProduct(new Object[]{a, b}), done.state().terminalResult());
        assertEquals(done.revision(), host.signal("A", "Approval", a).revision());
        assertThrows(IllegalStateException.class, () -> host.signal("C", "Approval", b));
        var signals = host.load().state().getAwaitableTable().signals();
        assertEquals(left.getFirst(), signals.getFirst());
        assertNotEquals(signals.getFirst().consumedBy(), signals.getLast().consumedBy());
    }

    @ParameterizedTest @CsvSource({"json,true", "protobuf,true", "json,false", "protobuf,false"})
    void callerDecidesAfterRestartWhetherToWithdrawAFailedJoinsSibling(String format, boolean withdraw) throws Exception {
        var code = """
                let a = request("a", 1, 1, 10s)
                let b = request("b", 7, 1, 10s)
                let joined = a and b
                let original = await joined
                await timer(1ms)
                %s
                let result = await b
                (original & result)
                """.formatted(withdraw ? "joined.cancel()" : "");
        var host = worker(code, format);
        var root = host.run(null).state();
        var id = root.getAwaitedHandleId();
        var children = root.getAwaitableTable().get(id).operation().children();
        var cause = ReLangFailure.host(root.header().getExecutionId(), children.getFirst(), 1000, "a", "declined");
        host.dispatch(children.getFirst(), req -> cause);
        var saved = worker(code, format).load().state();
        var joined = saved.getAwaitableTable().get(id);
        var failure = assertInstanceOf(ReLangFailure.class, joined.getResult());
        assertEquals("AndFailed", failure.getMessage());
        assertEquals(cause, failure.member("cause"));
        assertEquals(id, failure.sourceId());
        var b = saved.getAwaitableTable().get(children.getLast());
        assertTrue(b.isPending());
        assertFalse(b.cancellationRequested());
        time.incrementAndGet();
        var restarted = worker(code, format);
        restarted.fireTimers();
        if (withdraw) {
            assertThrows(IllegalStateException.class, () -> restarted.dispatch(b.getId(), req -> fail("withdrawn")));
        } else {
            restarted.dispatch(b.getId(), DurableWorker.Request::argument);
        }
        var done = worker(code, format).load().state();
        var second = done.getAwaitableTable().get(b.getId());
        assertEquals(withdraw ? "requested" : "", second.cancellationReason());
        assertEquals(withdraw ? 0 : 1, second.operation().attempts().size());
        var result = withdraw ? second.canceledFailure(1001) : 7L;
        assertEquals(ReLangProduct.combine(failure, result), done.terminalResult());
        assertEquals(failure, done.getAwaitableTable().get(id).getResult());
    }

    @ParameterizedTest @CsvSource({"json,true", "protobuf,true", "json,false", "protobuf,false"})
    void twoJoinsShareAReceiveAcrossFailureAndCallerCancellation(String format, boolean whole) throws Exception {
        var code = """
                signal Go { n: Int }
                let shared = receive<Go>()
                let extra = receive<Go>()
                let failed = request("a", 1, 1, 1h) and shared and extra
                let live = shared and shared
                await failed
                await timer(1ms)
                %s.cancel()
                await live
                """.formatted(whole ? "failed" : "extra");
        var host = worker(code, format);
        var root = host.run(null).state();
        var join = root.getAwaitableTable().get(root.getAwaitedHandleId());
        var children = join.operation().children();
        var cause = ReLangFailure.host(root.header().getExecutionId(), children.getFirst(), 1000, "a", "declined");
        host.dispatch(children.getFirst(), req -> cause);
        var restored = worker(code, format);
        var waiting = restored.load().state().getAwaitableTable();
        for (var id : children.subList(1, 3)) {
            assertTrue(waiting.get(id).isPending());
            assertFalse(waiting.get(id).cancellationRequested());
        }
        time.incrementAndGet();
        restored.fireTimers();
        var after = worker(code, format).load().state();
        var shared = after.getAwaitableTable().get(children.get(1));
        assertEquals("requested", after.getAwaitableTable().get(children.getLast()).cancellationReason());
        if (whole) {
            assertEquals("requested", shared.cancellationReason());
            var aggregate = assertInstanceOf(ReLangFailure.class, after.terminalResult());
            assertEquals(shared.getResult(), aggregate.member("cause"));
        } else {
            assertTrue(shared.isPending());
            var go = new ReLangRecord("Go", Map.of("n", 42L));
            var done = restored.run(restored.signal("go", "Go", go)).state();
            assertEquals(ReLangProduct.combine(go, go), done.terminalResult());
            assertEquals(shared.getId(), done.getAwaitableTable().signals().getFirst().consumedBy());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void winningRaceLeavesSharedOperandOfPendingJoinEligible(String format) throws Exception {
        var code = """
                let a = timer(1ms)
                let b = request("b", 7, 1, 10s)
                let c = request("c", 5, 1, 10s)
                let race = a or b
                await (b and c)
                """;
        var host = worker(code, format);
        host.run(null);
        time.incrementAndGet();
        var waiting = host.fireTimers().state();
        var children = waiting.getAwaitableTable().get(waiting.getAwaitedHandleId()).operation().children();
        for (var id : children) {
            assertFalse(waiting.getAwaitableTable().get(id).cancellationRequested());
            worker(code, format).dispatch(id, DurableWorker.Request::argument);
        }
        assertEquals(ReLangProduct.combine(7L, 5L), host.load().state().terminalResult());
    }

    @Test
    void preservesAggregateFailureAndPendingSiblingThroughInlinePropagation() throws Exception {
        var code = """
                fn check() {
                    let joined = request("a", 1, 1, 10s) and request("b", 2, 1, 10s);
                    await joined catch return;
                    return 99;
                }
                check();
                """;
        var host = worker(code, "protobuf");
        var snapshot = host.run(null).state();
        var join = snapshot.getAwaitableTable().get(snapshot.getAwaitedHandleId());
        var ids = join.operation().children();
        host.dispatch(ids.getLast(), req -> ReLangFailure.host(snapshot.header().getExecutionId(),
                req.operationId(), time.get(), req.name(), "failed"));
        var restored = host.load().state().getAwaitableTable();
        assertTrue(restored.get(ids.getFirst()).isPending());
        assertEquals("owner", restored.get(ids.getFirst()).cancellationReason());
        var error = (ReLangFailure) restored.get(join.getId()).getResult();
        assertEquals("AndFailed", error.getMessage());
        assertEquals(restored.get(ids.getLast()).getResult(), error.member("cause"));
        assertEquals(join.getId(), ((ReLangRecord) error.member("meta")).getField("sourceId"));
        assertThrows(IllegalStateException.class, () -> host.dispatch(ids.getFirst(), req -> fail("canceled sibling was sent")));
        host.run(host.load());
        assertEquals(error, host.load().state().terminalResult());
        assertEquals("FAILED", host.load().state().header().getLifecycle());
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void firstSuccessOrAllFailures(boolean succeeds) throws Exception {
        var worker = worker("await (request(\"a\", 1, 1, 10s) or request(\"b\", 2, 1, 10s));", "json");
        var state = worker.run(null).state();
        var ids = state.getAwaitableTable().get(state.getAwaitedHandleId()).operation().children();
        var first = ReLangFailure.host(state.header().getExecutionId(), ids.getLast(), time.get(), "b", "first finished");
        worker.dispatch(ids.getLast(), ignored -> first);
        assertFalse(worker.run(worker.load()).state().closed());
        var last = ReLangFailure.host(state.header().getExecutionId(), ids.getFirst(), time.get(), "a", "last finished");
        worker.dispatch(ids.getFirst(), ignored -> succeeds ? 42L : last);
        var result = worker.run(worker.load()).state().terminalResult();
        if (succeeds) assertEquals(42L, result);
        else {
            var failure = assertInstanceOf(ReLangFailure.class, result);
            assertEquals("OrFailed", failure.getMessage());
            assertEquals(new ReLangList(List.of(last, first)), failure.member("causes"));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void repeatsEveryCausePositionWithoutDuplicatingTheOperation(String format) throws Exception {
        var code = """
                let a = request("a", 1, 1, 10s)
                let x = a or a
                let y = x or x
                let selected = wait y
                (selected & await y)
                """;
        var host = worker(code, format);
        var state = host.run(null).state();
        var ids = List.copyOf(state.getAwaitableTable().getAll().keySet());
        var cause = ReLangFailure.host(state.header().getExecutionId(), ids.getFirst(), 1000, "a", "declined");
        host.dispatch(ids.getFirst(), req -> cause);
        var done = worker(code, format).load().state();
        var table = done.getAwaitableTable();
        assertEquals(3, table.getAll().size());
        assertEquals(1, table.get(ids.getFirst()).operation().attempts().size());
        var x = assertInstanceOf(ReLangFailure.class, table.get(ids.get(1)).getResult());
        var y = assertInstanceOf(ReLangFailure.class, table.get(ids.getLast()).getResult());
        assertEquals(new ReLangList(List.of(cause, cause)), x.member("causes"));
        assertEquals(new ReLangList(List.of(x, x)), y.member("causes"));
        assertEquals(ReLangProduct.combine(y, y), done.terminalResult());
    }

    @ParameterizedTest @CsvSource({"json,true", "protobuf,true", "json,false", "protobuf,false"})
    void preservesDirectFailureOrderAcrossReverseDeliveries(String format, boolean flat) throws Exception {
        var code = """
                let a = request("a", 1, 1, 10s)
                let b = request("b", 2, 1, 10s)
                let c = request("c", 3, 1, 10s)
                await %s catch return
                """.formatted(flat ? "a or b or c" : "(a or b) or c");
        var root = worker(code, format).run(null).state();
        var ids = List.copyOf(root.getAwaitableTable().getAll().keySet());
        var failures = ids.subList(0, 3).stream().map(id -> ReLangFailure.host(root.header().getExecutionId(),
                id, time.get(), root.getAwaitableTable().get(id).operation().name(), "declined")).toList();
        for (var failure : failures.reversed()) {
            worker(code, format).dispatch(failure.sourceId(), req -> failure);
        }
        var done = worker(code, format).load().state();
        var aggregate = assertInstanceOf(ReLangFailure.class, done.terminalResult());
        assertEquals("OrFailed", aggregate.getMessage());
        assertEquals(ids.getLast(), aggregate.sourceId());
        if (flat) {
            assertEquals(new ReLangList(List.copyOf(failures)), aggregate.member("causes"));
        } else {
            var inner = assertInstanceOf(ReLangFailure.class, done.getAwaitableTable().get(ids.get(3)).getResult());
            assertEquals(new ReLangList(List.copyOf(failures.subList(0, 2))), inner.member("causes"));
            assertEquals(new ReLangList(List.of(inner, failures.getLast())), aggregate.member("causes"));
        }
    }

    @Test
    void readsIdentityThroughErasedAndReassignedBindings() {
        try (var context = Context.newBuilder("relang").build()) {
            assertTrue(context.eval("relang", """
                    fn id(t: *Timestamp): String = t.id
                    var t = timer(1s)
                    let original = id(t)
                    let same = original == t.id
                    t = timer(2s)
                    same and original != t.id
                    """).asBoolean());
        }
    }

    @Test
    void rejectsOperandInspectionOnErasedOrReassignedBindings() {
        for (var code : List.of(
                "let r: *Timestamp = timer(1s) or timer(2s); r.awaitables();",
                "var r = timer(1s) or timer(2s); r = timer(3s); r.awaitables();")) {
            try (var context = Context.newBuilder("relang").build()) {
                var error = assertThrows(PolyglotException.class, () -> context.eval("relang", code), code);
                assertTrue(error.getMessage().contains("RL2010"), error.getMessage());
            }
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void refusesFailureFromAnotherRequestBeforeAdmittingTheReceipt(String format) throws Exception {
        var host = worker(REQUEST, format);
        var wait = host.run(null);
        var id = wait.state().getAwaitedHandleId();
        var intent = host.beginPoll(wait, id);
        var attempt = intent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var execution = wait.revision().executionId();
        for (var origin : List.of(List.of(execution, "sibling"), List.of("other", id))) {
            var forged = ReLangFailure.create("ActionFailed", origin.getFirst(), origin.getLast(), time.get(),
                    Map.of("actionType", "host", "actionName", "pay",
                            "actionError", new ReLangRecord("HostError", Map.of("reason", "offline"))));
            assertThrows(IllegalArgumentException.class, () -> host.confirm(id, attempt, forged, "receipt"));
            assertEquals(intent.revision(), host.load().revision());
        }
    }

    @Test
    void rejectsInvalidFailureVariants() {
        assertThrows(IllegalArgumentException.class, () -> ReLangFailure.create("OrFailed", "e", null, 2, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> ReLangFailure.create("ValueFailed", "e", null, 2, Map.of("operation", "x")));
        assertThrows(IllegalArgumentException.class, () -> ReLangFailure.create("ActionFailed", "e", "h", 2,
                Map.of("actionType", "http", "actionName", "fetch", "actionError", new ReLangRecord("GrpcError", Map.of()))));
        assertThrows(IllegalArgumentException.class, () -> ReLangFailure.create("FunctionFailed", "e", "h", 2,
                Map.of("childExecutionId", "child", "functionName", "buy")));
        assertThrows(IllegalArgumentException.class, () -> ReLangFailure.create("ActionCanceled", "e", "h", 2,
                Map.of("actionType", "http", "actionName", "fetch", "canceledAt", new ReLangTimestamp(2),
                        "reason", new ReLangRecord("CancellationReason", Map.of("code", "unknown")))));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void roundTripsAllFailureVariantsAsDataIncludingNestedCauses(String format) throws Exception {
        var host = worker(REQUEST, format);
        var wait = host.run(null).state();
        var id = wait.getAwaitedHandleId();
        var execution = "parent";
        var timeout = new ReLangDuration(10);
        var canceled = new ReLangTimestamp(1500);
        var value = ReLangFailure.host("child", "charge", 1200, "pay", "offline");
        var child = ReLangFailure.create("FunctionFailed", "middle", "first", 1300,
                Map.of("functionName", "buy", "childExecutionId", "child", "cause", value));
        var other = ReLangFailure.create("ActionTimedOut", "child", "lookup", 1500,
                Map.of("actionType", "host", "actionName", "read", "timeout", timeout));
        var failures = new ReLangList(List.of(
                value, child, other,
                ReLangFailure.create("FunctionFailed", execution, "spawn", 1400,
                        Map.of("functionName", "pay", "childExecutionId", "middle", "cause", child)),
                ReLangFailure.create("FunctionTimedOut", execution, "deadline", 1500,
                        Map.of("functionName", "pay", "timeout", timeout)),
                ReLangFailure.create("FunctionCanceled", execution, "stopped", 1500,
                        Map.of("functionName", "pay", "canceledAt", canceled)),
                ReLangFailure.create("FunctionPanicked", execution, "crash", 1500,
                        Map.of("functionName", "pay", "childExecutionId", "failed-child", "panicId", "p1.ZmFpbGVkLWNoaWxk")),
                ReLangFailure.create("ActionCanceled", execution, "canceled", 1500, Map.of("actionType", "host",
                        "actionName", "pay", "canceledAt", canceled,
                        "reason", new ReLangRecord("CancellationReason", Map.of("code", "requested")))),
                ReLangFailure.create("OrFailed", "child", "race", 1500, Map.of("causes", new ReLangList(List.of(other, value)))),
                ReLangFailure.create("AndFailed", "child", "join", 1500, Map.of("cause", value)),
                ReLangFailure.create("CompensationFailed", "child", "rollback", 1600,
                        Map.of("original", value, "failures", new ReLangList(List.of(
                                new ReLangRecord("CompensationError", Map.of("operationId", "forward", "cause", other))))))));
        host.dispatch(id, ignored -> failures);
        host.run(host.load());
        var result = host.load().state();
        assertEquals("COMPLETED", result.header().getLifecycle());
        assertEquals(failures, result.terminalResult());
    }

    @ParameterizedTest @ValueSource(booleans = {true, false})
    void delayedInvalidationHonorsOwnerCancellationAndOriginalDeadline(boolean cancel) throws Exception {
        var host = worker(REQUEST, "protobuf");
        var id = host.run(null).state().getAwaitedHandleId();
        assertThrows(IOException.class, () -> host.dispatch(id, req -> { throw new IOException("lost"); }));
        var attempt = host.load().state().getAwaitableTable().get(id).operation().attempts().getFirst();
        if (cancel) host.cancel();
        time.set(11001);
        assertTrue(host.fireTimers().state().getAwaitableTable().blocked());
        host.invalidate(id, new DurableWorker.Invalidation(attempt.id(), "provider fence", true, true));
        var result = host.run(host.load()).state();
        var table = result.getAwaitableTable();
        assertFalse(table.blocked());
        var error = (ReLangFailure) table.get(id).getResult();
        assertEquals(cancel ? "ActionCanceled" : "ActionTimedOut", error.getMessage());
        assertEquals(cancel ? "CANCELED" : "FAILED", result.header().getLifecycle());
        assertThrows(IllegalStateException.class, () -> host.dispatch(id, req -> fail("unexpected retry")));
    }

    @Test
    void unknownOutcomeBlocksRaceUntilReconciledAndSurvivesCancellation() throws Exception {
        var code = "let h = request(\"pay\", 42, 2, 10s); let race = h or timer(1s); await race;";
        var host = worker(code, "protobuf");
        var state = host.run(null).state();
        var id = state.getAwaitableTable().get(state.getAwaitedHandleId()).operation().children().getFirst();
        var calls = new ArrayList<DurableWorker.Request>();
        assertThrows(IOException.class, () -> host.dispatch(id, request -> {
            calls.add(request);
            throw new IOException("lost reply");
        }));
        time.set(2500);
        var won = host.fireTimers();
        assertTrue(won.state().getAwaitableTable().blocked());
        assertFalse(host.load().state().getAwaitableTable().get(id).cancellationRequested());
        assertEquals(won.revision(), host.run(host.load()).revision());
        assertThrows(IllegalStateException.class, () -> host.dispatch(id, request -> calls.add(request)));
        var attempt = calls.getFirst().attemptId();
        assertThrows(IllegalArgumentException.class, () -> host.invalidate(id,
                new DurableWorker.Invalidation(attempt, "negative lookup", true, false)));
        host.cancel();
        host.confirm(id, attempt, 42L, "receipt");
        var finalState = host.run(host.load()).state();
        assertEquals("CANCELED", finalState.header().getLifecycle());
        assertEquals(new ReLangTimestamp(2500), finalState.getAwaitableTable().get(state.getAwaitedHandleId()).getResult());
        assertEquals(1, calls.size());
    }

    @Test
    void retriesOnlyAfterFencingThePreviousSend() throws Exception {
        var host = worker(REQUEST, "json");
        var id = host.run(null).state().getAwaitedHandleId();
        var calls = new ArrayList<DurableWorker.Request>();
        assertThrows(IOException.class, () -> host.dispatch(id, request -> {
            calls.add(request);
            throw new IOException("delayed");
        }));
        host.invalidate(id, new DurableWorker.Invalidation(calls.getFirst().attemptId(), "provider fence", true, true));
        host.dispatch(id, req -> { calls.add(req); return req.argument(); });
        assertEquals(2, calls.size());
        assertEquals(calls.getFirst().operationId(), calls.getLast().operationId());
        assertNotEquals(calls.getFirst().attemptId(), calls.getLast().attemptId());
        assertEquals(42L, host.run(host.load()).state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"any", "all", "find"})
    void resumesInNamedPredicateAndStopsAtDecisiveInput(String method) throws Exception {
        var code = """
                fn choose(n: Int): Bool {
                    return await request("check", n * 10, 1, 5s);
                }
                let xs: [Int] = [1, 2, 3];
                xs.%s { value -> choose(value) };
                """.formatted(method);
        var host = worker(code, "protobuf");
        var state = host.run(null).state();
        var visited = new ArrayList<>();
        for (int i = 1; i <= 2; i++) {
            assertEquals(2, state.getFrameCount());
            host.dispatch(state.getAwaitedHandleId(), req -> {
                visited.add(req.argument());
                return method.equals("all") != (visited.size() == 2);
            });
            state = worker(code, "protobuf").run(host.load()).state();
        }
        assertEquals(List.of(10L, 20L), visited);
        assertEquals(method.equals("find") ? 2L : method.equals("any"), state.terminalResult());
        try (var context = Context.newBuilder("relang").build()) {
            var empty = context.eval("relang", code.replace("[1, 2, 3]", "[]").replace("value -> choose(value)", "choose(it)"));
            assertEquals(method.equals("find") ? "none" : Boolean.toString(method.equals("all")), empty.toString());
        }
    }
}
