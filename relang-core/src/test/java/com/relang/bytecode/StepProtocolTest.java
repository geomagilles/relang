package com.relang.bytecode;

import com.google.protobuf.UnknownFieldSet;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static com.relang.bytecode.StepProtocol.*;
import static org.junit.jupiter.api.Assertions.*;

class StepProtocolTest {
    private static final Start START = new Start("job", List.of(), List.of(), false);
    private static final Path QUEUED = Path.of("../conformance/events/queued/program.re");

    private static LocalValue number(long n) {
        return LocalValue.newBuilder().setLongValue(n).build();
    }

    private static Applied<StepState> apply(StepProgram program, StepState previous, Event event, long time)
            throws IOException {
        assertTrue(supports(event));
        var bytes = request(previous, event, time).toByteArray();
        var parsed = StepRequest.parseFrom(bytes);
        assertEquals(event, event(parsed));
        assertArrayEquals(bytes, request(parsed.hasState() ? parsed.getState() : null, event(parsed),
                parsed.getNowMillis()).toByteArray());
        var result = step(program, previous, event, time);
        if (result instanceof Applied<StepState> applied) return applied;
        return fail(result.toString());
    }

    private static Completion echo(Command command) {
        var dispatch = assertInstanceOf(Dispatch.class, command);
        return new Completion(dispatch.operationId(), dispatch.argument());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void onlySevenIssuesTheThirdCommandInEitherReplyOrder(boolean fiveFirst) throws IOException {
        var module = StepProgram.compile(Files.readString(QUEUED));
        var program = StepProgram.load(module);
        var start = apply(program, null, START, 1);
        var seven = echo(start.commands().get(0));
        var five = echo(start.commands().get(1));
        assertEquals(List.of(new Dispatch(seven.operationId(), "echo", number(7), new External()),
                new Dispatch(five.operationId(), "echo", number(5), new External())), start.commands());

        var prior = start.state();
        assertInstanceOf(Rejected.class, step(program, prior, START, 2));
        assertInstanceOf(Rejected.class, step(program, prior, new Completion("unknown", number(7)), 2));
        var first = replay(module, prior, new Envelope("job", "first", 10, fiveFirst ? five : seven));
        var restored = StepState.parseFrom(first.state().toByteArray());
        var second = replay(module, restored, new Envelope("job", "second", 11, fiveFirst ? seven : five));
        assertEquals(fiveFirst ? 2 : 1, second.state().getOperations(0).getResolutionOrder());
        assertEquals(fiveFirst ? 1 : 2, second.state().getOperations(1).getResolutionOrder());
        assertEquals(2, prior.getOperationsCount());
        assertTrue((fiveFirst ? first : second).commands().isEmpty());
        var emitted = (fiveFirst ? second : first).commands();
        var third = echo(emitted.getFirst());
        assertEquals(List.of(new Dispatch(third.operationId(), "echo", number(700), new External())), emitted);
        assertEquals(fiveFirst ? 11 : 10, second.state().getOperations(2).getCreatedAt());

        var duplicate = apply(program, second.state(), seven, 12);
        assertEquals(new Applied<>(second.state(), List.of()), duplicate);
        var conflict = new Completion(seven.operationId(), number(8));
        assertInstanceOf(Rejected.class, step(program, duplicate.state(), conflict, 13));
        var done = replay(module, duplicate.state(), new Envelope("job", "third", 14, third));
        assertEquals(number(705), done.state().getResult());
        assertTrue(done.commands().isEmpty());
    }

    @Test
    void replayPreservesEventTimeAliasesAndTheOutstandingWait() throws IOException {
        var bytes = StepProgram.compile("""
                let h = dispatch("echo", (self.createdAt & now()));
                let alias = h;
                await dispatch("gate", 1);
                let result = await alias;
                dispatch("notify", (h.resolvedAt() & now()));
                result
                """);
        var program = StepProgram.load(bytes);
        var blocked = apply(program, null, new Start("job", List.of(), List.of("InvalidPolicy"), false), 3);
        assertEquals(blocked, apply(program, blocked.state(), new Resume(), 9));
        var ready = apply(program, blocked.state(), new SetBlockers(List.of()), 10);
        var start = replay(bytes, ready.state(), new Envelope("job", "run", 11, new Resume()));
        var command = assertInstanceOf(Dispatch.class, start.commands().getFirst());
        var clocks = command.argument().getProductValue();
        assertEquals(3, clocks.getComponents(0).getTimestampMillis());
        assertEquals(11, clocks.getComponents(1).getTimestampMillis());

        var reply = new Envelope("job", "reply", 17, new Completion(command.operationId(), number(42)));
        var suspended = apply(program, start.state(), new SetBlockers(List.of("InvalidPolicy")), 12);
        var rejection = assertInstanceOf(Rejected.class, step(program, suspended.state(), reply));
        assertFalse(rejection.consumesInput());
        var cleared = apply(program, suspended.state(), new SetBlockers(List.of()), 19);
        var parked = replay(bytes, cleared.state(), reply);
        assertTrue(parked.commands().isEmpty());
        assertTrue(parked.state().hasCheckpoint());
        var gate = echo(start.commands().get(1));
        assertEquals(gate.operationId(), parked.state().getCheckpoint().getAwaitedHandleId());
        assertEquals(parked, step(program, parked.state(), reply));

        var done = replay(bytes, parked.state(), new Envelope("job", "gate", 23, gate));
        assertEquals(number(42), done.state().getResult());
        var observed = assertInstanceOf(Dispatch.class, done.commands().getFirst()).argument().getProductValue();
        assertEquals(17, observed.getComponents(0).getTimestampMillis());
        assertEquals(23, observed.getComponents(1).getTimestampMillis());
        var late = replay(bytes, done.state(), new Envelope("job", "late", 30, echo(done.commands().getFirst())));
        assertEquals(done.state().getResult(), late.state().getResult());
        assertEquals(3, late.state().getResolutionCount());
        assertTrue(late.commands().isEmpty());
        assertEquals(late, step(program, late.state(), reply));
    }

    private static Applied<StepState> replay(byte[] module, StepState previous, Envelope input) throws IOException {
        var original = previous.toByteArray();
        var result = step(StepProgram.load(module), previous, input);
        assertArrayEquals(original, previous.toByteArray());
        var retry = step(StepProgram.load(module), StepState.parseFrom(original), input);
        assertEquals(result, retry);
        if (result instanceof Applied<StepState> applied && retry instanceof Applied<StepState> replayed) {
            assertArrayEquals(applied.state().toByteArray(), replayed.state().toByteArray());
            return applied;
        }
        return fail(result.toString());
    }

    @Test
    void mistypedCustomReplyLeavesTheEngineInputAndCheckpointUntouched() throws IOException {
        var module = StepProgram.compile(Files.readString(QUEUED).replace("\"echo\"", "\"remote\""));
        var program = StepProgram.load(module);
        var start = apply(program, null, START, 0);
        var original = start.state().toByteArray();
        var valid = echo(start.commands().getFirst());
        var wrong = new Completion(valid.operationId(), LocalValue.newBuilder().setStringValue("wrong").build());
        var raw = StepWire.request(request(start.state(), wrong, 10));
        var failure = assertThrows(StepException.class, () -> program.step(raw));
        assertEquals(StepException.Kind.PROGRAM_FAILED, failure.kind());
        var rejection = assertInstanceOf(Rejected.class, step(program, start.state(), wrong, 10));
        assertFalse(rejection.consumesInput());
        assertTrue(rejection.diagnostic().startsWith("PROGRAM_FAILED"));
        assertArrayEquals(original, start.state().toByteArray());

        var fixed = apply(StepProgram.load(module), StepState.parseFrom(original), valid, 10);
        assertEquals(10, fixed.state().getOperations(2).getCreatedAt());
        assertEquals(number(700), echo(fixed.commands().getFirst()).value());
        var next = echo(start.commands().get(1));
        assertEquals(next.operationId(), fixed.state().getCheckpoint().getAwaitedHandleId());
        assertTrue(apply(program, fixed.state(), next, 11).commands().isEmpty());
    }

    @Test
    void deferredStartAndBlockerUpdatesPreserveTheNamedEntry() throws IOException {
        var module = StepProgram.compileModule("shop", "fn load(x: Int): Int = x;", "shop.load");
        var program = StepProgram.load(module);
        var start = new Start("shop-1", List.of(number(17)), List.of("InvalidPolicy", "ResourceLimit"), true);
        var saved = apply(program, null, start, 3);
        assertTrue(saved.commands().isEmpty());
        var state = StepState.parseFrom(saved.state().toByteArray());
        assertEquals(start.arguments(), state.getStart().getArgumentsList());
        assertEquals(start.executionId(), state.getExecutionId());
        assertEquals(program.id(), state.getModuleId());
        assertEquals(3, state.getCreatedAt());
        var update = new SetBlockers(List.of("ResourceLimit"));
        var blocked = apply(StepProgram.load(module), state, update, 5);
        assertEquals(update.blockers(), blocked.state().getBlockersList());
        assertTrue(blocked.commands().isEmpty());
        assertEquals(blocked, apply(program, blocked.state(), new Resume(), 6));
        assertTrue(apply(program, blocked.state(), new Cancel(), 7).state().hasCanceled());

        var deferred = apply(program, null, new Start("shop-2", start.arguments(), List.of(), true), 8);
        assertTrue(deferred.state().hasStart());
        assertEquals(number(17), apply(program, deferred.state(), new Resume(), 9).state().getResult());
    }

    @Test
    void neverPublishWorkWithdrawnDuringTheCreatingStep() throws IOException {
        var failed = StepProgram.load(StepProgram.compile("""
                let outcome = await dispatch("load", 1);
                dispatch("notify", 1);
                outcome
                """));
        var first = apply(failed, null, START, 0);
        var id = echo(first.commands().getFirst()).operationId();
        var failure = com.relang.nodes.ReLangFailure.dispatch("job", id, 1, "load", "offline");
        var result = apply(failed, first.state(), new Completion(id, com.relang.nodes.StateValueCodec.toProto(failure)), 1);
        assertTrue(result.state().getOperations(1).getCancellationRequested());
        assertEquals(List.of(), result.commands());
        var completed = StepProgram.load(StepProgram.compile("dispatch(\"notify\", 1); 7;"));
        var success = apply(completed, null, START, 0);
        assertEquals(number(7), success.state().getResult());
        assertEquals(1, success.commands().size());
        assertEquals(number(1), echo(success.commands().getFirst()).value());
    }

    @Test
    void projectsOneExplicitRequestAndSuppressesUnpublishedWithdrawals() throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                let gate = dispatch("gate", 1)
                let work = dispatch("work", 2)
                await gate
                let other = dispatch("other", 3)
                other.cancel()
                work.cancel()
                work.cancel()
                await work
                """));
        var start = apply(program, null, START, 0);
        var work = echo(start.commands().get(1));
        var canceling = apply(program, start.state(), echo(start.commands().getFirst()), 1);
        assertEquals(List.of(new RequestCancellation(work.operationId())), canceling.commands());
        var done = apply(program, canceling.state(), work, 2);
        assertTrue(done.commands().isEmpty());
        assertEquals(number(2), done.state().getResult());
    }

    @Test
    void cancellationIsProjectedOnceAndLateEvidenceLeavesTheOwnerClosed() throws IOException {
        var program = StepProgram.load(StepProgram.compile(Files.readString(QUEUED)));
        var start = apply(program, null, START, 0);
        var canceled = apply(program, start.state(), new Cancel(), 1);
        assertEquals(start.commands().stream().map(c -> new RequestCancellation(c.operationId())).toList(),
                canceled.commands());
        assertTrue(apply(program, canceled.state(), new Cancel(), 2).commands().isEmpty());
        var late = apply(program, canceled.state(), echo(start.commands().getFirst()), 3);
        assertTrue(late.state().hasCanceled());
        assertTrue(late.commands().isEmpty());
        assertFalse(late.state().getOperations(0).getReplyDigest().isEmpty());
    }

    @Test
    void signalPairRoundTripsAsSeparateProtocolEvents() throws IOException {
        var program = StepProgram.load(StepProgram.compile("signal Go {} await (receive<Go>() or timer(1s))"));
        var first = apply(program, null, START, 0);
        var receive = assertInstanceOf(RegisterReceive.class, first.commands().getFirst());
        var timer = assertInstanceOf(RegisterTimer.class, first.commands().getLast());
        var value = com.relang.nodes.StateValueCodec.toProto(new com.relang.nodes.ReLangRecord("Go", java.util.Map.of()));
        var accepted = apply(program, first.state(), new SignalAccepted("A", "Go", value), 2);
        assertTrue(accepted.commands().isEmpty());
        assertTrue(accepted.state().hasCheckpoint());
        var done = apply(program, accepted.state(), new SignalMatched(receive.operationId(), "A"), 3);
        assertEquals(value, done.state().getResult());
        assertEquals(List.of(new Release(timer.operationId())), done.commands());
    }

    @Test
    void compiledEventsNeverSilentlyDiscardUnsupportedData() throws IOException {
        var program = StepProgram.load(StepProgram.compile("await dispatch(\"load\", 1);"));
        var saved = apply(program, null, START, 0).state();
        for (var unsupported : List.<Event>of(new Confirmed("op", "a", number(1), "receipt"),
                new Invalidated("op", "a", "proof", true, true), new Withdrawn("op", "a"))) {
            assertFalse(supports(unsupported));
            assertInstanceOf(Rejected.class, step(program, saved, unsupported, 1));
        }

        var unknown = UnknownFieldSet.newBuilder().mergeVarintField(50, 1).build();
        var resume = request(saved, new Resume(), 1);
        for (var malformed : List.of(StepRequest.getDefaultInstance(), resume.toBuilder().clearState().build(),
                resume.toBuilder().setStart("second").build(), resume.toBuilder().setDeferStart(true).build(),
                resume.toBuilder().addArguments(number(1)).build(), resume.toBuilder().addBlockers("InvalidPolicy").build(),
                resume.toBuilder().setUnknownFields(unknown).build(),
                resume.toBuilder().setResume(Continue.newBuilder().setUnknownFields(unknown)).build())) {
            assertEquals(StepException.Kind.INVALID_REQUEST,
                    assertThrows(StepException.class, () -> event(malformed)).kind());
        }
    }
}
