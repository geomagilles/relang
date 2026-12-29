package com.relang.nodes;

import com.relang.module.ModuleBundle;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SafeRecoveryTest {
    @TempDir Path temp;

    private static DurableWorker worker(Path dir, String format) {
        var source = Source.create("relang", """
                fn right(): Int = await request("echo", 7, 1, 1h);
                let absent = Int.parse("bad") +? right();
                let wide = Int.parse("18446744073709551615") +? right();
                "$absent/$wide"
                """);
        return new DurableWorker(new CheckpointStore(dir.resolve("state"), format), source,
                "safe", () -> 1000, ignored -> {});
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void leadingZerosSuspendUntilTheInputBudgetIsRaised(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setNumericInputBytes(3).build();
        var bundle = new ModuleBundle("app", Map.of("app", "fn main(): Int? = Int.parse(\"0007\") +? 1"));
        var dir = temp.resolve("state");
        var store = new CheckpointStore(dir, format, ignored -> {}, profile);
        var id = DurableWorker.start(store, bundle, "app.main", "[]");
        var original = DurableWorker.open(store, bundle);
        var breach = assertThrows(IntegerLimits.Breach.class, () -> original.resume(id));
        assertEquals("input", breach.diagnostic().getKind());
        var blocked = store.manifest();
        assertFalse(blocked.getAsJsonArray("blockers").isEmpty());
        var raised = profile.toBuilder().setNumericInputBytes(4).build();
        store.migrateProfile(id, blocked.get("generation").getAsLong(), raised);
        var reopened = DurableWorker.open(new CheckpointStore(dir, format, ignored -> {}, raised), bundle);
        var result = reopened.resume(id);
        assertEquals(id, result.revision().executionId());
        assertEquals(8L, result.state().terminalResult());
    }

    public static final class Finish {
        public static void main(String[] args) throws Exception {
            var host = worker(Path.of(args[0]), args[1]);
            var second = host.load();
            var id = second.state().getAwaitedHandleId();
            assertNotEquals(args[2], id);
            var count = new java.util.concurrent.atomic.AtomicInteger();
            host.dispatch(id, req -> {
                count.incrementAndGet();
                return 7L;
            });
            assertEquals(1, count.get());
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void bothRightOperandsRunOnceAcrossRestarts(String format) throws Exception {
        var host = worker(temp, format);
        var first = host.run(null);
        var id = first.state().getAwaitedHandleId();
        assertNotNull(id);
        var count = new java.util.concurrent.atomic.AtomicInteger();
        host.dispatch(id, req -> {
            count.incrementAndGet();
            return 7L;
        });
        assertEquals(1, count.get());
        var next = worker(temp, format);
        var second = next.run(next.load());
        assertNotNull(second.state().getAwaitedHandleId());
        GoldenRecoveryTest.run(Finish.class, temp, format, id, 0);
        var last = worker(temp, format);
        var done = last.run(last.load());
        assertEquals("none/18446744073709551622", done.state().terminalResult());
        assertEquals(done.revision(), last.run(done).revision());
    }
}
