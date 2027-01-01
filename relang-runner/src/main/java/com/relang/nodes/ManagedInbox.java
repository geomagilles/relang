package com.relang.nodes;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.nodes.CheckpointStore.Revision;
import com.relang.nodes.CheckpointStore.Ticket;
import com.relang.proto.ManagedInboxProtos.*;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static com.relang.proto.ManagedInboxProtos.Prepared.Action.*;

/** The predecessor remains intact until the checkpoint proves the prepared replacement committed. */
final class ManagedInbox {
    private static final String FORMAT = "ReLang-managed-inbox/2";

    private ManagedInbox() {}

    static Inbox claim(String executionId, String build) {
        return Inbox.newBuilder().setFormat(FORMAT).setNamespace(UUID.randomUUID().toString())
                .setExecutionId(executionId).setBuild(build).setPrevious(Ledger.getDefaultInstance()).build();
    }

    static Position position(Revision revision) {
        return Position.newBuilder().setRevision(revision.version()).setCheckpointChecksum(revision.checksum()).build();
    }

    static Input input(Ticket ticket) {
        return Input.newBuilder().setSourceId(ticket.sourceId()).setAcceptedAt(ticket.acceptedAt())
                .setEnvelope(JournalCodec.encode(ticket.input())).setParked(ticket.parked()).build();
    }

    static Ticket ticket(Inbox inbox, Input input) {
        var envelope = JournalCodec.envelope(input.getEnvelope());
        switch (envelope.event()) {
            case Start start -> start.arguments().forEach(ManagedTransition::decode);
            case ChildReported child when child.value() != null -> ManagedTransition.decode(child.value());
            case Completion reply -> ManagedTransition.decode(reply.value());
            case Confirmed receipt -> ManagedTransition.decode(receipt.value());
            case SignalAccepted signal -> ManagedTransition.decode(signal.value());
            default -> { }
        }
        return new Ticket(input.getSourceId(), input.getAcceptedAt(), envelope, inbox.getBuild(), input.getParked());
    }

    /** Membership in the deadline exclusion set is fixed under the admission fence. */
    static String excludedDeadline(Envelope input) {
        return "internal/excluded/" + input.eventId();
    }

    static void require(boolean valid) {
        if (!valid) throw new SnapshotException(null, "Inconsistent managed inbox");
    }

    static void checkBuild(Inbox inbox, String build) {
        if (!inbox.getBuild().equals(build)) throw new SnapshotException(null, "IncompatibleCode: managed inbox build");
    }

    static boolean matches(Ticket prior, Ticket proposed) {
        boolean source = prior.sourceId().equals(proposed.sourceId());
        boolean event = prior.input().eventId().equals(proposed.input().eventId());
        if (!source && !event) return false;
        if (!source || !event || !prior.input().event().equals(proposed.input().event())
                || !prior.input().executionId().equals(proposed.input().executionId())
                || !prior.build().equals(proposed.build())) {
            throw new IllegalStateException("Conflicting input identity");
        }
        // Receipt and emission times come from the first admission, even on a later delivery.
        return true;
    }

    static boolean consumed(Inbox inbox, Ticket proposed) {
        if (inbox == null) return false;
        checkBuild(inbox, proposed.build());
        require(inbox.getExecutionId().equals(proposed.input().executionId()));
        for (var entry : inbox.getPrevious().getConsumedList()) {
            if (matches(ticket(inbox, entry.getInput()), proposed)) return true;
        }
        return false;
    }

    static Prepared prepare(Inbox inbox, Revision target, Ticket ticket, List<Issued> commands,
                            boolean correction, boolean closed, boolean supersede) {
        var ledger = inbox.getPrevious();
        var change = Prepared.newBuilder().setTarget(position(target));
        if (ticket != null) {
            if (consumed(inbox, ticket)) throw new IllegalStateException("Input already consumed");
            var entry = Entry.newBuilder().setInput(input(ticket));
            for (var command : commands) {
                entry.addCommands(Publication.newBuilder().setIssued(JournalCodec.encode(command))
                        .setAcknowledged(!(command.command() instanceof Dispatch)));
            }
            change.setEntry(entry);
            if (correction) return change.setAction(CONSUME).build();
            if (ledger.hasPending() && matches(ticket(inbox, ledger.getPending()), ticket)) {
                if (!ledger.getPending().equals(entry.getInput()) || ticket.parked()) {
                    throw new IllegalStateException("Stale or parked input");
                }
                return change.setAction(CONSUME).build();
            }
            require(closed || isControl(ledger, ticket.input().event())
                    || !ledger.hasPosition() && !ledger.hasPending() && ticket.input().event() instanceof Start);
            checkVerdict(ledger, ticket.input().event());
        } else {
            require(commands.isEmpty());
        }
        return change.setAction(supersede && ledger.hasPending() ? SUPERSEDE : REBIND).build();
    }

    /** Apply the same fence before committing a verdict or retaining it for migration. */
    static void checkVerdict(Ledger ledger, Event event) {
        var incoming = evidenceTarget(event);
        if (incoming == null) return;
        for (var prior : verdicts(ledger)) {
            if (incoming.equals(evidenceTarget(prior))) {
                throw new IllegalStateException("Another verdict for the operation is already pending");
            }
        }
    }

    static String evidenceTarget(Event event) {
        return switch (event) {
            case ChildReported e -> e.operationId();
            case Confirmed e -> e.operationId();
            case Invalidated e -> e.operationId();
            case Withdrawn e -> e.operationId();
            default -> null;
        };
    }

    private static boolean isControl(Ledger previous, Event event) {
        if (event instanceof SignalAccepted) {
            return previous.hasPending()
                    && evidenceTarget(JournalCodec.envelope(previous.getPending().getEnvelope()).event()) != null;
        }
        return event instanceof Cancel || event instanceof SetBlockers || event instanceof Confirmed || event instanceof ChildReported
                || event instanceof Invalidated || event instanceof Withdrawn;
    }

    static List<Event> verdicts(Ledger ledger) {
        return verdictEnvelopes(ledger).stream().map(Envelope::event).toList();
    }

    static List<Envelope> verdictEnvelopes(Ledger ledger) {
        if (!ledger.hasPending()) return List.of();
        return java.util.stream.Stream.concat(java.util.stream.Stream.of(ledger.getPending()),
                ledger.getRetainedList().stream()).map(input -> JournalCodec.envelope(input.getEnvelope()))
                .filter(envelope -> evidenceTarget(envelope.event()) != null).toList();
    }

    static List<Confirmed> receipts(Ledger ledger) {
        return verdicts(ledger).stream().filter(Confirmed.class::isInstance).map(Confirmed.class::cast).toList();
    }

    static Ledger finish(Inbox inbox, Prepared change) {
        var previous = inbox.getPrevious();
        var result = previous.toBuilder().setPosition(change.getTarget());
        switch (change.getAction()) {
            case CONSUME -> {
                require(previous.hasPending());
                var pending = previous.getPending();
                var consumed = change.getEntry().getInput();
                if (pending.getParked()) {
                    var original = ticket(inbox, pending);
                    require(input(CheckpointStore.correction(original, JournalCodec.envelope(consumed.getEnvelope()).event()))
                            .equals(consumed));
                } else require(pending.equals(consumed));
                result.clearPending().clearInvalidPolicyAction();
                if (previous.getRetainedCount() > 0) result.setPending(previous.getRetained(0)).removeRetained(0);
            }
            case SUPERSEDE -> {
                require(previous.hasPending());
                result.addConsumed(Entry.newBuilder().setInput(previous.getPending()).setSuperseded(true));
                for (var retained : previous.getRetainedList()) {
                    result.addConsumed(Entry.newBuilder().setInput(retained).setSuperseded(true));
                }
                result.clearPending().clearRetained().clearInvalidPolicyAction();
            }
            case REBIND -> { /* The pending envelope follows the new position. */ }
            case RETAIN -> {
                require(previous.hasPending() && !change.hasEntry());
                result.getPendingBuilder().setParked(true);
            }
            case COPY -> {
                require(previous.equals(Ledger.getDefaultInstance()) && change.hasImported()
                        && change.getImported().getPosition().equals(change.getTarget()) && !change.hasEntry());
                return change.getImported();
            }
            default -> throw new SnapshotException(null, "Unknown managed inbox action");
        }
        require(!change.hasImported());
        if (change.hasEntry()) {
            require(!change.getEntry().getSuperseded());
            if (change.getAction() != CONSUME && previous.hasPending()) {
                require(isControl(previous, JournalCodec.envelope(change.getEntry().getInput().getEnvelope()).event()));
            }
            result.addConsumed(change.getEntry());
        }
        return result.build();
    }

    /** Join the publication ledger to the checkpoint before any recovery write or send. */
    static void verifyCommands(Ledger ledger, ResumableState state) {
        var table = state.getAwaitableTable();
        if (state.closed() && ledger.hasPending()) {
            var event = JournalCodec.envelope(ledger.getPending().getEnvelope()).event();
            require(event instanceof TimerFired && receipts(ledger).isEmpty());
            var tick = (TimerFired) event;
            var handle = ManagedTransition.timer(table, tick.operationId());
            require(handle.isPending() && ManagedTransition.eligible(state, handle)
                    && !handle.operation().uncertain() && handle.operation().deadline() <= tick.firedAt());
        }
        for (var retained : ledger.getRetainedList()) {
            var event = JournalCodec.envelope(retained.getEnvelope()).event();
            if (event instanceof TimerFired tick) {
                var timer = ManagedTransition.timer(table, tick.operationId());
                require(timer.operation().deadline() <= tick.firedAt());
                var excluded = retained.getSourceId().equals(excludedDeadline(JournalCodec.envelope(retained.getEnvelope())));
                require(excluded ? timer.operation().kind() == Operation.Kind.REQUEST : !timer.operation().uncertain());
                continue;
            }
            if (event instanceof ChildReported child) {
                var spawn = table.get(child.operationId());
                require(spawn != null && spawn.isPending() && spawn.operation().kind() == Operation.Kind.SPAWN);
                continue;
            }
            var receipt = (Confirmed) event;
            var handle = table.get(receipt.operationId());
            require(handle != null && handle.isPending() && handle.operation().uncertain()
                    && handle.operation().attempts().getLast().id().equals(receipt.attemptId()));
        }
        var registrations = new HashSet<String>();
        var cancellations = new HashSet<String>();
        for (var entry : ledger.getConsumedList()) {
            for (var publication : entry.getCommandsList()) {
                var command = JournalCodec.issued(publication.getIssued()).command();
                var handle = table.get(command.operationId());
                require(handle != null);
                var op = handle.operation();
                switch (command) {
                    case Spawn spawn -> require(registrations.add(spawn.operationId()) && op.kind() == Operation.Kind.SPAWN
                            && spawn.function().equals(op.name()) && spawn.argument().equals(StateValueCodec.toProto(op.argument()))
                            && spawn.profile().equals(op.spawnProfile())
                            && java.util.Objects.equals(spawn.timeoutMillis(), op.timeoutMillis())
                            && java.util.Objects.equals(spawn.deadlineMillis(), op.timeoutMillis() == null ? null : op.deadline()));
                    case Dispatch d -> {
                        require(registrations.add(d.operationId()) && op.kind() == Operation.Kind.REQUEST
                                && d.action().equals(op.name()) && d.argument().equals(StateValueCodec.toProto(op.argument()))
                                && d.policy().equals(new Managed(state.header().getBindingVersion(), op.maxAttempts(), op.deadline())));
                        if (publication.getAcknowledged()) {
                            require(!op.attempts().isEmpty() && op.attempts().getLast().outcome() == Operation.Outcome.CONFIRMED);
                        }
                    }
                    case RegisterTimer t -> require(registrations.add(t.operationId()) && op.kind() == Operation.Kind.TIMER
                            && t.deadline() == op.deadline());
                    case RegisterReceive r -> require(registrations.add(r.operationId()) && op.kind() == Operation.Kind.RECEIVE
                            && r.type().equals(op.name()));
                    case Release release -> require(handle.cancellationRequested()
                            && (op.kind() == Operation.Kind.TIMER || op.kind() == Operation.Kind.RECEIVE));
                    case RequestCancellation cancellation -> require(handle.cancellationRequested()
                            && cancellations.add(cancellation.operationId())
                            && (op.kind() == Operation.Kind.REQUEST || op.kind() == Operation.Kind.SPAWN));
                }
            }
        }
        for (var handle : table.getAll().values()) {
            if (handle.operation().kind() == Operation.Kind.SPAWN && handle.cancellationRequested()) {
                require(cancellations.contains(handle.getId()));
            }
            if (!handle.isPending() || handle.cancellationRequested()) continue;
            if (state.header().hasPanic()) require(switch (handle.operation().kind()) {
                case REQUEST, TIMER, RECEIVE, SPAWN -> false;
                default -> true;
            });
            switch (handle.operation().kind()) {
                case REQUEST, TIMER, RECEIVE, SPAWN -> require(registrations.contains(handle.getId()));
                default -> { }
            }
        }
    }

    private static ByteString digest(Inbox inbox) {
        return SnapshotCodec.checksum(inbox.toBuilder().clearChecksum().build());
    }

    static byte[] encode(Inbox inbox) {
        validate(inbox);
        return inbox.toBuilder().setChecksum(digest(inbox)).build().toByteArray();
    }

    static Inbox decode(byte[] bytes) {
        try {
            var inbox = Inbox.parseFrom(bytes);
            require(inbox.getChecksum().equals(digest(inbox)) && Arrays.equals(bytes, inbox.toByteArray()));
            if (!FORMAT.equals(inbox.getFormat())) {
                throw SnapshotException.unsupportedVersion(null, "Unsupported journal version");
            }
            JournalCodec.checkFields(inbox);
            validate(inbox);
            return inbox;
        } catch (SnapshotException e) {
            throw e;
        } catch (InvalidProtocolBufferException | RuntimeException e) {
            throw new SnapshotException(null, "Invalid managed inbox");
        }
    }

    private static void validate(Inbox inbox) {
        require(inbox.hasManifestSize() && inbox.getManifestSize() > 0 && inbox.getManifestSha256().size() == 32);
        require(FORMAT.equals(inbox.getFormat()) && !inbox.getExecutionId().isBlank() && !inbox.getBuild().isBlank()
                && UUID.fromString(inbox.getNamespace()).toString().equals(inbox.getNamespace()) && inbox.hasPrevious());
        var previous = inbox.getPrevious();
        validateLedger(inbox, previous);
        if (inbox.hasPrepared()) {
            var change = inbox.getPrepared();
            require(change.hasTarget() && (!previous.hasPosition()
                    || change.getTarget().getRevision() == Math.incrementExact(previous.getPosition().getRevision())));
            validateLedger(inbox, finish(inbox, change));
        }
    }

    private static void validateLedger(Inbox inbox, Ledger ledger) {
        if (ledger.hasInvalidPolicyAction()) {
            require(ledger.hasPending() && !ledger.getPending().getParked()
                    && (ActionBinding.supports(ledger.getInvalidPolicyAction())
                    || ledger.getInvalidPolicyAction().startsWith("spawn:")
                    && !ledger.getInvalidPolicyAction().substring("spawn:".length()).isBlank()));
        }
        if (ledger.hasPosition()) {
            require(ledger.getPosition().getRevision() > 0 && ledger.getPosition().getCheckpointChecksum().size() == 32);
        } else require(ledger.getConsumedCount() == 0);
        var events = new HashSet<String>();
        var sources = new HashSet<String>();
        var dispatches = new HashSet<String>();
        if (ledger.hasPending()) {
            var pending = ticket(inbox, ledger.getPending());
            require(ledger.getPending().hasAcceptedAt() && pending.input().executionId().equals(inbox.getExecutionId())
                    && (pending.input().event() instanceof Start) != ledger.hasPosition());
            events.add(pending.input().eventId());
            sources.add(pending.sourceId());
        }
        var operations = new HashSet<String>();
        for (var verdict : verdicts(ledger)) require(operations.add(evidenceTarget(verdict)));
        var deadlines = new HashSet<String>();
        for (var input : ledger.getRetainedList()) {
            var retained = ticket(inbox, input);
            require(ledger.hasPosition() && ledger.hasPending() && input.hasAcceptedAt() && !input.getParked()
                    && (retained.input().event() instanceof Confirmed || retained.input().event() instanceof ChildReported
                    || retained.input().event() instanceof TimerFired tick && tick.firedAt() == retained.acceptedAt()
                    && deadlines.add(tick.operationId())
                    && (retained.sourceId().equals(excludedDeadline(retained.input())) || operations.add(tick.operationId())))
                    && retained.input().executionId().equals(inbox.getExecutionId())
                    && events.add(retained.input().eventId()) && sources.add(retained.sourceId()));
        }
        for (var entry : ledger.getConsumedList()) {
            var record = ticket(inbox, entry.getInput());
            var event = record.input();
            require(entry.getInput().hasAcceptedAt() && event.executionId().equals(inbox.getExecutionId())
                    && events.add(event.eventId()) && sources.add(record.sourceId())
                    && (!record.parked() || entry.getSuperseded())
                    && (!entry.getSuperseded() || entry.getCommandsCount() == 0));
            int index = 0;
            for (var publication : entry.getCommandsList()) {
                var issued = JournalCodec.issued(publication.getIssued());
                require(issued.id().equals(new CommandId(inbox.getExecutionId(), event.eventId(), index++)));
                if (issued.command() instanceof Dispatch dispatch) require(dispatches.add(dispatch.operationId()));
                else require(publication.getAcknowledged());
            }
        }
    }
}
