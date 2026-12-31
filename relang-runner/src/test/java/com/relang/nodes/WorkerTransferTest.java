package com.relang.nodes;

import com.relang.execution.ExecutionProtocol;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.module.EntryContract;
import com.relang.parser.ReLangType;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class WorkerTransferTest {
    @TempDir Path dir;

    private DurableWorker worker(String code, String format) {
        return new DurableWorker(new CheckpointStore(dir.resolve("state"), format), Source.create("relang", code),
                "provider-v1", () -> 1000, ignored -> {});
    }

    @Test
    void rejectsInternalCancellationAndConflictingFailureIdsOnEntry() {
        var parameter = new EntryContract.Parameter(new ReLangType.FailureType(), false, Map.of());
        var contract = new EntryContract("orders", "orders.send", "send", List.of(parameter, parameter));
        var one = ReLangFailure.host("job", "h", 10, "read", "offline");
        var conflict = ReLangFailure.host("job", "h", 10, "read", "invalid");
        assertEquals(List.of(one, one), contract.bind(List.of(one, one)));
        assertThrows(IllegalArgumentException.class, () -> contract.bind(List.of(one, conflict)));
        assertThrows(IllegalArgumentException.class, () -> ReLangFailure.create("ActionCanceled", "job", "other", 11,
                Map.of("actionType", "host", "actionName", "read", "canceledAt", new ReLangTimestamp(11),
                        "reason", new ReLangRecord("CancellationReason", Map.of("code", "sibling")))));
        var payloads = new ManagedPayloads(Source.create("relang", "signal Reply { error: Failure } await receive<Reply>();"));
        for (var code : List.of("requested", "owner", "parent", "compensation")) {
            var canceled = AwaitableHandle.canceledFailure("job", "other", 11, "host", "read", code);
            assertEquals(List.of(one, canceled), contract.bind(List.of(one, canceled)));
            var signal = new ReLangRecord("Reply", Map.of("error", canceled));
            payloads.signal("Reply", signal);
            assertEquals(canceled, StateValueCodec.fromProto(StateValueCodec.toProto(canceled), null));
            assertEquals(canceled, StateValueCodec.fromJson(StateValueCodec.toJson(canceled), null));
        }
    }

    @Test
    void checksFailureMetadataForHiddenHandlesAtEntryAndSignalBoundaries() {
        var type = new ReLangType.FailureType();
        var contract = new EntryContract("orders", "orders.send", "send",
                List.of(new EntryContract.Parameter(type, false, Map.of())));
        var payloads = new ManagedPayloads(Source.create("relang", "signal Reply { error: Failure } await receive<Reply>();"));
        var valid = ReLangFailure.host("e", "h", 1, "read", "offline");
        assertEquals(List.of(valid), contract.bind(List.of(valid)));
        payloads.signal("Reply", new ReLangRecord("Reply", Map.of("error", valid)));

        var fields = new java.util.HashMap<>(valid.detail().getFields());
        fields.put("extra", new AwaitableHandle());
        assertThrows(IllegalArgumentException.class, () -> new ReLangFailure(new ReLangRecord("ActionFailed", fields)));
        var forged = new ReLangRecord("ActionFailed", fields);
        var signal = new ReLangRecord("Reply", Map.of("error", forged));
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> contract.bind(List.of(forged))),
                () -> assertThrows(IllegalArgumentException.class, () -> payloads.signal("Reply", signal)));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void checksGuestRecordsInsideFailureDetailsBeforeAcceptingAReceipt(String format) throws Exception {
        var host = worker("type Packet { items: [Int] } await request(\"read\", 1, 1, 1h);", format);
        var first = host.run(null);
        var id = first.state().getAwaitedHandleId();
        var intent = host.beginPoll(first, id);
        var attempt = intent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var packet = new ReLangRecord("Packet", Map.of("items", new ReLangList(List.of(42.0))));
        var valid = ReLangFailure.host(first.revision().executionId(), id, 1000, "read", "offline");
        var fields = new java.util.HashMap<>(valid.detail().getFields());
        fields.put("actionError", new ReLangRecord("HostError", Map.of("reason", packet)));
        var forged = new ReLangRecord("ActionFailed", fields);
        assertThrows(IllegalArgumentException.class, () -> new ReLangFailure(forged));
        var inbox = Files.readAllBytes(dir.resolve("state.inbox"));
        assertThrows(IllegalArgumentException.class, () -> host.confirm(id, attempt, forged, "receipt"));
        assertArrayEquals(inbox, Files.readAllBytes(dir.resolve("state.inbox")));
        assertEquals(intent.revision(), host.load().revision());
        assertEquals(valid, host.confirm(id, attempt, valid, "receipt").state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void invalidDynamicRequestKeepsConfirmedReceiptAndOriginalContinuation(String format) throws Exception {
        var code = """
                var d = await request("read", 1, 1, 1h);
                d = timer(1h);
                request("send", d, 1, 1h);
                5
                """;
        var host = worker(code, format);
        var first = host.run(null);
        var id = first.state().getAwaitedHandleId();
        var intent = host.beginPoll(first, id);
        var attempt = intent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var failure = assertThrows(PolyglotException.class, () -> host.confirm(id, attempt, 7L, "receipt"));
        assertTrue(failure.isGuestException());
        assertTrue(failure.getMessage().contains("RL3001"), failure::getMessage);
        assertEquals(3, failure.getSourceLocation().getStartLine());

        var restarted = worker(code, format);
        var saved = restarted.load();
        assertEquals(intent.revision().version() + 1, saved.revision().version());
        assertEquals(intent.state().toProto().getFramesList(), saved.state().toProto().getFramesList());
        var table = saved.state().getAwaitableTable();
        assertFalse(table.blocked());
        assertEquals(1, table.getAll().size());
        assertEquals(7L, table.get(id).getResult());
        var confirmed = table.get(id).operation().attempts().getFirst();
        assertEquals(Operation.Outcome.CONFIRMED, confirmed.outcome());
        assertEquals("receipt", confirmed.evidence());
        assertEquals(1, new CheckpointStore(dir.resolve("state"), format).commands().size());
        assertEquals(saved.revision(), restarted.confirm(id, attempt, 7L, "receipt").revision());
        assertEquals("CANCELED", restarted.cancel().state().header().getLifecycle());
    }

    @Test
    void collectsDeclarationsOnceAcrossAdmissionExecutionAndLoads() throws Exception {
        var source = Source.create("relang", TYPES + """
                let data = await request("read", 1, 1, 1h);
                await timer(0ms);
                data;
                """);
        var collections = new AtomicInteger();
        var payloads = new ManagedPayloads(source, () -> {
            collections.incrementAndGet();
            return ManagedPayloads.collect(source);
        });
        var host = new DurableWorker(new CheckpointStore(dir.resolve("state"), "protobuf"), payloads,
                "provider-v1", () -> 1000, ignored -> {});
        var id = host.run(null).state().getAwaitedHandleId();
        assertEquals(0, collections.get());
        var reply = batch(1L, 2.0);
        host.dispatch(id, req -> reply);
        assertEquals(1, collections.get());
        var waiting = host.load();
        assertEquals(waiting.revision(), host.load().revision());
        assertEquals(reply, host.run(waiting).state().terminalResult());
        assertEquals(reply, host.load().state().terminalResult());
        assertEquals(1, collections.get());
    }

    private static ReLangRecord batch(Object id, Object amount) {
        var row = new ReLangRecord("Row", Map.of("id", id, "amount", amount));
        return new ReLangRecord("Batch", Map.of("rows", new ReLangList(List.of(row))));
    }

    private static final String TYPES = """
            type Row { id: Int, amount: Float }
            type Batch { rows: [Row] }
            """;

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void checksReplyBeforeAdmittingItsReceipt(String format) throws Exception {
        var code = TYPES + """
                type Empty { jobs: [*Int] }
                type Choice = Good | Bad
                type Good { n: Int }
                type Bad { job: *Int }
                type Box { choice: Choice }
                let data = await request("read", 1, 1, 1h);
                await timer(0ms);
                data;
                """;
        var host = worker(code, format);
        var first = host.run(null);
        var id = first.state().getAwaitedHandleId();
        var intent = host.beginPoll(first, id);
        var attempt = intent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var state = Files.readAllBytes(dir.resolve("state"));
        var inbox = Files.readAllBytes(dir.resolve("state.inbox"));
        var good = new ReLangRecord("Good", Map.of("n", 1L));
        for (var invalid : List.of(batch(1.0, 2.0), batch(1L, 2L), new ReLangRecord("Unknown", Map.of()),
                new ReLangList(List.of((java.util.function.Supplier<String>) () -> id)),
                new ReLangRecord("Empty", Map.of("jobs", new ReLangList(List.of()))),
                new ReLangRecord("Box", Map.of("choice", good)))) {
            assertThrows(IllegalArgumentException.class, () -> host.confirm(id, attempt, invalid, "receipt"));
            assertArrayEquals(state, Files.readAllBytes(dir.resolve("state")));
            assertArrayEquals(inbox, Files.readAllBytes(dir.resolve("state.inbox")));
        }
        var valid = batch(1L, 2.0);
        host.confirm(id, attempt, valid, "receipt");
        var restarted = worker(code, format);
        assertEquals(valid, restarted.load().state().peekFrame().getLocals().get("data"));
        assertEquals(valid, restarted.fireTimers().state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void checksNestedNumericAlternativesBeforeQueueingASignal(String format) throws Exception {
        var code = TYPES + """
                signal Delivery { batch: Batch }
                let delivery = await receive<Delivery>() catch return;
                await timer(0ms);
                delivery.batch;
                """;
        var host = worker(code, format);
        var first = host.run(null);
        for (var invalid : List.of(batch(1.0, 2.0), batch(1L, 2L))) {
            var signal = new ReLangRecord("Delivery", Map.of("batch", invalid));
            assertThrows(IllegalArgumentException.class, () -> host.signal("A", "Delivery", signal));
            assertEquals(first.revision(), host.load().revision());
        }
        var valid = batch(1L, 2.0);
        host.signal("A", "Delivery", new ReLangRecord("Delivery", Map.of("batch", valid)));
        var restarted = worker(code, format);
        restarted.run(restarted.load());
        assertEquals(valid, worker(code, format).fireTimers().state().terminalResult());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void localProductKeepsTwoReferencesToTheSameHandle(String format) throws Exception {
        var code = """
                let action = request("echo", 7, 1, 1h);
                let refs = (action & action);
                await action;
                let (left & right) = refs;
                ((await left) & (await right));
                """;
        var id = worker(code, format).run(null).state().getAwaitedHandleId();
        var restarted = worker(code, format);
        var state = restarted.load().state();
        var refs = assertInstanceOf(ReLangProduct.class, state.peekFrame().getLocals().get("refs"));
        assertSame(state.getAwaitableTable().get(id), refs.get(0));
        assertSame(refs.get(0), refs.get(1));
        var done = restarted.dispatch(id, DurableWorker.Request::argument);
        assertEquals(ReLangProduct.fold(List.of(7L, 7L)), done.state().terminalResult());
        assertEquals(1, done.state().getAwaitableTable().getAll().size());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void rejectsForgedRequestBeforeCreatingAnAttempt(String format) throws Exception {
        var code = TYPES + "await request(\"send\", Batch([Row(1, 2.0)]), 1, 1h);";
        var input = new Envelope("job", "start", 1000, new Start("job", List.of(), List.of(), false));
        var started = ManagedTransition.apply(Source.create("relang", code), "provider-v1", null, input);
        var initial = ((Applied<ResumableStateProto>) started).state();
        var id = initial.getAwaitedHandleId();
        var handle = initial.getAwaitablesOrThrow(id).toBuilder();
        handle.getOperationBuilder().setArgument(StateValueCodec.toProto(batch(1L, 2L)));
        var forged = initial.toBuilder().clearChecksum().putAwaitables(id, handle.build());
        forged.setChecksum(SnapshotCodec.checksum(forged.build()));
        var store = new CheckpointStore(dir.resolve("state"), format);
        var commands = ExecutionProtocol.commands(input, ManagedProtocol.project(null, input, forged.build()));
        var ticket = store.admit(null, new CheckpointStore.Ticket("start", 1000, input,
                initial.getHeader().getCodeVersion(), false));
        store.commit(null, ResumableState.fromProto(forged.build()), ticket, commands);
        var saved = Files.readAllBytes(dir.resolve("state.inbox"));
        var host = worker(code, format);
        assertThrows(SnapshotException.class, () -> host.dispatch(id, req -> fail("sent forged data")));
        assertArrayEquals(saved, Files.readAllBytes(dir.resolve("state.inbox")));
    }
}
