package com.relang.nodes;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.protobuf.ByteString;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ManagedInboxProtos.*;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import com.relang.proto.StepProtos.ResourceDiagnostic;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

import static com.relang.nodes.ManagedInbox.require;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardOpenOption.*;

/** Immutable host records. The only mutable pointer is the checked inbox, under its execution lock. */
final class ManagedManifest {
    private static final String FORMAT = "ReLang-host/1";
    private final Path directory;
    private final String codec;
    private final boolean verify;

    ManagedManifest(Path file, boolean protobuf, boolean verify) {
        this.directory = file.resolveSibling(file.getFileName() + ".blobs");
        this.codec = protobuf ? "protobuf" : "json";
        this.verify = verify;
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private byte[] read(String digest, long size) throws IOException {
        require(digest.matches("[0-9a-f]{64}") && size >= 0 && size <= Integer.MAX_VALUE);
        var path = directory.resolve(digest);
        require(Files.isDirectory(directory, NOFOLLOW_LINKS) && Files.isRegularFile(path, NOFOLLOW_LINKS)
                && Files.size(path) == size);
        var bytes = Files.readAllBytes(path);
        require(bytes.length == size && hash(bytes).equals(digest));
        return bytes;
    }

    private JsonObject ref(byte[] bytes) throws IOException {
        var digest = hash(bytes);
        var path = directory.resolve(digest);
        if (verify || Files.exists(path, NOFOLLOW_LINKS)) {
            require(Arrays.equals(bytes, read(digest, bytes.length)));
        } else {
            if (Files.notExists(directory, NOFOLLOW_LINKS)) Files.createDirectory(directory);
            require(Files.isDirectory(directory, NOFOLLOW_LINKS));
            var temp = Files.createTempFile(directory, ".blob-", ".tmp");
            try {
                try (var file = FileChannel.open(temp, WRITE)) {
                    var buffer = ByteBuffer.wrap(bytes);
                    while (buffer.hasRemaining()) file.write(buffer);
                    file.force(true);
                }
                Files.move(temp, path, ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temp);
            }
        }
        var result = new JsonObject();
        result.addProperty("size", Integer.toString(bytes.length));
        result.addProperty("sha256", digest);
        return result;
    }

    /** The live graph no longer contains withdrawn attempts. Their original
     * bodies must be available before History checks the imported ledger. */
    void copyWithdrawnAttemptsFrom(ManagedManifest source, JsonObject manifest) throws IOException {
        var ledger = manifest.getAsJsonArray("ledger");
        var withdrawn = new java.util.HashSet<String>();
        for (var item : ledger) {
            var entry = item.getAsJsonObject();
            if (entry.get("kind").getAsString().equals("withdrawn")) withdrawn.add(entry.get("attemptId").getAsString());
        }
        if (withdrawn.isEmpty()) return;
        for (var item : ledger) {
            var entry = item.getAsJsonObject();
            if (!entry.get("kind").getAsString().equals("attempt")
                    || !withdrawn.contains(entry.get("attemptId").getAsString())) continue;
            var body = entry.getAsJsonObject("body");
            ref(source.read(body.get("sha256").getAsString(), body.get("size").getAsLong()));
        }
    }

    Inbox publish(Inbox inbox, JsonObject manifest) throws IOException {
        var pointer = ref(manifest.toString().getBytes(UTF_8));
        try (var folder = FileChannel.open(directory, READ)) { folder.force(true); }
        return inbox.toBuilder().setManifestSize(pointer.get("size").getAsLong())
                .setManifestSha256(ByteString.fromHex(pointer.get("sha256").getAsString())).build();
    }

    JsonObject load(Inbox inbox) throws IOException {
        var data = read(HexFormat.of().formatHex(inbox.getManifestSha256().toByteArray()), inbox.getManifestSize());
        var record = JsonParser.parseString(new String(data, UTF_8)).getAsJsonObject();
        require(Arrays.equals(data, record.toString().getBytes(UTF_8)) && record.get("codec").getAsString().equals(codec));
        if (!FORMAT.equals(record.get("format").getAsString())) {
            throw SnapshotException.unsupportedVersion(null, "Unsupported manifest version");
        }
        return record;
    }

    // Position already pins the canonical host graph including mutable publication
    // metadata. Keep it separate from the charged checkpoint and validate the join.
    ResumableState host(Position position) throws IOException {
        var digest = HexFormat.of().formatHex(position.getCheckpointChecksum().toByteArray());
        var path = directory.resolve(digest);
        require(Files.isRegularFile(path, NOFOLLOW_LINKS));
        var data = read(digest, Files.size(path));
        var proto = com.relang.proto.ResumableStateProtos.ResumableStateProto.parseFrom(data);
        require(proto.getChecksum().isEmpty() && Arrays.equals(data, SnapshotCodec.canonical(proto)));
        return ResumableState.fromProto(proto.toBuilder().setChecksum(position.getCheckpointChecksum()).build());
    }

    byte[] snapshot(JsonObject manifest, IntegerProfile profile) throws IOException {
        if (manifest == null || manifest.get("checkpoint").isJsonNull()) return null;
        var ref = manifest.getAsJsonObject("checkpoint");
        var size = ref.get("size").getAsLong();
        require(size <= profile.getSnapshotBytes());
        return read(ref.get("sha256").getAsString(), size);
    }

    static JsonObject blocker(String reason, String operation, String delivery, ResourceDiagnostic diagnostic) {
        var result = new JsonObject();
        result.addProperty("id", reason + "/" + (operation == null ? "" : operation) + "/" + (delivery == null ? "" : delivery));
        result.addProperty("reason", reason);
        result.addProperty("operationId", operation);
        result.addProperty("deliveryId", delivery);
        JsonObject detail = null;
        if (diagnostic != null) {
            detail = new JsonObject();
            detail.addProperty("kind", diagnostic.getKind());
            detail.addProperty("bound", Long.toString(diagnostic.getBound()));
            detail.addProperty("location", diagnostic.hasLocation() ? diagnostic.getLocation() : null);
            detail.addProperty("disposition", diagnostic.getDisposition());
        }
        result.add("diagnostic", detail);
        JsonObject policy = null;
        if (reason.equals("InvalidPolicy")) {
            policy = new JsonObject();
            policy.addProperty("family", "host");
            policy.addProperty("operation", "execution");
            policy.addProperty("setting", "deployment");
            policy.add("location", null);
        }
        result.add("policy", policy);
        return result;
    }

    static String target(Event event) {
        return switch (event) {
            case Confirmed receipt -> receipt.operationId();
            case Invalidated proof -> proof.operationId();
            case Withdrawn withdrawal -> withdrawal.operationId();
            case TimerFired tick -> tick.operationId();
            case SignalMatched match -> match.operationId();
            case ChildReported child -> child.operationId();
            case Completion reply -> reply.operationId();
            default -> null;
        };
    }

    private JsonObject input(Input input, int ordinal, int through, String status) throws IOException {
        var event = JournalCodec.envelope(input.getEnvelope());
        var item = new JsonObject();
        var kind = switch (event.event()) {
            case Confirmed ignored -> "reply";
            case ChildReported ignored -> "child";
            case Completion ignored -> "reply";
            case Invalidated ignored -> "no_effect";
            case Withdrawn ignored -> "no_effect";
            case TimerFired ignored -> "tick";
            case SignalMatched ignored -> "match";
            case SignalAccepted ignored -> "signal";
            default -> "resume";
        };
        item.addProperty("ordinal", Integer.toString(ordinal));
        item.addProperty("kind", kind);
        item.addProperty("acceptedAt", Long.toString(input.getAcceptedAt()));
        item.addProperty("ledgerThrough", Integer.toString(through));
        item.addProperty("operationId", target(event.event()));
        item.addProperty("deliveryId", input.getSourceId());
        item.addProperty("eventId", event.eventId());
        item.addProperty("emittedAt", Long.toString(event.timestamp()));
        item.add("body", ref(kind.equals("tick") || kind.equals("resume") ? new byte[0] : input.getEnvelope().toByteArray()));
        item.addProperty("state", status);
        item.addProperty("rejection", status.equals("rejected") ? "superseded" : null);
        item.add("correctable", null);
        item.add("original", null);
        return item;
    }

    private static void evidence(JsonArray ledger, String id, String attempt, String kind, JsonObject body) {
        var entry = new JsonObject();
        entry.addProperty("sequence", Integer.toString(ledger.size() + 1));
        entry.addProperty("operationId", id);
        entry.addProperty("attemptId", attempt);
        entry.addProperty("kind", kind);
        entry.add("body", body);
        ledger.add(entry);
    }

    private JsonObject action(AwaitableHandle handle) throws IOException {
        var op = handle.operation();
        boolean spawn = op.kind() == Operation.Kind.SPAWN;
        var dispatch = com.relang.proto.StepProtos.Dispatch.newBuilder().setOperationId(handle.getId())
                .setAction(op.name()).setArgument(StateValueCodec.toProto(op.argument()));
        if (spawn) dispatch.setIsSpawn(true).setSpawnProfile(op.spawnProfile());
        if (op.timeoutMillis() != null) dispatch.setDeadlineMillis(op.deadline()).setTimeoutMillis(op.timeoutMillis());
        var policy = new JsonObject();
        policy.addProperty("attemptLimit", spawn ? "1" : Integer.toString(op.maxAttempts()));
        policy.add("delays", new JsonArray());
        policy.addProperty("repeat", "proof");
        policy.add("guarantee", null);
        var action = new JsonObject();
        action.addProperty("operationId", handle.getId());
        var linked = !spawn && ActionBinding.supports(op.name());
        var binding = spawn ? "spawn" : linked ? ActionBinding.version(op.name()) : "host";
        action.addProperty("actionType", spawn ? "spawn" : ActionBinding.family(op.name(), "host"));
        action.addProperty("actionName", op.name());
        action.addProperty("timeout", op.timeoutMillis() == null ? null : Long.toString(op.timeoutMillis()));
        action.addProperty("createdAt", Long.toString(handle.getCreatedAt()));
        action.addProperty("deadline", op.timeoutMillis() == null ? null : Long.toString(op.deadline()));
        action.add("policy", policy);
        action.add("intent", ref(SnapshotCodec.canonical(dispatch.build())));
        var result = spawn ? "ReLang-child-result/1"
                : linked ? binding + "/" + ActionBinding.resultType(op.name()) : "ReLang-request-result/1";
        action.add("resultContract", ref(result.getBytes(UTF_8)));
        action.addProperty("bindingId", binding + "/" + op.name());
        return action;
    }

    /** The ledger is chronological. Traversal order of live handles carries no
     * information about the order in which the provider was called. */
    private final class History {
        private final java.util.Map<String, Integer> ordinals = new java.util.HashMap<>();
        private final java.util.Map<String, Integer> through = new java.util.HashMap<>();
        private final JsonArray prefix;

        History(JsonObject prior) throws IOException {
            prefix = prior == null ? new JsonArray() : prior.getAsJsonArray("ledger");
            if (prior == null) return;
            for (var element : prior.getAsJsonArray("inputs")) {
                var event = element.getAsJsonObject();
                var id = event.get("eventId").getAsString();
                int position = event.get("ledgerThrough").getAsInt();
                require(position >= 0 && position <= prefix.size());
                require(event.get("ordinal").getAsInt() == ordinals.size() && !ordinals.containsKey(id));
                ordinals.put(id, ordinals.size());
                through.put(id, position);
            }
        }

        void cancellation(JsonArray ledger, String id, String reason) throws IOException {
            evidence(ledger, id, null, "cancel", ref(reason.getBytes(UTF_8)));
        }

        int ordinal(Envelope event) {
            return ordinals.computeIfAbsent(event.eventId(), ignored -> ordinals.size());
        }

        int through(Envelope event) {
            return through.getOrDefault(event.eventId(), prefix.size());
        }

        JsonArray append(JsonArray candidates) throws IOException {
            var pending = new java.util.LinkedHashSet<JsonObject>();
            for (var element : candidates) {
                var entry = element.getAsJsonObject();
                entry.remove("sequence");
                pending.add(entry);
            }
            var ordered = new JsonArray();
            for (var element : prefix) {
                var entry = element.getAsJsonObject().deepCopy();
                require(entry.remove("sequence").getAsInt() == ordered.size() + 1);
                if (!pending.remove(entry)) {
                    // A fenced withdrawal removes the provisional attempt from
                    // the retry budget. Its original evidence remains immutable.
                    require(entry.get("kind").getAsString().equals("attempt")
                            && candidates.asList().stream().map(e -> e.getAsJsonObject()).anyMatch(other ->
                            other.get("kind").getAsString().equals("withdrawn")
                            && other.get("attemptId").equals(entry.get("attemptId"))
                            && other.get("operationId").equals(entry.get("operationId"))));
                    var body = entry.getAsJsonObject("body");
                    read(body.get("sha256").getAsString(), body.get("size").getAsLong());
                }
                ordered.add(element);
            }
            for (var entry : pending) {
                var sequenced = new JsonObject();
                sequenced.addProperty("sequence", Integer.toString(ordered.size() + 1));
                entry.entrySet().forEach(field -> sequenced.add(field.getKey(), field.getValue()));
                ordered.add(sequenced);
            }
            return ordered;
        }
    }

    JsonObject project(Inbox inbox, ResumableState state, byte[] checkpoint, IntegerProfile profile, long generation,
                       JsonArray resources, JsonArray archived, byte[] priorCheckpoint, JsonObject prior) throws IOException {
        var previous = inbox.getPrevious();
        if (state != null && !verify) {
            var data = SnapshotCodec.canonical(state.toProto().toBuilder().clearChecksum().build());
            var digest = ref(data).get("sha256").getAsString();
            require(ByteString.fromHex(digest).equals(previous.getPosition().getCheckpointChecksum()));
        }
        var result = new JsonObject();
        result.addProperty("format", FORMAT);
        result.addProperty("executionId", inbox.getExecutionId());
        result.addProperty("codeVersion", inbox.getBuild());
        result.addProperty("generation", Long.toString(generation));
        result.addProperty("revision", Long.toString(previous.getPosition().getRevision()));
        result.addProperty("codec", codec);
        result.add("profile", SnapshotCodec.profile(profile));
        var history = new History(prior);
        var events = new JsonArray();
        var ledger = new JsonArray();
        var actions = new JsonArray();
        var cancellations = new java.util.HashMap<String, Envelope>();
        if (state != null) {
            for (var handle : state.getAwaitableTable().getAll().values()) {
                if (handle.operation().kind() == Operation.Kind.REQUEST
                        || handle.operation().kind() == Operation.Kind.SPAWN) actions.add(action(handle));
            }
        }
        var blockers = new JsonArray();
        blockers.addAll(resources);
        if (previous.hasInvalidPolicyAction()) {
            var pending = previous.getPending();
            var input = JournalCodec.envelope(pending.getEnvelope());
            var block = blocker("InvalidPolicy", target(input.event()),
                    input.event() instanceof Start ? "start" : pending.getSourceId(), null);
            var policy = block.getAsJsonObject("policy");
            var action = previous.getInvalidPolicyAction();
            var spawn = action.startsWith("spawn:");
            policy.addProperty("family", spawn ? "spawn" : ActionBinding.family(action, "host"));
            policy.addProperty("operation", spawn ? action.substring("spawn:".length()) : action);
            blockers.add(block);
        }
        var retained = ManagedInbox.receipts(previous);
        Input start = null;
        for (var entry : previous.getConsumedList()) {
            var input = entry.getInput();
            var event = JournalCodec.envelope(input.getEnvelope());
            if (event.event() instanceof Start) start = input;
            else if (!(event.event() instanceof Cancel || event.event() instanceof SetBlockers)) {
                boolean verified = event.event() instanceof Confirmed || event.event() instanceof Invalidated
                        || event.event() instanceof ChildReported;
                var status = entry.getSuperseded() && !verified ? "rejected" : "consumed";
                if (event.event() instanceof SignalAccepted signal && state != null
                        && state.getAwaitableTable().signals().stream()
                        .anyMatch(s -> s.id().equals(signal.id()) && s.consumedBy().isEmpty())) status = "buffered";
                events.add(input(input, history.ordinal(event), history.through(event), status));
            }
            if (event.event() instanceof Confirmed receipt) {
                evidence(ledger, receipt.operationId(), receipt.attemptId(), "evidence", ref(receipt.receipt().getBytes(UTF_8)));
                evidence(ledger, receipt.operationId(), receipt.attemptId(), "resolution",
                        ref(Integer.toString(history.ordinal(event)).getBytes(UTF_8)));
            } else if (event.event() instanceof Invalidated proof) {
                evidence(ledger, proof.operationId(), proof.attemptId(), "fenced", ref(proof.evidence().getBytes(UTF_8)));
            } else if (event.event() instanceof Withdrawn withdrawal && !entry.getSuperseded()) {
                evidence(ledger, withdrawal.operationId(), withdrawal.attemptId(), "withdrawn", ref(input.getEnvelope().toByteArray()));
            }
            for (var publication : entry.getCommandsList()) {
                var issued = JournalCodec.issued(publication.getIssued());
                var opId = issued.command().operationId();
                if (issued.command() instanceof Dispatch) {
                    var op = state.getAwaitableTable().get(opId).operation();
                    for (var attempt : op.attempts()) {
                        var started = com.relang.proto.ResumableStateProtos.AttemptProto.newBuilder().setId(attempt.id())
                                .setStartedAt(attempt.startedAt()).setOutcome("UNKNOWN").build();
                        evidence(ledger, opId, attempt.id(), "attempt", ref(SnapshotCodec.canonical(started)));
                    }
                    if (op.uncertain() && !state.closed() && retained.stream().noneMatch(r -> r.operationId().equals(opId))) {
                        blockers.add(blocker("OutcomeUnknown", opId, null, null));
                    }
                } else if (issued.command() instanceof RequestCancellation) {
                    cancellations.put(opId, event);
                    var reason = state.getAwaitableTable().get(opId).cancellationReason();
                    history.cancellation(ledger, opId, reason);
                }
            }
        }
        if (previous.hasPending()) {
            var pending = previous.getPending();
            if (JournalCodec.envelope(pending.getEnvelope()).event() instanceof Start) start = pending;
            else {
                var event = JournalCodec.envelope(pending.getEnvelope());
                events.add(input(pending, history.ordinal(event), history.through(event), "pending"));
            }
        }
        for (var input : previous.getRetainedList()) {
            var event = JournalCodec.envelope(input.getEnvelope());
            events.add(input(input, history.ordinal(event), history.through(event), "pending"));
        }
        if (state != null) {
            for (var handle : state.getAwaitableTable().getAll().values()) {
                var op = handle.operation();
                if (op.kind() != Operation.Kind.REQUEST && op.kind() != Operation.Kind.SPAWN) continue;
                var cancellation = cancellations.get(handle.getId());
                // Work created and withdrawn together never publishes a dispatch or a cancellation command.
                if (cancellation == null && handle.cancellationRequested()) {
                    history.cancellation(ledger, handle.getId(), handle.cancellationReason());
                }
                if (!state.closed() || op.uncertain()) continue;
                var value = handle.getResult();
                if (value == null && handle.cancellationRequested() && op.kind() == Operation.Kind.REQUEST) {
                    value = handle.canceledFailure(cancellation == null ? handle.getCreatedAt() : cancellation.timestamp());
                }
                if (value == null) continue;
                var completion = com.relang.proto.StepProtos.Completion.newBuilder().setOperationId(handle.getId())
                        .setValue(StateValueCodec.toProto(value)).build();
                evidence(ledger, handle.getId(), null, "terminal", ref(SnapshotCodec.canonical(completion)));
            }
        }
        if (state != null) {
            for (var reason : state.header().getHostBlockersList()) {
                if (reason.equals("ResourceLimit")) {
                    blockers.add(blocker(reason, null, null, IntegerLimits.diagnostic(
                            "snapshot", profile.getSnapshotBytes(), null, "suspend")));
                } else blockers.add(blocker(reason, null, null, null));
            }
        }
        var launch = start == null ? null : JournalCodec.envelope(start.getEnvelope());
        result.add("start", ref(start == null ? inbox.getBuild().getBytes(UTF_8) : start.getEnvelope().toByteArray()));
        result.addProperty("startEventId", launch == null ? "start" : launch.eventId());
        result.addProperty("startEmittedAt", Long.toString(launch == null ? state == null ? 0
                : state.header().getCreatedAt() : launch.timestamp()));
        // Preserve the last in-budget image. Closure has its own ledger storage
        // and never grants permission to resume that predecessor.
        if (checkpoint != null && (checkpoint.length > profile.getSnapshotBytes()
                || state.header().getLifecycle().equals("CANCELED") && priorCheckpoint != null)) {
            require(state.closed());
            checkpoint = priorCheckpoint;
        }
        result.add("checkpoint", checkpoint == null ? null : ref(checkpoint));
        var lifecycle = state == null ? "Running" : ExecutionDescription.from(state, inbox.getBuild()).state();
        result.addProperty("lifecycle", blockers.isEmpty() ? lifecycle : "Suspended");
        result.addProperty("cursor", Integer.toString(events.size()));
        events.asList().sort(java.util.Comparator.comparingInt(event -> event.getAsJsonObject().get("ordinal").getAsInt()));
        result.add("inputs", events);
        result.add("ledger", history.append(ledger));
        result.add("blockers", blockers);
        result.add("archived", archived);
        result.add("runner", null);
        result.add("outbox", new JsonArray());
        result.add("fault", null);
        result.add("actions", actions);
        result.add("panic", state != null && state.header().hasPanic() ? SnapshotCodec.panic(state.header().getPanic()) : null);
        return result;
    }

    /** Reconstruct diagnostics rather than accepting arbitrary nested JSON from storage. */
    static java.util.List<ExecutionDescription.Blocker> details(JsonArray blockers) {
        return blockers.asList().stream().map(item -> {
            var block = item.getAsJsonObject();
            var info = block.get("diagnostic");
            ResourceDiagnostic diagnostic = null;
            if (!info.isJsonNull()) {
                var detail = info.getAsJsonObject();
                diagnostic = IntegerLimits.diagnostic(detail.get("kind").getAsString(), detail.get("bound").getAsLong(),
                        nullable(detail, "location"), detail.get("disposition").getAsString());
            }
            return new ExecutionDescription.Blocker(block.get("id").getAsString(), block.get("reason").getAsString(),
                    nullable(block, "operationId"), nullable(block, "deliveryId"), diagnostic);
        }).toList();
    }

    static long bound(IntegerProfile profile, String kind) {
        return switch (kind) {
            case "bits" -> profile.getMagnitudeBits();
            case "input" -> profile.getNumericInputBytes();
            case "snapshot" -> profile.getSnapshotBytes();
            default -> throw new SnapshotException(null, "Invalid limit kind");
        };
    }

    /** Input-specific blockers are independent of the host's manual suspension. */
    static JsonArray resources(JsonObject manifest, IntegerProfile profile) {
        var resources = new JsonArray();
        for (var item : manifest.getAsJsonArray("blockers")) {
            var block = item.getAsJsonObject();
            if (!block.get("reason").getAsString().equals("ResourceLimit") || block.get("deliveryId").isJsonNull()) continue;
            var diagnostic = block.getAsJsonObject("diagnostic");
            String kind = diagnostic.get("kind").getAsString();
            long bound = bound(profile, kind);
            var disposition = diagnostic.get("disposition").getAsString();
            require(disposition.equals("suspend") || disposition.equals("retain"));
            resources.add(blocker("ResourceLimit", nullable(block, "operationId"), nullable(block, "deliveryId"),
                    IntegerLimits.diagnostic(kind, bound, nullable(diagnostic, "location"), disposition)));
        }
        return resources;
    }

    private static String nullable(JsonObject item, String name) {
        return item.get(name).isJsonNull() ? null : item.get(name).getAsString();
    }
}
