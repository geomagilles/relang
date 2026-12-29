package com.relang.nodes;

import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepProtocol;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.StepProtos.StepState;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static com.relang.nodes.StateValueCodec.toProto;
import static org.junit.jupiter.api.Assertions.*;

class EventTimeTest {
    private static final long HOUR = 3_600_000L;
    private static final long RECEIVED = 13 * HOUR + HOUR / 2;
    private static final long EMITTED = 14 * HOUR;
    private static final long DEADLINE = 15 * HOUR;
    private static final long RECOVERED = 16 * HOUR;

    private static Applied<StepState> apply(StepProgram program, StepState state, Envelope envelope) {
        var result = StepProtocol.step(program, state, envelope);
        if (result instanceof Applied<StepState> applied) return applied;
        return fail(result.toString());
    }

    @Test
    void resumeUsesItsOwnClockAfterAConsumedBlockedStart() throws Exception {
        var program = StepProgram.load(StepProgram.compile("now() & now();"));
        var start = new Start("job", List.of(), List.of("InvalidPolicy"), true);
        var admitted = apply(program, null, new Envelope("job", "start", RECEIVED, start));
        var cleared = apply(program, admitted.state(), new Envelope("job", "clear", EMITTED, new SetBlockers(List.of())));
        assertTrue(cleared.state().hasStart());
        var resume = new Envelope("job", "resume", RECOVERED, new Resume());
        var done = apply(program, StepState.parseFrom(cleared.state().toByteArray()), resume);
        assertEquals(RECEIVED, done.state().getCreatedAt());
        assertEquals(List.of(toProto(new ReLangTimestamp(RECOVERED)), toProto(new ReLangTimestamp(RECOVERED))),
                done.state().getResult().getProductValue().getComponentsList());
    }

    @Test
    void correctingOrRetryingAnInputRetainsItsFirstEmissionTime() throws Exception {
        var module = StepProgram.compile("""
                let reply: Int | Failure = await dispatch("remote", 7);
                let n = reply!;
                now() & now() & n;
                """);
        var program = StepProgram.load(module);
        var start = new Start("job", List.of(), List.of(), false);
        var waiting = apply(program, null, new Envelope("job", "start", RECEIVED, start));
        var operation = waiting.commands().getFirst().operationId();
        var wrong = new Envelope("job", "reply", EMITTED, new Completion(operation, toProto("wrong")));
        var rejection = assertInstanceOf(Rejected.class, StepProtocol.step(program, waiting.state(), wrong));
        assertTrue(rejection.diagnostic().startsWith("PROGRAM_FAILED"));
        assertFalse(rejection.consumesInput());

        // Model correctNext after its host checks. The raw compiled API has no durable inbox.
        var corrected = new Envelope(wrong.executionId(), wrong.eventId(), wrong.timestamp(),
                new Completion(operation, toProto(7L)));
        var attempted = apply(program, waiting.state(), corrected);
        var expectedTime = toProto(new ReLangTimestamp(EMITTED));
        assertEquals(List.of(expectedTime, expectedTime, toProto(7L)),
                attempted.state().getResult().getProductValue().getComponentsList());

        // Model a retained input. Actual resource limit enforcement belongs to 013.
        var blocked = new Blocked<>(waiting.state().toBuilder().addBlockers("ResourceLimit").build(),
                "ResourceLimit", new Retain(corrected.event()));
        assertFalse(blocked.consumesInput());
        var retained = assertInstanceOf(Retain.class, blocked.retry());
        assertEquals(corrected.event(), retained.event());
        var restored = StepState.parseFrom(blocked.state().toByteArray()).toBuilder().clearBlockers().build();
        assertEquals(attempted, apply(StepProgram.load(module), restored, corrected));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void recoveryOnEitherSideOfCommitKeepsTheOriginalAbsoluteDeadline(String format, @TempDir Path temp)
            throws Exception {
        var source = Source.create("relang", "await pending(); await timer(3600s);");
        var file = temp.resolve("live");
        var clock = new AtomicLong(RECEIVED);
        var initial = new DurableWorker(new CheckpointStore(file, format), source, "v1", clock::get, ignored -> {});
        var prior = initial.run(null).state().toProto();
        var execution = prior.getHeader().getExecutionId();
        var reply = new Completion(prior.getAwaitedHandleId(), toProto(7L));
        clock.set(EMITTED);
        var event = new Envelope(execution, "reply", clock.get(), reply);
        var replayFile = Files.copy(file, temp.resolve("before-commit"));
        Files.copy(temp.resolve("live.inbox"), temp.resolve("before-commit.inbox"));
        var waiting = initial.resolve(reply.operationId(), 7L).state().toProto();
        var timer = waiting.getAwaitedHandleId();
        var registration = new RegisterTimer(timer, DEADLINE);
        assertEquals(new Applied<>(waiting, List.of(registration)), ManagedProtocol.project(prior, event, waiting));
        var foreign = new Envelope("other", event.eventId(), event.timestamp(), reply);
        assertInstanceOf(Rejected.class, ManagedProtocol.project(prior, foreign, waiting));
        var retimed = new Envelope(execution, event.eventId(), RECOVERED, reply);
        assertInstanceOf(Rejected.class, ManagedProtocol.project(prior, retimed, waiting));

        clock.set(RECOVERED);
        // Recreate the worker with the saved envelope clock, independently of the current scheduler time.
        var replay = new DurableWorker(new CheckpointStore(replayFile, format), source, "v1", event::timestamp, ignored -> {});
        var retried = replay.resolve(reply.operationId(), 7L).state().toProto();
        assertEquals(timer, retried.getAwaitedHandleId());
        assertEquals(new Applied<>(retried, List.of(registration)), ManagedProtocol.project(prior, event, retried));

        var reopened = new DurableWorker(new CheckpointStore(file, format), source, "v1", clock::get, ignored -> {});
        assertEquals(waiting, reopened.load().state().toProto());
        assertEquals(DEADLINE, waiting.getAwaitablesOrThrow(timer).getOperation().getDeadline());
        var fired = reopened.fireTimer(timer);
        assertEquals(new ReLangTimestamp(RECOVERED), fired.state().terminalResult());
        assertEquals(fired.revision(), reopened.fireTimer(timer).revision());
    }

    private static AwaitableTable table(Envelope event) {
        var table = new AwaitableTable();
        table.executionId(event.executionId());
        table.manage(event::timestamp);
        return table;
    }

    @Test
    void equivalentTimersResolveAtObservationEvenWhenEmissionIsLater() {
        var event = new Envelope("job", "resume", EMITTED, new Resume());
        var handles = table(event);
        var relative = handles.timer(new ReLangDuration(HOUR));
        var absolute = table(event).timer(new ReLangTimestamp(DEADLINE));
        assertEquals(absolute.getId(), relative.getId());
        assertEquals(DEADLINE, absolute.operation().deadline());
        assertEquals(DEADLINE, relative.operation().deadline());
        assertFalse(handles.fireDue(relative, DEADLINE - 1));
        assertTrue(relative.isPending());

        // Model a scheduler preserving the firing observation separately from delivery to core.
        var firing = new TimerFired(relative.getId(), RECOVERED);
        var delivery = new Envelope("job", "timer", RECOVERED + HOUR, firing);
        handles.manage(delivery::timestamp);
        assertTrue(handles.fireDue(relative, firing.firedAt()));
        assertFalse(handles.fireDue(relative, delivery.timestamp()));
        assertEquals(new ReLangTimestamp(RECOVERED), relative.getResult());
        assertEquals(RECOVERED + HOUR, handles.now());
        assertEquals(DEADLINE, relative.operation().deadline());
    }

    @Test
    void deadlineOverflowPrecedesRegistrationAndOrdinalAllocation() {
        var event = new Envelope("job", "resume", Long.MAX_VALUE, new Resume());
        var handles = table(event);
        assertThrows(ArithmeticException.class, () -> handles.timer(new ReLangDuration(1)));
        assertThrows(ArithmeticException.class, () -> handles.request("pay", 7L, 1, new ReLangDuration(1)));
        assertTrue(handles.getAll().isEmpty());
        var valid = handles.timer(new ReLangTimestamp(Long.MAX_VALUE));
        assertEquals(AwaitableTable.stepOperationId("job", 0), valid.getId());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void lateActionTimeoutReportsTheOriginalDuration(String format, @TempDir Path temp) throws Exception {
        var source = Source.create("relang", "await request(\"pay\", 7, 1, 3600s);");
        var store = new CheckpointStore(temp.resolve("action"), format);
        var host = new DurableWorker(store, source, "v1", () -> EMITTED, ignored -> {});
        var waiting = host.run(null).state().toProto();
        var operation = waiting.getAwaitedHandleId();
        var dispatch = new Dispatch(operation, "pay", toProto(7L), new Managed("v1", 1, DEADLINE));
        assertEquals(new Applied<>(waiting, List.of(dispatch)),
                ManagedProtocol.project(null, ManagedProtocol.start(waiting), waiting));
        var restored = new DurableWorker(store, source, "v1", () -> RECOVERED, ignored -> {});
        var expired = restored.fireTimer(operation);
        var failure = assertInstanceOf(ReLangFailure.class, expired.state().terminalResult());
        assertEquals("ActionTimedOut", failure.getMessage());
        assertEquals(new ReLangDuration(HOUR), failure.member("timeout"));
    }
}
