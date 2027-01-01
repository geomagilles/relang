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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.sqlite.SQLiteConfig.TransactionMode;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Random;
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
            var ascii = new Random(77).ints(1024, 33, 127)
                    .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
            for (var exact : List.of(ascii, ascii.substring(0, 1020) + "🌱")) {
                var first = start(exact);
                var input = new Entry(exact, first.input().payload());
                assertTrue(store.commit(new Commit(0, first.module(), first.state(), input, List.of(), first.intents())));
                assertEquals(first.state(), store.load(exact).orElseThrow().state());
                assertEquals(List.of(input), store.records(exact, Kind.INPUT));
                assertThrows(IllegalArgumentException.class, () -> entry(exact + "x", "data"));
                assertThrows(IllegalArgumentException.class, () -> store.load(exact + "x"));
            }
            var id = "job-\ud83c\udf31";
            assertTrue(store.commit(start(id)));
            var prior = store.load(id).orElseThrow();
            var last = complete(prior, id);
            assertTrue(store.commit(last));
            assertEquals(last.input(), store.records(id, Kind.INPUT).getLast());
        }
    }

    @Test
    void sqliteFollowUpTransactionDoesNotReacquireWriterAfterCommitOrRollback() throws Exception {
        try (var fixture = DatabaseFixture.open(Backend.SQLITE, work)) {
            var source = (SQLiteDataSource) fixture.source();
            source.getConfig().setTransactionMode(TransactionMode.IMMEDIATE);
            var db = new WorkerDatabase(source);
            db.migrate();
            var config = db.transaction(connection -> {
                var settings = connection.unwrap(SQLiteConnection.class).getConnectionConfig();
                assertEquals(TransactionMode.DEFERRED, settings.getTransactionMode());
                return settings;
            });
            assertEquals(TransactionMode.IMMEDIATE, config.getTransactionMode());
            var failure = new SQLException("abort");
            var rolledBack = new java.util.concurrent.atomic.AtomicReference<org.sqlite.SQLiteConnectionConfig>();
            assertSame(failure, assertThrows(SQLException.class, () -> db.transaction(connection -> {
                var settings = connection.unwrap(SQLiteConnection.class).getConnectionConfig();
                rolledBack.set(settings);
                assertEquals(TransactionMode.DEFERRED, settings.getTransactionMode());
                throw failure;
            })));
            assertEquals(TransactionMode.IMMEDIATE, rolledBack.get().getTransactionMode());
        }
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void pendingInputsKeepAcceptanceOrderUntilAtomicConsumption(Backend backend) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var store = new WorkerStore(db);
            var first = start("job");
            var second = complete(new Snapshot(1, first.module(), first.state()), "reply");
            assertTrue(store.admit("job", first.input(), 100));
            assertTrue(store.admit("job", second.input(), 99));
            assertFalse(store.admit("job", first.input(), 110));
            var conflict = entry(first.input().id(), "conflicting bytes");
            assertThrows(SQLException.class, () -> store.admit("job", conflict, 120));
            var head = new WorkerStore.Pending(first.input(), 100);
            var tail = new WorkerStore.Pending(second.input(), 99);
            assertEquals(List.of(head, tail), store.pending("job"));
            assertTrue(store.load("job").isEmpty());
            for (var wrong : List.of(second.input(), conflict)) {
                var bypass = new Commit(0, first.module(), first.state(), wrong, List.of(), first.intents());
                assertThrows(SQLException.class, () -> store.commit(bypass));
            }
            var rollback = new SQLException("abort");
            assertSame(rollback, assertThrows(SQLException.class, () -> db.transaction(connection -> {
                assertTrue(store.commit(connection, first));
                throw rollback;
            })));
            var restored = new WorkerStore(new WorkerDatabase(fixture.source()));
            assertTrue(restored.load("job").isEmpty());
            assertEquals(List.of(), restored.records("job", Kind.INPUT));
            assertEquals(List.of(head, tail), restored.pending("job"));
            assertTrue(restored.commit(first));
            assertFalse(restored.admit("job", first.input(), 130));
            assertThrows(SQLException.class, () -> restored.admit("job", conflict, 140));
            assertEquals(List.of(tail), restored.pending("job"));
            assertTrue(restored.commit(second));
            assertEquals(List.of(), restored.pending("job"));
            assertEquals(List.of(first.input(), second.input()), restored.records("job", Kind.INPUT));
        }
    }

    @ParameterizedTest
    @EnumSource(Backend.class)
    void controlsCanReleaseARetainedReplyAndRejectedStartsStayDeduplicated(Backend backend) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var store = new WorkerStore(db);
            var bad = entry("invalid", "bad start");
            assertTrue(store.admit("job", bad, 80));
            assertTrue(store.reject("job", bad));
            assertFalse(store.admit("job", bad, 81));
            assertThrows(SQLException.class, () -> store.admit("job", entry("invalid", "change"), 82));
            var first = start("job");
            assertTrue(store.admit("job", first.input(), 100));
            assertThrows(SQLException.class, () -> store.admitControl("job", entry("early", "cancel"), 101));
            assertTrue(store.commit(first));
            var engine = WorkerEngine.load(first.module().toByteArray());
            var block = StepRequest.newBuilder().setState(first.state()).setNowMillis(101)
                    .setSetBlockers(com.relang.proto.StepProtos.SetBlockers.newBuilder().addBlockers("InvalidPolicy")).build();
            var blocked = engine.step(block).getState();
            assertTrue(store.commit(new Commit(1, first.module(), blocked, entry("block", "pause"), List.of(), List.of())));
            var reply = complete(new Snapshot(2, first.module(), first.state()), "reply");
            assertTrue(store.admit("job", reply.input(), 102));
            var clear = StepRequest.newBuilder().setState(blocked).setNowMillis(103)
                    .setSetBlockers(com.relang.proto.StepProtos.SetBlockers.getDefaultInstance()).build();
            var control = new Entry("clear", clear.toByteString());
            assertTrue(store.admitControl("job", control, 103));
            assertEquals(control, store.pending("job").getFirst().input());
            var cleared = engine.step(clear).getState();
            assertTrue(store.commit(new Commit(2, first.module(), cleared, control, List.of(), List.of())));
            assertEquals(List.of(new WorkerStore.Pending(reply.input(), 102)), store.pending("job"));
            assertTrue(store.commit(complete(store.load("job").orElseThrow(), "reply")));
            assertEquals(42, store.load("job").orElseThrow().state().getResult().getLongValue());
        }
    }
}
