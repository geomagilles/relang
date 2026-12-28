package com.relang.execution;

import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepProtocol;
import com.relang.execution.ExecutionProtocol.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.relang.execution.ExecutionProtocol.commands;
import static org.junit.jupiter.api.Assertions.*;

/** Model the runner's identity store in memory and exercise actual compiled command batches. */
class RunnerIdentityTest {
    private record Claim(Envelope start, boolean closed) {}
    private record ProviderKey(String namespace, CommandId command) {}
    private record Registry(String namespace, ConcurrentHashMap<String, Claim> claims) {
        Registry(String namespace) { this(namespace, new ConcurrentHashMap<>()); }

        boolean start(Envelope input) {
            return claims.putIfAbsent(input.executionId(), new Claim(input, false)) == null;
        }

        Registry reopen() { return new Registry(namespace, new ConcurrentHashMap<>(claims)); }

        ProviderKey key(CommandId id) { return new ProviderKey(namespace, id); }
    }

    private static Envelope start(String execution, String eventId) {
        return new Envelope(execution, eventId, 10, new Start(execution, List.of(), List.of(), false));
    }

    @Test
    void competingStartsLeaveOnePermanentClaimAcrossFailover() throws Exception {
        var store = new Registry("east");
        var starts = List.of(start("X", "first"), start("X", "second"));
        var ready = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var attempts = starts.stream().map(input -> pool.submit(() -> {
                ready.await(5, TimeUnit.SECONDS);
                return store.start(input);
            })).toList();
            var first = attempts.getFirst().get(10, TimeUnit.SECONDS);
            assertNotEquals(first, attempts.getLast().get(10, TimeUnit.SECONDS));
            var winner = first ? starts.getFirst() : starts.getLast();
            var reopened = store.reopen();
            assertEquals(Map.of("X", new Claim(winner, false)), reopened.claims());
            assertFalse(reopened.start(start("X", "third")));
            reopened.claims().put("X", new Claim(winner, true));
            var replacement = reopened.reopen();
            assertFalse(replacement.start(start("X", "fourth")));
            assertEquals(Map.of("X", new Claim(winner, true)), replacement.claims());
        }
    }

    private static String eventId(String producer, String kind, String sourceId) {
        return producer.length() + ":" + producer + kind.length() + ":" + kind + sourceId;
    }

    @Test
    void producerIdsAndCompiledCommandKeysRemainScopedAcrossFailover() throws Exception {
        var id = eventId("bank", "start", "42");
        assertNotEquals(id, eventId("runner", "start", "42"));
        assertNotEquals(id, eventId("bank", "resume", "42"));
        assertNotEquals(eventId("a/b", "c", "42"), eventId("a", "b/c", "42"));
        var module = StepProgram.compile("await dispatch(\"pay\", 7);");
        var east = new Registry("east");
        var west = new Registry("west");
        var x = start("X", id);
        var y = start("Y", id);
        assertTrue(east.start(x));
        assertTrue(east.start(y));
        assertTrue(west.start(x));
        var keys = new ConcurrentHashMap<ProviderKey, String>();
        for (var host : List.of(east, west)) {
            for (var claim : host.claims().values()) {
                var input = claim.start();
                var result = StepProtocol.step(StepProgram.load(module), null, input);
                var issued = commands(input, result).getFirst();
                assertEquals(new CommandId(input.executionId(), id, 0), issued.id());
                assertNull(keys.putIfAbsent(host.key(issued.id()), issued.command().operationId()));
            }
        }
        assertEquals(3, keys.size());
        for (var host : List.of(east.reopen(), west.reopen())) {
            var input = host.claims().get("X").start();
            var result = StepProtocol.step(StepProgram.load(module), null, input);
            var replay = commands(input, result).getFirst();
            assertEquals(replay.command().operationId(), keys.get(host.key(replay.id())));
        }
    }
}
