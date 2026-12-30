package com.relang.nodes;

import com.relang.module.ModuleLaunch;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigInteger;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SignalBudgetTest {
    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void rejectsBeforeAdmissionAndAcceptsTheSameIdWithAnExactInteger(String format, @TempDir Path temp)
            throws Exception {
        var source = ModuleLaunch.prepare("orders", """
                private signal Reply { n: Int }
                fn main(): Int | Failure {
                    let reply = await receive<Reply>() catch return
                    return reply.n
                }
                """, "orders.main", "[]");
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(64).build();
        var store = new CheckpointStore(temp.resolve("state"), format, ignored -> {}, profile);
        var host = new DurableWorker(store, source);
        var waiting = host.run(null);
        var before = store.manifest();
        var limit = BigInteger.ONE.shiftLeft(64);
        var invalid = new ReLangRecord("Reply", Map.of("n", WideInt.compact(limit)));
        var breach = assertThrows(IntegerLimits.Breach.class, () -> host.signal("A", "Reply", invalid));
        assertEquals("signal.n", breach.diagnostic().getLocation());
        assertEquals("reject", breach.diagnostic().getDisposition());
        assertEquals(waiting.revision(), host.load().revision());
        assertEquals(before, store.manifest());
        var largest = WideInt.compact(limit.subtract(BigInteger.ONE));
        host.signal("A", "Reply", new ReLangRecord("Reply", Map.of("n", largest)));
        var reopened = new DurableWorker(store, source);
        assertEquals(largest, reopened.run(reopened.load()).state().terminalResult());
    }
}
