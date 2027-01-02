package com.relang.worker;

import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.ChildTimeout;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WorkerChildPolicyTest {
    private static final String SOURCE = "fn child() = 42\nawait spawn child()";

    private static ChildTimeout deadline(long millis) {
        return ChildTimeout.newBuilder().setFunction("child").setTimeoutMillis(millis).build();
    }

    private static StepResponse start(WorkerLoop loop, String execution, long time) throws Exception {
        var request = StepRequest.newBuilder().setStart(execution).build();
        try (var events = new MemoryTransport(1)) {
            events.publish(execution, WorkerLoop.event(execution, "start", request).encode());
            loop.receive(events.poll(Duration.ZERO).orElseThrow(), time);
        }
        return loop.advance(execution, time).orElseThrow();
    }

    @Test
    void validateBeforePinningDeployment(@TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(DatabaseFixture.Backend.SQLITE, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var module = StepProgram.compile(SOURCE);
            for (var invalid : List.of(List.of(deadline(-1)), List.of(deadline(0)),
                    List.of(deadline(1), deadline(2)), List.of(deadline(1).toBuilder().setFunction(" ").build()))) {
                assertThrows(IllegalArgumentException.class, () -> new WorkerLoop(db, module, 0, List.of(), invalid));
            }
            new WorkerLoop(db, module, 0, List.of(), List.of(deadline(10)));
            assertThrows(SQLException.class, () -> new WorkerLoop(db, module, 0, List.of(), List.of(deadline(11))));
            assertThrows(SQLException.class, () -> new WorkerLoop(db, module));
        }
    }

    @ParameterizedTest
    @EnumSource(DatabaseFixture.Backend.class)
    void repairOverflowRetainsEmissionAndOtherExecutionsKeepTheirDefaults(
            DatabaseFixture.Backend backend, @TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(backend, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var module = StepProgram.compile(SOURCE);
            var policies = List.of(deadline(10));
            var loop = new WorkerLoop(db, module, 0, List.of(), policies);
            var blocked = start(loop, "owner", Long.MAX_VALUE - 5);
            assertEquals("spawn", blocked.getInvalidPolicy().getFamily());
            assertEquals("child", blocked.getInvalidPolicy().getOperation());
            assertEquals("deadline", blocked.getInvalidPolicy().getSetting());
            assertTrue(new WorkerStore(db).records("owner", WorkerStore.Kind.INTENT).isEmpty());
            assertThrows(IllegalArgumentException.class,
                    () -> loop.resumePolicy("owner", 0, List.of(), List.of(deadline(0))));
            assertEquals(blocked.getInvalidPolicy(), loop.invalidPolicy("owner").orElseThrow());
            loop.resumePolicy("owner", 0, List.of(), List.of(deadline(5)));
            var recovered = new WorkerLoop(new WorkerDatabase(fixture.source()), module, 0, List.of(), policies);
            var command = recovered.advance("owner", Long.MAX_VALUE).orElseThrow().getCommands(0);
            assertEquals(Long.MAX_VALUE, command.getDeadlineMillis());
            assertEquals(5, command.getTimeoutMillis());
            assertEquals(10, start(recovered, "other", 100).getCommands(0).getTimeoutMillis());
        }
    }

    @Test
    void unsafeChildCanResumeWithAnExplicitEmptyOverride(@TempDir Path work) throws Exception {
        try (var fixture = DatabaseFixture.open(DatabaseFixture.Backend.SQLITE, work)) {
            var db = new WorkerDatabase(fixture.source());
            db.migrate();
            var module = StepProgram.compile("""
                    fn child(): Int { await dispatch("echo", 0); 1 }
                    await spawn child()
                    """);
            var policies = List.of(deadline(10));
            var loop = new WorkerLoop(db, module, 0, List.of(), policies);
            assertTrue(start(loop, "owner", 100).hasInvalidPolicy());
            loop.resumePolicy("owner", 0, List.of(), List.of());
            var recovered = new WorkerLoop(db, module, 0, List.of(), policies);
            var command = recovered.advance("owner", 102).orElseThrow().getCommands(0);
            assertTrue(command.getIsSpawn());
            assertFalse(command.hasDeadlineMillis());
            assertTrue(start(recovered, "other", 103).hasInvalidPolicy());
        }
    }
}
