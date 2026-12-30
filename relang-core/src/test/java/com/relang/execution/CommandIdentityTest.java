package com.relang.execution;

import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepProtocol;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.relang.execution.ExecutionProtocol.commands;
import static org.junit.jupiter.api.Assertions.*;

/** Exercise core keys directly. In-memory records model the future runner and receiver stores. */
class CommandIdentityTest {
    private static final LocalValue SEVEN = LocalValue.newBuilder().setLongValue(7).build();

    private record Delivery(String execution, String sourceEventId) {}
    private record Entry(Envelope original, boolean consumed) {}

    /** One producer with stable delivery IDs. Keep the original payload for duplicate checks. */
    private static final class Inbox {
        private final Map<Delivery, Entry> journal;

        Inbox(Map<Delivery, Entry> saved) { journal = new HashMap<>(saved); }

        Entry receive(Delivery key, Event input, long clock) {
            var entry = journal.computeIfAbsent(key, k ->
                    new Entry(new Envelope(k.execution(), "bank/" + k.sourceEventId(), clock, input), false));
            if (!entry.original().event().equals(input)) throw new IllegalArgumentException("Conflicting input");
            return entry;
        }

        void commit(Delivery key, Entry pending, Result<?> result) {
            if (pending.consumed() || !result.consumesInput()
                    || !journal.replace(key, pending, new Entry(pending.original(), true))) {
                throw new IllegalStateException("Cannot consume input");
            }
        }
    }

    @Test
    void commandKeysAreScopedTuplesIndependentOfTheClock() {
        var result = new Applied<>("ok", List.of(new RegisterTimer("t", 100)));
        var input = new Envelope("X", "bank/42", 5, new Resume());
        var issued = commands(input, result);
        assertEquals(issued, commands(new Envelope("X", "bank/42", 9, new Resume()), result));
        assertNotEquals(issued, commands(new Envelope("X/bank", "42", 5, new Resume()), result));
        assertNotEquals(issued, commands(new Envelope("Y", "bank/42", 5, new Resume()), result));
        assertThrows(IllegalArgumentException.class, () -> new CommandId("X", "event", -1));
        assertThrows(IllegalArgumentException.class, () -> new Envelope("X", " ", 5, new Resume()));
        var start = new Start("X", List.of(), List.of(), false);
        assertThrows(IllegalArgumentException.class, () -> new Envelope("Y", "start", 5, start));
    }

    @Test
    void redeliveryRetainsTheOriginalEnvelopeAndCannotCommitTwice() {
        var key = new Delivery("X", "42");
        var input = new Completion("payment", SEVEN);
        var first = new Inbox(Map.of());
        var pending = first.receive(key, input, 10);
        var restored = new Inbox(first.journal);
        assertEquals(pending, restored.receive(key, input, 20));
        assertEquals(new Envelope("X", "bank/42", 10, input), pending.original());
        assertEquals(1, restored.journal.size());
        var conflict = new Completion("payment", LocalValue.newBuilder().setLongValue(8).build());
        assertThrows(IllegalArgumentException.class, () -> restored.receive(key, conflict, 21));
        assertEquals(pending, restored.journal.get(key));
        var accepted = new Applied<>("done", List.of());
        restored.commit(key, pending, accepted);
        var reopened = new Inbox(restored.journal);
        assertTrue(reopened.receive(key, input, 30).consumed());
        assertThrows(IllegalStateException.class, () -> reopened.commit(key, pending, accepted));
        assertThrows(IllegalArgumentException.class, () -> reopened.receive(key, conflict, 31));
        assertFalse(reopened.receive(new Delivery("X", "43"), input, 32).consumed());
        assertFalse(reopened.receive(new Delivery("Y", "42"), input, 32).consumed());
        assertEquals(1, reopened.journal.values().stream().filter(Entry::consumed).count());
    }

    @Test
    void correctionRequiresExplicitReplacementUnderTheOriginalKeyAndTimestamp() throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                let result: Int | Failure = await dispatch("lookup", 7);
                await dispatch("pay", (result catch return) * 2);
                """));
        var start = new Start("X", List.of(), List.of(), false);
        var state = ((Applied<StepState>) StepProtocol.step(program, null, start, 1)).state();
        var operation = state.getCheckpoint().getAwaitedHandleId();
        var inbox = new Inbox(Map.of());
        var key = new Delivery("X", "result");
        var bad = new Completion(operation, LocalValue.newBuilder().setStringValue("wrong").build());
        var pending = inbox.receive(key, bad, 20);
        var original = pending.original();
        var rejected = StepProtocol.step(program, state, original);
        assertInstanceOf(Rejected.class, rejected);
        assertThrows(IllegalStateException.class, () -> inbox.commit(key, pending, rejected));
        var replacement = new Completion(operation, SEVEN);
        assertThrows(IllegalArgumentException.class, () -> inbox.receive(key, replacement, 99));
        // Model the explicit correctNext operation, separately from ordinary redelivery.
        var fixed = new Envelope(original.executionId(), original.eventId(), original.timestamp(), replacement);
        var result = StepProtocol.step(program, state, fixed);
        inbox.commit(key, pending, result);
        assertEquals(20, ((Applied<StepState>) result).state().getOperations(1).getCreatedAt());
        assertEquals(new CommandId("X", "bank/result", 0), commands(fixed, result).getFirst().id());
        assertTrue(inbox.receive(key, bad, 100).consumed());
    }

    @Test
    void identicalPaymentsReplayWithDistinctKeysAndCancellationHasItsOwnKey() throws IOException {
        var bytes = StepProgram.compile("""
                let a = dispatch("pay", 7);
                dispatch("pay", 7);
                await a;
                """);
        var input = new Envelope("X", "E", 10, new Start("X", List.of(), List.of(), false));
        var result = StepProtocol.step(StepProgram.load(bytes), null, input);
        var issued = commands(input, result);
        assertEquals(List.of(new CommandId("X", "E", 0), new CommandId("X", "E", 1)),
                issued.stream().map(Issued::id).toList());
        var first = issued.getFirst().command().operationId();
        var second = issued.getLast().command().operationId();
        assertNotEquals(first, second);
        assertEquals(new Dispatch(first, "pay", SEVEN, new External()), issued.getFirst().command());
        assertEquals(new Dispatch(second, "pay", SEVEN, new External()), issued.getLast().command());
        assertEquals(issued, commands(input, StepProtocol.step(StepProgram.load(bytes), null, input)));

        var saved = StepState.parseFrom(((Applied<StepState>) result).state().toByteArray());
        var cancel = new Envelope("X", "stop", 50, new Cancel());
        assertInstanceOf(Rejected.class, StepProtocol.step(StepProgram.load(bytes), saved,
                new Envelope("Y", "stop", 50, new Cancel())));
        var canceled = StepProtocol.step(StepProgram.load(bytes), saved, cancel);
        assertEquals(List.of(new Issued(new CommandId("X", "stop", 0), new RequestCancellation(first)),
                        new Issued(new CommandId("X", "stop", 1), new RequestCancellation(second))),
                commands(cancel, canceled));
        assertEquals(List.of(), commands(cancel, new Rejected<>("invalid")));
        assertEquals(List.of(), commands(cancel, new Applied<>(saved, List.of())));
        assertEquals(List.of(), commands(input, new Blocked<>(saved, "budget", new ResumeFromStart())));
    }

    private record Outbox(List<Issued> batch, Set<CommandId> acknowledged, Set<CommandId> uncertain) {
        Outbox {
            batch = List.copyOf(batch);
            acknowledged = Set.copyOf(acknowledged);
            uncertain = Set.copyOf(uncertain);
        }

        List<Issued> eligible(boolean providerDeduplicates) {
            return batch.stream().filter(item -> !acknowledged.contains(item.id()))
                    .filter(item -> providerDeduplicates || !uncertain.contains(item.id())).toList();
        }
    }

    /** The append-only record models one atomic effect and receipt. Its position is the recorded outcome. */
    private static final class Consumer {
        private final List<Issued> effects;

        Consumer(List<Issued> saved) { effects = new ArrayList<>(saved); }

        int deliver(Issued item) {
            for (int i = 0; i < effects.size(); ++i) {
                var old = effects.get(i);
                if (!old.id().equals(item.id())) continue;
                if (!old.command().equals(item.command())) throw new IllegalArgumentException("Conflicting command");
                return i;
            }
            effects.add(item);
            return effects.size() - 1;
        }

        boolean registered(String operation) {
            return effects.stream().map(Issued::command).filter(c -> c.operationId().equals(operation))
                    .anyMatch(c -> c instanceof RegisterTimer || c instanceof RegisterReceive)
                    && effects.stream().noneMatch(i -> i.command().equals(new Release(operation)));
        }
    }

    @Test
    void mixedBatchesKeepOriginalKeysAcrossFilteringRecoveryAndLostAcknowledgment() {
        var input = new Envelope("X", "E", 10, new Resume());
        var result = new Applied<>("waiting", List.of(new RegisterTimer("t", 20),
                new Dispatch("p", "pay", SEVEN, new External()), new RegisterReceive("r", "Approval")));
        var batch = commands(input, result);
        for (int i = 0; i < 3; i++) {
            assertEquals(new Issued(new CommandId("X", "E", i), result.commands().get(i)), batch.get(i));
        }
        var consumer = new Consumer(List.of());
        var payment = batch.get(1);
        // Route the second command first and lose its acknowledgment.
        assertEquals(0, consumer.deliver(payment));
        assertEquals(1, consumer.deliver(batch.getFirst()));
        var saved = new Outbox(batch, Set.of(batch.getFirst().id()), Set.of(payment.id()));
        var restored = new Outbox(saved.batch(), saved.acknowledged(), saved.uncertain());
        assertEquals(List.of(batch.getLast()), restored.eligible(false));
        assertTrue(restored.uncertain().contains(payment.id()));
        var resumed = new Consumer(consumer.effects);
        assertEquals(2, resumed.deliver(restored.eligible(false).getFirst()));
        // A later wake-up can retry a payment only if safe, retaining the original key.
        var wake = new Envelope("X", "later", 90, new Resume());
        assertTrue(commands(wake, new Applied<>("waiting", List.of())).isEmpty());
        var retry = restored.eligible(true).getFirst();
        assertEquals(new CommandId("X", "E", 1), retry.id());
        assertEquals(0, resumed.deliver(retry));

        var receipt = new Envelope("X", "F", 99, new Confirmed("p", "attempt", SEVEN, "receipt"));
        var failed = new EvidenceCommitted<>("saved", "guest error", List.of(new Release("t"), new Release("r")));
        var cleanup = commands(receipt, failed);
        assertEquals(List.of(new Issued(new CommandId("X", "F", 0), new Release("t")),
                new Issued(new CommandId("X", "F", 1), new Release("r"))), cleanup);
        assertTrue(resumed.registered("t"));
        assertTrue(resumed.registered("r"));
        cleanup.forEach(resumed::deliver);
        var restarted = new Consumer(resumed.effects);
        cleanup.reversed().forEach(restarted::deliver);
        batch.reversed().forEach(restarted::deliver);
        assertFalse(restarted.registered("t"));
        assertFalse(restarted.registered("r"));
        var conflict = new Issued(payment.id(), new Dispatch("p", "refund", SEVEN, new External()));
        assertThrows(IllegalArgumentException.class, () -> restarted.deliver(conflict));
        assertEquals(0, restarted.deliver(payment));
        assertEquals(resumed.effects, restarted.effects);
        assertEquals(5, restarted.effects.size());
    }
}
