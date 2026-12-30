package com.relang.nodes;

import com.relang.nodes.CheckpointStore.Ticket;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class FailedStartTest {
    @TempDir Path dir;

    private static DurableWorker worker(CheckpointStore store, String script) {
        return new DurableWorker(store, Source.create("relang", script), "v1", () -> 1000, ignored -> {});
    }

    private Ticket pending() throws IOException {
        var inbox = ManagedInbox.decode(Files.readAllBytes(dir.resolve("state.inbox")));
        return ManagedInbox.ticket(inbox, inbox.getPrevious().getPending());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void repeatedGuestErrorKeepsItsDiagnosticAndAllowsARepairedStart(String format) throws Exception {
        var path = dir.resolve("state");
        var ids = new HashSet<String>();
        var script = """
                request("speculative", 7, 1, 10s);
                var probe = request("probe", 1, 1, 1s).value(); probe = "bad"; let bad: Int = probe!; bad;
                """;
        for (int attempt = 0; attempt < 2; attempt++) {
            var store = new CheckpointStore(path, format, phase -> {
                if (phase.equals("after-admit")) assertTrue(ids.add(assertDoesNotThrow(this::pending).input().executionId()));
            });
            var error = assertThrows(PolyglotException.class, () -> worker(store, script).run(null));
            assertTrue(error.getMessage().contains("RL3001"), error::getMessage);
            assertFalse(Files.exists(path));
            assertFalse(Files.exists(dir.resolve("state.inbox")));
            assertTrue(store.commands().isEmpty());
        }
        assertEquals(2, ids.size());
        var repaired = worker(new CheckpointStore(path, format), "42;").run(null);
        assertEquals(42L, repaired.state().terminalResult());
        assertFalse(ids.contains(repaired.revision().executionId()));
    }

    static class StartProcess {
        public static void main(String[] args) throws Exception {
            var store = new CheckpointStore(Path.of(args[0]).resolve("state"), args[1], phase -> {
                if (phase.equals(args[2])) Runtime.getRuntime().halt(86);
            });
            worker(store, "var probe = request(\"probe\", 1, 1, 1s).value(); probe = \"bad\"; let bad: Int = probe!; bad;").run(null);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"before-release", "after-release"})
    void crashAtReleasePreservesEitherTheOriginalStartOrAFreshPath(String phase) throws Exception {
        GoldenRecoveryTest.run(StartProcess.class, dir, "protobuf", phase, 86);
        var path = dir.resolve("state");
        var store = new CheckpointStore(path, "protobuf");
        assertFalse(Files.exists(path));
        assertEquals(phase.equals("before-release"), Files.exists(dir.resolve("state.inbox")));
        if (phase.equals("before-release")) {
            assertThrows(SnapshotException.class, () -> worker(store, "42;").run(null));
            assertThrows(PolyglotException.class, () -> worker(store, "var probe = request(\"probe\", 1, 1, 1s).value(); probe = \"bad\"; let bad: Int = probe!; bad;").run(null));
        }
        assertEquals(42L, worker(store, "42;").run(null).state().terminalResult());
    }

    private static class Interrupted extends RuntimeException {}

    private Ticket interruptStart(String format, String phase) throws IOException {
        var store = new CheckpointStore(dir.resolve("state"), format, point -> {
            if (point.equals(phase)) throw new Interrupted();
        });
        assertThrows(Interrupted.class, () -> worker(store, "42;").run(null));
        return pending();
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void failedWriterCannotReleaseAnotherClaimOrAPreparedOrCommittedRoot(String format) throws Exception {
        var stale = new CheckpointStore(dir.resolve("state"), format);
        var journal = dir.resolve("state.inbox");
        var abandoned = interruptStart(format, "after-admit");
        stale.releaseFailedStart(abandoned);
        var replacement = interruptStart(format, "after-admit");
        assertNotEquals(abandoned.input().executionId(), replacement.input().executionId());
        var admitted = Files.readAllBytes(journal);
        assertThrows(SnapshotException.class, () -> stale.releaseFailedStart(abandoned));
        assertArrayEquals(admitted, Files.readAllBytes(journal));

        assertEquals(replacement, interruptStart(format, "after-prepare"));
        var prepared = Files.readAllBytes(journal);
        assertThrows(SnapshotException.class, () -> stale.releaseFailedStart(replacement));
        assertArrayEquals(prepared, Files.readAllBytes(journal));

        assertEquals(replacement, interruptStart(format, "after-checkpoint"));
        var committed = Files.readAllBytes(journal);
        assertThrows(SnapshotException.class, () -> stale.releaseFailedStart(replacement));
        assertArrayEquals(committed, Files.readAllBytes(journal));
        assertEquals(42L, stale.read().state().terminalResult());
        assertThrows(SnapshotException.class, () -> stale.releaseFailedStart(replacement));
        assertEquals(replacement.input().executionId(), stale.read().revision().executionId());
    }
}
