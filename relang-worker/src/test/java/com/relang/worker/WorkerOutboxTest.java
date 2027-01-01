package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.worker.DatabaseFixture.Backend;
import com.relang.worker.WorkerStore.Commit;
import com.relang.worker.WorkerStore.Entry;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class WorkerOutboxTest {
    @FunctionalInterface
    private interface Publisher extends Transport {
        default Optional<Delivery> poll(Duration timeout) { throw new UnsupportedOperationException(); }
        default void close() {}
    }

    private static Entry command(String id) {
        var frame = new Envelope(Envelope.Kind.COMMAND, "job", id, id, ByteString.copyFromUtf8(id));
        return new Entry(id, frame.encode());
    }

    private static final Entry FIRST = command("z");
    private static final Entry SECOND = command("a");
    private static final Publisher UNEXPECTED = (execution, frame) -> fail("Unexpected publication");

    private static void commit(WorkerDatabase db, boolean abort) throws Exception {
        var module = StepProgram.compile("dispatch(\"echo\", 1); await dispatch(\"echo\", 2)");
        var request = StepRequest.newBuilder().setStart("job").setNowMillis(100).build();
        var state = WorkerEngine.load(module).step(request).getState();
        var change = new Commit(0, ByteString.copyFrom(module), state, new Entry("start", request.toByteString()),
                List.of(), List.of(FIRST, SECOND));
        db.transaction(connection -> {
            assertTrue(new WorkerStore(db).commit(connection, change));
            WorkerOutbox.append(connection, "job", change.intents());
            if (abort) throw new SQLException("Simulated rollback");
            return null;
        });
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void rollbackAndLostConfirmationPreserveTheHead(Backend backend, @TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            new WorkerJournal(db);
            var outbox = new WorkerOutbox(db);
            assertEquals("Simulated rollback", assertThrows(SQLException.class, () -> commit(db, true)).getMessage());
            assertFalse(outbox.relay("job", UNEXPECTED, 100));
            commit(db, false);
            Publisher uncertain = (execution, frame) -> {
                assertEquals(FIRST.payload(), frame);
                throw new IOException("Confirmation lost");
            };
            assertThrows(IOException.class, () -> outbox.relay("job", uncertain, 101));
            Publisher crash = (execution, frame) -> {
                assertEquals(FIRST.payload(), frame);
                throw new SimulatedDeath();
            };
            assertThrows(SimulatedDeath.class, () -> outbox.relay("job", crash, 102));
            var reopened = new WorkerOutbox(new WorkerDatabase(fixture.source()));
            assertFalse(reopened.relay("job", UNEXPECTED, 30101));
            for (var entry : List.of(FIRST, SECOND)) {
                Publisher confirmed = (execution, frame) -> {
                    assertEquals("job", execution);
                    assertEquals(entry.payload(), frame);
                };
                assertTrue(reopened.relay("job", confirmed, 30102));
            }
            assertFalse(outbox.relay("job", UNEXPECTED, 60102));
            assertEquals(List.of(FIRST, SECOND), new WorkerStore(db).records("job", WorkerStore.Kind.INTENT));
        }
    }

    private static final class SimulatedDeath extends Error {}

    @ParameterizedTest
    @EnumSource(Backend.class)
    void stalePublisherCannotConfirmTheNewClaim(Backend backend, @TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work); var pool = Executors.newSingleThreadExecutor()) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            new WorkerJournal(db);
            commit(db, false);
            var publishing = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            Publisher delayed = (execution, frame) -> {
                assertEquals(FIRST.payload(), frame);
                publishing.countDown();
                try {
                    assertTrue(release.await(15, TimeUnit.SECONDS));
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw new IOException(stopped);
                }
            };
            var stale = pool.submit(() -> new WorkerOutbox(db).relay("job", delayed, 100));
            try {
                assertTrue(publishing.await(10, TimeUnit.SECONDS));
                var other = new WorkerOutbox(new WorkerDatabase(fixture.source()));
                assertFalse(other.relay("job", UNEXPECTED, 30099));
                Publisher replacement = (execution, frame) -> {
                    assertEquals(FIRST.payload(), frame);
                    release.countDown();
                    try {
                        assertFalse(stale.get(5, TimeUnit.SECONDS));
                    } catch (Exception failure) {
                        throw new IOException(failure);
                    }
                    throw new IOException("Replacement send failed");
                };
                var error = assertThrows(IOException.class, () -> other.relay("job", replacement, 30100));
                assertEquals("Replacement send failed", error.getMessage());
                Publisher retry = (execution, frame) -> assertEquals(FIRST.payload(), frame);
                assertTrue(other.relay("job", retry, 30101));
            } finally {
                release.countDown();
            }
        }
    }
}
