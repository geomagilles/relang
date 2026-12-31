package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepTimerTest {
    private static StepResponse start(byte[] module, long time) throws IOException {
        return StepProgram.load(module).step(StepRequest.newBuilder().setStart("clock").setNowMillis(time).build());
    }

    private static StepResponse fire(byte[] module, StepState state, int index, long firedAt, long now) throws IOException {
        var event = new TimerFired(state.getTimers(index).getCommand().getOperationId(), firedAt);
        var request = StepProtocol.request(state, event, now);
        assertEquals(event, StepProtocol.event(request));
        return StepWire.response(StepProgram.load(module).step(StepWire.request(request)));
    }

    @Test
    void rejectsConflictingOrEmptyTimerCommands() throws IOException {
        var waiting = start(StepProgram.compile("await timer(1ms);"), 0);
        var timer = waiting.getTimers(0);
        for (var invalid : List.of(waiting.toBuilder().addTimers(timer),
                waiting.toBuilder().addWithdrawnTimerIds(" "),
                waiting.toBuilder().addWithdrawnTimerIds("old").addWithdrawnTimerIds("old"),
                waiting.toBuilder().addWithdrawnTimerIds(timer.getOperationId()))) {
            assertThrows(StepException.class, () -> StepWire.response(StepWire.frame(invalid.build())));
        }
    }

    @Test
    void zeroDurationNeedsAnExplicitEvent() throws IOException {
        var module = StepProgram.compile("await timer(0ms);");
        var first = start(module, 0);
        var saved = first.getState();
        assertTrue(saved.hasCheckpoint());
        assertEquals(0, first.getTimers(0).getDeadlineMillis());
        var program = StepProgram.load(module);
        for (var event : List.of(new Resume(), new Tick(100, List.of()))) {
            var next = program.step(StepProtocol.request(saved, event, 100));
            assertEquals(saved, next.getState());
            assertEquals(0, next.getTimersCount());
        }
        var result = fire(module, saved, 0, 0, 100).getState().getResult();
        assertTrue(result.hasTimestampMillis());
        assertEquals(0, result.getTimestampMillis());
    }

    @Test
    void keepsFiringTimeSeparateFromGuestClockAndDoesNotRearmAliases() throws IOException {
        var module = StepProgram.compile("""
                let before = now()
                let alarm = timer(1m)
                let stamp = await alarm
                await alarm
                let past = timer(before)
                await past
                (stamp & now())
                """);
        var first = start(module, 10);
        assertEquals(60010, first.getTimers(0).getDeadlineMillis());
        assertFalse(fire(module, first.getState(), 0, 60009, 90000).getEventRefused().isEmpty());
        var second = fire(module, first.getState(), 0, 60011, 90000);
        assertEquals(1, second.getTimersCount());
        assertEquals(10, second.getTimers(0).getDeadlineMillis());
        assertEquals(second.getState(), fire(module, second.getState(), 0, 60011, 90001).getState());
        assertFalse(fire(module, second.getState(), 0, 60012, 90001).getEventRefused().isEmpty());
        var done = fire(module, second.getState(), 1, 90005, 90010).getState();
        StepProgram.load(module).validate(done);
        assertEquals(60011, done.getResult().getProductValue().getComponents(0).getTimestampMillis());
        assertEquals(90010, done.getResult().getProductValue().getComponents(1).getTimestampMillis());
    }

    @Test
    void checksCreationBeforeAllocation() throws IOException {
        var overflow = start(StepProgram.compile("await timer(9223372036854775807ms)"), 1);
        assertEquals("TIME_OVERFLOW", overflow.getState().getPanic().getCode());
        assertEquals(0, overflow.getState().getNextOperation());
        assertEquals(0, overflow.getTimersCount());
        var maximum = start(StepProgram.compile("await timer(9223372036854775806ms)"), 1);
        assertEquals(Long.MAX_VALUE, maximum.getTimers(0).getDeadlineMillis());
    }

    @Test
    void resolvesInDeliveryOrderAndWithdrawsPendingTimersAtClosure() throws IOException {
        var module = StepProgram.compile("""
                let a = timer(1ms)
                let b = timer(1ms)
                let pending = timer(1ms)
                let race = a or b
                await timer(1ms)
                await race
                """);
        var first = start(module, 0);
        var b = first.getTimers(1).getOperationId();
        var second = fire(module, first.getState(), 1, 1, 2);
        var third = fire(module, second.getState(), 0, 1, 3);
        assertEquals(b, third.getState().getJoins(0).getWinner());
        assertEquals(1, third.getState().getTimers(1).getResolutionOrder());
        assertEquals(2, third.getState().getTimers(0).getResolutionOrder());
        var done = fire(module, third.getState(), 3, 5, 6);
        assertEquals(List.of(first.getTimers(2).getOperationId()), done.getWithdrawnTimerIdsList());
        StepProgram.load(module).validate(done.getState());
        assertFalse(fire(module, done.getState(), 2, 7, 7).getEventRefused().isEmpty());
    }

    @Test
    void rejectsTamperedTimerAndPreservesCancellationAcrossRestore() throws IOException {
        var module = StepProgram.compile("""
                let alarm = timer(1m)
                await timer(1ms)
                alarm.cancel()
                await timer(1ms)
                await alarm
                """);
        var saved = start(module, 5).getState();
        var changed = saved.toBuilder();
        changed.getTimersBuilder(0).getCommandBuilder().setDeadlineMillis(1);
        assertThrows(StepException.class, () -> StepProgram.load(module).validate(changed.build()));
        var second = fire(module, saved, 1, 6, 8);
        assertEquals(List.of(saved.getTimers(0).getCommand().getOperationId()), second.getWithdrawnTimerIdsList());
        var done = fire(module, second.getState(), 2, 10, 11).getState();
        assertEquals("ActionCanceled", done.getResult().getFailure().getTypeName());
        StepProgram.load(module).validate(done);
    }

    @Test
    void projectsCommandsAndReleasesInCreationOrder() throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                let alarm = timer(1m)
                let work = dispatch("echo", 1)
                await (alarm and work)
                """));
        var result = StepProtocol.step(program, null, new Start("clock", List.of(), List.of(), false), 0);
        var started = assertInstanceOf(Applied.class, result);
        var state = (StepState) started.state();
        var timerId = state.getTimers(0).getCommand().getOperationId();
        var workId = state.getOperations(0).getCommand().getOperationId();
        assertEquals(new RegisterTimer(timerId, 60000), started.commands().getFirst());
        assertInstanceOf(Dispatch.class, started.commands().getLast());
        var canceled = assertInstanceOf(Applied.class, StepProtocol.step(program, state, new Cancel(), 1));
        assertEquals(List.of(new Release(timerId), new RequestCancellation(workId)), canceled.commands());
        program.validate((StepState) canceled.state());
    }

    @Test
    void terminalPanicReplaysOnlyTheCommittedFiringAndRace() throws IOException {
        var module = StepProgram.compile("""
                await (timer(1ms) or timer(2ms))
                let neverPublished = timer(3ms)
                1 / 0
                """);
        var saved = start(module, 0).getState();
        var panic = fire(module, saved, 0, 1, 4);
        assertTrue(panic.getState().hasPanic());
        assertEquals(2, panic.getState().getTimersCount());
        assertEquals(0, panic.getTimersCount());
        var terminal = StepResponse.newBuilder().setTerminalPanic(panic.getState().getPanic())
                .setSettledTimer(com.relang.proto.StepProtos.TimerFired.newBuilder()
                        .setOperationId(saved.getTimers(0).getCommand().getOperationId()).setFiredAt(1)).build();
        var program = StepProgram.load(module);
        var closed = program.closePanic(saved, StepWire.response(StepWire.frame(terminal)));
        assertEquals(panic.getState(), closed);
        program.validate(closed);
        var invalid = terminal.toBuilder().addTimers(saved.getTimers(0).getCommand()).build();
        assertThrows(StepException.class, () -> StepWire.response(StepWire.frame(invalid)));
    }
}
