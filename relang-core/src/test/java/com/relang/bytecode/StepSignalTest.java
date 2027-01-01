package com.relang.bytecode;

import com.relang.nodes.*;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StepSignalTest {
    private static byte[] approval() throws IOException {
        return StepProgram.compileModule("approval", Files.readString(Path.of("../examples/signals/approval.relang")),
                "approval.decide");
    }

    private static StepResponse send(byte[] module, StepRequest.Builder request) throws IOException {
        return StepWire.response(StepProgram.load(module).step(StepWire.request(request.build())));
    }

    private static StepRequest.Builder event(StepState state) {
        return StepRequest.newBuilder().setState(state).setNowMillis(3);
    }

    private static SignalAccepted.Builder signal(String id, ReLangRecord value) {
        return SignalAccepted.newBuilder().setExecutionId("job").setSignalId(id).setType(value.getTypeName())
                .setValue(StateValueCodec.toProto(value));
    }

    private static SignalAccepted.Builder decision(String id, boolean approved) {
        return signal(id, new ReLangRecord("Approval", Map.of("approved", approved, "reviewer", "Sam")));
    }

    private static SignalMatched.Builder match(StepState state, String id, int index) {
        return SignalMatched.newBuilder().setSignalId(id).setOperationId(state.getReceives(index).getOperationId());
    }

    @Test
    void earlySignalCommitsBeforeMatchAndRemainsDeduplicatedAfterClosure() throws Exception {
        var module = approval();
        var initial = send(module, StepRequest.newBuilder().setStart("job").setDeferStart(true)).getState();
        for (boolean approved : List.of(true, false)) {
            var input = decision("a", approved);
            var accepted = send(module, event(initial).setSignalAccepted(input));
            assertEquals("a", accepted.getAcceptedSignalId());
            assertTrue(accepted.getState().hasStart());
            var waiting = send(module, event(accepted.getState()).setResume(Continue.getDefaultInstance())).getState();
            assertTrue(waiting.getSignals(0).getConsumedBy().isEmpty());
            assertEquals(86400003, waiting.getTimers(0).getCommand().getDeadlineMillis());
            var delivery = match(waiting, "a", 0);
            var result = send(module, event(waiting).setSignalMatched(delivery));
            assertEquals(approved ? "approved" : "declined", result.getState().getResult().getStringValue());
            assertEquals(1, result.getWithdrawnTimerIdsCount());
            var duplicate = send(module, event(result.getState()).setSignalAccepted(input));
            assertEquals(result.getState(), duplicate.getState());
            assertEquals("a", duplicate.getAcceptedSignalId());
            assertEquals(result.getState(), send(module, event(result.getState()).setSignalMatched(delivery)).getState());
            for (var rejected : List.of(decision("a", !approved), decision("b", true))) {
                assertEquals("REJECTED_COMPLETION", send(module, event(result.getState()).setSignalAccepted(rejected)).getEventRefused());
            }
        }
    }

    @Test
    void badTargetTagAndOversizedNestedIntegerCannotReserveAnId() throws Exception {
        var source = """
                type Payload { n: Int }
                signal Reply { payload: Payload }
                fn main() = await receive<Reply>()
                """;
        var module = StepProgram.compileModule("demo", source, "demo.main");
        var waiting = send(module, StepRequest.newBuilder().setStart("job")
                .setIntegerProfile(IntegerLimits.defaults().toBuilder().setMagnitudeBits(64))).getState();
        var value = new ReLangRecord("Reply", Map.of("payload", new ReLangRecord("Payload", Map.of("n", 42L))));
        for (var bad : List.of(signal("A", value).setExecutionId("other"), signal("A", value).setType("Payload"),
                decision("A", true).setType("Reply"))) {
            assertThrows(StepException.class, () -> send(module, event(waiting).setSignalAccepted(bad)));
        }
        var huge = new ReLangRecord("Reply", Map.of("payload",
                new ReLangRecord("Payload", Map.of("n", WideInt.compact(BigInteger.ONE.shiftLeft(100))))));
        var rejected = send(module, event(waiting).setSignalAccepted(signal("A", huge)));
        assertFalse(rejected.hasState());
        assertEquals("signal.payload.n", rejected.getResourceLimit().getLocation());
        assertEquals("reject", rejected.getResourceLimit().getDisposition());
        var accepted = send(module, event(waiting).setSignalAccepted(signal("A", value))).getState();
        var result = send(module, event(accepted).setSignalMatched(match(accepted, "A", 0)));
        assertEquals(StateValueCodec.toProto(value), result.getState().getResult());
    }

    @Test
    void oneMatchCanWithdrawTheSecondBeforeTheNextMessage() throws Exception {
        var module = StepProgram.compile("""
                signal Approval { approved: Bool, reviewer: String }
                let first = receive<Approval>()
                let second = receive<Approval>()
                await first
                second.cancel()
                await receive<Approval>()
                """);
        var start = send(module, StepRequest.newBuilder().setStart("job")).getState();
        var a = send(module, event(start).setSignalAccepted(decision("a", true))).getState();
        var b = send(module, event(a).setSignalAccepted(decision("b", false))).getState();
        for (var outOfOrder : List.of(match(b, "a", 1), match(b, "b", 0))) {
            assertEquals("REJECTED_COMPLETION", send(module, event(b).setSignalMatched(outOfOrder)).getEventRefused());
        }
        var one = send(module, event(b).setSignalMatched(match(b, "a", 0))).getState();
        assertTrue(one.getReceives(1).hasCanceledAt());
        assertTrue(one.getSignals(1).getConsumedBy().isEmpty());
        assertEquals(match(one, "b", 2).build(), StepProgram.nextSignal(one));
        var done = send(module, event(one).setSignalMatched(StepProgram.nextSignal(one))).getState();
        assertEquals(decision("b", false).getValue(), done.getResult());
        StepProgram.load(module).validate(done);
        var swapped = done.toBuilder();
        swapped.getSignalsBuilder(0).setConsumedBy(done.getReceives(2).getOperationId());
        swapped.getSignalsBuilder(1).setConsumedBy(done.getReceives(0).getOperationId());
        assertThrows(StepException.class, () -> StepProgram.load(module).validate(swapped.build()));
        var forged = done.toBuilder();
        forged.getSignalsBuilder(0).setConsumedBy(done.getReceives(1).getOperationId());
        assertThrows(StepException.class, () -> StepProgram.load(module).validate(forged.build()));
    }

    @Test
    void replayPanicCommitsTheInputWithoutPublishingNewRegistrations() throws Exception {
        var module = StepProgram.compile("""
                signal Ready {}
                await (receive<Ready>() or timer(1ms))
                let neverPublished = receive<Ready>()
                1 / 0
                """);
        var first = send(module, StepRequest.newBuilder().setStart("job")).getState();
        var saved = send(module, event(first).setSignalAccepted(signal("A", new ReLangRecord("Ready", Map.of())))).getState();
        var delivery = match(saved, "A", 0);
        var panic = send(module, event(saved).setSignalMatched(delivery)).getState();
        assertTrue(panic.hasPanic());
        assertEquals(1, panic.getReceivesCount());
        assertEquals(delivery.getOperationId(), panic.getSignals(0).getConsumedBy());
        var terminal = StepResponse.newBuilder().setTerminalPanic(panic.getPanic())
                .setSettledSignal(delivery.setMatchedAt(3)).build();
        var program = StepProgram.load(module);
        var closed = program.closePanic(saved, StepWire.response(StepWire.frame(terminal)));
        assertEquals(panic, closed);
        program.validate(closed);
        assertThrows(StepException.class, () -> send(module, event(saved).setSignalMatched(delivery)));
    }

    @Test
    void bothWithdrawalsResolveTheRaceAsOrFailed() throws Exception {
        var module = StepProgram.compile("""
                signal Approval { approved: Bool }
                let approval = receive<Approval>()
                let cutoff = timer(24h)
                let decision = approval or cutoff
                await timer(1ms)
                approval.cancel()
                cutoff.cancel()
                await decision
                """);
        var first = send(module, StepRequest.newBuilder().setStart("job")).getState();
        var done = send(module, event(first).setTimerFired(TimerFired.newBuilder()
                .setOperationId(first.getTimers(1).getCommand().getOperationId()).setFiredAt(1))).getState();
        assertEquals("OrFailed", done.getResult().getFailure().getTypeName());
        StepProgram.load(module).validate(done);
    }

    @Test
    void admissionReservesPendingJoinDepthWithoutRevokingEarlierReceipts() throws Exception {
        for (int timers : List.of(46, 47)) {
            var module = StepProgram.compile("""
                    signal Approval { approved: Bool, reviewer: String }
                    let a = receive<Approval>()
                    await (a%s)
                    42
                    """.formatted(" and timer(1ms)".repeat(timers)));
            var first = send(module, StepRequest.newBuilder().setStart("job").setDeferStart(true)).getState();
            var early = send(module, event(first).setSignalAccepted(decision("early", true))).getState();
            var waiting = send(module, event(early).setResume(Continue.getDefaultInstance())).getState();
            var duplicate = send(module, event(waiting).setSignalAccepted(decision("early", true)));
            assertEquals("early", duplicate.getAcceptedSignalId());
            assertEquals(waiting, duplicate.getState());
            // The first buffered message owns the only deep slot. A later one cannot reach it.
            assertEquals("later", send(module, event(waiting).setSignalAccepted(decision("later", true))).getAcceptedSignalId());
            var empty = send(module, event(first).setResume(Continue.getDefaultInstance())).getState();
            var fresh = event(empty).setSignalAccepted(decision("fresh", true));
            if (timers == 47) {
                assertEquals(StepException.Kind.TOO_LARGE, assertThrows(StepException.class, () -> send(module, fresh)).kind());
            } else {
                assertEquals("fresh", send(module, fresh).getAcceptedSignalId());
            }
        }
    }
}
