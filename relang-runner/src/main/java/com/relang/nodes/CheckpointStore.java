package com.relang.nodes;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ManagedInboxProtos.*;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.ResumableStateProtos.LocalValue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import static com.relang.nodes.ManagedInbox.*;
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
    }

    private record Current(Loaded saved, Inbox inbox) {
        void fence(Revision expected) {
            if (!Objects.equals(saved == null ? null : saved.revision(), expected)) {
                throw new SnapshotException(saved == null ? null : saved.state().header(), "Stale checkpoint writer");
            }
        }

        Ticket pending() {
            if (inbox == null || !inbox.getPrevious().hasPending()) return null;
            return ticket(inbox, inbox.getPrevious().getPending());
        }
    }

    private final Path file;
    private final Path journal;
    private final boolean protobuf;
    private final Consumer<String> hook;

    public CheckpointStore(Path file, String format) {
        this(file, format, ignored -> {});
    }

    public CheckpointStore(Path file, String format, Consumer<String> hook) {
        this.file = file.toAbsolutePath().normalize();
        journal = this.file.resolveSibling(this.file.getFileName() + ".inbox");
        this.hook = Objects.requireNonNull(hook);
        protobuf = switch (format) {
            case "json" -> false;
            case "protobuf" -> true;
            default -> throw new IllegalArgumentException("Expected json or protobuf");
        };
    }

    @FunctionalInterface
    private interface Guard { void accept(Current current) throws IOException; }

    @FunctionalInterface
    private interface Transaction<T> { T run(Current current) throws IOException; }

    private <T> T locked(Transaction<T> transaction) throws IOException {
        return locked(ignored -> {}, transaction);
    }

    private <T> T locked(Guard guard, Transaction<T> transaction) throws IOException {
        var lock = file.resolveSibling(file.getFileName() + ".lock");
        // The JVM rejects overlapping local file locks instead of waiting.
        synchronized (CheckpointStore.class) {
            try (var channel = FileChannel.open(lock, CREATE, WRITE); var ignored = channel.lock()) {
                return transaction.run(recover(guard));
            }
        }
    }

    private Current recover(Guard guard) throws IOException {
        var saved = Files.notExists(file) ? null : readCheckpoint();
        if (Files.notExists(journal)) {
            require(saved == null);
            var empty = new Current(null, null);
            guard.accept(empty);
            return empty;
        }
        var inbox = ManagedInbox.decode(Files.readAllBytes(journal));
        // A caller with another build or a stale revision must not even finalize a prepared journal.
        guard.accept(new Current(saved, inbox));
        var actual = saved == null ? null : position(saved.revision());
        if (saved != null) {
            checkBuild(inbox, saved.state().header().getCodeVersion());
            require(inbox.getExecutionId().equals(saved.revision().executionId()));
        }
        var ledger = inbox.getPrevious();
        if (inbox.hasPrepared() && inbox.getPrepared().getTarget().equals(actual)) {
            ledger = finish(inbox, inbox.getPrepared());
        } else {
            // The predecessor still exists. Keep its exact pending input and discard only preparation.
            require(Objects.equals(ledger.hasPosition() ? ledger.getPosition() : null, actual));
        }
        if (saved != null) verifyCommands(ledger, saved.state());
        if (inbox.hasPrepared()) {
            inbox = inbox.toBuilder().clearPrepared().setPrevious(ledger).build();
            persist(inbox, "finalize");
        }
        return new Current(saved, inbox);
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

    record View(Loaded loaded, Ticket pending, Map<String, String> dispatchKeys) {}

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
            return new View(current.saved(), current.pending(), Map.copyOf(keys));
        });
    }

    private Loaded readCheckpoint() throws IOException {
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

    public boolean consumed(Revision expected, Ticket proposed) throws IOException {
        return locked(current -> {
            current.fence(expected);
            if (current.pending() != null) matches(current.pending(), proposed);
            return ManagedInbox.consumed(current.inbox(), proposed);
        });
    }

    static final class Occupied extends IllegalStateException {
        Occupied() { super("Another input is pending"); }
    }

    public Ticket admit(Revision expected, Ticket proposed) throws IOException {
        return locked(current -> current.fence(expected), current -> {
            var inbox = current.inbox() == null ? claim(proposed.input().executionId(), proposed.build()) : current.inbox();
            if (ManagedInbox.consumed(inbox, proposed)) return null;
            if (current.saved() != null && current.saved().state().closed()) throw new IllegalStateException("Execution closed");
            var prior = current.pending();
            if (prior != null) {
                if (matches(prior, proposed)) return prior;
                throw new Occupied();
            }
            if (proposed.parked()) throw new IllegalArgumentException("Cannot admit a parked input");
            setPending(inbox, proposed, "admit");
            return proposed;
        });
    }

    private void setPending(Inbox inbox, Ticket next, String phase) throws IOException {
        var result = inbox.toBuilder();
        result.getPreviousBuilder().setPending(input(next));
        persist(result.build(), phase);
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
                setPending(current.inbox(), new Ticket(ticket.sourceId(), ticket.acceptedAt(), ticket.input(),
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
        return commit(expected, next, ticket, commands, null);
    }

    Revision commit(Revision expected, ResumableState next, Ticket ticket, List<Issued> commands, Ticket original)
            throws IOException {
        next.validate();
        return commitDetached(expected, ResumableState.fromProto(next.toProto()), ticket, List.copyOf(commands), original, false);
    }

    Revision commitPoll(Revision expected, ResumableState next) throws IOException {
        next.validate();
        return commitDetached(expected, ResumableState.fromProto(next.toProto()), null, List.of(), null, true);
    }

    private Revision commitDetached(Revision expected, ResumableState next, Ticket ticket, List<Issued> commands,
                                    Ticket original, boolean poll) throws IOException {
        var target = revision(next);
        return locked(current -> {
            current.fence(expected);
            // Admission and parking change the inbox without advancing the checkpoint revision.
            if (poll && current.pending() != null) throw new Occupied();
        }, current -> {
            var inbox = current.inbox() == null ? claim(target.executionId(), next.header().getCodeVersion()) : current.inbox();
            checkBuild(inbox, next.header().getCodeVersion());
            require(inbox.getExecutionId().equals(target.executionId()));
            if (expected != null && current.saved().state().closed()) {
                var terminal = current.saved().state();
                if (!terminal.header().getLifecycle().equals(next.header().getLifecycle())
                        || !StateValueCodec.toProto(terminal.terminalResult()).equals(StateValueCodec.toProto(next.terminalResult()))) {
                    throw new SnapshotException(next.header(), "Execution already closed");
                }
            }
            if (original != null && (!original.equals(current.pending())
                    || !correction(original, ticket.input().event()).equals(ticket))) {
                throw new IllegalStateException("Stale correction");
            }
            var bytes = checkpointBytes(next);
            var change = prepare(inbox, target, ticket, commands, original != null, current.saved() != null && current.saved().state().closed(),
                    superseded(current.pending(), next));
            if (target.equals(expected) && ticket != null && commands.isEmpty()) {
                // A no-op needs only one atomic consumption write. Identical checkpoint positions
                // could not disambiguate a prepared replacement after a crash.
                persist(inbox.toBuilder().setPrevious(finish(inbox, change)).build(), "finalize");
            } else {
                if (expected != null && target.version() != Math.incrementExact(expected.version())) {
                    throw new SnapshotException(next.header(), "Stale checkpoint writer");
                }
                replace(inbox, change, next, bytes);
            }
            return target;
        });
    }

    private static boolean superseded(Ticket pending, ResumableState next) {
        if (pending == null) return false;
        if (next.closed()) return true;
        if (pending.input().event() instanceof TimerFired timer) {
            // Admission changes the inbox without advancing the checkpoint revision. An intent
            // on this request would make the admitted deadline impossible to replay.
            var handle = next.getAwaitableTable().get(timer.operationId());
            if (handle.operation().uncertain()) {
                throw new SnapshotException(next.header(), "Deadline admitted before dispatch");
            }
            return !handle.isPending() || !ManagedTransition.eligible(next, handle);
        }
        if (!(pending.input().event() instanceof SignalMatched match)) return false;
        // A verdict can withdraw a receive or make the continuation ready before a scheduled
        // match commits. Retire only that scheduling decision. The accepted signal stays queued.
        var table = next.getAwaitableTable();
        var wait = next.getAwaitedHandleId();
        return wait != null && !table.get(wait).isPending() || !match.equals(ManagedTransition.nextMatch(table));
    }

    static final int VALUE_DEPTH = 96;

    // Parents are created after their children. Walk backwards so each value
    // reserves space for the deepest pending product in which it can appear.
    static Map<String, Integer> joinDepths(ResumableState state) {
        if (state.header().getLifecycle().equals("CANCELED")) return Map.of();
        var depths = new HashMap<String, Integer>();
        var parents = state.getAwaitableTable().getAll().values().stream()
                .filter(h -> h.isPending() && !h.operation().children().isEmpty())
                .sorted(Comparator.comparingLong(AwaitableHandle::sequence).reversed()).toList();
        for (var parent : parents) {
            var op = parent.operation();
            int depth = depths.getOrDefault(parent.getId(), 0) + (op.kind() == Operation.Kind.AND ? 2 : 0);
            for (var id : op.children()) depths.merge(id, depth, Math::max);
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

    private byte[] checkpointBytes(ResumableState next) throws Unpersistable {
        if (!protobuf) return next.toJson().getBytes(StandardCharsets.UTF_8);
        var bytes = next.toProtoBytes();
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
                    throw new InvalidProtocolBufferException("Pending product exceeds nesting limit");
                }
            }
        } catch (InvalidProtocolBufferException invalid) {
            throw new Unpersistable(invalid);
        }
        return bytes;
    }

    private void replace(Inbox inbox, Prepared change, ResumableState next, byte[] bytes) throws IOException {
        var finalized = inbox.toBuilder().setPrevious(finish(inbox, change)).build();
        verifyCommands(finalized.getPrevious(), next);
        persist(inbox.toBuilder().setPrepared(change).build(), "prepare");
        write(file, bytes, "checkpoint");
        persist(finalized, "finalize");
    }

    /** Transfer the complete execution, including the original command namespace. */
    public void copyTo(Revision expected, CheckpointStore destination) throws IOException {
        var source = locked(current -> {
            current.fence(Objects.requireNonNull(expected));
            return current;
        });
        destination.locked(current -> {
            var inbox = source.inbox().toBuilder().clearChecksum();
            var existing = current.inbox() == null ? null : current.inbox().toBuilder().clearChecksum().build();
            if (inbox.build().equals(existing)) return null;
            current.fence(null);
            var empty = inbox.setPrevious(Ledger.getDefaultInstance()).build();
            if (existing != null) require(existing.equals(empty));
            var copy = Prepared.newBuilder().setAction(Prepared.Action.COPY).setTarget(position(expected))
                    .setImported(source.inbox().getPrevious()).build();
            destination.replace(empty, copy, source.saved().state(), destination.checkpointBytes(source.saved().state()));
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
                persist(next.build(), "acknowledge");
            }
            return null;
        });
    }

    private void persist(Inbox inbox, String phase) throws IOException {
        write(journal, ManagedInbox.encode(inbox), phase);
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
