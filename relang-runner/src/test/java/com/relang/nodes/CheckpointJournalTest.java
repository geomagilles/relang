package com.relang.nodes;

import com.relang.execution.ExecutionProtocol.*;
import com.relang.nodes.CheckpointStore.Ticket;
import com.relang.proto.ManagedInboxProtos.Inbox;
import com.relang.proto.ResumableStateProtos.LocalValue;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static com.relang.nodes.StateValueCodec.toProto;
import static org.junit.jupiter.api.Assertions.*;

class CheckpointJournalTest {
    @TempDir Path directory;

    private static DurableWorker worker(CheckpointStore store, String script) {
        return new DurableWorker(store, Source.create("relang", script), "binding", () -> 1000, ignored -> {});
    }

    private static Ticket delivery(CheckpointStore.Loaded loaded, Event event) {
        return new Ticket("producer/one", 2000, new Envelope(loaded.revision().executionId(), "event", 3000, event),
                loaded.state().header().getCodeVersion(), false);
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void correctionIsFencedAndKeepsTheOriginalReceiptAndEvent(String format) throws Exception {
        var path = directory.resolve("state");
        var first = new CheckpointStore(path, format);
        var second = new CheckpointStore(path, format);
        var loaded = worker(first, "await timer(1s);").run(null);
        var revision = loaded.revision();
        // This is a storage-level correction. No simulated reply enters the guest.
        var id = "unverified-custom-reply";
        var input = delivery(loaded, new Completion(id, toProto(3L)));
        first.admit(revision, input);
        var changed = new Envelope(revision.executionId(), "event", 5000, input.input().event());
        assertEquals(input, second.admit(revision, new Ticket(input.sourceId(), 4000, changed, input.build(), false)));
        var journal = directory.resolve("state.inbox");
        var original = Files.readAllBytes(journal);
        assertThrows(IllegalStateException.class, () -> second.admit(revision,
                new Ticket("other", 4000, changed, input.build(), false)));
        assertThrows(IllegalStateException.class, () -> second.admit(revision, delivery(loaded, new Resume())));
        assertArrayEquals(original, Files.readAllBytes(journal));
        first.park(revision, input);
        var parked = second.pending(revision, input.build());
        assertTrue(parked.parked());
        assertThrows(IllegalStateException.class, () -> second.commit(revision, loaded.state(), input, List.of()));
        assertThrows(IllegalArgumentException.class, () -> CheckpointStore.correction(parked, new Resume()));
        var corrected = CheckpointStore.correction(parked, new Completion(id, toProto(7L)));
        assertEquals(input.acceptedAt(), corrected.acceptedAt());
        assertEquals(input.input().timestamp(), corrected.input().timestamp());
        assertEquals(input.input().eventId(), corrected.input().eventId());
        assertThrows(IllegalStateException.class, () -> first.park(revision, input));
        assertEquals(parked, first.pending(revision, input.build()));
        assertEquals(1, second.consumedCount());
        assertThrows(IllegalStateException.class, () -> second.consumed(revision, corrected));
        assertFalse(second.consumed(revision, input));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void ordinaryReplacementRebindsOnlyAfterCheckpointReplacement(String format) throws Exception {
        for (var phase : List.of("before-prepare", "after-prepare", "before-checkpoint", "after-checkpoint",
                "before-finalize", "after-finalize")) {
            var path = directory.resolve(phase);
            var store = new CheckpointStore(path, format);
            var loaded = worker(store, "await timer(1s); 1;").run(null);
            var ticket = delivery(loaded, new Resume());
            store.admit(loaded.revision(), ticket);
            store.park(loaded.revision(), ticket);
            var replacement = store.read().state();
            replacement.advanceRevision(false);
            var interrupted = new CheckpointStore(path, format, point -> {
                if (phase.equals(point)) throw new Interrupted();
            });
            assertThrows(Interrupted.class, () -> interrupted.commit(loaded.revision(), replacement));
            var reopened = new CheckpointStore(path, format);
            var revision = reopened.read().revision();
            boolean committed = phase.equals("after-checkpoint") || phase.contains("finalize");
            assertEquals(loaded.revision().version() + (committed ? 1 : 0), revision.version(), phase);
            var parked = reopened.pending(revision, ticket.build());
            assertEquals(ticket.input(), parked.input());
            assertTrue(parked.parked());
            assertEquals(ticket, CheckpointStore.correction(parked, new Resume()));
            assertEquals(1, reopened.consumedCount());
            if (committed) assertThrows(SnapshotException.class, () -> store.park(loaded.revision(), ticket));
        }
    }

    private static class Interrupted extends RuntimeException {}

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void interruptedCopyCanRetryOnlyTheOriginalNamespace(String format) throws Exception {
        var source = new CheckpointStore(directory.resolve("source"), format);
        var other = new CheckpointStore(directory.resolve("other"), format);
        var original = worker(source, "await timer(1s);").run(null);
        var unrelated = worker(other, "await timer(1s);").run(null);
        var pending = delivery(original, new Resume());
        source.admit(original.revision(), pending);
        for (var phase : List.of("after-prepare", "after-checkpoint")) {
            var path = directory.resolve(phase);
            var interrupted = new CheckpointStore(path, format, point -> {
                if (phase.equals(point)) throw new Interrupted();
            });
            assertThrows(Interrupted.class, () -> source.copyTo(original.revision(), interrupted));
            var destination = new CheckpointStore(path, format);
            assertThrows(SnapshotException.class, () -> other.copyTo(unrelated.revision(), destination));
            source.copyTo(original.revision(), destination);
            assertEquals(original.revision(), destination.read().revision());
            assertEquals(pending, destination.pending(original.revision(), pending.build()));
            assertEquals(source.commands(), destination.commands());
            assertArrayEquals(Files.readAllBytes(directory.resolve("source.inbox")),
                    Files.readAllBytes(directory.resolve(phase + ".inbox")));
        }
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void manifestDigestAndReferencedBytesAreCheckedBeforeDispatch(String format) throws Exception {
        var path = directory.resolve("state");
        var store = new CheckpointStore(path, format);
        var host = worker(store, "await request(\"echo\", 7, 1, 5s);");
        var saved = host.run(null);
        var journal = Files.readAllBytes(directory.resolve("state.inbox"));
        var inbox = Inbox.parseFrom(journal);
        assertEquals("ReLang-managed-inbox/2", inbox.getFormat());
        assertTrue(inbox.hasManifestSize());
        var blobs = directory.resolve("state.blobs");
        for (var digest : List.of(store.manifest().getAsJsonObject("start").get("sha256").getAsString(),
                java.util.HexFormat.of().formatHex(inbox.getManifestSha256().toByteArray()))) {
            var blob = blobs.resolve(digest);
            var original = Files.readAllBytes(blob);
            var damaged = original.clone();
            damaged[0] ^= 1;
            Files.write(blob, damaged);
            assertThrows(SnapshotException.class, () -> host.dispatch(saved.state().getAwaitedHandleId(), req -> fail("sent")));
            assertArrayEquals(journal, Files.readAllBytes(directory.resolve("state.inbox")));
            Files.write(blob, original);
        }
        assertEquals(saved.revision(), store.read().revision());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void unsupportedOrUnrelatedJournalNeverRepairsTheCheckpoint(String format) throws Exception {
        var path = directory.resolve("state");
        var journal = directory.resolve("state.inbox");
        var store = new CheckpointStore(path, format);
        var loaded = worker(store, "42;").run(null);
        var checkpoint = Files.readAllBytes(path);
        var original = Files.readAllBytes(journal);
        var parsed = Inbox.parseFrom(original);
        for (var version : List.of("ReLang-managed-inbox/1", "ReLang-managed-inbox/3", parsed.getFormat())) {
            var builder = parsed.toBuilder().clearChecksum().setFormat(version);
            if (version.equals(parsed.getFormat())) builder.getPreviousBuilder().getPositionBuilder().setRevision(17);
            var damaged = builder.setChecksum(SnapshotCodec.checksum(builder.build())).build().toByteArray();
            Files.write(journal, damaged);
            assertThrows(SnapshotException.class, store::read);
            assertArrayEquals(damaged, Files.readAllBytes(journal));
            assertArrayEquals(checkpoint, Files.readAllBytes(path));
        }
        Files.delete(journal);
        assertThrows(SnapshotException.class, store::read);
        Files.write(journal, original);
        Files.delete(path);
        assertThrows(SnapshotException.class, () -> store.commit(null, loaded.state()));
        assertArrayEquals(original, Files.readAllBytes(journal));
        assertFalse(Files.exists(path));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void repeatedCopyRejectsAChangedManifestAtTheSameRevision(String format) throws Exception {
        var path = directory.resolve("source");
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(3).build();
        var source = new CheckpointStore(path, format, ignored -> {}, profile);
        var script = "await request(\"echo\", 7, 1, 5s);";
        var host = worker(source, script);
        var waiting = host.run(null);
        var id = waiting.state().getAwaitedHandleId();
        var sent = host.beginPoll(waiting, id);
        var attempt = sent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var interrupted = new CheckpointStore(path, format, phase -> {
            if (phase.equals("after-admit")) throw new Interrupted();
        }, profile);
        assertThrows(Interrupted.class, () -> worker(interrupted, script).confirm(id, attempt, 32L, "ok"));

        var destination = new CheckpointStore(directory.resolve("copy"), format, ignored -> {}, profile);
        source.copyTo(sent.revision(), destination);
        var initial = destination.manifest();
        assertTrue(initial.getAsJsonArray("blockers").isEmpty());
        source.copyTo(sent.revision(), destination);
        assertEquals(initial, destination.manifest());

        assertThrows(IntegerLimits.Breach.class, () -> host.run(host.load()));
        assertEquals(sent.revision(), source.read().revision());
        assertEquals(initial.get("inputs"), source.manifest().get("inputs"));
        assertNotEquals(initial.get("generation"), source.manifest().get("generation"));
        assertEquals(1, source.manifest().getAsJsonArray("blockers").size());
        assertThrows(SnapshotException.class, () -> source.copyTo(sent.revision(), destination));
        assertEquals(initial, destination.manifest());
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void copyPreservesWithdrawnAttemptHistoryWithoutTheSourceStore(String format) throws Exception {
        var source = new CheckpointStore(directory.resolve("source"), format);
        var script = "await request(\"echo\", 7, 1, 5s);";
        var host = worker(source, script);
        var waiting = host.run(null);
        var id = waiting.state().getAwaitedHandleId();
        var intent = host.beginPoll(waiting, id);
        var attempt = intent.state().getAwaitableTable().get(id).operation().attempts().getFirst().id();
        var withdrawn = host.submit(intent, new Withdrawn(id, attempt));
        assertTrue(withdrawn.state().getAwaitableTable().get(id).operation().attempts().isEmpty());
        var manifest = source.manifest();
        var ledger = manifest.getAsJsonArray("ledger");
        assertEquals("attempt", ledger.get(0).getAsJsonObject().get("kind").getAsString());
        assertEquals("withdrawn", ledger.get(1).getAsJsonObject().get("kind").getAsString());
        var key = source.commandKey(withdrawn.revision(), id);

        var path = directory.resolve("copy");
        source.copyTo(withdrawn.revision(), new CheckpointStore(path, format));
        Files.move(directory.resolve("source.blobs"), directory.resolve("unmounted"));
        var destination = new CheckpointStore(path, format);
        assertEquals(manifest, destination.manifest());
        assertEquals(withdrawn.revision(), destination.read().revision());
        var done = worker(destination, script).dispatch(id, request -> {
            assertEquals(key, request.commandKey());
            assertNotEquals(attempt, request.attemptId());
            return request.argument();
        });
        assertEquals(7L, done.state().terminalResult());
        var updated = destination.manifest().getAsJsonArray("ledger");
        assertEquals(ledger.get(0), updated.get(0));
        assertEquals(ledger.get(1), updated.get(1));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void copyKeepsTheNamespaceAndPartialPublicationUnderTheOriginalKeys(String format) throws Exception {
        var source = new CheckpointStore(directory.resolve("source"), format);
        var host = worker(source, "request(\"first\", 1, 1, 5s); await request(\"second\", 2, 1, 5s); 3;");
        var initial = host.run(null);
        var batch = source.commands();
        assertEquals(2, batch.size());
        var first = batch.getFirst().command().operationId();
        var second = batch.getLast().command().operationId();
        var key = source.commandKey(initial.revision(), first);
        assertNotEquals(key, source.commandKey(initial.revision(), second));
        var settled = host.dispatch(first, req -> 4L);
        assertThrows(SnapshotException.class, () -> source.acknowledge(initial.revision(), first));
        var destination = new CheckpointStore(directory.resolve("copy"), format);
        source.copyTo(settled.revision(), destination);
        assertEquals(settled.revision(), destination.read().revision());
        assertEquals(batch, destination.commands());
        assertEquals(key, destination.commandKey(settled.revision(), first));
        var journal = directory.resolve("copy.inbox");
        var bytes = Files.readAllBytes(journal);
        var commands = Inbox.parseFrom(bytes).getPrevious().getConsumed(0).getCommandsList();
        assertTrue(commands.getFirst().getAcknowledged());
        assertFalse(commands.getLast().getAcknowledged());
        assertTrue(destination.acknowledged(settled.revision(), first));
        assertFalse(destination.acknowledged(settled.revision(), second));
        assertThrows(SnapshotException.class, () -> destination.acknowledge(settled.revision(), second));
        destination.acknowledge(settled.revision(), first);
        assertArrayEquals(bytes, Files.readAllBytes(journal));
    }

    @ParameterizedTest @ValueSource(strings = {"json", "protobuf"})
    void invalidInputCannotOccupyThePendingSlot(String format) throws Exception {
        var store = new CheckpointStore(directory.resolve("state"), format);
        var loaded = worker(store, "await timer(1s);").run(null);
        var badValue = LocalValue.newBuilder();
        badValue.getListValueBuilder().addElements(LocalValue.getDefaultInstance());
        var invalid = delivery(loaded, new Completion("op", badValue.build()));
        var journal = directory.resolve("state.inbox");
        var before = Files.readAllBytes(journal);
        assertThrows(IllegalArgumentException.class, () -> store.admit(loaded.revision(), invalid));
        assertThrows(IllegalArgumentException.class, () -> new Ticket("\uD800", 0, invalid.input(), invalid.build(), false));
        assertNull(store.pending(loaded.revision(), invalid.build()));
        assertArrayEquals(before, Files.readAllBytes(journal));
    }
}
