package com.relang.nodes;

import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ManagedInboxProtos.*;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.ResumableStateProtos.LocalValue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

import static com.relang.nodes.ManagedInbox.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.*;

/** One execution per file. A stable sibling lock fences both checkpoint and inbox replacements. */
public final class CheckpointStore {
    public record Revision(String executionId, long version, ByteString checksum) {}
    public record Loaded(Revision revision, ResumableState state) {}
    public record Ticket(String sourceId, long acceptedAt, Envelope input, String build, boolean parked) {
        public Ticket {
            var utf8 = StandardCharsets.UTF_8.newEncoder();
            if (sourceId.isBlank() || build.isBlank() || !utf8.canEncode(sourceId) || !utf8.canEncode(build)) {
                throw new IllegalArgumentException("Invalid input identity");
            }
            Objects.requireNonNull(input);
        }

        private String deliveryId() { return input.event() instanceof Start ? "start" : sourceId; }

        private boolean blockedBy(JsonArray resources) {
            return resources.asList().stream().anyMatch(item ->
                    item.getAsJsonObject().get("deliveryId").getAsString().equals(deliveryId()));
        }
    }

    private record Current(Loaded saved, Inbox inbox, JsonObject manifest, byte[] snapshot) {
        long generation() { return manifest == null ? 0 : manifest.get("generation").getAsLong(); }
        JsonArray archived() { return manifest == null ? new JsonArray() : manifest.getAsJsonArray("archived"); }
        JsonArray blockers() { return manifest == null ? new JsonArray() : manifest.getAsJsonArray("blockers"); }
        JsonArray resources() { return manifest == null ? new JsonArray() : ManagedManifest.resources(manifest, SnapshotCodec.profile(manifest.getAsJsonObject("profile"))); }

        // Later receipts keep their attempts unresolved and the guest suspended.
        // Only the head's own measured breach prevents its host reconciliation.
        boolean replayBlocked() {
            var head = pending();
            return head != null && head.blockedBy(resources());
        }

        boolean limited() {
            return blockers().asList().stream().anyMatch(item ->
                    item.getAsJsonObject().get("reason").getAsString().equals("ResourceLimit"));
        }

        void fence(Revision expected) {
            if (!Objects.equals(saved == null ? null : saved.revision(), expected)) {
                throw new SnapshotException(saved == null ? null : saved.state().header(), "Stale checkpoint writer");
            }
        }

        Admission duplicate(Ticket original) {
            return new Admission(original, new Commit(saved.revision(), manifest, inbox.getPrevious()));
        }

        Ticket pending() {
            if (inbox == null || !inbox.getPrevious().hasPending()) return null;
            return ticket(inbox, inbox.getPrevious().getPending());
        }
    }

    private final IntegerProfile profile;
    IntegerProfile profile() { return profile; }

    private final Path file;
    private final Path journal;
    private final boolean protobuf;
    private final Consumer<String> hook;

    public CheckpointStore(Path file, String format) {
        this(file, format, ignored -> {});
    }

    public CheckpointStore(Path file, String format, Consumer<String> hook) {
        this(file, format, hook, IntegerLimits.defaults());
    }

    public CheckpointStore(Path file, String format, Consumer<String> hook, IntegerProfile profile) {
        this.profile = IntegerLimits.validate(profile);
        this.file = file.toAbsolutePath().normalize();
        journal = this.file.resolveSibling(this.file.getFileName() + ".inbox");
        this.hook = Objects.requireNonNull(hook);
        protobuf = switch (format) {
            case "json" -> false;
            case "protobuf" -> true;
            default -> throw new IllegalArgumentException("Expected json or protobuf");
        };
    }

    CheckpointStore reopen(IntegerProfile successor) {
        return new CheckpointStore(file, protobuf ? "protobuf" : "json", hook, successor);
    }

    @FunctionalInterface
    private interface Guard { void accept(Current current) throws IOException; }

    @FunctionalInterface
    private interface Transaction<T> { T run(Current current) throws IOException; }

    private <T> T locked(Transaction<T> transaction) throws IOException {
        return locked(ignored -> {}, transaction);
    }

    // Serialize local lock channels. Closing a second channel can release an existing
    // process lock on some systems, even if its own lock attempt failed.
    private static final ReentrantLock LOCAL = new ReentrantLock();

    private <T> T locked(Guard guard, Transaction<T> transaction) throws IOException {
        var lock = file.resolveSibling(file.getFileName() + ".lock");
        LOCAL.lock();
        try (var channel = FileChannel.open(lock, CREATE, WRITE); var ignored = channel.lock()) {
            var recovery = validateStore(guard, false);
            var current = recovery.current();
            if (recovery.mirror() != null) write(file, recovery.mirror(), "mirror");
            if (recovery.finalizeInbox()) write(journal, ManagedInbox.encode(current.inbox()), "finalize");
            return transaction.run(current);
        } finally {
            LOCAL.unlock();
        }
    }

    record Inspection(Loaded loaded, JsonArray blockers, java.util.Set<String> verified) implements Observation {}

    private static final class InspectionFailure extends IOException {
        InspectionFailure(String message) { super(message); }
    }

    /** Read a single committed position without creating a lock, repairing a mirror or consuming input. */
    Inspection inspectSaved() throws IOException {
        return inspectSaved(() -> {});
    }

    Inspection inspectSaved(Runnable beforeMirror) throws IOException {
        var lock = file.resolveSibling(file.getFileName() + ".lock");
        if (LOCAL.isHeldByCurrentThread() || !LOCAL.tryLock()) throw new IOException("Local checkpoint store busy");
        try {
            if (!Files.isExecutable(file.getParent())) throw new InspectionFailure("Cannot read checkpoint store");
            if (Files.notExists(lock, NOFOLLOW_LINKS)) {
                // A detached copy may omit its lock. Every writer creates it before opening the journal.
                try {
                    return inspectCommitted(beforeMirror);
                } finally {
                    // A concurrent replacement can first surface as a mirror validation failure.
                    if (Files.exists(lock, NOFOLLOW_LINKS)) throw new InspectionFailure("Concurrent checkpoint write");
                    if (!Files.notExists(lock, NOFOLLOW_LINKS)) throw new InspectionFailure("Cannot read checkpoint store");
                }
            }
            require(Files.isRegularFile(lock, NOFOLLOW_LINKS));
            try (var channel = FileChannel.open(lock, READ, NOFOLLOW_LINKS);
                 var held = channel.tryLock(0, Long.MAX_VALUE, true)) {
                if (held == null) throw new InspectionFailure("Concurrent checkpoint write");
                return inspectCommitted(beforeMirror);
            }
        } catch (OverlappingFileLockException busy) {
            throw new IOException("Concurrent checkpoint write");
        } catch (InspectionFailure failure) {
            throw failure;
        } catch (SnapshotException invalid) {
            throw new IOException(invalid.isUnsupportedVersion() ? "Incompatible checkpoint build" : "Damaged checkpoint");
        } catch (InvalidMirror | InvalidProtocolBufferException | RuntimeException invalid) {
            throw new IOException("Damaged checkpoint");
        } catch (IOException unavailable) {
            throw new IOException("Cannot read checkpoint store");
        } finally {
            LOCAL.unlock();
        }
    }

    private Inspection inspectCommitted(Runnable beforeMirror) throws IOException {
        if (Files.notExists(journal, NOFOLLOW_LINKS)) {
            throw new InspectionFailure(Files.notExists(file, NOFOLLOW_LINKS)
                    ? "Checkpoint not found" : "Missing checkpoint journal");
        }
        require(Files.isRegularFile(journal, NOFOLLOW_LINKS));
        require(Files.notExists(file, NOFOLLOW_LINKS) || Files.isRegularFile(file, NOFOLLOW_LINKS));
        var directory = file.resolveSibling(file.getFileName() + ".blobs");
        if (Files.isDirectory(directory, NOFOLLOW_LINKS) && !Files.isExecutable(directory)) {
            throw new InspectionFailure("Cannot read checkpoint store");
        }
        var current = validateStore(ignored -> beforeMirror.run(), true).current();
        if (current.saved() == null) throw new InspectionFailure("No committed checkpoint");
        var state = current.saved().state();
        try {
            state.verifyModule(state.getSourceHash(), state.header().getBindingVersion());
        } catch (SnapshotException incompatible) {
            throw new InspectionFailure("Incompatible checkpoint build");
        }
        return new Inspection(current.saved(), current.blockers(), verifiedReceipts(current.inbox().getPrevious()));
    }

    private record Recovery(Current current, byte[] mirror, boolean finalizeInbox) {}

    private Recovery validateStore(Guard guard, boolean inspecting) throws IOException {
        if (Files.notExists(journal)) {
            require(Files.notExists(file));
            var empty = new Current(null, null, null, null);
            guard.accept(empty);
            return new Recovery(empty, null, false);
        }
        var pointer = Files.readAllBytes(journal);
        var inbox = ManagedInbox.decode(pointer);
        var blobs = new ManagedManifest(file, protobuf, true);
        JsonObject manifest;
        byte[] checkpoint;
        byte[] snapshot;
        Loaded saved;
        Inbox committed;
        boolean advanced;
        IntegerProfile storedProfile;
        try {
            manifest = blobs.load(inbox);
            storedProfile = SnapshotCodec.profile(manifest.getAsJsonObject("profile"));
            if (!inspecting && !storedProfile.equals(profile)) {
                throw new SnapshotException(null, "Incompatible integer profile");
            }
            snapshot = blobs.snapshot(manifest, storedProfile);
            var revision = manifest.get("revision").getAsLong();
            advanced = inbox.hasPrepared() && inbox.getPrepared().getTarget().getRevision() == revision;
            var selected = advanced ? inbox.getPrepared().getTarget() : inbox.getPrevious().getPosition();
            require(selected.getRevision() == revision);
            var state = revision == 0 ? null : blobs.host(selected);
            saved = state == null ? null : new Loaded(revision(state), state);
            checkpoint = state == null ? null : chargedImage(state, snapshot);
            var actual = saved == null ? null : position(saved.revision());
            var resources = ManagedManifest.resources(manifest, storedProfile);
            var ledger = advanced ? settled(inbox, inbox.getPrepared(), saved.state(), resources) : inbox.getPrevious();
            require(Objects.equals(ledger.hasPosition() ? ledger.getPosition() : null, actual));
            if (saved != null) {
                checkBuild(inbox, saved.state().header().getCodeVersion());
                require(inbox.getExecutionId().equals(saved.revision().executionId()));
                require(storedProfile.equals(saved.state().header().getIntegerProfile()));
                verifyCommands(ledger, saved.state());
            }
            committed = inbox.toBuilder().clearPrepared().setPrevious(ledger).build();
            long generation = manifest.get("generation").getAsLong();
            require(generation > 0);
            var projected = blobs.project(committed, saved == null ? null : saved.state(), checkpoint, storedProfile,
                    generation, resources, manifest.getAsJsonArray("archived"),
                    snapshot, manifest);
            require(projected.toString().equals(manifest.toString()));
        } catch (SnapshotException e) {
            throw e;
        } catch (RuntimeException invalid) {
            throw new SnapshotException(null, "Invalid managed manifest");
        }
        // The conventional checkpoint path is a mirror. Only the manifest pointer
        // decides whether a prepared change committed, including a missing first root.
        guard.accept(new Current(saved, inbox, manifest, snapshot));
        if (Files.exists(file) && (saved == null || !saved.state().closed())) {
            require(Files.size(file) <= storedProfile.getSnapshotBytes());
        }
        byte[] mirror = Files.notExists(file) ? null : Files.readAllBytes(file);
        if (!java.util.Arrays.equals(checkpoint, mirror)) {
            var prior = mirror == null ? null : readCheckpoint(mirror);
            if (prior != null) checkBuild(inbox, prior.state().header().getCodeVersion());
            require(advanced && (prior == null ? !inbox.getPrevious().hasPosition()
                    : java.util.Arrays.equals(mirror, chargedImage(blobs.host(inbox.getPrevious().getPosition()), mirror))));
        } else {
            checkpoint = null;
        }
        if (inspecting && !java.util.Arrays.equals(pointer, Files.readAllBytes(journal))) {
            throw new InspectionFailure("Concurrent checkpoint write");
        }
        return new Recovery(new Current(saved, committed, manifest, snapshot), checkpoint, inbox.hasPrepared());
    }

    private static Ledger settled(Inbox inbox, Prepared change, ResumableState state, JsonArray resources) {
        var ledger = finish(inbox, change);
        // An explicit withdrawal can invalidate a scheduled match or timer. Promote
        // independent inputs in order. A measured head stays linked to its
        // blocker until migration, even if the schedule has become obsolete.
        while (ledger.hasPending()) {
            var head = ticket(inbox, ledger.getPending());
            if (!obsoleteSchedule(head, state) || head.blockedBy(resources)) break;
            var updated = ledger.toBuilder().addConsumed(Entry.newBuilder().setInput(ledger.getPending()).setSuperseded(true))
                    .clearPending().clearInvalidPolicyAction();
            if (ledger.getRetainedCount() > 0) updated.setPending(ledger.getRetained(0)).removeRetained(0);
            ledger = updated.build();
        }
        if (!state.closed() || !change.hasEntry()) return ledger;
        var event = JournalCodec.envelope(change.getEntry().getInput().getEnvelope()).event();
        var result = ledger.toBuilder();
        var confirmed = new java.util.ArrayList<Confirmed>();
        if (event instanceof Cancel) confirmed.addAll(receipts(inbox.getPrevious()));
        else if (state.header().hasPanic() && event instanceof Confirmed reply) confirmed.add(reply);
        // Consume every retained verdict included in this closing checkpoint.
        // Leave surviving deadlines ordered for the closed-owner scheduler.
        if (ledger.hasPending()) {
            result.clearPending().clearRetained();
            var inputs = new java.util.ArrayList<Input>();
            inputs.add(ledger.getPending());
            inputs.addAll(ledger.getRetainedList());
            for (var input : inputs) {
                var queued = ticket(inbox, input);
                var retained = queued.input().event();
                if (evidenceTarget(retained) != null) {
                    result.addConsumed(Entry.newBuilder().setInput(input));
                    if (retained instanceof Confirmed receipt) confirmed.add(receipt);
                } else if (obsoleteSchedule(queued, state) && !queued.blockedBy(resources)) {
                    // A consumed verdict may have hidden this firing from the head-only check above.
                    result.addConsumed(Entry.newBuilder().setInput(input).setSuperseded(true));
                } else if (!result.hasPending()) result.setPending(input);
                else result.addRetained(input);
            }
        }
        for (var receipt : confirmed) {
            var slot = dispatch(inbox, receipt.operationId());
            result.getConsumedBuilder(slot.entry()).getCommandsBuilder(slot.index()).setAcknowledged(true);
        }
        return result.build();
    }

    org.graalvm.polyglot.Source launchSource(java.util.function.BiFunction<Loaded, Ticket, org.graalvm.polyglot.Source> resolver)
            throws IOException {
        return locked(current -> resolver.apply(current.saved(), current.pending()),
                current -> resolver.apply(current.saved(), current.pending()));
    }

    public Loaded read() throws IOException {
        return read(ignored -> {});
    }

    public Loaded read(Consumer<Loaded> verify) throws IOException {
        return locked(current -> {
            if (current.saved() == null) throw new IOException("State file not found: " + file);
            verify.accept(current.saved());
        }, Current::saved);
    }

    /** Capture the journal metadata under the fence. Project it only after releasing the lock. */
    interface Observation {
        JsonArray blockers();
        java.util.Set<String> verified();
    }

    record Commit(Revision revision, JsonObject manifest, Ledger ledger) implements Observation {
        public JsonArray blockers() { return manifest.getAsJsonArray("blockers"); }
        public java.util.Set<String> verified() { return verifiedReceipts(ledger); }
    }

    private static java.util.Set<String> verifiedReceipts(Ledger ledger) {
        return verdicts(ledger).stream().filter(event -> event instanceof Confirmed || event instanceof ChildReported)
                .map(ManagedInbox::evidenceTarget)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    record View(Loaded loaded, Ticket pending, Map<String, String> dispatchKeys,
                JsonArray blockers, JsonArray archived, boolean limited, boolean replayBlocked,
                java.util.Set<String> queuedTimers, java.util.Set<String> verified) implements Observation {
        boolean policyRetry() {
            return blockers.asList().stream().map(item -> item.getAsJsonObject()).anyMatch(block ->
                    block.get("reason").getAsString().equals("InvalidPolicy") && !block.get("deliveryId").isJsonNull());
        }
    }

    private static java.util.Set<String> queuedTimers(Inbox inbox) {
        if (inbox == null || !inbox.getPrevious().hasPending()) return java.util.Set.of();
        var ledger = inbox.getPrevious();
        var timers = new java.util.HashSet<String>();
        // An admitted report reserves that child ahead of later ticks, even
        // while it waits for a larger profile. A duplicate cannot be queued.
        for (var event : verdicts(ledger)) {
            if (event instanceof ChildReported child) timers.add(child.operationId());
        }
        if (JournalCodec.envelope(ledger.getPending().getEnvelope()).event() instanceof TimerFired tick) timers.add(tick.operationId());
        for (var input : ledger.getRetainedList()) {
            if (JournalCodec.envelope(input.getEnvelope()).event() instanceof TimerFired tick) timers.add(tick.operationId());
        }
        return java.util.Set.copyOf(timers);
    }

    void retainTick(Revision expected, Ticket ticket) throws IOException {
        locked(current -> {
            current.fence(expected);
            if (!current.replayBlocked() || current.pending() == null || !(ticket.input().event() instanceof TimerFired tick)) {
                throw new SnapshotException(null, "Stale timer admission");
            }
            if (queuedTimers(current.inbox()).contains(tick.operationId())) return null;
            var timer = ManagedTransition.timer(current.saved().state().getAwaitableTable(), tick.operationId());
            require(timer.operation().uncertain() == ticket.sourceId().equals(excludedDeadline(ticket.input())));
            var inbox = current.inbox().toBuilder();
            inbox.getPreviousBuilder().addRetained(input(ticket));
            verifyCommands(inbox.getPrevious(), current.saved().state());
            persist(current, inbox.build(), "admit", current.resources());
            return null;
        });
    }

    /** Check the requested build and writer fence before reconciling, including a missing root. */
    View inspect(String build, Consumer<Loaded> guard) throws IOException {
        return locked(current -> {
            if (current.inbox() != null) checkBuild(current.inbox(), build);
            guard.accept(current.saved());
        }, current -> {
            var keys = new HashMap<String, String>();
            if (current.inbox() != null) {
                for (var entry : current.inbox().getPrevious().getConsumedList()) {
                    for (var publication : entry.getCommandsList()) {
                        var issued = JournalCodec.issued(publication.getIssued());
                        if (issued.command() instanceof Dispatch d) {
                            keys.put(d.operationId(), commandKey(current.inbox(), issued.id()));
                        }
                    }
                }
            }
            return new View(current.saved(), current.pending(), Map.copyOf(keys),
                    current.blockers(), current.archived(), current.limited(), current.replayBlocked(), queuedTimers(current.inbox()),
                    current.inbox() == null ? java.util.Set.of() : verifiedReceipts(current.inbox().getPrevious()));
        });
    }

    private static final class InvalidMirror extends IOException {
        InvalidMirror(Exception cause) {
            super("[RL3006] Invalid checkpoint. Restore an intact file in the correct format.", cause);
        }
    }

    private Loaded readCheckpoint(byte[] bytes) throws IOException {
        try {
            var state = ResumableState.readCheckpointView(bytes, protobuf);
            return new Loaded(revision(state), state);
        } catch (SnapshotException e) {
            throw e;
        } catch (Exception e) {
            throw new InvalidMirror(e);
        }
    }

    private static Revision revision(ResumableState state) {
        return new Revision(state.header().getExecutionId(), state.header().getStateVersion(), state.toProto().getChecksum());
    }

    Loaded checkCurrent(Loaded previous) throws IOException {
        return locked(current -> {
            current.fence(previous == null ? null : previous.revision());
        }, Current::saved);
    }

    public Ticket pending(Revision expected, String build) throws IOException {
        return locked(current -> {
            current.fence(expected);
            if (current.inbox() != null) checkBuild(current.inbox(), build);
        }, Current::pending);
    }

    List<Envelope> verdictEnvelopesAt(Revision expected) throws IOException {
        return locked(current -> {
            current.fence(expected);
            return verdictEnvelopes(current.inbox().getPrevious());
        });
    }

    public boolean consumed(Revision expected, Ticket proposed) throws IOException {
        return consumedAt(expected, proposed) != null;
    }

    Commit consumedAt(Revision expected, Ticket proposed) throws IOException {
        return locked(current -> {
            current.fence(expected);
            if (current.pending() != null) matches(current.pending(), proposed);
            return ManagedInbox.consumed(current.inbox(), proposed)
                    ? new Commit(expected, current.manifest(), current.inbox().getPrevious()) : null;
        });
    }

    static final class Occupied extends IllegalStateException {
        final boolean awaitingVerdict;
        Occupied() { this(false); }
        Occupied(boolean awaitingVerdict) {
            super("Another input is pending");
            this.awaitingVerdict = awaitingVerdict;
        }
    }

    public Ticket admit(Revision expected, Ticket proposed) throws IOException {
        var result = admitEvent(expected, proposed);
        return result.duplicate() == null ? result.ticket() : null;
    }

    /** Keep the original retained ticket and the journal generation that recognized the retry. */
    record Admission(Ticket ticket, Commit duplicate) {}

    Admission admitEvent(Revision expected, Ticket proposed) throws IOException {
        // Only retainTick may certify deadline exclusion against the locked attempt.
        if (proposed.sourceId().equals(excludedDeadline(proposed.input()))) {
            throw new IllegalArgumentException("Reserved deadline identity");
        }
        return locked(current -> current.fence(expected), current -> {
            var inbox = current.inbox() == null ? claim(proposed.input().executionId(), proposed.build()) : current.inbox();
            if (ManagedInbox.consumed(inbox, proposed)) return current.duplicate(proposed);
            if (current.saved() != null && current.saved().state().closed()) throw new IllegalStateException("Execution closed");
            var prior = current.pending();
            if (prior != null) {
                if (prior.input().event() instanceof TimerFired tick && proposed.input().event() instanceof ChildReported report
                        && tick.operationId().equals(report.operationId())) {
                    throw new IllegalStateException("Child deadline pending");
                }
                if (matches(prior, proposed) || evidenceTarget(proposed.input().event()) != null
                        && prior.input().event().equals(proposed.input().event())) {
                    return current.saved() != null && current.replayBlocked()
                            ? current.duplicate(prior) : new Admission(prior, null);
                }
                for (var input : inbox.getPrevious().getRetainedList()) {
                    var retained = ticket(inbox, input);
                    if (matches(retained, proposed)) return current.duplicate(retained);
                    if (retained.input().event() instanceof TimerFired
                            && retained.sourceId().equals(excludedDeadline(retained.input()))
                            && evidenceTarget(proposed.input().event()) != null) continue;
                    if (ManagedManifest.target(retained.input().event()).equals(ManagedManifest.target(proposed.input().event()))) {
                        if (retained.input().event().equals(proposed.input().event())) return current.duplicate(retained);
                        throw new IllegalStateException("Conflict with retained verdict");
                    }
                }
                throw new Occupied(evidenceTarget(prior.input().event()) != null);
            }
            if (proposed.parked()) throw new IllegalArgumentException("Cannot admit a parked input");
            setPending(current, inbox, proposed, "admit");
            return new Admission(proposed, null);
        });
    }

    private void setPending(Current current, Inbox inbox, Ticket next, String phase) throws IOException {
        var result = inbox.toBuilder();
        result.getPreviousBuilder().setPending(input(next)).clearInvalidPolicyAction();
        persist(current, result.build(), phase, current.resources());
    }

    /** A deterministic guest error before the first checkpoint leaves no execution to resume. */
    void releaseFailedStart(Ticket original) throws IOException {
        locked(current -> {
            current.fence(null);
            if (!(original.input().event() instanceof Start start) || start.deferred() || original.parked()
                    || !original.equals(current.pending()) || current.inbox().hasPrepared()) {
                throw new SnapshotException(null, "Stale or ineligible start claim");
            }
        }, current -> {
            hook.accept("before-release");
            Files.delete(journal);
            syncDirectory();
            hook.accept("after-release");
            return null;
        });
    }

    public void park(Revision expected, Ticket ticket) throws IOException {
        locked(current -> {
            current.fence(expected);
            if (!ticket.equals(current.pending())) throw new IllegalStateException("Stale pending input");
            if (!ticket.parked()) {
                setPending(current, current.inbox(), new Ticket(ticket.sourceId(), ticket.acceptedAt(), ticket.input(),
                        ticket.build(), true), "park");
            }
            return null;
        });
    }

    static Ticket correction(Ticket original, Event replacement) {
        if (!original.parked()) throw new IllegalStateException("Input is not parked");
        var prior = original.input();
        if (!prior.event().equals(replacement) && !(prior.event() instanceof Completion old
                && replacement instanceof Completion corrected && old.operationId().equals(corrected.operationId()))) {
            throw new IllegalArgumentException("Correction must target the original completion");
        }
        return new Ticket(original.sourceId(), original.acceptedAt(),
                new Envelope(prior.executionId(), prior.eventId(), prior.timestamp(), replacement), original.build(), false);
    }

    public Revision commit(Revision expected, ResumableState next) throws IOException {
        return commit(expected, next, null, List.of());
    }

    public Revision commit(Revision expected, ResumableState next, Ticket ticket, List<Issued> commands) throws IOException {
        return commitEvent(expected, next, ticket, commands, null).revision();
    }

    Commit commitEvent(Revision expected, ResumableState next, Ticket ticket, List<Issued> commands, Ticket original)
            throws IOException {
        next.validate();
        return commitDetached(expected, ResumableState.fromProto(next.toProto()), ticket, List.copyOf(commands), original, false);
    }

    Revision commitPoll(Revision expected, ResumableState next) throws IOException {
        next.validate();
        return commitDetached(expected, ResumableState.fromProto(next.toProto()), null, List.of(), null, true).revision();
    }

    private Commit commitDetached(Revision expected, ResumableState next, Ticket ticket, List<Issued> commands,
                                    Ticket original, boolean poll) throws IOException {
        var target = revision(next);
        return locked(current -> {
            current.fence(expected);
            // Admission and parking change the inbox without advancing the checkpoint revision.
            if (poll && current.pending() != null && !current.replayBlocked()) throw new Occupied();
            // A duplicate invalidation can be admitted after dispatch reads the
            // checkpoint. Keep its attempt current until that verdict is consumed.
            if (ticket == null && current.saved() != null) {
                for (var verdict : verdicts(current.inbox().getPrevious())) {
                    var id = evidenceTarget(verdict);
                    var prior = current.saved().state().getAwaitableTable().get(id);
                    var proposed = next.getAwaitableTable().get(id);
                    if (prior == null || proposed == null
                            || !prior.operation().attempts().equals(proposed.operation().attempts())) {
                        throw new Occupied();
                    }
                }
            }
        }, current -> {
            var inbox = current.inbox() == null ? claim(target.executionId(), next.header().getCodeVersion()) : current.inbox();
            checkBuild(inbox, next.header().getCodeVersion());
            require(inbox.getExecutionId().equals(target.executionId()));
            if (expected != null && current.saved().state().closed()) {
                var terminal = current.saved().state();
                if (!terminal.header().getLifecycle().equals(next.header().getLifecycle())
                        || !terminal.header().getPanic().equals(next.header().getPanic())
                        || !StateValueCodec.toProto(terminal.terminalResult()).equals(StateValueCodec.toProto(next.terminalResult()))) {
                    throw new SnapshotException(next.header(), "Execution already closed");
                }
            }
            if (original != null && (!original.equals(current.pending())
                    || !correction(original, ticket.input().event()).equals(ticket))) {
                throw new IllegalStateException("Stale correction");
            }
            require(profile.equals(next.header().getIntegerProfile()));
            // Retention changes the inbox generation without advancing the checkpoint.
            // A concurrent cancellation must include every verdict accepted before its fence.
            if (next.closed() && current.pending() != null) {
                for (var verdict : verdicts(inbox.getPrevious())) {
                    if (verdict instanceof Withdrawn) continue;
                    var handle = next.getAwaitableTable().get(evidenceTarget(verdict));
                    require(handle != null && !handle.operation().uncertain()
                            && (!(verdict instanceof ChildReported) || !handle.isPending()));
                }
            }
            var bytes = chargedImage(next, current.snapshot());
            boolean wasClosed = current.saved() != null && current.saved().state().closed();
            if (!wasClosed) checkBudget(next, bytes);
            // Only a closing control can supersede the entire queue. A normal
            // completion consumes its own ticket and can leave request deadlines.
            var change = prepare(inbox, target, ticket, commands, original != null, wasClosed, next.closed() && !wasClosed);
            if (target.equals(expected) && ticket != null && commands.isEmpty()) {
                // A no-op needs only one atomic consumption write. Identical checkpoint positions
                // could not disambiguate a prepared replacement after a crash.
                var resources = current.resources();
                var ledger = settled(inbox, change, next, resources);
                var manifest = persist(current, inbox.toBuilder().setPrevious(ledger).build(), "finalize", resources);
                return new Commit(target, manifest, ledger);
            } else {
                if (expected != null && target.version() != Math.incrementExact(expected.version())) {
                    throw new SnapshotException(next.header(), "Stale checkpoint writer");
                }
                return replace(current, inbox, change, next, bytes, null);
            }
        });
    }

    private static boolean obsoleteSchedule(Ticket pending, ResumableState next) {
        if (pending.input().event() instanceof TimerFired timer) {
            if (pending.sourceId().equals(excludedDeadline(pending.input()))) return true;
            // Admission changes the inbox without advancing the checkpoint revision. An intent
            // on this request would make the admitted deadline impossible to replay.
            var handle = next.getAwaitableTable().get(timer.operationId());
            if (handle == null) return true;
            if (handle.operation().uncertain()) {
                throw new SnapshotException(next.header(), "Deadline admitted before dispatch");
            }
            // Successful completion may leave an external request alive past its owner.
            return !handle.isPending() || !ManagedTransition.eligible(next, handle);
        }
        if (!(pending.input().event() instanceof SignalMatched match)) return false;
        // A verdict can withdraw a receive or make the continuation ready before a scheduled
        // match commits. Retire only that scheduling decision. The accepted signal stays queued.
        var table = next.getAwaitableTable();
        var wait = next.getAwaitedHandleId();
        return wait != null && !table.get(wait).isPending() || !match.equals(ManagedTransition.nextMatch(table));
    }

    private static void checkBudget(ResumableState next, byte[] bytes) {
        long bound = next.header().getIntegerProfile().getSnapshotBytes();
        if (bytes.length > bound && !next.header().hasPanic() && !next.header().getLifecycle().equals("CANCELED")) {
            throw new IntegerLimits.Breach(IntegerLimits.diagnostic("snapshot", bound, "checkpoint", "suspend"));
        }
    }

    /** A deployment error keeps the original event, not speculative activity from the failed evaluation. */
    Commit retainPolicy(Revision expected, Ticket ticket, PaymentBinding.InvalidPolicy failure) throws IOException {
        return locked(current -> {
            current.fence(expected);
            if (!ticket.equals(current.pending()) || current.replayBlocked()) {
                throw new SnapshotException(null, "Stale policy decision");
            }
            var next = current.inbox().toBuilder();
            next.getPreviousBuilder().setInvalidPolicyAction(failure.action());
            var inbox = next.build();
            var manifest = persist(current, inbox, "policy", current.resources());
            return new Commit(expected, manifest, inbox.getPrevious());
        });
    }

    /** Retain the original admission and emission clock, without committing speculative work. */
    Commit retainLimit(Revision expected, Ticket ticket, IntegerLimits.Breach breach) throws IOException {
        return locked(current -> {
            current.fence(expected);
            var resources = current.resources();
            var inbox = current.inbox();
            boolean head = ticket.equals(current.pending());
            if (!head) {
                var receipt = ticket.input().event();
                if (current.pending() == null || !(receipt instanceof Confirmed || receipt instanceof ChildReported)) {
                    throw new SnapshotException(null, "Stale quota decision");
                }
                if (verdicts(inbox.getPrevious()).contains(receipt)) return null;
                checkVerdict(inbox.getPrevious(), receipt);
                var queued = inbox.toBuilder();
                queued.getPreviousBuilder().addRetained(input(ticket));
                inbox = queued.build();
                verifyCommands(inbox.getPrevious(), current.saved().state());
            } else if (current.replayBlocked()) return null;
            else if (inbox.getPrevious().hasInvalidPolicyAction()) {
                var next = inbox.toBuilder();
                next.getPreviousBuilder().clearInvalidPolicyAction();
                inbox = next.build();
            }
            var blocker = ManagedManifest.blocker("ResourceLimit", ManagedManifest.target(ticket.input().event()),
                    ticket.deliveryId(), breach.diagnostic());
            if (head) resources.asList().add(0, blocker);
            else resources.add(blocker);
            var manifest = persist(current, inbox, "block", resources);
            return new Commit(expected, manifest, inbox.getPrevious());
        });
    }

    /** Explicit successor profile. Reopen using the new profile after the fenced replacement. */
    public void migrateProfile(String executionId, long expectedGeneration, IntegerProfile successor) throws IOException {
        IntegerLimits.validate(successor);
        locked(current -> {
            var inbox = current.inbox();
            if (inbox == null || !inbox.getExecutionId().equals(executionId) || current.generation() != expectedGeneration) {
                throw new SnapshotException(null, "Stale profile migration");
            }
            if (!current.limited() || successor.equals(profile) || successor.getMagnitudeBits() < profile.getMagnitudeBits()
                    || successor.getNumericInputBytes() < profile.getNumericInputBytes()
                    || successor.getSnapshotBytes() < profile.getSnapshotBytes()) throw new IllegalArgumentException("Invalid successor");
            if (current.saved() == null) {
                var archived = current.archived().deepCopy();
                var remaining = recheck(current, successor, archived);
                var blobs = new ManagedManifest(file, protobuf, false);
                var manifest = blobs.project(inbox, null, null, successor, Math.incrementExact(current.generation()), remaining, archived, null, current.manifest());
                write(journal, ManagedInbox.encode(blobs.publish(inbox, manifest)), "migrate");
            } else {
                var next = ResumableState.fromProto(current.saved().state().toProto());
                next.migrateProfile(successor);
                next.validate();
                var bytes = checkpointBytes(next);
                checkBudget(next, bytes);
                var change = prepare(inbox, revision(next), null, List.of(), false, false, false);
                replace(current, inbox, change, next, bytes, null);
            }
            return null;
        });
    }

    /** Admission can survive a crash before its measured blocker is recorded.
     * Recheck the ordered inputs themselves, even those with no diagnostic yet. */
    private static JsonArray recheck(Current current, IntegerProfile successor, JsonArray archived) {
        var linked = new HashMap<String, JsonObject>();
        for (var item : current.blockers()) {
            var block = item.getAsJsonObject();
            if (!block.get("reason").getAsString().equals("ResourceLimit")) continue;
            if (block.get("deliveryId").isJsonNull()) {
                // Unchanged host holds are projected from the migrated snapshot header.
                if (increased(block, successor)) archived.add(item);
            } else {
                require(linked.put(block.get("deliveryId").getAsString(), block) == null);
            }
        }

        var ledger = current.inbox().getPrevious();
        var remaining = new JsonArray();
        if (ledger.hasPending()) {
            var inputs = new java.util.ArrayList<Input>();
            inputs.add(ledger.getPending());
            inputs.addAll(ledger.getRetainedList());
            for (var input : inputs) {
                var event = JournalCodec.envelope(input.getEnvelope()).event();
                var delivery = event instanceof Start ? "start" : input.getSourceId();
                var prior = linked.remove(delivery);
                try {
                    if (event instanceof Confirmed receipt) IntegerLimits.checkValue(receipt.value(), successor, "reply", "retain");
                    if (event instanceof ChildReported child && child.value() != null) {
                        IntegerLimits.checkValue(child.value(), successor, "child", "retain");
                    }
                    if (event instanceof Completion reply) IntegerLimits.checkValue(reply.value(), successor, "reply", "retain");
                } catch (IntegerLimits.Breach breach) {
                    remaining.add(ManagedManifest.blocker("ResourceLimit", ManagedManifest.target(event), delivery, breach.diagnostic()));
                    continue;
                }
                if (prior != null) {
                    if (increased(prior, successor)) archived.add(prior);
                    else remaining.add(prior);
                }
            }
        }
        require(linked.isEmpty());
        return remaining;
    }

    private static boolean increased(JsonObject block, IntegerProfile successor) {
        var detail = block.getAsJsonObject("diagnostic");
        return ManagedManifest.bound(successor, detail.get("kind").getAsString()) > detail.get("bound").getAsLong();
    }

    /** Diagnostic snapshot detached from all runner state. */
    public JsonObject manifest() throws IOException {
        return locked(current -> {
            if (current.manifest() == null) throw new IOException("Missing execution");
            return current.manifest().deepCopy();
        });
    }

    static final int VALUE_DEPTH = 96;

    // Parents are created after their children. Walk backwards so each value
    // reserves space for the deepest pending product in which it can appear.
    static Map<String, Integer> joinDepths(ResumableState state) {
        if (state.header().hasPanic() || state.header().getLifecycle().equals("CANCELED")) return Map.of();
        var depths = new HashMap<String, Integer>();
        // A later frame can retain the collected list. Reserve its two protobuf
        // levels once per handle before propagating through pending joins.
        for (var frame : state.framesInnermostFirst()) {
            if (frame.getLocals().get(FrameState.POSITIONS) instanceof ReLangList positions) {
                for (var item : positions.elements()) {
                    if (item instanceof AwaitableHandle handle) depths.put(handle.getId(), 2);
                }
            }
        }
        var parents = state.getAwaitableTable().getAll().values().stream()
                .filter(h -> h.isPending() && !h.operation().children().isEmpty())
                .sorted(Comparator.comparingLong(AwaitableHandle::sequence).reversed()).toList();
        for (var parent : parents) {
            var op = parent.operation();
            int inherited = depths.getOrDefault(parent.getId(), 0);
            var children = op.children();
            for (int i = 0; i < children.size(); i++) {
                // In ((a & b) & c), a and b need two pairs of protobuf wrappers, c only one.
                int pairs = op.kind() == Operation.Kind.AND ? children.size() - Math.max(1, i) : 0;
                depths.merge(children.get(i), inherited + 2 * pairs, Math::max);
            }
        }
        return depths;
    }

    static boolean fitsJoin(LocalValue value, int depth) {
        if (depth == 0) return true;
        if (depth > VALUE_DEPTH) return false;
        var input = value.toByteString().newCodedInput();
        input.setRecursionLimit(VALUE_DEPTH - depth);
        try {
            LocalValue.parseFrom(input);
            return true;
        } catch (IOException tooDeep) {
            return false;
        }
    }

    static final class Unpersistable extends IOException {
        Unpersistable(InvalidProtocolBufferException cause) {
            super("The generated checkpoint exceeds the protobuf nesting limit", cause);
        }
    }

    /** Reuse the charged image for changes confined to the host. The manifest
     * fences the latest revision, even when its encoded width has increased. */
    private byte[] chargedImage(ResumableState state, byte[] prior) throws IOException {
        var bytes = checkpointBytes(state);
        if (prior == null || java.util.Arrays.equals(prior, bytes)) return bytes;
        var saved = readCheckpoint(prior).state();
        if (saved.header().getStateVersion() >= state.header().getStateVersion()) return bytes;
        if (!workflow(saved).equals(workflow(state))) return bytes;
        require(java.util.Arrays.equals(prior, checkpointBytes(saved)));
        return prior;
    }

    private static ResumableStateProto workflow(ResumableState state) {
        var image = state.checkpointView().toProto().toBuilder().clearChecksum();
        image.getHeaderBuilder().clearStateVersion().clearCapturedAt().clearHostBlockers();
        return image.build();
    }

    private byte[] checkpointBytes(ResumableState next) throws Unpersistable {
        var clean = next.checkpointView();
        if (!protobuf) return clean.toJson().getBytes(StandardCharsets.UTF_8);
        var bytes = clean.toProtoBytes();
        try {
            // Guest expressions can wrap a valid input. Test the actual bytes with the
            // restore parser before preparing the journal or publishing any commands.
            var parsed = ResumableStateProto.parseFrom(bytes);
            // A continuation can create a join around an already accepted value.
            // Check it before publishing any work needed to complete that join.
            for (var entry : joinDepths(next).entrySet()) {
                var handle = parsed.getAwaitablesOrThrow(entry.getKey());
                if (entry.getValue() > VALUE_DEPTH || (handle.getStatus().equals("RESOLVED")
                        && !fitsJoin(handle.getResult(), entry.getValue()))) {
                    throw new InvalidProtocolBufferException("Pending product or list exceeds nesting limit");
                }
            }
        } catch (InvalidProtocolBufferException invalid) {
            throw new Unpersistable(invalid);
        }
        return bytes;
    }

    private Commit replace(Current current, Inbox inbox, Prepared change, ResumableState next, byte[] bytes,
                         Current copy) throws IOException {
        var prior = copy == null ? current : copy;
        var successor = next.header().getIntegerProfile();
        boolean migrating = !successor.equals(profile);
        var archived = prior.archived().deepCopy();
        if (next.closed() && copy == null) {
            archived.addAll(prior.blockers());
            if (prior.saved() != null && prior.saved().state().closed() && change.hasEntry()) {
                var late = change.getEntry().getInput();
                var event = JournalCodec.envelope(late.getEnvelope()).event();
                if (event instanceof Confirmed || event instanceof ChildReported) {
                    try {
                        if (event instanceof Confirmed receipt) IntegerLimits.checkValue(receipt.value(), successor, "reply", "retain");
                        if (event instanceof ChildReported child && child.value() != null) {
                            IntegerLimits.checkValue(child.value(), successor, "child", "retain");
                        }
                        if (bytes.length > successor.getSnapshotBytes()) throw new IntegerLimits.Breach(
                                IntegerLimits.diagnostic("snapshot", successor.getSnapshotBytes(), "checkpoint", "retain"));
                    } catch (IntegerLimits.Breach breach) {
                        archived.add(ManagedManifest.blocker("ResourceLimit", ManagedManifest.target(event), late.getSourceId(), breach.diagnostic()));
                    }
                }
            }
        }
        var resources = next.closed() ? new JsonArray()
                : migrating ? recheck(prior, successor, archived) : prior.resources();
        var finalized = inbox.toBuilder().setPrevious(settled(inbox, change, next, resources)).build();
        verifyCommands(finalized.getPrevious(), next);
        var blobs = new ManagedManifest(file, protobuf, false);
        var manifest = blobs.project(finalized, next, bytes, successor,
                copy == null ? Math.incrementExact(current.generation()) : copy.generation(),
                resources, archived,
                prior.snapshot(), prior.manifest());
        var target = blobs.publish(finalized, manifest);
        var prepared = inbox.toBuilder().setPrepared(change).build();
        // First child admission publishes directly. A provisional start would
        // leave cancellation unable to distinguish a child from an abandoned claim.
        if (current.inbox() != null || !next.header().hasParentExecutionId()) {
            persist(current, prepared, "prepare", current.resources());
        }
        var pointer = prepared.toBuilder().setManifestSize(target.getManifestSize())
                .setManifestSha256(target.getManifestSha256()).build();
        write(journal, ManagedInbox.encode(pointer), "checkpoint");
        if (bytes != current.snapshot()) write(file, bytes, "mirror");
        write(journal, ManagedInbox.encode(target), "finalize");
        var position = change.getTarget();
        var revision = new Revision(inbox.getExecutionId(), position.getRevision(), position.getCheckpointChecksum());
        return new Commit(revision, manifest, finalized.getPrevious());
    }

    /** Serialize the absence proof and admission with every writer of the parent.
     * Child stores are locked strictly after their parent. Never invoke guest code here. */
    CheckpointStore child(Revision expected, String id, boolean create, IntegerProfile capacity, long time)
            throws IOException {
        return locked(parent -> {
            parent.fence(expected);
            var state = parent.saved().state();
            var handle = state.getAwaitableTable().get(id);
            if (handle == null || handle.operation().kind() != Operation.Kind.SPAWN
                    || !java.util.UUID.fromString(id).toString().equals(id)) {
                throw new IllegalArgumentException("Expected a spawn operation");
            }
            var operation = handle.operation();
            var path = file.resolveSibling(".relang-child-" + id);
            var pointer = path.resolveSibling(path.getFileName() + ".inbox");
            var selected = operation.spawnProfile();
            if (!Files.notExists(pointer, NOFOLLOW_LINKS)) {
                // A migrated child owns its new profile. Full validation under the
                // child lock rejects a concurrent cutover before using this selection.
                require(Files.isRegularFile(pointer, NOFOLLOW_LINKS));
                var manifest = new ManagedManifest(path, protobuf, true).load(ManagedInbox.decode(Files.readAllBytes(pointer)));
                selected = SnapshotCodec.profile(manifest.getAsJsonObject("profile"));
            }
            if (capacity != null && (capacity.getMagnitudeBits() < selected.getMagnitudeBits()
                    || capacity.getNumericInputBytes() < selected.getNumericInputBytes()
                    || capacity.getSnapshotBytes() < selected.getSnapshotBytes())) {
                throw new IllegalStateException("Incompatible child placement");
            }
            var child = new CheckpointStore(path, protobuf ? "protobuf" : "json", hook, selected);
            return child.locked(current -> {
                var arguments = StateValueCodec.toProto(operation.argument()).getListValue().getElementsList();
                if (current.saved() != null) {
                    var header = current.saved().state().header();
                    require(header.getExecutionId().equals(id) && header.getParentExecutionId().equals(expected.executionId())
                            && header.getCodeVersion().equals(state.header().getCodeVersion())
                            && header.getChildFunction().equals(operation.name()) && header.getChildArgumentsList().equals(arguments));
                    return child;
                }
                // Failed reads, provisional claims or a missing mirror with an unresolved
                // journal never establish absence. Only an empty store does.
                require(current.inbox() == null && Files.notExists(path, NOFOLLOW_LINKS));
                if (!create) return null;
                if (!handle.isPending() || handle.cancellationRequested() || !ManagedTransition.eligible(state, handle)) {
                    throw new IllegalStateException("Child creation fenced");
                }
                var input = new Envelope(id, "start", time, new Start(id, arguments, List.of(), true));
                var initial = IntegerLimits.evaluate(child.profile, () ->
                        ResumableState.fromProto(ManagedTransition.admitChild(state.toProto(), id, input)));
                var start = new Ticket("child/" + id, time, input, initial.header().getCodeVersion(), false);
                var inbox = claim(id, start.build());
                var change = prepare(inbox, revision(initial), start, List.of(), false, false, false);
                var bytes = child.checkpointBytes(initial);
                checkBudget(initial, bytes);
                child.replace(current, inbox, change, initial, bytes, null);
                return child;
            });
        });
    }

    /** Transfer the complete execution, including the original command namespace. */
    public void copyTo(Revision expected, CheckpointStore destination) throws IOException {
        var source = locked(current -> {
            current.fence(Objects.requireNonNull(expected));
            var state = current.saved().state();
            if (state.header().hasParentExecutionId() || state.getAwaitableTable().getAll().values().stream()
                    .anyMatch(handle -> handle.operation().kind() == Operation.Kind.SPAWN)) {
                throw new IllegalStateException("Keep the execution family under its original creation fence");
            }
            return current;
        });
        destination.locked(current -> {
            require(destination.protobuf == protobuf && destination.profile.equals(profile));
            // Recording a resource blocker can advance the manifest without
            // changing the checkpoint revision or even the pending input.
            var inbox = source.inbox().toBuilder().clearChecksum();
            var existing = current.inbox() == null ? null : current.inbox().toBuilder().clearChecksum();
            if (existing != null && inbox.build().equals(existing.build())) return null;
            current.fence(null);
            // Only a provisional, empty copy claim has its own manifest.
            var empty = inbox.clearManifestSize().clearManifestSha256().setPrevious(Ledger.getDefaultInstance()).build();
            if (existing != null) require(existing.clearManifestSize().clearManifestSha256().build().equals(empty));
            var copy = Prepared.newBuilder().setAction(Prepared.Action.COPY).setTarget(position(expected))
                    .setImported(source.inbox().getPrevious()).build();
            var blobs = new ManagedManifest(destination.file, protobuf, false);
            blobs.copyWithdrawnAttemptsFrom(new ManagedManifest(file, protobuf, true), source.manifest());
            destination.replace(current, empty, copy, source.saved().state(), destination.chargedImage(source.saved().state(), source.snapshot()), source);
            return null;
        });
    }

    public List<Issued> commands() throws IOException {
        return locked(current -> current.inbox() == null ? List.of() : current.inbox().getPrevious().getConsumedList()
                .stream().flatMap(entry -> entry.getCommandsList().stream())
                .map(publication -> JournalCodec.issued(publication.getIssued())).toList());
    }

    public int consumedCount() throws IOException {
        return locked(current -> current.inbox() == null ? 0 : current.inbox().getPrevious().getConsumedCount());
    }

    private record DispatchSlot(int entry, int index, Issued issued, boolean acknowledged) {}

    private static DispatchSlot dispatch(Inbox inbox, String operationId) {
        var ledger = inbox.getPrevious();
        for (int i = 0; i < ledger.getConsumedCount(); i++) {
            var entry = ledger.getConsumed(i);
            for (int j = 0; j < entry.getCommandsCount(); j++) {
                var publication = entry.getCommands(j);
                var issued = JournalCodec.issued(publication.getIssued());
                if (issued.command() instanceof Dispatch d && d.operationId().equals(operationId)) {
                    return new DispatchSlot(i, j, issued, publication.getAcknowledged());
                }
            }
        }
        throw new IllegalStateException("Missing committed dispatch");
    }

    /** Admission can reserve a verdict without changing the checkpoint revision. */
    String authorizeSend(Revision expected, String operationId) throws IOException {
        return locked(current -> {
            current.fence(expected);
            for (var verdict : verdicts(current.inbox().getPrevious())) {
                if (operationId.equals(evidenceTarget(verdict))) throw new Occupied();
            }
            return commandKey(current.inbox(), dispatch(current.inbox(), operationId).issued().id());
        });
    }

    public String commandKey(Revision expected, String operationId) throws IOException {
        return locked(current -> {
            current.fence(Objects.requireNonNull(expected));
            var id = dispatch(current.inbox(), operationId).issued().id();
            return commandKey(current.inbox(), id);
        });
    }

    private static String commandKey(Inbox inbox, CommandId id) {
        return inbox.getNamespace() + "." + keyPart(id.executionId()) + "."
                + keyPart(id.eventId()) + "." + id.commandIndex();
    }

    private static String keyPart(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    public boolean acknowledged(Revision expected, String operationId) throws IOException {
        return locked(current -> {
            current.fence(Objects.requireNonNull(expected));
            return dispatch(current.inbox(), operationId).acknowledged();
        });
    }

    public void acknowledge(Revision expected, String operationId) throws IOException {
        locked(current -> current.fence(Objects.requireNonNull(expected)), current -> {
            var slot = dispatch(current.inbox(), operationId);
            if (!slot.acknowledged()) {
                var next = current.inbox().toBuilder();
                next.getPreviousBuilder().getConsumedBuilder(slot.entry()).getCommandsBuilder(slot.index()).setAcknowledged(true);
                verifyCommands(next.getPrevious(), current.saved().state());
                persist(current, next.build(), "acknowledge", current.resources());
            }
            return null;
        });
    }

    private JsonObject persist(Current current, Inbox inbox, String phase, JsonArray resources) throws IOException {
        var blobs = new ManagedManifest(file, protobuf, false);
        var state = current.saved() == null ? null : current.saved().state();
        var manifest = blobs.project(inbox, state, current.snapshot(), profile,
                Math.incrementExact(current.generation()), resources, current.archived(), current.snapshot(), current.manifest());
        write(journal, ManagedInbox.encode(blobs.publish(inbox, manifest)), phase);
        return manifest;
    }

    private void syncDirectory() throws IOException {
        try (var parent = FileChannel.open(file.getParent(), READ)) {
            parent.force(true);
        }
    }

    private void write(Path destination, byte[] bytes, String phase) throws IOException {
        hook.accept("before-" + phase);
        var directory = file.getParent();
        var temp = Files.createTempFile(directory, ".relang-", ".tmp");
        try {
            try (var output = FileChannel.open(temp, WRITE)) {
                var buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) output.write(buffer);
                output.force(true);
            }
            Files.move(temp, destination, ATOMIC_MOVE, REPLACE_EXISTING);
            syncDirectory();
        } finally {
            Files.deleteIfExists(temp);
        }
        hook.accept("after-" + phase);
    }
}
