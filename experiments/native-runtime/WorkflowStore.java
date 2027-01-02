import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepWire;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.PanicRecords;
import com.relang.proto.ResumableStateProtos.AttemptProto;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import com.relang.proto.RunnerProtos.Publication;
import com.relang.nodes.ActionBinding;
import com.relang.proto.RunnerProtos.QueuedReply;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.ResourceDiagnostic;
import com.relang.proto.StepProtos.StepOperation;
import com.relang.proto.StepProtos.StepTimer;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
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
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

/** Single-writer local store. The runtime identities are stored separately from the ReLang response. */
final class WorkflowStore {
    private static final String FORMAT = "ReLang-runner/7";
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

    // Publication is the sole commit point. A crash before it leaves only immutable,
    // unreferenced blobs. Never scan those blobs to find the newest revision.
    static java.util.function.Consumer<String> commitProbe = ignored -> {};

    private record Ref(long size, String sha256) {
        JsonObject json() {
            var value = new JsonObject();
            value.addProperty("size", Long.toString(size));
            value.addProperty("sha256", sha256);
            return value;
        }

        static Ref parse(JsonObject value) throws IOException {
            var ref = new Ref(value.get("size").getAsLong(), value.get("sha256").getAsString());
            check(ref.json().toString().equals(value.toString()));
            return ref;
        }

        void write(DataOutputStream out) throws IOException {
            out.writeLong(size);
            out.writeUTF(sha256);
        }

        static Ref read(DataInputStream in) throws IOException {
            return new Ref(in.readLong(), in.readUTF());
        }
    }

    private record Selected(Saved saved, Ref manifest, JsonObject document) {}

    private static void check(boolean valid) throws IOException {
        if (!valid) throw new IOException("Invalid host manifest or referenced data");
    }

    private Path blobs() {
        return executions.resolve("blobs");
    }

    private byte[] fetch(Ref ref) throws IOException {
        check(ref.size() >= 0 && ref.size() <= Integer.MAX_VALUE && ref.sha256().matches("[0-9a-f]{64}"));
        var path = blobs().resolve(ref.sha256());
        check(Files.isDirectory(blobs(), NOFOLLOW_LINKS) && Files.isRegularFile(path, NOFOLLOW_LINKS)
                && Files.size(path) == ref.size());
        var data = verified(path, ref.sha256());
        check(data.length == ref.size());
        return data;
    }

    private Ref retain(byte[] bytes, boolean verify) throws IOException {
        var ref = new Ref(bytes.length, digest(bytes));
        var path = blobs().resolve(ref.sha256());
        if (verify || Files.exists(path, NOFOLLOW_LINKS)) {
            fetch(ref);
        } else {
            if (Files.notExists(blobs(), NOFOLLOW_LINKS)) Files.createDirectory(blobs());
            check(Files.isDirectory(blobs(), NOFOLLOW_LINKS));
            replace(path, bytes);
        }
        return ref;
    }

    private byte[] pointer(String id) throws IOException {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(execution(id));
        } catch (java.nio.file.NoSuchFileException missing) {
            throw new UnknownExecution(id, missing);
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            var format = in.readUTF();
            if (!FORMAT.equals(format)) throw new UnsupportedSnapshotFormat(format);
        }
        check(bytes.length >= 32);
        var body = Arrays.copyOf(bytes, bytes.length - 32);
        check(digest(body).equals(HexFormat.of().formatHex(bytes, body.length, bytes.length)));
        return body;
    }

    private Selected selected(String id, boolean validate) throws IOException {
        try (var in = new DataInputStream(new ByteArrayInputStream(pointer(id)))) {
            in.readUTF();
            var ref = Ref.read(in);
            var manifestBytes = fetch(ref);
            var document = JsonParser.parseString(new String(manifestBytes, UTF_8)).getAsJsonObject();
            var runner = document.getAsJsonObject("runner");
            if (!document.has("format") || !"ReLang-host/1".equals(document.get("format").getAsString())
                    || runner == null || !runner.has("format") || !FORMAT.equals(runner.get("format").getAsString())
                    || !runner.has("snapshotFormat") || !Integer.toString(WorkflowRunner.SNAPSHOT_FORMAT).equals(runner.get("snapshotFormat").getAsString())) {
                throw new UnsupportedSnapshotFormat("host or runner");
            }
            var origin = readRuntime(in);
            var runtime = readRuntime(in);
            var moduleId = in.readUTF();
            var identity = new WorkflowRunner.Identity(in.readInt(), in.readUTF(), in.readUTF(), in.readUTF());
            var journalBytes = fetch(Ref.read(in));
            var journal = Journal.parseFrom(journalBytes);
            check(Arrays.equals(journal.toByteArray(), journalBytes) && journal.getUnknownFields().asMap().isEmpty());
            check(in.read() == -1 && moduleId.matches("[0-9a-f]{64}") && id.equals(document.get("executionId").getAsString()));
            var saved = new Saved(origin, runtime, moduleId, identity, journal);
            if (validate) {
                if (identity.snapshotFormat() != WorkflowRunner.SNAPSHOT_FORMAT) {
                    throw new UnsupportedSnapshotFormat(Integer.toString(identity.snapshotFormat()));
                }
                check(WorkflowRunner.Identity.of(moduleId, identity.bindings()).equals(identity));
                var projected = new Projection(document, true).build(id, saved);
                check(Arrays.equals(manifestBytes, projected.toString().getBytes(UTF_8)));
            }
            return new Selected(saved, ref, document);
        } catch (RuntimeException invalid) {
            throw new IOException("Malformed host manifest", invalid);
        }
    }

    int nextLedgerSequence(String id) throws IOException {
        return Math.incrementExact(selected(id, true).document().getAsJsonArray("ledger").size());
    }

    Saved read(String id) throws IOException {
        return selected(id, true).saved();
    }

    void save(String id, Saved saved) throws IOException {
        Selected previous = null;
        try {
            previous = selected(id, true);
        } catch (UnknownExecution missing) {
            requireNew(id);
        }
        var journal = saved.journal();
        if (previous == null) {
            check(journal.getRevision() == 1 && journal.getGeneration() == 1);
        } else {
            var last = previous.saved();
            var prior = last.journal();
            check(prior.getRevision() < Long.MAX_VALUE && journal.getRevision() == prior.getRevision() + 1
                    && (prior.getGeneration() == journal.getGeneration()
                        || journal.getGeneration() == prior.getGeneration() + 1)
                    && last.identity().equals(saved.identity()) && last.startedWith().equals(saved.startedWith())
                    && last.moduleId().equals(saved.moduleId()) && prior.getStartFrame().equals(journal.getStartFrame()));
        }
        check(saved.identity().snapshotFormat() == WorkflowRunner.SNAPSHOT_FORMAT && saved.moduleId().matches("[0-9a-f]{64}")
                && WorkflowRunner.Identity.of(saved.moduleId(), saved.identity().bindings()).equals(saved.identity())
                && journal.getUnknownFields().asMap().isEmpty());
        var projection = new Projection(previous == null ? null : previous.document(), false);
        var document = projection.build(id, saved);
        publish(id, saved, retain(document.toString().getBytes(UTF_8), false));
    }

    // Negative tests alter one side of the pin without teaching production saves to accept stale revisions.
    void writeFixture(String id, Saved saved) throws IOException {
        publish(id, saved, selected(id, false).manifest());
    }

    private void publish(String id, Saved saved, Ref manifest) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeUTF(FORMAT);
            manifest.write(out);
            writeRuntime(out, saved.startedWith());
            writeRuntime(out, saved.runtime());
            out.writeUTF(saved.moduleId());
            var identity = saved.identity();
            out.writeInt(identity.snapshotFormat());
            out.writeUTF(identity.semantics());
            out.writeUTF(identity.bindings());
            out.writeUTF(identity.codeVersion());
            retain(saved.journal().toByteArray(), false).write(out);
            out.write(HexFormat.of().parseHex(digest(bytes.toByteArray())));
        }
        commitProbe.accept("before-manifest-commit");
        replace(execution(id), bytes.toByteArray());
        commitProbe.accept("after-manifest-commit");
    }

    static String deliveryId(QueuedReply event) {
        if (event.hasSignalAccepted()) return event.getSignalAccepted().getSignalId();
        if (event.hasSignalMatched()) return event.getSignalMatched().getSignalId();
        return event.getEventId();
    }

    static String operationId(QueuedReply event) {
        if (event.hasSignalMatched()) return event.getSignalMatched().getOperationId();
        return event.hasTimerFired() ? event.getTimerFired().getOperationId() : event.getCompletion().getOperationId();
    }

    /** Project the host journal into the closed 007/010 schema. Reads rebuild the
     * projection without creating files. Only the original dispatch, delivery
     * history and host receipt times need to survive separately from StepState. */
    private final class Projection {
        private final JsonObject previous;
        private final boolean verify;
        private final long now;
        private final JsonArray ledger;
        private final JsonArray inputs = new JsonArray();
        private final JsonArray actions = new JsonArray();
        private final JsonArray outbox = new JsonArray();
        private final Set<String> eventIds = new java.util.HashSet<>(Set.of("start"));

        Projection(JsonObject previous, boolean verify) {
            this.previous = previous;
            this.verify = verify;
            now = verify ? 0 : System.currentTimeMillis();
            ledger = prior("ledger");
        }

        private JsonArray prior(String key) {
            return previous == null ? new JsonArray() : previous.getAsJsonArray(key);
        }

        private JsonObject blob(byte[] bytes) throws IOException {
            return retain(bytes, verify).json();
        }

        private JsonObject runtime(WorkflowRunner.RuntimeId id) {
            var runtime = new JsonObject();
            runtime.addProperty("abi", Integer.toString(id.abi()));
            runtime.addProperty("version", id.version().toString());
            runtime.addProperty("librarySha256", id.sha256());
            return runtime;
        }

        private JsonObject runner(Saved saved) {
            var runner = new JsonObject();
            runner.addProperty("format", FORMAT);
            runner.addProperty("snapshotFormat", Integer.toString(saved.identity().snapshotFormat()));
            runner.addProperty("moduleSha256", saved.moduleId());
            runner.add("original", runtime(saved.startedWith()));
            runner.add("last", runtime(saved.runtime()));
            return runner;
        }

        private JsonObject profile(IntegerProfile profile) {
            var result = new JsonObject();
            result.addProperty("accountingVersion", profile.getAccountingVersion());
            result.addProperty("magnitudeBits", Long.toString(profile.getMagnitudeBits()));
            result.addProperty("numericInputBytes", Long.toString(profile.getNumericInputBytes()));
            result.addProperty("snapshotBytes", Long.toString(profile.getSnapshotBytes()));
            return result;
        }

        private JsonObject panic(StepState state) {
            if (!state.hasPanic()) return null;
            var panic = state.getPanic();
            PanicRecords.validate(panic, state.getExecutionId());
            var result = new JsonObject();
            result.addProperty("panicId", panic.getPanicId());
            result.addProperty("code", panic.getCode());
            result.addProperty("module", panic.getModule());
            result.addProperty("startUtf16", panic.getStartUtf16());
            result.addProperty("endUtf16", panic.getEndUtf16());
            if (panic.hasRecordError()) result.addProperty("recordError", panic.getRecordError());
            return result;
        }

        private JsonObject fault(Journal journal) throws IOException {
            if (journal.getFault().isEmpty()) return null;
            check(Set.of("PROGRAM_FAILED", "INTEGRITY_FAULT", "TRANSPORT_LIMIT").contains(journal.getFault()));
            var result = new JsonObject();
            result.addProperty("code", journal.getFault());
            result.addProperty("inputOrdinal", journal.hasFaultOrdinal() ? Long.toString(journal.getFaultOrdinal()) : null);
            result.addProperty("transportBound", journal.getFault().equals("TRANSPORT_LIMIT") ? "2147483647" : null);
            return result;
        }

        private JsonObject resource(ResourceDiagnostic diagnostic, int index, QueuedReply reply) throws IOException {
            check(Set.of("bits", "input", "snapshot").contains(diagnostic.getKind()) && diagnostic.getBound() > 0
                    && Set.of("suspend", "retain").contains(diagnostic.getDisposition()));
            var detail = new JsonObject();
            detail.addProperty("kind", diagnostic.getKind());
            detail.addProperty("bound", Long.toString(diagnostic.getBound()));
            detail.addProperty("location", diagnostic.hasLocation() ? diagnostic.getLocation() : null);
            detail.addProperty("disposition", diagnostic.getDisposition());
            var result = new JsonObject();
            result.addProperty("id", "ResourceLimit/" + index);
            result.addProperty("reason", "ResourceLimit");
            result.addProperty("operationId", reply != null && (reply.hasCompletion() || reply.hasTimerFired() || reply.hasSignalMatched()) ? operationId(reply) : null);
            result.addProperty("deliveryId", reply == null ? null : deliveryId(reply));
            result.add("diagnostic", detail);
            result.add("policy", null);
            return result;
        }

        private JsonArray blockers(Journal journal, StepState state, boolean archived) throws IOException {
            var result = new JsonArray();
            var diagnostics = archived ? journal.getArchivedList() : journal.getDiagnosticsList();
            var reply = archived || journal.getInboxCount() == 0 ? null : journal.getInbox(0);
            check(journal.getArchivedDeliveryIdsCount() == journal.getArchivedCount()
                    && journal.getArchivedOperationIdsCount() == journal.getArchivedCount());
            for (var diagnostic : diagnostics) {
                int index = result.size();
                var block = resource(diagnostic, archived ? index : index + journal.getArchivedCount(),
                        diagnostic.getLocation().equals("host") ? null : reply);
                if (archived) {
                    var operation = journal.getArchivedOperationIds(index);
                    var delivery = journal.getArchivedDeliveryIds(index);
                    block.addProperty("operationId", operation.isEmpty() ? null : operation);
                    block.addProperty("deliveryId", delivery.isEmpty() ? null : delivery);
                    if (!delivery.isEmpty() && diagnostic.getDisposition().equals("retain")) {
                        block.addProperty("id", "ResourceLimit/" + delivery);
                    }
                }
                result.add(block);
            }
            if (archived) {
                int index = 0;
                for (var policy : journal.getArchivedPoliciesList()) result.add(policyBlock(policy, index++));
                return result;
            }
            for (var pending : journal.getInboxList()) {
                if (pending.hasRetained()) {
                    check(pending.hasCompletion() && pending.getRetained().getDisposition().equals("retain"));
                    var block = resource(pending.getRetained(), 0, pending);
                    block.addProperty("id", "ResourceLimit/" + pending.getEventId());
                    result.add(block);
                }
            }
            if (state.hasCheckpoint()) {
                for (var key : WorkflowRunner.unresolved(state, journal)) {
                    var block = new JsonObject();
                    block.addProperty("id", "OutcomeUnknown/" + key);
                    block.addProperty("reason", "OutcomeUnknown");
                    block.addProperty("operationId", key);
                    block.add("deliveryId", null);
                    block.add("diagnostic", null);
                    block.add("policy", null);
                    result.add(block);
                }
            }
            var reasons = new java.util.LinkedHashSet<>(journal.getBlockersList());
            reasons.addAll(state.getBlockersList());
            if (reasons.contains("ResourceLimit") && result.isEmpty()) {
                result.add(resource(IntegerLimits.diagnostic("snapshot", state.getIntegerProfile().getSnapshotBytes(),
                        null, "suspend"), 0, reply));
            }
            if (reasons.contains("InvalidPolicy")) {
                result.add(policyBlock(journal.hasPolicy() ? journal.getPolicy() : null, journal.getArchivedPoliciesCount()));
            }
            return result;
        }

        private JsonObject policyBlock(com.relang.proto.StepProtos.PolicyError error, int index) {
            var policy = new JsonObject();
            policy.addProperty("family", error == null ? "host" : error.getFamily());
            policy.addProperty("operation", error == null ? "execution" : error.getOperation());
            policy.addProperty("setting", error == null ? "deployment" : error.getSetting());
            policy.addProperty("location", error != null && error.hasLocation() ? error.getLocation() : null);
            var block = new JsonObject();
            block.addProperty("id", "InvalidPolicy/" + index);
            block.addProperty("reason", "InvalidPolicy");
            block.add("operationId", null);
            block.add("deliveryId", null);
            block.add("diagnostic", null);
            block.add("policy", policy);
            return block;
        }

        private void input(QueuedReply event, boolean consumed) throws IOException {
            int index = inputs.size();
            check(event.getOrdinal() == index && !event.getEventId().isBlank() && eventIds.add(event.getEventId())
                    && event.getUnknownFields().asMap().isEmpty());
            boolean rejected = !event.getRejection().isEmpty();
            boolean correctable = !event.getCorrectable().isEmpty();
            check(!event.hasTick() || !event.hasCompletion() && event.getTick().getFiredAt() == event.getAcceptedAt());
            check(!rejected || consumed && !event.getRejection().isBlank());
            check(!correctable || !consumed && event.hasCompletion() && !event.getCorrectable().isBlank());
            check(event.getSettlementsCount() == 0 || consumed && !rejected);
            var original = index < prior("inputs").size() ? prior("inputs").get(index).getAsJsonObject() : null;
            var through = original == null ? ledger.size() : original.get("ledgerThrough").getAsInt();
            check(through >= 0 && through <= ledger.size());
            var input = new JsonObject();
            input.addProperty("ordinal", Integer.toString(index));
            input.addProperty("kind", event.hasSignalAccepted() ? "signal" : event.hasSignalMatched() ? "match"
                    : event.getNoEffect() ? "no_effect" : event.hasCompletion() ? "reply"
                    : event.hasTick() ? "tick" : event.hasTimerFired() ? "timer" : "resume");
            input.addProperty("acceptedAt", Long.toString(event.getAcceptedAt()));
            input.addProperty("ledgerThrough", Integer.toString(through));
            input.addProperty("operationId", event.hasCompletion() || event.hasTimerFired() || event.hasSignalMatched() ? operationId(event) : null);
            input.addProperty("deliveryId", deliveryId(event));
            input.addProperty("eventId", event.getEventId());
            input.addProperty("emittedAt", Long.toString(event.getNowMillis()));
            if (original != null) {
                for (String field : input.keySet()) check(input.get(field).equals(original.get(field)));
                check(consumed || original.get("state").getAsString().equals("pending"));
            }
            if (event.getNoEffect()) {
                check(through > 0 && event.getEventId().equals("fenced/" + through));
                var fence = ledger.get(through - 1).getAsJsonObject();
                check(fence.get("kind").getAsString().equals("fenced")
                        && fence.get("attemptId").getAsString().equals(event.getAttemptId()));
            }
            var body = blob(event.getNoEffect() ? com.relang.proto.StepProtos.NoEffect.newBuilder()
                    .setOperationId(operationId(event)).setFailure(event.getCompletion().getValue()).build().toByteArray()
                    : event.hasCompletion() ? event.getCompletion().toByteArray()
                    : event.hasSignalAccepted() ? event.getSignalAccepted().toByteArray()
                    : event.hasSignalMatched() ? Long.toString(signalOrdinals.get(deliveryId(event))).getBytes(UTF_8)
                    : event.hasTimerFired() ? event.getTimerFired().toByteArray() : new byte[0]);
            input.add("body", body);
            var buffered = event.hasSignalAccepted() && bufferedSignals.contains(deliveryId(event));
            input.addProperty("state", rejected ? "rejected" : buffered ? "buffered" : consumed ? "consumed" : "pending");
            input.addProperty("rejection", rejected ? event.getRejection() : null);
            input.addProperty("correctable", correctable ? event.getCorrectable() : null);
            var priorBody = original == null ? null : original.get("original");
            if (original != null && !original.get("body").equals(body)) {
                check(!rejected && event.hasCompletion() && original.get("state").getAsString().equals("pending")
                        && priorBody.isJsonNull() && !original.get("correctable").isJsonNull());
                priorBody = original.get("body");
            }
            if (priorBody != null && !priorBody.isJsonNull()) fetch(Ref.parse(priorBody.getAsJsonObject()));
            input.add("original", priorBody);
            if (original != null && !original.get("state").getAsString().equals("pending")) {
                if (original.get("state").getAsString().equals("buffered") && !buffered) {
                    check(event.hasSignalAccepted() && consumed && !rejected);
                    original = original.deepCopy();
                    original.addProperty("state", "consumed");
                }
                check(original.equals(input));
            }
            inputs.add(input);
        }

        private JsonObject action(Dispatch command, long created, JsonObject intent) throws IOException {
            check(command.hasTimeoutMillis() == command.hasDeadlineMillis());
            if (command.hasTimeoutMillis()) {
                check(command.getTimeoutMillis() > 0 && Math.addExact(created, command.getTimeoutMillis()) == command.getDeadlineMillis());
            }
            var bound = ActionBinding.supports(command.getAction());
            int attempts = bound ? command.getMaxAttempts() : 1;
            var delay = command.getDelayMillis();
            check(attempts > 0 && StepProgram.validDelay(attempts, delay));
            var delays = new JsonArray();
            if (delay > 0) {
                for (int i = 1; i < attempts; i++) delays.add(Long.toString(delay));
            }
            var policy = new JsonObject();
            policy.addProperty("attemptLimit", Integer.toString(attempts));
            policy.add("delays", delays);
            policy.addProperty("repeat", "proof");
            policy.add("guarantee", null);
            var entry = new JsonObject();
            entry.addProperty("operationId", command.getOperationId());
            entry.addProperty("actionType", ActionBinding.family(command.getAction(), "dispatch"));
            entry.addProperty("actionName", command.getAction());
            entry.addProperty("timeout", command.hasTimeoutMillis() ? Long.toString(command.getTimeoutMillis()) : null);
            entry.addProperty("createdAt", Long.toString(created));
            entry.addProperty("deadline", command.hasDeadlineMillis() ? Long.toString(command.getDeadlineMillis()) : null);
            entry.add("policy", policy);
            entry.add("intent", intent);
            var version = bound ? command.getBindingVersion() : "dispatch";
            var contract = bound ? version + "/" + ActionBinding.resultType(command.getAction()) : "ReLang-dispatch-result/1";
            entry.add("resultContract", blob(contract.getBytes(UTF_8)));
            entry.addProperty("bindingId", version + "/" + command.getAction());
            return entry;
        }

        private final Set<String> entries = new java.util.HashSet<>();

        private void ledgerEntry(String operation, String kind, byte[] body) throws IOException {
            ledgerEntry(operation, null, kind, body);
        }

        private final java.util.Map<String, byte[]> recorded = new java.util.HashMap<>();

        private void ledgerEntry(String operation, String attempt, String kind, byte[] body) throws IOException {
            var key = kind + "/" + operation + "/" + attempt;
            if (!entries.add(key)) {
                if (attempt != null) check(Arrays.equals(body, recorded.remove(key)));
                return;
            }
            check(!verify);
            var entry = new JsonObject();
            entry.addProperty("sequence", Integer.toString(ledger.size() + 1));
            entry.addProperty("operationId", operation);
            entry.addProperty("attemptId", attempt);
            entry.addProperty("kind", kind);
            entry.add("body", blob(body));
            ledger.add(entry);
        }

        private void history(java.util.Map<String, StepOperation> operations) throws IOException {
            int sequence = 0;
            for (var item : ledger) {
                var entry = item.getAsJsonObject();
                var operation = entry.get("operationId").getAsString();
                var kind = entry.get("kind").getAsString();
                var attempt = entry.get("attemptId").isJsonNull() ? null : entry.get("attemptId").getAsString();
                var key = kind + "/" + operation + "/" + attempt;
                check(entry.size() == 5 && entry.get("sequence").getAsString().equals(Integer.toString(++sequence))
                        && operations.containsKey(operation) && entries.add(key));
                var body = fetch(Ref.parse(entry.getAsJsonObject("body")));
                if (attempt != null) {
                    recorded.put(key, body);
                    continue;
                }
                switch (kind) {
                    case "evidence", "terminal" -> check(Completion.parseFrom(body).getOperationId().equals(operation));
                    case "cancel" -> {
                        var op = operations.get(operation);
                        check(op.getCancellationRequested() && Arrays.equals(body, op.getCancellationReasonBytes().toByteArray()));
                    }
                    case "resolution" -> {
                        var input = inputs.get(Integer.parseInt(new String(body, UTF_8))).getAsJsonObject();
                        check(input.get("state").getAsString().equals("consumed")
                                && (input.get("kind").getAsString().equals("tick")
                                || input.get("operationId").getAsString().equals(operation)));
                    }
                    default -> throw new IOException("Unknown host delivery record");
                }
            }
        }

        private void delivery(StepOperation operation, Publication publication) throws IOException {
            var id = operation.getCommand().getOperationId();
            int index = outbox.size();
            var old = index < prior("outbox").size() ? prior("outbox").get(index).getAsJsonObject() : null;
            var command = old == null ? operation.getCommand()
                    : Dispatch.parseFrom(fetch(Ref.parse(old.getAsJsonObject("body"))));
            // Same-step withdrawals and invalid requests never had a publishable command.
            boolean compact = publication == Publication.LOCAL && operation.getFailed()
                    && (operation.getCancellationReason().equals("requested") || ActionBinding.supports(command.getAction()))
                    && !command.hasArgument();
            // Queued commands have their full body in the manifest but no
            // publishable scheduler command until a later refill.
            check(compact || operation.getQueued() ? operation.getCommand().equals(command)
                    : StepProgram.matchesCommand(operation, command));
            var body = blob(command.toByteArray());
            var item = new JsonObject();
            item.addProperty("ordinal", Integer.toString(index));
            item.addProperty("operationId", id);
            item.add("body", body);
            var acknowledged = old == null ? null : old.get("acknowledgedAt");
            if (acknowledged != null && !acknowledged.isJsonNull()) {
                check(publication == Publication.ACKNOWLEDGED || publication == Publication.LOCAL);
                item.addProperty("acknowledgedAt", Long.toString(acknowledged.getAsLong()));
            } else {
                item.addProperty("acknowledgedAt", publication == Publication.ACKNOWLEDGED || publication == Publication.LOCAL
                        ? Long.toString(now) : null);
            }
            outbox.add(item);
            actions.add(action(command, operation.getCreatedAt(), body));
            if (operation.getCancellationRequested()) ledgerEntry(id, "cancel", operation.getCancellationReason().getBytes(UTF_8));
        }

        private final java.util.Map<String, Long> signalOrdinals = new java.util.HashMap<>();
        private final Set<String> bufferedSignals = new java.util.HashSet<>();

        // A receipt witnesses one durable admission. A separate match accounts for each consumption.
        private void signals(java.util.List<QueuedReply> events, Set<Long> consumed, StepResponse response) throws IOException {
            check(response.getAcceptedSignalId().isEmpty() && !response.hasSettledSignal());
            var state = response.getState();
            var buffered = new java.util.HashMap<String, String>();
            var accepted = 0;
            boolean pendingMatch = false;
            for (var event : events) {
                if (!event.hasSignalAccepted() && !event.hasSignalMatched()) continue;
                check(event.hasSignalAccepted() != event.hasSignalMatched()
                        && !event.hasCompletion() && !event.hasTick() && !event.hasTimerFired()
                        && !event.getLocal() && !event.hasRetained() && event.getSettlementsCount() == 0
                        && event.getAcceptedAt() == event.getNowMillis());
                var committed = consumed.contains(event.getOrdinal());
                if (event.hasSignalAccepted()) {
                    var signal = event.getSignalAccepted();
                    check(committed && event.getRejection().isEmpty() && event.getEventId().equals("signal/" + event.getOrdinal())
                            && signal.getUnknownFields().asMap().isEmpty()
                            && signal.getExecutionId().equals(state.getExecutionId()) && accepted < state.getSignalsCount());
                    var recorded = state.getSignals(accepted++);
                    check(recorded.getId().equals(signal.getSignalId()) && recorded.getType().equals(signal.getType())
                            && recorded.getValue().equals(signal.getValue())
                            && signalOrdinals.put(recorded.getId(), event.getOrdinal()) == null);
                    buffered.put(recorded.getId(), recorded.getConsumedBy());
                } else {
                    var match = event.getSignalMatched();
                    check(event.getEventId().equals("match/" + event.getOrdinal())
                            && match.getUnknownFields().asMap().isEmpty() && !match.hasMatchedAt()
                            && !match.getOperationId().isBlank() && buffered.containsKey(match.getSignalId()));
                    if (!committed) {
                        // A policy or resource pause can temporarily hide the selected pair.
                        check(!pendingMatch && match.equals(StepProgram.nextSignal(state.toBuilder().clearBlockers().build())));
                        pendingMatch = true;
                    } else if (event.getRejection().isEmpty()) {
                        check(match.getOperationId().equals(buffered.remove(match.getSignalId())));
                    } else check(state.hasCanceled() && event.getRejection().equals("CANCELED"));
                }
            }
            check(accepted == state.getSignalsCount() && buffered.values().stream().allMatch(String::isEmpty));
            bufferedSignals.addAll(buffered.keySet());
        }

        private void timers(Journal journal, StepResponse response) throws IOException {
            var state = response.getState();
            check(!response.hasSettledTimer() && response.getTimersList().equals(state.getTimersList().stream()
                    .filter(WorkflowRunner::live).map(StepTimer::getCommand).toList()));
            var registrations = new java.util.HashMap<String, StepTimer>();
            for (var timer : state.getTimersList()) {
                check(registrations.put(timer.getCommand().getOperationId(), timer) == null);
            }
            var withdrawals = new java.util.HashSet<String>();
            for (var id : response.getWithdrawnTimerIdsList()) {
                check(withdrawals.add(id) && registrations.containsKey(id) && registrations.get(id).getWithdrawn());
            }
            long order = 0;
            for (var event : java.util.stream.Stream.concat(journal.getConsumedList().stream(),
                    journal.getInboxList().stream()).filter(QueuedReply::hasTimerFired).toList()) {
                var fired = event.getTimerFired();
                var timer = registrations.remove(fired.getOperationId());
                check(timer != null && !event.hasCompletion() && !event.hasTick() && !event.getLocal()
                        && event.getSettlementsCount() == 0 && !event.hasRetained()
                        && event.getEventId().equals("timer/" + event.getOrdinal())
                        && fired.getUnknownFields().asMap().isEmpty() && fired.hasFiredAt()
                        && event.getAcceptedAt() == fired.getFiredAt()
                        && fired.getFiredAt() >= timer.getCommand().getDeadlineMillis());
                if (inputs.get(Math.toIntExact(event.getOrdinal())).getAsJsonObject().get("state").getAsString().equals("consumed")) {
                    check(timer.hasFiredAt() && timer.getFiredAt() == fired.getFiredAt()
                            && timer.getResolutionOrder() > order);
                    order = timer.getResolutionOrder();
                } else {
                    check(!timer.hasFiredAt());
                }
            }
            check(registrations.values().stream().noneMatch(StepTimer::hasFiredAt));
        }

        private void attemptLedger(Journal journal, StepState state) throws IOException {
            var operations = new java.util.HashMap<String, StepOperation>();
            for (var op : state.getOperationsList()) check(operations.put(op.getCommand().getOperationId(), op) == null);
            history(operations);
            for (var attempt : journal.getAttemptsList()) {
                var id = attempt.getAttemptId();
                ledgerEntry(attempt.getOperationId(), id, "attempt", AttemptProto.newBuilder()
                        .setId(id).setStartedAt(attempt.getStartedAt()).build().toByteArray());
                if (attempt.hasFencedAt()) {
                    ledgerEntry(attempt.getOperationId(), id, "fenced", attempt.toByteArray());
                }
            }
            for (var event : java.util.stream.Stream.concat(journal.getConsumedList().stream(),
                    journal.getInboxList().stream()).toList()) {
                if (!event.getAttemptId().isEmpty() && !event.getNoEffect()) {
                    ledgerEntry(operationId(event), event.getAttemptId(), "evidence", event.getReceiptBytes().toByteArray());
                }
            }
            check(recorded.isEmpty());
        }

        private void deliveries(Journal journal, StepState state) throws IOException {
            var ids = new java.util.HashSet<String>();
            for (var op : state.getOperationsList()) {
                ids.add(op.getCommand().getOperationId());
                var id = op.getCommand().getOperationId();
                delivery(op, journal.getPublicationOrDefault(id, Publication.UNSENT));
            }
            check(outbox.size() >= prior("outbox").size());
            var settled = new java.util.HashSet<String>();
            for (var event : journal.getConsumedList()) {
                if (!event.getRejection().isEmpty()) continue;
                if (event.hasCompletion() && event.getAttemptId().isEmpty()) {
                    var reply = event.getCompletion();
                    var id = reply.getOperationId();
                    check(ids.contains(id));
                    ledgerEntry(id, "evidence", reply.toByteArray());
                }
                var outcomes = event.getSettlementsList();
                if (outcomes.isEmpty() && event.hasCompletion()) outcomes = java.util.List.of(event.getCompletion());
                for (var completion : outcomes) {
                    var id = completion.getOperationId();
                    check(ids.contains(id) && settled.add(id) && (event.hasTick() || event.getCompletion().equals(completion)));
                    ledgerEntry(id, "resolution", Long.toString(event.getOrdinal()).getBytes(UTF_8));
                    ledgerEntry(id, "terminal", completion.toByteArray());
                }
            }
        }

        private JsonObject checkpoint(Journal journal, StepState state) throws IOException {
            if (journal.getCheckpointFrame().isEmpty()) {
                check(journal.getStartPending() || state.hasPanic() || state.hasCanceled());
                return null;
            }
            var bytes = journal.getCheckpointFrame().toByteArray();
            var response = StepWire.response(bytes);
            var snapshot = response.getState();
            check(!journal.getStartPending() && response.hasState() && response.getSettledActionsCount() == 0
                    && snapshot.getExecutionId().equals(state.getExecutionId())
                    && snapshot.getModuleId().equals(state.getModuleId())
                    && snapshot.hasCreatedAt() && snapshot.getCreatedAt() == state.getCreatedAt()
                    && snapshot.getIntegerProfile().equals(state.getIntegerProfile())
                    && bytes.length <= state.getIntegerProfile().getSnapshotBytes());
            // Cancellation and an over-limit panic may close against the last live image.
            // Ordinary host updates can overlay blockers and ledger changes only.
            if (!state.hasCanceled() && !state.hasPanic()) {
                check(snapshot.toBuilder().clearBlockers().clearOperations().clearResolutionCount().build().equals(
                        state.toBuilder().clearBlockers().clearOperations().clearResolutionCount().build()));
            }
            for (var command : response.getCommandsList()) {
                var op = snapshot.getOperationsList().stream()
                        .filter(o -> o.getCommand().getOperationId().equals(command.getOperationId())).findFirst();
                check(op.isPresent() && StepProgram.matchesCommand(op.get(), command));
            }
            return blob(bytes);
        }

        JsonObject build(String id, Saved saved) throws IOException {
            var journal = saved.journal();
            var response = StepResponse.parseFrom(saved.response());
            var state = response.getState();
            var startBytes = journal.getStartFrame().toByteArray();
            check(startBytes.length >= 8);
            var start = StepRequest.parseFrom(Arrays.copyOfRange(startBytes, 8, startBytes.length));
            check(start.getStart().equals(id) && Arrays.equals(startBytes, StepWire.frame(start))
                    && start.hasIntegerProfile() && state.getExecutionId().equals(id)
                    && state.getModuleId().equals(saved.moduleId()) && state.hasCreatedAt()
                    && state.getCreatedAt() == start.getNowMillis()
                    && journal.getRevision() > 0 && journal.getGeneration() > 0 && !journal.getWriter().isBlank());
            IntegerLimits.validate(start.getIntegerProfile());
            var limits = IntegerLimits.validate(state.getIntegerProfile());
            check(journal.getGeneration() != 1 || start.getIntegerProfile().equals(limits));
            if (state.hasStart()) check(state.getStart().getArgumentsList().equals(start.getArgumentsList()));
            if (journal.getStartPending()) check(state.hasStart());
            // Reconstruct existing inputs before checking their ledger references. A newly
            // reserved verdict includes its attempt evidence in the captured prefix.
            // Closure can settle verified reservations ahead of earlier unreserved
            // inputs. The manifest still lists every event by its acceptance ordinal.
            var consumed = new java.util.HashSet<Long>();
            for (var event : journal.getConsumedList()) check(consumed.add(event.getOrdinal()));
            long lastPending = -1;
            for (var event : journal.getInboxList()) {
                check(event.getOrdinal() > lastPending);
                lastPending = event.getOrdinal();
            }
            var all = java.util.stream.Stream.concat(journal.getConsumedList().stream(), journal.getInboxList().stream())
                    .sorted(java.util.Comparator.comparingLong(QueuedReply::getOrdinal)).toList();
            signals(all, consumed, response);
            int priorCount = prior("inputs").size();
            check(priorCount <= all.size());
            for (int i = 0; i < priorCount; i++) input(all.get(i), consumed.contains((long) i));
            attemptLedger(journal, state);
            for (int i = priorCount; i < all.size(); i++) input(all.get(i), consumed.contains((long) i));
            check(inputs.size() >= prior("inputs").size());
            timers(journal, response);
            deliveries(journal, state);
            var blockers = blockers(journal, state, false);
            var lifecycle = switch (state.getPositionCase()) {
                case RESULT -> state.getResult().hasFailure() ? "Failed" : "Completed";
                case CANCELED -> "Canceled";
                case PANIC -> "Panicked";
                case START, CHECKPOINT -> !blockers.isEmpty() || state.hasCheckpoint() || !journal.getFault().isEmpty()
                        ? "Suspended" : "Running";
                default -> throw new IOException("Unknown execution position");
            };
            var result = new JsonObject();
            result.addProperty("format", "ReLang-host/1");
            result.addProperty("executionId", id);
            result.addProperty("codeVersion", saved.identity().codeVersion());
            result.addProperty("generation", Long.toString(journal.getGeneration()));
            result.addProperty("revision", Long.toString(journal.getRevision()));
            result.addProperty("codec", "step");
            result.add("profile", profile(limits));
            result.add("start", blob(startBytes));
            result.addProperty("startEventId", "start");
            result.addProperty("startEmittedAt", Long.toString(start.getNowMillis()));
            result.add("checkpoint", checkpoint(journal, state));
            result.addProperty("lifecycle", lifecycle);
            result.addProperty("cursor", Integer.toString(inputs.size()));
            result.add("inputs", inputs);
            result.add("ledger", ledger);
            result.add("blockers", blockers);
            result.add("archived", blockers(journal, state, true));
            result.add("runner", runner(saved));
            result.add("outbox", outbox);
            result.add("fault", fault(journal));
            result.add("actions", actions);
            result.add("panic", panic(state));
            return result;
        }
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
