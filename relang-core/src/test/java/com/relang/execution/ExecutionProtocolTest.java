package com.relang.execution;

import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepProtocol;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.nodes.ExecutionDescription;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionProtocolTest {
    private static final LocalValue SEVEN = LocalValue.newBuilder().setLongValue(7).build();

    @Test
    void logicalBatchAndStartAreIndependentOfMutableHostBuffers() {
        var values = new ArrayList<>(List.of(SEVEN));
        var reasons = new ArrayList<>(List.of("InvalidPolicy"));
        var start = new Start("root", values, reasons, true);
        var update = new SetBlockers(reasons);
        values.clear();
        reasons.clear();
        assertEquals(List.of(SEVEN), start.arguments());
        assertEquals(List.of("InvalidPolicy"), start.blockers());
        assertEquals(start.blockers(), update.blockers());

        var batch = new ArrayList<Command>();
        var first = new Dispatch("1", "echo", SEVEN, new External());
        var second = new RegisterTimer("2", 100);
        batch.add(first);
        batch.add(second);
        var result = new Applied<>(start, batch);
        batch.clear();
        assertEquals(List.of(first, second), result.commands());
        assertThrows(UnsupportedOperationException.class, () -> result.commands().clear());
        assertTrue(result.consumesInput());
        assertThrows(IllegalArgumentException.class, () -> new EvidenceCommitted<>(start, "failed", List.of(first)));
        assertThrows(IllegalArgumentException.class, () -> new EvidenceCommitted<>(start, "failed", List.of(second)));
    }

    @Test
    void interruptionBeforeFirstWaitConsumesStartAndKeepsTheValidatedRoot() throws IOException {
        var module = StepProgram.compileModule("shop", "fn f(x: Int): Int = x + 1", "shop.f");
        var program = StepProgram.load(module);
        var start = new Start("root", List.of(SEVEN), List.of(), true);
        var admitted = (Applied<StepState>) StepProtocol.step(program, null, start, 10);
        assertTrue(admitted.commands().isEmpty());

        // Model the resource verdict. Budget enforcement and profile replacement belong to 013.
        var saved = admitted.state().toBuilder().addBlockers("ResourceLimit").build();
        var blocked = new Blocked<>(saved, "budget exceeded", new ResumeFromStart());
        assertTrue(blocked.consumesInput());
        assertEquals("budget exceeded", blocked.diagnostic());
        assertThrows(IllegalArgumentException.class, () -> new Retain(start));
        var reopened = StepState.parseFrom(blocked.state().toByteArray());
        var fresh = StepProgram.load(module);
        fresh.validate(reopened);
        // Only a generic description can be regenerated from a stored reason today.
        var diagnostics = ExecutionDescription.diagnostics(reopened.getBlockersList());
        assertEquals(1, diagnostics.size());
        assertTrue(diagnostics.getFirst().contains("profile"));
        assertNotEquals(blocked.diagnostic(), diagnostics.getFirst());
        assertEquals("root", reopened.getExecutionId());
        assertEquals(10, reopened.getCreatedAt());
        assertEquals(start.arguments(), reopened.getStart().getArgumentsList());
        assertInstanceOf(Rejected.class, StepProtocol.step(fresh, reopened, start, 20));
        assertEquals(new Applied<>(saved, List.of()), StepProtocol.step(fresh, reopened, new Resume(), 20));
        var canceled = (Applied<StepState>) StepProtocol.step(fresh, reopened, new Cancel(), 20);
        assertTrue(canceled.state().hasCanceled());

        // Stand in for a future compatible profile change. SetBlockers cannot clear ResourceLimit.
        var cleared = reopened.toBuilder().clearBlockers().build();
        var resumed = (Applied<StepState>) StepProtocol.step(fresh, cleared, new Resume(), 30);
        assertEquals(8, resumed.state().getResult().getLongValue());
        assertEquals(10, resumed.state().getCreatedAt());
        assertEquals("root", resumed.state().getExecutionId());
        assertTrue(resumed.commands().isEmpty());
    }

    @Test
    void aLaterBlockRetainsTheOriginalEventWhileAProvenReceiptCommits() throws IOException {
        var program = StepProgram.load(StepProgram.compile("await dispatch(\"echo\", 7);"));
        var start = new Start("root", List.of(), List.of(), false);
        var waiting = (Applied<StepState>) StepProtocol.step(program, null, start, 10);
        var reply = new Completion(waiting.commands().getFirst().operationId(), SEVEN);
        var saved = waiting.state().toBuilder().addBlockers("ResourceLimit").build();
        var blocked = new Blocked<>(saved, "budget exceeded", new Retain(reply));
        assertFalse(blocked.consumesInput());
        assertEquals(new Retain(reply), blocked.retry());
        assertEquals(waiting.state(), blocked.state().toBuilder().clearBlockers().build());
        assertFalse(new Rejected<>("wrong type").consumesInput());
        assertTrue(new EvidenceCommitted<>("receipt", "guest failed").consumesInput());
    }
}
