package com.relang.nodes;

import org.junit.jupiter.api.Test;

import static com.relang.nodes.TransitionEngine.*;
import static org.junit.jupiter.api.Assertions.*;

class TransitionEngineTest {
    @Test
    void oneResolutionSettlesEveryAliasBeforeTheContinuationRuns() {
        var table = new AwaitableTable();
        table.beginManaged("execution", 100);
        var shared = table.pending();
        var group = table.combine(true, shared, shared);
        assertFalse(advance(table, group.getId(), false, false, Trigger.RESUME,
                () -> fail("premature wake"), () -> false));
        assertTrue(resolve(shared, 7L));
        var order = table.resolutionCount();
        assertFalse(resolve(shared, 7L));
        assertThrows(IllegalArgumentException.class, () -> resolve(shared, 9L));
        assertEquals(order, table.resolutionCount());
        assertTrue(advance(table, group.getId(), false, false, Trigger.RESOLUTION,
                group::isResolved, () -> fail("ready wait was parked")));
    }

    @Test
    void aReadyWaitStillRequiresHostPermissionAndASettledAttempt() {
        var table = new AwaitableTable();
        table.beginManaged("execution", 100);
        var wait = table.timer(new ReLangTimestamp(100));
        assertTrue(table.fireDue(wait, 100));
        var request = table.request("send", 7L, 1, new ReLangDuration(200));
        var attempt = request.operation().begin(100, "attempt");
        assertFalse(advance(table, wait.getId(), false, false, Trigger.RESOLUTION,
                () -> fail("uncertain delivery"), () -> false));
        request.operation().withdrawUnsent(attempt);
        assertFalse(advance(table, wait.getId(), false, true, Trigger.RESUME,
                () -> fail("blocked"), () -> false));
        assertTrue(advance(table, wait.getId(), false, false, Trigger.RESUME,
                () -> true, () -> fail("ready")));
    }

    @Test
    void onlyAnExplicitResumeAdvancesAManualCheckpoint() {
        var table = new AwaitableTable();
        table.beginStep("execution", 100);
        for (var event : Trigger.values()) {
            assertFalse(advance(table, null, true, false, event, () -> fail("closed"), () -> false));
        }
        assertFalse(advance(table, null, false, false, Trigger.RESOLUTION, () -> fail("late reply"), () -> false));
        assertFalse(advance(table, null, false, false, Trigger.DEFER, () -> fail("deferred"), () -> false));
        assertTrue(advance(table, null, false, false, Trigger.RESUME, () -> true, () -> fail("parked")));
        assertThrows(IllegalArgumentException.class, () ->
                advance(table, "missing", false, false, Trigger.RESUME, () -> true, () -> false));
    }
}
