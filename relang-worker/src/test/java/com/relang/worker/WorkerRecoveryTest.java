package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepProtocol;
import com.relang.nodes.ActionRunner;
import com.relang.nodes.HttpBinding;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.relang.worker.TransportContract.receive;
import static org.junit.jupiter.api.Assertions.*;

class WorkerRecoveryTest {
    private static final String JOB = "approval";
    private static final String SOURCE = """
            signal Approval { approved: Bool }
            type HttpResponse { status: Int, statusText: String, headers: Json, body: Bytes }
            fn get(url: String): *HttpResponse = boundAction("http.get", url)
            fn child(n: Int) = n + 1
            fn run(): !Int {
                let value = await spawn child(41) catch return
                let approval = await receive<Approval>() catch return
                if approval.approved == false { return 0 }
                let response = await get("https://example.test/ok") catch return
                dispatch("echo", value)
                if response.status == 200 { value } else { 0 }
            }
            """;
    private static final ActionTimeout POLICY = ActionTimeout.newBuilder()
            .setActionName("http").setTimeoutMillis(100).setMaxAttempts(2).build();

    @ParameterizedTest
    @EnumSource(WorkerProfile.class)
    void parentApprovalAndTimedAction(WorkerProfile profile, @TempDir Path work) throws Exception {
        var module = StepProgram.compileModule("http", SOURCE, "http.run");
        try (var deployment = profile.open(work);
             var events = deployment.endpoint().open("events");
             var commands = deployment.endpoint().open("commands")) {
            new Scenario(module, new CommitCut(deployment.fixture().source())).run(events, commands);
        }
    }

    private record Scenario(byte[] module, CommitCut cut) {
        WorkerLoop reopen() throws Exception {
            return new WorkerLoop(cut.database(), module, 0, List.of(POLICY));
        }

        WorkerStore store() {
            return new WorkerStore(cut.database());
        }

        void run(Transport events, Transport commands) throws Exception {
            var start = StepRequest.newBuilder().setStart(JOB).build();
            deliver(events, "start", start, 10);
            var parent = transition(JOB, null, start, 11);
            var child = parent.getCommands(0).getOperationId();
            assertTrue(parent.getCommands(0).getIsSpawn());
            var admission = StepProtocol.childStart(parent.getState(), child, 12).toBuilder().setDeferStart(true).build();
            var expectedChild = StepProgram.load(module).step(admission).getState();
            interrupt(loop -> loop.children().create(JOB, child, 12));
            assertFalse(reopen().children().create(JOB, child, 13));
            assertEquals(expectedChild, store().load(child).orElseThrow().state());

            var offer = StepRequest.newBuilder().setSignalAccepted(SignalAccepted.newBuilder()
                    .setExecutionId(JOB).setSignalId("approval-1").setType("http.Approval")
                    .setValue(StateValueCodec.toProto(new ReLangRecord("http.Approval", Map.of("approved", true))))).build();
            deliver(events, "decision", offer, 14);
            var receipt = transition(JOB, parent.getState(), offer, 15);
            assertEquals(receipt, reopen().signalReceipt(JOB, "approval-1").orElseThrow());
            assertFalse(reopen().enqueueMatch(JOB, 16));

            var completed = transition(child, expectedChild,
                    StepRequest.newBuilder().setResume(Continue.getDefaultInstance()).build(), 17);
            assertEquals(42, completed.getState().getResult().getLongValue());
            interrupt(loop -> loop.children().report(JOB, child, 18));
            assertFalse(reopen().children().report(JOB, child, 19));
            var report = StepRequest.newBuilder().setChildReported(ChildReported.newBuilder()
                    .setOperationId(child).setValue(completed.getState().getResult())).build();
            var waiting = transition(JOB, receipt.getState(), report, 20);
            interrupt(loop -> loop.enqueueMatch(JOB, 21));
            assertFalse(reopen().enqueueMatch(JOB, 22));
            var match = StepRequest.newBuilder().setSignalMatched(StepProgram.nextSignal(waiting.getState())).build();
            var charging = transition(JOB, waiting.getState(), match, 23);
            var timed = charging.getCommands(0);
            assertEquals(123, timed.getDeadlineMillis());
            var incoming = relay(commands, timed, 24);
            for (boolean after : List.of(false, true)) {
                var loop = reopen();
                var delivery = after ? receive(commands) : incoming;
                assertEquals(incoming.frame(), delivery.frame());
                cut.arm(1, after);
                var loss = assertThrows(IOException.class, () -> loop.actions().receive(delivery, 27));
                assertInstanceOf(SQLTransientConnectionException.class, loss.getCause());
            }
            var replay = receive(commands);
            assertEquals(incoming.frame(), replay.frame());
            assertFalse(reopen().actions().receive(replay, 28));
            assertFalse(reopen().actions().receive(receive(commands), 28));
            var done = provider(charging, timed);
            assertEquals(42, done.getState().getResult().getLongValue());
            assertEquals(receipt, reopen().signalReceipt(JOB, "approval-1").orElseThrow());
            var background = done.getCommands(0);
            assertEquals("echo", background.getAction());
            var outbound = relay(commands, background, 150);
            var reply = WorkerLoop.echo(Envelope.decode(outbound.frame()));
            outbound.ack();
            for (int i = 0; i < 2; i++) {
                var duplicate = receive(commands);
                assertEquals(outbound.frame(), duplicate.frame());
                duplicate.ack();
            }
            var completion = StepRequest.parseFrom(reply.payload());
            deliver(events, reply.messageId(), completion, 60_154);
            transition(JOB, done.getState(), completion, 60_155);
            var terminal = store().load(JOB).orElseThrow().state();
            assertEquals(done.getState().getResult(), terminal.getResult());
            assertTrue(terminal.getOperationsList().stream().allMatch(op -> !op.getReplyDigest().isEmpty()));
            assertTrue(reopen().pendingExecutions().isEmpty());
            assertTrue(events.poll(Duration.ofMillis(200)).isEmpty());
            assertTrue(commands.poll(Duration.ofMillis(200)).isEmpty());
        }

        interface Operation {
            void run(WorkerLoop worker) throws Exception;
        }

        void interrupt(Operation operation) throws Exception {
            for (boolean after : List.of(false, true)) {
                var loop = reopen();
                cut.arm(1, after);
                assertThrows(SQLTransientConnectionException.class, () -> operation.run(loop));
            }
        }

        void deliver(Transport events, String id, StepRequest request, long now) throws Exception {
            var frame = WorkerLoop.event(JOB, id, request).encode();
            events.publish(JOB, frame);
            for (boolean after : List.of(false, true)) {
                var loop = reopen();
                var input = receive(events);
                assertEquals(frame, input.frame());
                cut.arm(1, after);
                var loss = assertThrows(IOException.class, () -> loop.receive(input, now));
                assertInstanceOf(SQLTransientConnectionException.class, loss.getCause());
                assertEquals(after ? 1 : 0, store().pending(JOB).size());
            }
            reopen().receive(receive(events), now);
            assertEquals(1, store().pending(JOB).size());
        }

        StepResponse transition(String execution, StepState previous, StepRequest event, long now) throws Exception {
            var direct = StepProgram.load(module);
            var expected = event.toBuilder().setNowMillis(now).addActionTimeouts(POLICY);
            if (previous != null) expected.setState(previous);
            var result = direct.step(expected.build());
            var before = store().load(execution);
            var head = store().pending(execution).getFirst().input();
            assertEquals(event, StepRequest.parseFrom(Envelope.decode(head.payload()).payload()));
            var original = store().records(execution, WorkerStore.Kind.INTENT);
            interrupt(worker -> worker.prepare(execution, now));
            for (boolean after : List.of(false, true)) {
                var loop = reopen();
                cut.arm(1, after);
                assertThrows(SQLTransientConnectionException.class, () -> loop.advanceSelected(execution, head));
                if (!after) {
                    assertEquals(before, store().load(execution));
                    assertEquals(head, store().pending(execution).getFirst().input());
                    assertEquals(original, store().records(execution, WorkerStore.Kind.INTENT));
                }
            }

            assertTrue(reopen().advanceSelected(execution, head).isEmpty());
            assertTrue(store().pending(execution).isEmpty());
            var saved = store().load(execution).orElseThrow();
            var projected = previous != null && previous.hasResult() ? direct.settleClosed(previous, result) : result.getState();
            assertEquals(projected, saved.state());
            assertEquals(before.map(WorkerStore.Snapshot::revision).orElse(0L) + 1, saved.revision());
            var evidence = store().records(execution, WorkerStore.Kind.EVIDENCE);
            assertEquals(result, StepResponse.parseFrom(evidence.getLast().payload()));
            var intents = store().records(execution, WorkerStore.Kind.INTENT);
            assertEquals(original.size() + result.getCommandsCount(), intents.size());
            for (int i = 0; i < result.getCommandsCount(); i++) {
                var intent = intents.get(original.size() + i);
                assertEquals(WorkerLoop.commandId(execution, head.id(), i), intent.id());
                assertEquals(result.getCommands(i), Dispatch.parseFrom(Envelope.decode(intent.payload()).payload()));
            }
            return result;
        }

        Transport.Delivery relay(Transport commands, Dispatch command, long now) throws Exception {
            if (command.getAction().equals("echo")) {
                interrupt(loop -> loop.relay(JOB, commands, now));
                assertFalse(reopen().relay(JOB, commands, now + 29_999));
                var reclaimed = reopen();
                cut.arm(2, false);
                assertThrows(SQLTransientConnectionException.class, () -> reclaimed.relay(JOB, commands, now + 30_000));
                assertFalse(reopen().relay(JOB, commands, now + 59_999));
                publishWithOutage(commands, now + 60_000);
            } else {
                publishWithOutage(commands, now);
            }
            var first = receive(commands);
            var expected = store().records(JOB, WorkerStore.Kind.INTENT).getLast();
            assertEquals(expected.payload(), first.frame());
            assertEquals(command, Dispatch.parseFrom(Envelope.decode(first.frame()).payload()));
            return first;
        }

        void publishWithOutage(Transport commands, long now) throws Exception {
            for (boolean after : List.of(false, true)) {
                var loop = reopen();
                var unavailable = new Transport() {
                    public void publish(String id, ByteString frame) throws IOException {
                        assertEquals(JOB, id);
                        if (after) commands.publish(id, frame);
                        throw new IOException("Broker unavailable");
                    }
                    public Optional<Delivery> poll(Duration timeout) { throw new AssertionError(); }
                    public void close() {}
                };
                assertThrows(IOException.class, () -> loop.relay(JOB, unavailable, now));
            }
            var retry = reopen();
            cut.arm(2, true);
            assertThrows(SQLTransientConnectionException.class, () -> retry.relay(JOB, commands, now + 1));
            assertFalse(reopen().relay(JOB, commands, now + 2));
        }

        StepResponse provider(StepResponse waiting, Dispatch timed) throws Exception {
            var value = StateValueCodec.toProto(HttpBinding.fixture(JOB, timed.getOperationId(), 31,
                    timed.getArgument().getStringValue()));
            var ledger = new java.util.ArrayList<ActionRunner.Request>();
            var abandoned = new java.util.ArrayList<ActionRunner.Request>();
            var provider = new ActionRunner.Provider() {
                public ActionRunner.Verdict send(ActionRunner.Request request) {
                    assertEquals(2, abandoned.size());
                    assertNotEquals(abandoned.getFirst().attemptId(), request.attemptId());
                    assertTrue(ledger.isEmpty(), "Repeated provider effect");
                    ledger.add(request);
                    return new ActionRunner.Confirmed(value, "receipt");
                }

                public ActionRunner.Verdict reconcile(ActionRunner.Request request) {
                    if (ledger.isEmpty()) {
                        abandoned.add(request);
                        if (abandoned.size() == 1) return new ActionRunner.Unknown();
                        assertEquals(abandoned.getFirst(), request);
                        return new ActionRunner.Fenced("never sent");
                    }
                    assertEquals(ledger.getFirst(), request);
                    return new ActionRunner.Confirmed(value, "receipt");
                }
            };
            interrupt(worker -> worker.actions().run(JOB, provider, 29));
            assertTrue(abandoned.isEmpty());
            assertFalse(reopen().actions().run(JOB, provider, 30));
            assertTrue(reopen().actions().run(JOB, provider, 30));
            assertTrue(ledger.isEmpty());
            for (boolean after : List.of(false, true)) {
                var loop = reopen();
                cut.arm(2, after);
                assertThrows(SQLTransientConnectionException.class, () -> loop.actions().run(JOB, provider, 31));
                assertEquals(1, ledger.size());
                assertEquals(timed, ledger.getFirst().command());
                checkAttempts(abandoned.getFirst(), ledger.getFirst(), after);
                assertEquals(after ? 1 : 0, store().pending(JOB).size());
            }
            assertFalse(reopen().actions().run(JOB, provider, 140));
            assertEquals(0, reopen().enqueueDue(140, 1));
            var event = StepRequest.newBuilder().setCompletion(Completion.newBuilder()
                    .setOperationId(timed.getOperationId()).setValue(value)).build();
            var done = transition(JOB, waiting.getState(), event, 141);
            checkAttempts(abandoned.getFirst(), ledger.getFirst(), true);
            return done;
        }

        void checkAttempts(ActionRunner.Request fenced, ActionRunner.Request sent, boolean confirmed) throws Exception {
            cut.database().transaction(connection -> {
                try (var query = connection.createStatement();
                     var rows = query.executeQuery("""
                             SELECT execution_id, operation_id, attempt_id, verdict, evidence, observed_at
                             FROM worker_attempt ORDER BY started_at
                             """)) {
                    for (var request : List.of(fenced, sent)) {
                        assertTrue(rows.next());
                        assertEquals(JOB, rows.getString(1));
                        assertEquals(sent.command().getOperationId(), rows.getString(2));
                        assertEquals(request.attemptId(), rows.getString(3));
                        if (request == fenced) {
                            assertEquals("FENCED", rows.getString(4));
                            assertEquals("never sent", rows.getString(5));
                            assertEquals(30, rows.getLong(6));
                        } else if (confirmed) {
                            assertEquals("CONFIRMED", rows.getString(4));
                            assertEquals("receipt", rows.getString(5));
                            assertEquals(31, rows.getLong(6));
                        } else {
                            assertNull(rows.getString(4));
                            assertNull(rows.getString(5));
                            assertNull(rows.getObject(6));
                        }
                    }
                    assertFalse(rows.next());
                }
                return null;
            });
        }
    }
}
