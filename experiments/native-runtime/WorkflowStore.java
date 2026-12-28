import com.relang.proto.RunnerProtos.Journal;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

/** Single-writer local store. The runtime identities are stored separately from the ReLang response. */
final class WorkflowStore {
    private static final String FORMAT = "ReLang-runner/4";
    private final String semantics;
    private final Path runtimes;
    private final Path modules;
    private final Path executions;

    record Saved(WorkflowRunner.RuntimeId startedWith, WorkflowRunner.RuntimeId runtime,
                 String moduleId, WorkflowRunner.Identity identity, Journal journal) {
        byte[] response() {
            return journal.getResponse().toByteArray();
        }
    }

    WorkflowStore(Path directory) throws IOException {
        this(directory, com.relang.RuntimeIdentity.VERSION);
    }

    WorkflowStore(Path directory, String semantics) throws IOException {
        if (!semantics.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid language identity");
        this.semantics = semantics;
        runtimes = Files.createDirectories(directory.resolve("runtimes"));
        modules = Files.createDirectories(directory.resolve("modules"));
        executions = Files.createDirectories(directory.resolve("executions"));
    }

    // On POSIX, closing another descriptor for this file can release the process lock.
    // Reject a second local claimant before opening a channel, including via directory aliases.
    private static final java.util.Set<Path> CLAIMED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    record Lease(Path key, FileChannel channel) implements AutoCloseable {
        boolean isOpen() { return channel.isOpen(); }

        @Override public void close() throws IOException {
            try {
                channel.close();
            } finally {
                CLAIMED.remove(key);
            }
        }
    }

    Lease claim() throws IOException {
        var key = executions.toRealPath().resolve(".lock");
        if (!CLAIMED.add(key)) throw new IOException("Workflow store already in use");
        try {
            var channel = FileChannel.open(key, CREATE, WRITE);
            try {
                if (channel.tryLock() == null) throw new IOException("Workflow store already in use");
                return new Lease(key, channel);
            } catch (IOException | RuntimeException failure) {
                channel.close();
                throw failure;
            }
        } catch (IOException | RuntimeException failure) {
            CLAIMED.remove(key);
            throw failure;
        }
    }

    static final class UnsupportedSnapshotFormat extends IOException {
        UnsupportedSnapshotFormat(String format) {
            super("UnsupportedSnapshotFormat: " + format);
        }
    }

    static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private Path execution(String id) {
        if (id.isBlank()) throw new IllegalArgumentException("Empty execution ID");
        return executions.resolve(digest(id.getBytes(StandardCharsets.UTF_8)) + ".run");
    }

    private Path library(String hash) {
        return runtimes.resolve(System.mapLibraryName("relang-" + hash));
    }

    private Path module(String hash) {
        return modules.resolve(hash + ".rbc");
    }

    String installLibrary(Path source) throws IOException {
        var bytes = Files.readAllBytes(source);
        var hash = digest(bytes);
        install(library(hash), hash, bytes);
        return hash;
    }

    String installModule(Path source) throws IOException {
        var bytes = Files.readAllBytes(source);
        var hash = digest(bytes);
        install(module(hash), hash, bytes);
        return hash;
    }

    private static void install(Path path, String hash, byte[] bytes) throws IOException {
        if (Files.notExists(path)) replace(path, bytes);
        else verified(path, hash);
    }

    Path verifiedLibrary(String hash) throws IOException {
        var path = library(hash);
        verified(path, hash);
        return path;
    }

    byte[] verifiedModule(String hash) throws IOException {
        return verified(module(hash), hash);
    }

    private static byte[] verified(Path path, String hash) throws IOException {
        var bytes = Files.readAllBytes(path);
        if (!digest(bytes).equals(hash)) throw new IOException("Artifact digest mismatch: " + path);
        return bytes;
    }

    // One atomic high-water mark per ABI, language identity and a.b line. Reinstalling an older build cannot lower it.
    private Path catalog(WorkflowRunner.RuntimeId id) {
        var version = id.version();
        return runtimes.resolve("abi-" + id.abi() + "-" + version.runtimeGeneration() + "." + version.languageFamily()
                + "-" + semantics + ".latest");
    }

    private WorkflowRunner.RuntimeId latest(WorkflowRunner.RuntimeId baseline) throws IOException {
        var path = catalog(baseline);
        if (Files.notExists(path)) return null;
        try (var in = new DataInputStream(Files.newInputStream(path))) {
            var installed = readRuntime(in);
            if (installed.abi() != baseline.abi() || !installed.version().sameLine(baseline.version())
                    || in.read() != -1) throw new IOException("Invalid runtime catalog entry");
            return installed;
        }
    }

    WorkflowRunner.RuntimeId select(WorkflowRunner.RuntimeId baseline) throws IOException {
        var installed = latest(baseline);
        // Equal versions retain the exact build. A checkpoint never moves backwards.
        return installed != null && installed.version().newerPatchThan(baseline.version()) ? installed : baseline;
    }

    void register(WorkflowRunner.RuntimeId id) throws IOException {
        var installed = latest(id);
        // A rebuild can be pinned explicitly but cannot replace the admitted upgrade target.
        if (installed != null && !id.version().newerPatchThan(installed.version())) return;
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            writeRuntime(out, id);
        }
        replace(catalog(id), bytes.toByteArray());
    }

    private static WorkflowRunner.RuntimeId readRuntime(DataInputStream in) throws IOException {
        try {
            var id = new WorkflowRunner.RuntimeId(in.readInt(), RuntimeVersion.parse(in.readUTF()), in.readUTF());
            if (!id.sha256().matches("[0-9a-f]{64}")) throw new IOException("Invalid library digest");
            return id;
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid runtime version", e);
        }
    }

    private static void writeRuntime(DataOutputStream out, WorkflowRunner.RuntimeId id) throws IOException {
        out.writeInt(id.abi());
        out.writeUTF(id.version().toString());
        out.writeUTF(id.sha256());
    }

    void requireNew(String id) {
        if (!Files.notExists(execution(id))) throw new IllegalStateException("Execution already exists: " + id);
    }

    static final class UnknownExecution extends IOException {
        UnknownExecution(String id, IOException cause) {
            super("Unknown execution: " + id, cause);
        }
    }

    Saved read(String id) throws IOException {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(execution(id));
        } catch (java.nio.file.NoSuchFileException missing) {
            throw new UnknownExecution(id, missing);
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            var format = in.readUTF();
            if (!FORMAT.equals(format)) throw new UnsupportedSnapshotFormat(format);
            if (!id.equals(in.readUTF())) throw new IOException("IncompatibleCode: execution ID mismatch");
            var origin = readRuntime(in);
            var runtime = readRuntime(in);
            var moduleId = in.readUTF();
            var identity = new WorkflowRunner.Identity(in.readInt(), in.readUTF(), in.readUTF(), in.readUTF());
            var checksum = in.readUTF();
            // The input is an in-memory stream. Never resolve a path supplied by a workflow.
            if (!moduleId.matches("[0-9a-f]{64}") || in.readInt() != in.available()) {
                throw new IOException("Invalid pinned execution");
            }
            var response = in.readAllBytes();
            if (!digest(response).equals(checksum)) throw new IOException("Corrupt state or outbox");
            return new Saved(origin, runtime, moduleId, identity, Journal.parseFrom(response));
        }
    }

    void save(String id, Saved saved) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeUTF(FORMAT);
            out.writeUTF(id);
            writeRuntime(out, saved.startedWith());
            writeRuntime(out, saved.runtime());
            out.writeUTF(saved.moduleId());
            var identity = saved.identity();
            out.writeInt(identity.snapshotFormat());
            out.writeUTF(identity.semantics());
            out.writeUTF(identity.bindings());
            out.writeUTF(identity.codeVersion());
            var journal = saved.journal().toByteArray();
            out.writeUTF(digest(journal));
            out.writeInt(journal.length);
            out.write(journal);
        }
        replace(execution(id), bytes.toByteArray());
    }

    // Write the complete pin, state and new commands together. A process restart sees either record.
    private static void replace(Path path, byte[] bytes) throws IOException {
        var temporary = Files.createTempFile(path.getParent(), ".staging-", ".tmp");
        try {
            try (var file = FileChannel.open(temporary, WRITE)) {
                var buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) file.write(buffer);
                file.force(true);
            }
            Files.move(temporary, path, ATOMIC_MOVE, REPLACE_EXISTING);
            // The rename itself survives a power loss only once the directory is on disk.
            try (var directory = FileChannel.open(path.getParent(), READ)) {
                directory.force(true);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
