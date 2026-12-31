package com.relang.nodes;

import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.ManagedInboxProtos.Inbox;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ReadOnlyStoreTest {
    @TempDir Path dir;

    private static DurableWorker worker(CheckpointStore store) {
        return new DurableWorker(store, Source.create("relang", "await timer(0ms); 42;"), "secret", () -> 100, ignored -> {});
    }

    private static Map<Path, String> contents(Path dir) throws IOException {
        var result = new HashMap<Path, String>();
        try (var walk = Files.walk(dir)) {
            for (var item : walk.toList()) {
                result.put(dir.relativize(item), Files.isDirectory(item) ? "directory"
                        : Base64.getEncoder().encodeToString(Files.readAllBytes(item)));
            }
        }
        return result;
    }

    private static CheckpointStore inspector(Path path, String format) {
        return new CheckpointStore(path, format, phase -> fail("Unexpected write " + phase));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void writerAppearingDuringDetachedReadTakesPrecedenceOverMirrorMismatch(String format) throws Exception {
        var path = dir.resolve("state");
        worker(new CheckpointStore(path, format)).run(null);
        var lock = dir.resolve("state.lock");
        Files.delete(lock);
        var error = assertThrows(IOException.class, () -> inspector(path, format).inspectSaved(() -> {
            assertDoesNotThrow(() -> Files.createFile(lock));
            assertDoesNotThrow(() -> Files.writeString(path, "replacement"));
        }));
        assertEquals("Concurrent checkpoint write", error.getMessage());
        assertEquals("replacement", Files.readString(path));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void unsupportedVersionsWithValidChecksumsAreIncompatible(String format) throws Exception {
        var path = dir.resolve("state");
        var journal = dir.resolve("state.inbox");
        worker(new CheckpointStore(path, format)).run(null);
        var original = Inbox.parseFrom(Files.readAllBytes(journal));
        var store = inspector(path, format);
        for (var component : java.util.List.of("manifest", "snapshot", "journal")) {
            var next = original.toBuilder().clearChecksum();
            if (component.equals("manifest")) {
                var blobs = new ManagedManifest(path, format.equals("protobuf"), false);
                var manifest = blobs.load(original);
                manifest.addProperty("format", "ReLang-host/999");
                next = blobs.publish(next.build(), manifest).toBuilder();
            } else if (component.equals("snapshot")) {
                var position = next.getPreviousBuilder().getPositionBuilder();
                var blobs = dir.resolve("state.blobs");
                var hex = java.util.HexFormat.of();
                var host = blobs.resolve(hex.formatHex(position.getCheckpointChecksum().toByteArray()));
                var graph = ResumableStateProto.parseFrom(Files.readAllBytes(host)).toBuilder();
                graph.getHeaderBuilder().setSnapshotVersion(ResumableState.SNAPSHOT_VERSION + 1);
                var digest = SnapshotCodec.checksum(graph.build());
                Files.write(blobs.resolve(hex.formatHex(digest.toByteArray())), SnapshotCodec.canonical(graph.build()));
                position.setCheckpointChecksum(digest);
            } else {
                next.setFormat("ReLang-managed-inbox/999");
            }
            next.setChecksum(SnapshotCodec.checksum(next.build()));
            Files.write(journal, next.build().toByteArray());
            var before = contents(dir);
            assertEquals("Incompatible checkpoint build", assertThrows(IOException.class, store::inspectSaved).getMessage());
            assertEquals(before, contents(dir));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void inaccessibleAncestorIsAReadError(String format) throws Exception {
        var path = Files.createDirectories(dir.resolve("locked/sub")).resolve("state");
        var ancestor = dir.resolve("locked");
        var mode = Files.getPosixFilePermissions(ancestor);
        try {
            Files.setPosixFilePermissions(ancestor, java.util.Set.of());
            if (!Files.isExecutable(ancestor)) {
                assertEquals("Cannot read checkpoint directory",
                        assertThrows(IOException.class, () -> StateInspection.read(path, format)).getMessage());
            }
        } finally {
            Files.setPosixFilePermissions(ancestor, mode);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void parentMustBeADirectory(String format) throws Exception {
        var path = Files.createFile(dir.resolve("file")).resolve("state");
        assertEquals("Checkpoint parent is not a directory",
                assertThrows(IOException.class, () -> StateInspection.read(path, format)).getMessage());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void accessDeniedDoesNotImplyCorruption(String format) throws Exception {
        var path = dir.resolve("state");
        worker(new CheckpointStore(path, format)).run(null);
        var store = inspector(path, format);
        for (var entry : java.util.List.of(dir.resolve("state.inbox"), dir.resolve("state.blobs"), dir)) {
            var mode = Files.getPosixFilePermissions(entry);
            try {
                Files.setPosixFilePermissions(entry, java.util.Set.of());
                if (!Files.isReadable(entry)) {
                    assertEquals("Cannot read checkpoint store", assertThrows(IOException.class, store::inspectSaved).getMessage());
                }
            } finally {
                Files.setPosixFilePermissions(entry, mode);
            }
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void malformedMirrorIsDamagedRatherThanInaccessible(String format) throws Exception {
        var path = dir.resolve("state");
        worker(new CheckpointStore(path, format)).run(null);
        Files.writeString(path, "secret");
        var store = inspector(path, format);
        assertEquals("Damaged checkpoint", assertThrows(IOException.class, store::inspectSaved).getMessage());
        assertEquals("secret", Files.readString(path));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void detachedReadOnlyCopyWithoutLockUsesStoredProfile(String format) throws Exception {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(32).build();
        var original = new CheckpointStore(dir.resolve("state"), format, ignored -> {}, profile);
        var root = worker(original).run(null);
        var copy = Files.createDirectory(dir.resolve("copy"));
        var path = copy.resolve("state");
        original.copyTo(root.revision(), new CheckpointStore(path, format, ignored -> {}, profile));
        Files.delete(copy.resolve("state.lock"));
        try (var walk = Files.walk(copy)) {
            var files = walk.toList();
            try {
                for (var item : files) {
                    var mode = Files.isDirectory(item) ? "r-x------" : "r--------";
                    Files.setPosixFilePermissions(item, PosixFilePermissions.fromString(mode));
                }
                var before = contents(copy);
                for (int i = 0; i < 2; i++) {
                    var view = inspector(path, format).inspectSaved();
                    assertEquals(root.revision(), view.loaded().revision());
                    assertEquals(profile, view.loaded().state().header().getIntegerProfile());
                    assertEquals(before, contents(copy));
                }
            } finally {
                for (var item : files) {
                    if (Files.isDirectory(item)) Files.setPosixFilePermissions(item, PosixFilePermissions.fromString("rwx------"));
                }
            }
        }
    }

    @ParameterizedTest @CsvSource({"json,after-prepare,1", "json,after-checkpoint,2",
            "protobuf,after-prepare,1", "protobuf,after-checkpoint,2"})
    void inspectsPublishedPositionWithoutRepair(String format, String fault, long revision) throws Exception {
        var path = dir.resolve("state");
        worker(new CheckpointStore(path, format)).run(null);
        GoldenRecoveryTest.run(Probe.class, dir, format, fault, 86);
        var before = contents(dir);
        var view = inspector(path, format).inspectSaved();
        assertEquals(revision, view.loaded().revision().version());
        assertEquals(revision == 2, view.loaded().state().closed());
        assertEquals(before, contents(dir));
        assertEquals(view.loaded().revision(), worker(new CheckpointStore(path, format)).load().revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void inspectorInAnotherProcessReportsActiveWriter(String format) throws Exception {
        var path = dir.resolve("state");
        var root = worker(new CheckpointStore(path, format)).run(null);
        try (var channel = FileChannel.open(dir.resolve("state.lock"), StandardOpenOption.WRITE);
             var held = channel.lock()) {
            GoldenRecoveryTest.run(Probe.class, dir, format, "busy", 0);
        }
        assertEquals(root.revision(), inspector(path, format).inspectSaved().loaded().revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void rejectsUncommittedFirstRootAndConcurrentWriter(String format) throws Exception {
        var path = dir.resolve("state");
        var store = inspector(path, format);
        var writer = new CheckpointStore(path, format, phase -> {
            if (phase.equals("after-prepare")) {
                assertEquals("Local checkpoint store busy", assertThrows(IOException.class, store::inspectSaved).getMessage());
                throw new Interrupted();
            }
        });
        assertThrows(Interrupted.class, () -> worker(writer).run(null));
        var before = contents(dir);
        assertEquals("No committed checkpoint", assertThrows(IOException.class, store::inspectSaved).getMessage());
        assertEquals(before, contents(dir));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void rejectsIncompatibleBuildAndCorruptionWithoutDisclosingValues(String format) throws Exception {
        var root = new DurableWorker(new CheckpointStore(dir.resolve("foreign"), format),
                Source.create("relang", "42;")).run(null);
        var path = dir.resolve("state");
        root.state().setSourceHash(ResumableState.computeSourceHash("different source"));
        new CheckpointStore(path, format).commit(null, root.state());
        var store = inspector(path, format);
        var before = contents(dir);
        assertEquals("Incompatible checkpoint build", assertThrows(IOException.class, store::inspectSaved).getMessage());
        assertEquals(before, contents(dir));
        Files.writeString(dir.resolve("state.inbox"), "secret");
        var damaged = contents(dir);
        assertEquals("Damaged checkpoint", assertThrows(IOException.class, store::inspectSaved).getMessage());
        assertEquals(damaged, contents(dir));
    }

    static class Interrupted extends RuntimeException {}

    public static class Probe {
        public static void main(String[] args) throws IOException {
            if (args[2].equals("busy")) {
                var store = inspector(Path.of(args[0], "state"), args[1]);
                assertEquals("Concurrent checkpoint write", assertThrows(IOException.class, store::inspectSaved).getMessage());
                return;
            }
            var worker = worker(new CheckpointStore(Path.of(args[0], "state"), args[1], phase -> {
                if (phase.equals(args[2])) Runtime.getRuntime().halt(86);
            }));
            worker.run(worker.load());
        }
    }
}
