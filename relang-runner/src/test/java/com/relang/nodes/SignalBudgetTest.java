package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.Envelope;
import com.relang.execution.ExecutionProtocol.Rejected;
import com.relang.execution.ExecutionProtocol.SignalAccepted;
import com.relang.module.ModuleLaunch;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigInteger;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SignalBudgetTest {
    private static ReLangRecord reply(Object n) {
        return new ReLangRecord("Reply", Map.of("payload", new ReLangRecord("Payload", Map.of("n", n))));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void checksNestedFieldsAgainstReceiverBeforeReservingAnId(String format, @TempDir Path temp) throws Exception {
        var source = ModuleLaunch.prepare("orders", """
                type Payload { n: Int }
                signal Reply { payload: Payload }
                fn main(): Int | Failure {
                    let reply = await receive<Reply>() catch return
                    return reply.payload.n
                }
                """, "orders.main", "[]");
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(64).build();
        var path = temp.resolve("state");
        var store = new CheckpointStore(path, format, ignored -> {}, profile);
        var host = new DurableWorker(store, source);
        var waiting = host.run(null);
        var execution = waiting.revision().executionId();
        var before = store.manifest();
        var tooLarge = reply(WideInt.compact(BigInteger.ONE.shiftLeft(100)));
        var input = new Envelope(execution, "event", 100, new SignalAccepted("A", "Reply",
                StateValueCodec.toProto(tooLarge)));
        var result = ManagedTransition.apply(source, ResumableState.DEFAULT_BINDINGS, waiting.state().toProto(), input);
        var diagnostic = assertInstanceOf(Rejected.class, result).diagnostic();
        assertTrue(diagnostic.contains("signal.payload.n"));
        assertTrue(diagnostic.contains("bits"));
        assertTrue(diagnostic.contains("64"));
        var breach = assertThrows(IntegerLimits.Breach.class, () -> host.deliver("producer", 100, input));
        assertEquals("signal.payload.n", breach.diagnostic().getLocation());
        assertEquals("reject", breach.diagnostic().getDisposition());
        assertThrows(IllegalArgumentException.class, () -> host.signal(execution, "A", "Reply", reply(42.0)));
        assertEquals(before, store.manifest());
        assertEquals(waiting.revision(), host.load().revision());
        assertTrue(host.load().state().getAwaitableTable().signals().isEmpty());

        // The reopened store pins its original profile even when the process default is larger.
        assertTrue(IntegerLimits.defaults().getMagnitudeBits() > 100);
        var savedProfile = waiting.state().header().getIntegerProfile();
        var worker = new DurableWorker(new CheckpointStore(path, format, ignored -> {}, savedProfile), source);
        assertThrows(IntegerLimits.Breach.class, () -> worker.signal("A", "Reply", tooLarge));
        var accepted = new Envelope(execution, "event", 101, new SignalAccepted("A", "Reply",
                StateValueCodec.toProto(reply(42L))));
        var queued = worker.deliver("producer", 101, accepted);
        assertEquals(queued.revision(), worker.deliver("producer", 101, accepted).revision());
        assertEquals("", queued.state().toProto().getSignals(0).getConsumedBy());
        var done = worker.run(queued);
        assertEquals(42L, done.state().terminalResult());
        assertEquals(waiting.state().getAwaitedHandleId(), done.state().toProto().getSignals(0).getConsumedBy());
        assertEquals(done.revision(), worker.signal("A", "Reply", reply(42L)).revision());
    }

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
