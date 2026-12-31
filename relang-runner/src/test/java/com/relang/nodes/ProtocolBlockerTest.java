package com.relang.nodes;

import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepProtocol;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static com.relang.execution.ExecutionProtocol.commands;
import static com.relang.nodes.DurableWorker.HostBlocker.*;
import static com.relang.nodes.ManagedProtocol.project;
import static com.relang.nodes.StateValueCodec.toProto;
import static org.junit.jupiter.api.Assertions.*;

class ProtocolBlockerTest {
    @TempDir Path temp;
    private final AtomicLong clock = new AtomicLong(100);

    private DurableWorker worker(CheckpointStore store) {
        var source = Source.create("relang", """
                let charge = request("pay", 7, 1, 10s);
                let alarm = timer(1s);
                request("independent", 8, 1, 2s);
                await (charge or alarm);
                request("next", 9, 1, 10s);
                42;
                """);
        return new DurableWorker(store, source, "v1", clock::get, ignored -> {});
    }

    private record Race(String execution, String charge, String attempt, String alarm, String expiring) {}

    private Race blockedRace(CheckpointStore store, boolean resourceLimit) throws IOException {
        var host = worker(store);
        var started = host.run(null);
        var id = started.revision().executionId();
        var work = host.describe(id).outstanding();
        var charge = work.get(0).id();
        var alarm = work.get(1).id();
        var expiring = work.get(2).id();
        assertThrows(IOException.class, () -> host.dispatch(charge, request -> { throw new IOException("lost reply"); }));
        var attempt = host.describe(id).outstanding().getFirst().attempts().getFirst().id();
        host.suspend(id, InvalidPolicy);
        if (resourceLimit) host.suspend(id, ResourceLimit);
        var before = host.load().state().toProto();
        assertEquals(List.of(started.state().getAwaitedHandleId()), host.describe(id).waitIds());
        clock.set(1100);
        var fired = host.fireTimer(alarm);
        var won = fired.state().toProto();
        assertEquals(new Applied<>(won, List.of()),
                project(before, new TimerFired(alarm, 1100), won));
        assertEquals(before.getFramesList(), won.getFramesList());
        assertEquals(before.getAwaitablesMap().keySet(), won.getAwaitablesMap().keySet());

        var reopened = worker(store);
        var description = reopened.describe(id);
        assertEquals("Suspended", description.state());
        assertTrue(description.waitIds().isEmpty());
        assertEquals(alarm, description.decisions().getFirst().winner());
        assertEquals(resourceLimit ? List.of("InvalidPolicy", "ResourceLimit", "OutcomeUnknown")
                : List.of("InvalidPolicy", "OutcomeUnknown"), description.blockers());
        assertEquals(fired.revision(), reopened.resume(id).revision());
        assertEquals(fired.revision(), reopened.fireTimer(alarm).revision());
        return new Race(id, charge, attempt, alarm, expiring);
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void expiryAndCancellationStayAvailableWithBothHostBlockersAndAnUncertainSend(String format) throws Exception {
        var store = new CheckpointStore(temp.resolve("state"), format);
        var race = blockedRace(store, true);
        var host = worker(store);
        var before = host.load().state().toProto();
        clock.set(4000);
        var expired = host.fireTimer(race.expiring());
        var after = expired.state().toProto();
        assertEquals(new Applied<>(after, List.of()), project(before, new TimerFired(race.expiring(), 4000), after));
        var differentObservation = new TimerFired(race.expiring(), 4001);
        assertInstanceOf(Rejected.class, project(before, differentObservation, after));
        assertInstanceOf(Rejected.class, project(after, differentObservation, after));
        var request = expired.state().getAwaitableTable().get(race.expiring());
        var failure = assertInstanceOf(ReLangFailure.class, request.getResult());
        assertEquals("ActionTimedOut", failure.getMessage());
        assertEquals(new ReLangDuration(2000), failure.member("timeout"));
        assertEquals(before.getFramesList(), after.getFramesList());
        assertEquals(before.getAwaitablesMap().keySet(), after.getAwaitablesMap().keySet());
        assertEquals(expired.revision(), host.resume(race.execution()).revision());

        var canceled = host.cancel(race.execution());
        assertEquals(new Applied<>(canceled.state().toProto(), List.of(new RequestCancellation(race.charge()))), project(after, new Cancel(), canceled.state().toProto()));
        var reopened = worker(store);
        assertEquals("OutcomeUnknown", reopened.describe(race.execution()).outstanding().getFirst().outcome());
        var late = reopened.confirm(race.charge(), race.attempt(), 7L, "receipt");
        var description = reopened.describe(race.execution());
        assertEquals("Canceled", description.state());
        assertEquals(race.alarm(), description.decisions().getFirst().winner());
        assertTrue(description.outstanding().isEmpty());
        assertEquals(late.revision(), reopened.resume(race.execution()).revision());
        assertEquals(before.getAwaitablesMap().keySet(), late.state().toProto().getAwaitablesMap().keySet());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void onlyTheLastRepairAllowsAReadyContinuationToAdvance(String format) throws Exception {
        for (boolean policyFirst : List.of(false, true)) {
            clock.set(100);
            var store = new CheckpointStore(temp.resolve("state-" + policyFirst), format);
            var race = blockedRace(store, false);
            var host = worker(store);
            var first = policyFirst ? host.revalidatePolicy(race.execution())
                    : host.confirm(race.charge(), race.attempt(), 7L, "receipt");
            var reopened = worker(store);
            assertEquals(List.of(policyFirst ? "OutcomeUnknown" : "InvalidPolicy"),
                    reopened.describe(race.execution()).blockers());
            assertEquals(first.revision(), reopened.resume(race.execution()).revision());
            assertEquals(4, first.state().getAwaitableTable().getAll().size());

            var prior = first;
            Event trigger;
            CheckpointStore.Loaded done;
            if (policyFirst) {
                trigger = new Confirmed(race.charge(), race.attempt(), toProto(7L), "receipt");
                done = reopened.confirm(race.charge(), race.attempt(), 7L, "receipt");
            } else {
                prior = reopened.revalidatePolicy(race.execution());
                assertEquals(4, prior.state().getAwaitableTable().getAll().size());
                trigger = new Resume();
                done = reopened.resume(race.execution());
            }
            assertEquals(42L, done.state().terminalResult());
            var decision = reopened.describe(race.execution()).decisions().getFirst();
            assertEquals(race.alarm(), decision.winner());
            var state = done.state().toProto();
            var issued = state.getAwaitablesMap().values().stream()
                    .filter(h -> h.getOperation().getName().equals("next")).findFirst().orElseThrow();
            var dispatch = new Dispatch(issued.getId(), "next", toProto(9L), new Managed("v1", 1, 11100));
            assertEquals(new Applied<>(state, List.of(dispatch)), project(prior.state().toProto(), trigger, state));
            assertEquals(done.revision(), worker(store).resume(race.execution()).revision());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void policyRepairDoesNotWakeAPendingWait(String format) throws Exception {
        var store = new CheckpointStore(temp.resolve("state"), format);
        var host = worker(store);
        var root = host.run(null);
        var id = root.revision().executionId();
        host.suspend(id, InvalidPolicy);
        var cleared = host.revalidatePolicy(id);
        assertEquals(List.of("Wait"), host.describe(id).blockers());
        assertEquals(cleared.revision(), worker(store).resume(id).revision());
        assertEquals(root.state().toProto().getFramesList(), cleared.state().toProto().getFramesList());
    }

    // Protocol model for 013. Use real step candidates and codecs. The small test budgets,
    // diagnostic selection and deployment timeout setting below are future host inputs.
    private record Limits(int magnitudeBits, long snapshotBytes, long timeoutMillis) {
        Result<StepState> commit(StepProgram program, StepState prior, Envelope input) {
            var candidate = program.step(StepProtocol.request(prior, input.event(), input.timestamp()));
            assertEquals(1, candidate.getCommandsCount());
            // These fixtures expose the arithmetic intermediate as the pending command argument.
            var intermediate = candidate.getCommands(0).getArgument();
            assertTrue(intermediate.hasLongValue());
            if (BigInteger.valueOf(intermediate.getLongValue()).abs().bitLength() > magnitudeBits) {
                return suspend(program, prior, input, ResourceLimit, "core magnitude limit");
            }
            if (timeoutMillis <= 0) return suspend(program, prior, input, InvalidPolicy, "deployment timeout");
            try {
                Math.addExact(input.timestamp(), timeoutMillis);
            } catch (ArithmeticException overflow) {
                return suspend(program, prior, input, InvalidPolicy, "deployment deadline overflow");
            }
            if (encodedBytes(candidate) > snapshotBytes) {
                return suspend(program, prior, input, ResourceLimit, "encoder snapshot limit");
            }
            return StepProtocol.step(program, prior, input);
        }

        static long encodedBytes(StepResponse response) {
            // Decision 007 proposes an eight-byte frame around the complete response.
            return 8L + response.toByteArray().length;
        }

        private Blocked<StepState> suspend(StepProgram program, StepState prior, Envelope input,
                                          DurableWorker.HostBlocker blocker, String diagnostic) {
            if (input.event() instanceof Start start) {
                var deferred = new Start(start.executionId(), start.arguments(), List.of(blocker.name()), true);
                var admitted = program.step(StepProtocol.request(null, deferred, input.timestamp()));
                assertEquals(0, admitted.getCommandsCount());
                return new Blocked<>(admitted.getState(), diagnostic, new ResumeFromStart());
            }
            var suspended = program.step(StepProtocol.request(prior, new SetBlockers(List.of(blocker.name())), input.timestamp()));
            assertEquals(0, suspended.getCommandsCount());
            return new Blocked<>(suspended.getState(), diagnostic, new Retain(input.event()));
        }
    }

    @Test
    void modeledIntermediateLimitConsumesStartAndDiscardsSpeculativeWork() throws Exception {
        var program = StepProgram.load(StepProgram.compileModule("shop", """
                fn load(x: Int): Int {
                    let intermediate = x + 1;
                    dispatch("notify", intermediate);
                    intermediate - 1
                }
                """, "shop.load"));
        var start = new Start("root", List.of(toProto(255L)), List.of(), false);
        var input = new Envelope("root", "start", 100, start);
        var accepted = (Applied<StepState>) new Limits(9, 4096, 1000).commit(program, null, input);
        assertEquals(toProto(255L), accepted.state().getResult());
        assertEquals(toProto(256L), ((Dispatch) accepted.commands().getFirst()).argument());

        var blocked = (Blocked<StepState>) new Limits(8, 4096, 1000).commit(program, null, input);
        assertEquals("core magnitude limit", blocked.diagnostic());
        assertTrue(blocked.consumesInput());
        assertEquals(new ResumeFromStart(), blocked.retry());
        assertTrue(commands(input, blocked).isEmpty());
        var saved = StepState.parseFrom(blocked.state().toByteArray());
        program.validate(saved);
        assertEquals(List.of("ResourceLimit"), saved.getBlockersList());
        assertEquals(0, saved.getOperationsCount());
        assertEquals(start.arguments(), saved.getStart().getArgumentsList());
        assertEquals(start.executionId(), saved.getExecutionId());
        assertEquals(input.timestamp(), saved.getCreatedAt());
        assertInstanceOf(Rejected.class, StepProtocol.step(program, saved, input));
        var canceled = (Applied<StepState>) StepProtocol.step(program, saved, new Cancel(), 200);
        assertTrue(canceled.state().hasCanceled());
        assertTrue(canceled.commands().isEmpty());
    }

    @Test
    void modeledEncodedLimitAndInvalidPolicyRetainTheReplyAtItsOriginalPosition() throws Exception {
        var program = StepProgram.load(StepProgram.compile("""
                let value: Int | Failure = await dispatch("load", 1);
                await dispatch("notify", value catch return);
                """));
        var start = new Start("root", List.of(), List.of(), false);
        var waiting = (Applied<StepState>) StepProtocol.step(program, null, start, 100);
        var reply = new Completion(waiting.commands().getFirst().operationId(), toProto(7L));
        var input = new Envelope("root", "reply", 200, reply);
        var prior = waiting.state();
        var candidate = program.step(StepProtocol.request(prior, reply, input.timestamp()));
        var size = Limits.encodedBytes(candidate);
        assertTrue(size > Limits.encodedBytes(StepResponse.newBuilder().setState(prior).build()));
        var exact = new Limits(8, size, Long.MAX_VALUE - input.timestamp());
        var accepted = (Applied<StepState>) exact.commit(program, prior, input);
        assertEquals(1, commands(input, accepted).size());
        assertEquals(candidate.getState(), accepted.state());

        for (var limit : List.of(new Limits(8, size - 1, 1000), new Limits(8, size, 0),
                new Limits(8, size, Long.MAX_VALUE - input.timestamp() + 1))) {
            var result = (Blocked<StepState>) limit.commit(program, prior, input);
            assertFalse(result.consumesInput());
            assertEquals(new Retain(reply), result.retry());
            assertTrue(commands(input, result).isEmpty());
            var reopened = StepState.parseFrom(result.state().toByteArray());
            program.validate(reopened);
            assertEquals(prior, reopened.toBuilder().clearBlockers().build());
            if (limit.snapshotBytes() < size) {
                assertEquals(List.of("ResourceLimit"), reopened.getBlockersList());
                assertEquals("encoder snapshot limit", result.diagnostic());
            } else {
                assertEquals(List.of("InvalidPolicy"), reopened.getBlockersList());
                assertEquals(limit.timeoutMillis() == 0 ? "deployment timeout" : "deployment deadline overflow",
                        result.diagnostic());
                var repaired = (Applied<StepState>) StepProtocol.step(program, reopened, new SetBlockers(List.of()), 900);
                assertTrue(repaired.commands().isEmpty());
                assertEquals(accepted, exact.commit(program, repaired.state(), input));
            }
        }
    }
}
