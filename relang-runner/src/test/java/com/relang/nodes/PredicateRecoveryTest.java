package com.relang.nodes;

import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.*;

class PredicateRecoveryTest {
    @TempDir Path temp;

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void completingFindKeepsVisitedNotificationsEligibleAcrossRestart(String format) throws Exception {
        var source = Source.create("relang", """
                [1, 2, 3].find {
                    request("notify", it, 1, 10s)
                    let n: Int = await request("echo", it, 1, 10s) catch return
                    n == 2
                }
                """);
        var path = temp.resolve("state");
        var store = new CheckpointStore(path, format);
        var worker = new DurableWorker(store, source, "v1", () -> 1000, ignored -> {});
        var waiting = worker.run(null);
        var pending = new LinkedHashMap<String, String>();
        for (long i = 1; i <= 2; i++) {
            var state = waiting.state();
            var requests = state.getAwaitableTable().getAll().values().stream().toList();
            assertEquals(i * 2, requests.size());
            var notify = requests.get(requests.size() - 2);
            assertEquals("notify", notify.operation().name());
            assertEquals(i, notify.operation().argument());
            pending.put(notify.getId(), store.commandKey(waiting.revision(), notify.getId()));
            assertEquals(requests.getLast().getId(), state.getAwaitedHandleId());
            assertEquals("echo", requests.getLast().operation().name());
            assertEquals(i, requests.getLast().operation().argument());
            waiting = worker.dispatch(state.getAwaitedHandleId(), DurableWorker.Request::argument);
        }
        assertEquals(2L, waiting.state().terminalResult());
        assertEquals(4, waiting.state().getAwaitableTable().getAll().size());
        var restarted = new DurableWorker(new CheckpointStore(path, format), source, "v1", () -> 1005, ignored -> {});
        var execution = waiting.revision().executionId();
        assertEquals(2, restarted.describe(execution).outstanding().size());
        for (var item : pending.entrySet()) {
            var done = restarted.dispatch(item.getKey(), request -> {
                assertEquals(item.getValue(), request.commandKey());
                assertEquals(11000, request.deadline());
                return request.argument();
            });
            assertEquals(2L, done.state().terminalResult());
            assertEquals(4, done.state().getAwaitableTable().getAll().size());
            assertEquals(0, done.state().getAwaitableTable().get(item.getKey()).observations());
        }
        assertTrue(restarted.describe(execution).outstanding().isEmpty());
    }
}
