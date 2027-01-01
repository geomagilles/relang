package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.worker.DatabaseFixture.Backend;
import com.relang.worker.WorkerStore.Commit;
import com.relang.worker.WorkerStore.Entry;
import com.relang.worker.WorkerStore.Kind;
import com.relang.worker.WorkerStore.Snapshot;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class WorkerStoreTest {
    @TempDir Path work;

    private static Entry entry(String id, String text) {
        return new Entry(id, ByteString.copyFromUtf8(text));
    }

    private static Commit start(String id) throws Exception {
        var module = StepProgram.compile("""
                fn right(): Int = await dispatch("echo", 22)
                let value = 20 + right()
                dispatch("receipt", value)
                value
                """);
        var request = StepRequest.newBuilder().setStart(id).setNowMillis(100).build();
        var wait = WorkerEngine.load(module).step(request);
        assertTrue(wait.getState().hasCheckpoint());
        return new Commit(0, ByteString.copyFrom(module), wait.getState(),
                new Entry("start", request.toByteString()), List.of(),
                List.of(new Entry("echo", wait.getCommands(0).toByteString())));
    }

    private static Commit complete(Snapshot previous, String eventId) throws Exception {
        var command = previous.state().getOperations(0).getCommand();
        var request = StepRequest.newBuilder().setState(previous.state()).setNowMillis(101)
                .setCompletion(Completion.newBuilder().setOperationId(command.getOperationId())
                        .setValue(command.getArgument())).build();
        var done = WorkerEngine.load(previous.module().toByteArray()).step(request);
        assertEquals(42, done.getState().getResult().getLongValue());
        return new Commit(previous.revision(), previous.module(), done.getState(),
                new Entry(eventId, request.getCompletion().toByteString()),
                List.of(entry("echo", eventId)), List.of(new Entry("receipt", done.getCommands(0).toByteString())));
    }

    private static <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return first.call(); });
            var b = pool.submit(() -> { barrier.await(10, TimeUnit.SECONDS); return second.call(); });
            return List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        }
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void concurrentMigrationAndVersionRefusal(Backend backend) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var source = fixture.source();
            var db = new WorkerDatabase(source);
            Callable<Boolean> migrate = () -> {
                new WorkerDatabase(source).migrate();
                return true;
            };
            assertEquals(List.of(true, true), race(migrate, migrate));
            var store = new WorkerStore(db);
            assertTrue(store.commit(start("job")));
            try (var connection = source.getConnection(); var sql = connection.createStatement()) {
                for (int version : List.of(0, 2)) {
                    assertEquals(1, sql.executeUpdate("UPDATE worker_schema SET version = " + version));
                    assertThrows(SQLException.class, db::migrate);
                    assertThrows(SQLException.class, () -> store.load("job"));
                }
                assertEquals(1, sql.executeUpdate("UPDATE worker_schema SET version = 1"));
            }
            db.migrate();
            assertEquals(1, store.load("job").orElseThrow().revision());
        }
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void duplicateConflictsRollbackAndExecutionIsolation(Backend backend) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var store = new WorkerStore(db);
            var first = start("one");
            var second = start("two");
            assertTrue(store.commit(first));
            assertTrue(store.commit(second));
            assertFalse(store.commit(first));
            var saved = store.load("one").orElseThrow();
            var next = complete(saved, "reply");
            var conflict = new Commit(1, first.module(), next.state(), entry("start", "conflict"),
                    next.evidence(), next.intents());
            assertThrows(SQLException.class, () -> store.commit(conflict));
            var changed = new Commit(1, ByteString.copyFrom(StepProgram.compile("42")), next.state(),
                    next.input(), next.evidence(), next.intents());
            assertThrows(SQLException.class, () -> store.commit(changed));
            var replacement = StepProgram.compile("42");
            var terminal = WorkerEngine.load(replacement).step(StepRequest.newBuilder().setStart("one").build());
            var substituted = new Commit(1, ByteString.copyFrom(replacement), terminal.getState(),
                    entry("replacement", "new"), List.of(), List.of());
            assertThrows(SQLException.class, () -> store.commit(substituted));
            var duplicateIntent = new Commit(1, first.module(), next.state(), next.input(),
                    next.evidence(), List.of(entry("echo", "different")));
            assertThrows(SQLException.class, () -> store.commit(duplicateIntent));
            assertThrows(SQLException.class, () -> db.transaction(connection -> {
                assertTrue(store.commit(connection, next));
                throw new SQLException("roll back the entire unit");
            }));
            assertEquals(saved, store.load("one").orElseThrow());
            assertEquals(List.of(first.input()), store.records("one", Kind.INPUT));
            assertEquals(List.of(), store.records("one", Kind.EVIDENCE));
            assertEquals(first.intents(), store.records("one", Kind.INTENT));
            assertTrue(new WorkerStore(new WorkerDatabase(fixture.source())).commit(next));
            assertEquals(first.intents(), store.records(saved, Kind.INTENT));
            assertEquals(List.of(), store.records(saved, Kind.EVIDENCE));
            assertEquals(next.evidence(), store.records(store.load("one").orElseThrow(), Kind.EVIDENCE));
            assertEquals(new Snapshot(1, second.module(), second.state()), store.load("two").orElseThrow());
            assertEquals(second.intents(), store.records("two", Kind.INTENT));
            assertEquals(List.of(), store.records("two", Kind.EVIDENCE));
        }
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void exactlyOneWriterAdvancesTheRevision(Backend backend) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var store = new WorkerStore(db);
            var first = start("job");
            assertTrue(store.commit(first));
            var saved = store.load("job").orElseThrow();
            var a = complete(saved, "a");
            var b = complete(saved, "b");
            var outcomes = race(() -> tryCommit(store, a), () -> tryCommit(store, b));
            assertNotEquals(outcomes.getFirst(), outcomes.getLast());
            var winner = outcomes.getFirst() ? a : b;
            // Use new identities so no unique constraint can mask a missing revision check.
            var stale = new Commit(1, saved.module(), saved.state(), entry("stale", "old"), List.of(), List.of());
            assertThrows(SQLException.class, () -> store.commit(stale));
            assertEquals(new Snapshot(2, winner.module(), winner.state()), store.load("job").orElseThrow());
            assertEquals(List.of(first.input(), winner.input()), store.records("job", Kind.INPUT));
            assertEquals(winner.evidence(), store.records("job", Kind.EVIDENCE));
            assertEquals(List.of(first.intents().getFirst(), winner.intents().getFirst()), store.records("job", Kind.INTENT));
        }
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void orderedIntentsAndCrossExecutionCheckpointRefusal(Backend backend) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var store = new WorkerStore(db);
            var first = start("one");
            var second = start("two");
            var intents = List.of(entry("z", "first"), entry("a", "second"));
            assertTrue(store.commit(new Commit(0, first.module(), first.state(), first.input(), List.of(), intents)));
            assertTrue(store.commit(second));
            assertEquals(intents, store.records("one", Kind.INTENT));
            db.transaction(connection -> {
                try (var sql = connection.prepareStatement("UPDATE worker_execution SET checkpoint = ? WHERE execution_id = ?")) {
                    sql.setBytes(1, second.state().toByteArray());
                    sql.setString(2, "one");
                    assertEquals(1, sql.executeUpdate());
                }
                return null;
            });
            assertThrows(SQLException.class, () -> store.load("one"));
            assertEquals(second.state(), store.load("two").orElseThrow().state());
        }
    }

    private static boolean tryCommit(WorkerStore store, Commit update) throws SQLException {
        try {
            return store.commit(update);
        } catch (SQLException stale) {
            return false;
        }
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void freshProcessCrashesOnBothSidesOfCommit(Backend backend) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var store = new WorkerStore(db);
            var first = start("job");
            assertTrue(store.commit(first));
            var saved = store.load("job").orElseThrow();
            var direct = complete(saved, "reply");
            crash(fixture, "before");
            assertEquals(saved, store.load("job").orElseThrow());
            assertEquals(List.of(first.input()), store.records("job", Kind.INPUT));
            assertEquals(List.of(), store.records("job", Kind.EVIDENCE));
            assertEquals(first.intents(), store.records("job", Kind.INTENT));
            crash(fixture, "after");
            assertFalse(store.commit(direct));
            assertEquals(new Snapshot(2, direct.module(), direct.state()), store.load("job").orElseThrow());
            assertEquals(List.of(first.input(), direct.input()), store.records("job", Kind.INPUT));
            assertEquals(direct.evidence(), store.records("job", Kind.EVIDENCE));
            assertEquals(List.of(first.intents().getFirst(), direct.intents().getFirst()), store.records("job", Kind.INTENT));
        }
    }

    private static void crash(DatabaseFixture fixture, String phase) throws Exception {
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("relang.test.classpath"), WorkerStoreTest.class.getName(), phase);
        fixture.configureChild(builder);
        var process = builder.inheritIO().start();
        try {
            assertTrue(process.waitFor(60, TimeUnit.SECONDS));
            assertEquals(86, process.exitValue());
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    public static void main(String[] args) throws Exception {
        var db = new WorkerDatabase(DatabaseFixture.source(System.getenv("WORKER_TEST_URL"),
                System.getenv("WORKER_TEST_PASSWORD")));
        var store = new WorkerStore(db);
        var next = complete(store.load("job").orElseThrow(), "reply");
        db.transaction(connection -> {
            assertTrue(store.commit(connection, next));
            if (args[0].equals("before")) Runtime.getRuntime().halt(86);
            return null;
        });
        Runtime.getRuntime().halt(86);
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void identityEncoding(Backend backend) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var store = new WorkerStore(db);
            for (var invalid : List.of("a\0b", "a\ud800", "a\udfff")) {
                assertThrows(IllegalArgumentException.class, () -> entry(invalid, "data"));
                assertThrows(IllegalArgumentException.class, () -> store.load(invalid));
            }
            var id = "job-\ud83c\udf31";
            assertTrue(store.commit(start(id)));
            var prior = store.load(id).orElseThrow();
            var last = complete(prior, id);
            assertTrue(store.commit(last));
            assertEquals(last.input(), store.records(id, Kind.INPUT).getLast());
        }
    }
}
