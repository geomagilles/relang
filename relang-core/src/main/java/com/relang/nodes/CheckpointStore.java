package com.relang.nodes;

import com.google.protobuf.ByteString;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.*;

/** One execution per file. A stable sibling lock survives replacement of the data file. */
public final class CheckpointStore {
    public record Revision(String executionId, long version, ByteString checksum) {}
    public record Loaded(Revision revision, ResumableState state) {}
    private final Path file;
    private final boolean protobuf;

    public CheckpointStore(Path file, String format) {
        this.file = file.toAbsolutePath().normalize();
        protobuf = switch (format) {
            case "json" -> false;
            case "protobuf" -> true;
            default -> throw new IllegalArgumentException("Expected json or protobuf");
        };
    }

    public Loaded read() throws IOException {
        if (Files.notExists(file)) throw new IOException("State file not found: " + file);
        var bytes = Files.readAllBytes(file);
        try {
            var state = protobuf ? ResumableState.fromProtoBytes(bytes)
                    : ResumableState.fromJson(new String(bytes, StandardCharsets.UTF_8));
            state.validate();
            return new Loaded(revision(state), state);
        } catch (SnapshotException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("[RL3006] Invalid checkpoint. Restore an intact file in the correct format.", e);
        }
    }

    private static Revision revision(ResumableState state) {
        return new Revision(state.header().getExecutionId(), state.header().getStateVersion(), state.toProto().getChecksum());
    }

    // Reject obsolete input before entering guest code. The locked check in commit
    // remains necessary if another worker advances while this one is running.
    Loaded checkCurrent(Loaded previous) throws IOException {
        var current = Files.notExists(file) ? null : read();
        if (!java.util.Objects.equals(current == null ? null : current.revision(),
                previous == null ? null : previous.revision())) {
            throw new SnapshotException(previous == null ? null : previous.state().header(), "Stale checkpoint writer");
        }
        // Evaluate against a detached copy. A failed transaction leaves the caller's input retryable.
        return current;
    }

    public Revision commit(Revision expected, ResumableState next) throws IOException {
        next.validate();
        var revision = revision(next);
        var bytes = protobuf ? next.toProtoBytes() : next.toJson().getBytes(StandardCharsets.UTF_8);
        var directory = file.getParent();
        var lock = file.resolveSibling(file.getFileName() + ".lock");
        // Java rejects overlapping locks in the same VM rather than waiting on them.
        synchronized (CheckpointStore.class) {
            try (var channel = FileChannel.open(lock, CREATE, WRITE); var ignored = channel.lock()) {
                var saved = Files.notExists(file) ? null : read();
                var current = saved == null ? null : saved.revision();
                if (!java.util.Objects.equals(current, expected) || expected != null &&
                        (!revision.executionId().equals(expected.executionId()) || revision.version() != expected.version() + 1)) {
                    throw new SnapshotException(next.header(), "Stale checkpoint writer");
                }
                // Late provider evidence may change the journal, never the committed outcome.
                if (saved != null && saved.state().closed()) {
                    var terminal = saved.state();
                    if (!terminal.header().getLifecycle().equals(next.header().getLifecycle())
                            || !StateValueCodec.toProto(terminal.terminalResult()).equals(StateValueCodec.toProto(next.terminalResult()))) {
                        throw new SnapshotException(next.header(), "Execution already closed");
                    }
                }
                var temp = Files.createTempFile(directory, ".relang-", ".tmp");
                try {
                    try (var output = FileChannel.open(temp, WRITE)) {
                        var buffer = ByteBuffer.wrap(bytes);
                        while (buffer.hasRemaining()) output.write(buffer);
                        output.force(true);
                    }
                    Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING);
                    try (var parent = FileChannel.open(directory, READ)) {
                        parent.force(true);
                    }
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
        }
        return revision;
    }
}
