import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.relang.bytecode.StepProgram;
import com.relang.nodes.IntegerLimits;
import com.relang.proto.ResumableStateProtos.IntegerProfile;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StepState;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Each phase runs against the packaged native library in a new JVM. */
final class CheckManifest {
    private static final String PANIC = "queued-panic";
    private static final String START = "blocked-start";
    private static final String INPUT = "blocked-reply";
    private static final String ENOUGH = "sufficient-reply";
    private static final String CLOCK = "event-clock";
    private static final String MAX = "18446744073709551615";

    private final Path directory;
    private final WorkflowStore store;

    private CheckManifest(Path directory) throws IOException {
        this.directory = directory;
        store = new WorkflowStore(directory);
    }

    private static void check(boolean valid, Object detail) {
        if (!valid) throw new AssertionError(detail);
    }

    private static IntegerProfile bits(int limit) {
        return IntegerLimits.defaults().toBuilder().setMagnitudeBits(limit).build();
    }

    private Path script(String id, String source) throws IOException {
        return Files.write(directory.resolve(id + ".rbc"), StepProgram.compile(source));
    }

    private Path pointer(String id) {
        return directory.resolve("executions").resolve(WorkflowStore.digest(id.getBytes(UTF_8)) + ".run");
    }

    static JsonObject readManifest(Path directory, String id) throws IOException {
        return new CheckManifest(directory).manifest(id);
    }

    private JsonObject manifest(String id) throws IOException {
        try (var in = new DataInputStream(Files.newInputStream(pointer(id)))) {
            check(in.readUTF().equals("ReLang-runner/7"), id);
            var length = in.readLong();
            var digest = in.readUTF();
            var bytes = Files.readAllBytes(directory.resolve("executions/blobs").resolve(digest));
            check(length == bytes.length && digest.equals(WorkflowStore.digest(bytes)), id);
            var doc = JsonParser.parseString(new String(bytes, UTF_8)).getAsJsonObject();
            check(doc.get("format").getAsString().equals("ReLang-host/1")
                    && doc.get("executionId").getAsString().equals(id), doc);
            return doc;
        }
    }

    private static Completion echo(Dispatch command) {
        return Completion.newBuilder().setOperationId(command.getOperationId()).setValue(command.getArgument()).build();
    }

    private void setup(WorkflowRunner host, Path library) throws Throwable {
        host.setDefaultRuntime(library);
        host.setDefaultProfile(bits(64));
        var limited = bits(64).toBuilder().setSnapshotBytes(65536).build();
        host.setDefaultProfile(limited);
        host.create("host-limit", script("host-limit", "42;"), 1, java.util.List.of(), java.util.List.of("ResourceLimit"));
        host.migrate("host-limit", bits(64));
        check(host.describe("host-limit").reasons().isEmpty(), "Host limit still active");
        check(host.describe("host-limit").archived().size() == 1, "Missing archived host limit");
        var panic = host.start(PANIC, script(PANIC, """
                let first = dispatch("echo", 0);
                let later = dispatch("echo", 7);
                let reply: Int | Failure = await first;
                let speculative = dispatch("echo", 99);
                let divisor = reply catch return;
                1 / divisor;
                """), 10).response();
        check(panic.getCommandsCount() == 2, panic);
        host.enqueue(PANIC, echo(panic.getCommands(0)), 31);

        host.start(START, script(START, "let n = " + MAX + "; n + 1;"), 11);
        var sum = script(INPUT, """
                let n = 18446744073709551615;
                let reply: Int | Failure = await dispatch("echo", 1);
                n + (reply catch return);
                """);
        for (String id : new String[]{INPUT, ENOUGH}) {
            host.setDefaultProfile(bits(id.equals(INPUT) ? 64 : 65));
            var waiting = host.start(id, sum, 12).response();
            check(waiting.getState().hasCheckpoint() && waiting.getCommandsCount() == 1, waiting);
            var first = waiting.getCommands(0);
            check(host.publish(id, first.getOperationId(), command -> {
                try {
                    Files.writeString(directory.resolve(id + ".sent"), command.getOperationId(),
                            java.nio.file.StandardOpenOption.CREATE_NEW);
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }), id);
            host.acknowledge(id, waiting.getCommandsList());
            host.enqueue(id, echo(first), 32);
        }
        blocked(host, START, true);

        var clock = host.start(CLOCK, script(CLOCK, """
                await dispatch("echo", 42);
                now();
                """), 13).response();
        host.enqueue(CLOCK, echo(clock.getCommands(0)), 33);
        var echo = script("scheduled", "await dispatch(\"echo\", 7);");
        var timeout = com.relang.proto.StepProtos.ActionTimeout.newBuilder().setActionName("echo")
                .setTimeoutMillis(1).build();
        host.setDeadlines(java.util.List.of(timeout));
        host.start("policy", echo, Long.MAX_VALUE);
        check(host.describe("policy").policy().setting().equals("deadline"), "policy");
        host.start("expired", echo, 10);
        var uncertain = host.start("uncertain", echo, Long.MAX_VALUE - 1).response().getCommands(0);
        try {
            host.publish("uncertain", uncertain.getOperationId(), command -> {
                throw new IllegalStateException("lost");
            });
            throw new AssertionError("Missing uncertain attempt");
        } catch (IllegalStateException expected) {
            check(expected.getMessage().equals("lost"), expected);
        }
        for (var id : java.util.List.of("reply-first", "tick-first")) {
            var command = host.start(id, echo, 10).response().getCommands(0);
            if (id.equals("reply-first")) host.enqueue(id, echo(command), 11);
            host.enqueueTick(id, 11, 12);
            if (id.equals("tick-first")) host.enqueue(id, echo(command), 13);
        }
        host.setDeadlines(java.util.List.of());
        host.setDefaultProfile(bits(64));
        var external = script("two-inputs", """
                let a = dispatch("external", 1);
                let b = dispatch("external", 2);
                await a;
                await b;
                """);
        var waiting = host.start("two-inputs", external, 10).response();
        host.enqueue("two-inputs", wide(waiting.getCommands(0), 64), 21);
        host.enqueue("two-inputs", wide(waiting.getCommands(1), 80), 22);
        var charges = manifest("two-inputs").getAsJsonArray("blockers");
        check(charges.size() == 2, charges);
        for (int i = 0; i < 2; i++) {
            var charge = charges.get(i).getAsJsonObject();
            check(charge.get("deliveryId").getAsString().equals("reply/" + i)
                    && charge.get("operationId").getAsString().equals(waiting.getCommands(i).getOperationId()), charge);
        }

        host.setDeadlines(java.util.List.of(timeout.toBuilder().setActionName("external").build()));
        var discarded = script("closed-at-limit", "let h = dispatch(\"external\", 1); 42;");
        var pending = host.start("tick-and-wide", discarded, 10).response().getCommands(0);
        check(pending.hasDeadlineMillis() && pending.getDeadlineMillis() == 11, pending);
        host.enqueueTick("tick-and-wide", 11, 12);
        host.enqueue("tick-and-wide", wide(pending, 64), 13);
        host.setDeadlines(java.util.List.of());
        host.start("closed", script("closed", "let h = dispatch(\"external\", 1); 42;"), 10);
        host.start("closed-late", script("closed-late", "let h = dispatch(\"external\", 1); 42;"), 10);
        var limits = script("limited", """
                [1, 2].map { dispatch("external", it) }.concurrency(1)
                dispatch("external", 3)
                42
                """);
        for (var id : java.util.List.of("limited", "limited-late")) {
            var response = host.start(id, limits, 10).response();
            check(response.getCommandsCount() == 2 && response.getState().getOperationsCount() == 3, response);
            var waiting = response.getState().getOperations(1);
            check(waiting.getQueued() && !host.deliveries(id).get(1).eligible(), waiting);
            check(!host.publish(id, waiting.getCommand().getOperationId(), command -> {
                throw new AssertionError("Sent queued action " + command);
            }), waiting);
        }
    }

    private void noResend(WorkflowRunner host, String id) throws Throwable {
        var key = Files.readString(directory.resolve(id + ".sent"));
        var outbox = manifest(id).getAsJsonArray("outbox");
        check(outbox.size() == 1 && key.equals(outbox.get(0).getAsJsonObject().get("operationId").getAsString())
                && !outbox.get(0).getAsJsonObject().get("acknowledgedAt").isJsonNull(), outbox);
        check(!host.publish(id, key, command -> {
            throw new AssertionError("Repeated a committed send " + command);
        }), id);
    }

    private static Completion wide(Dispatch command, int shift) {
        var bytes = com.google.protobuf.ByteString.copyFrom(BigInteger.ONE.shiftLeft(shift).toByteArray());
        return echo(command).toBuilder().setValue(command.getArgument().toBuilder().setBigIntegerValue(bytes)).build();
    }

    private void replies(WorkflowRunner host) throws Throwable {
        // Both archived evidence paths must refill after a successful closure.
        // The newly admitted command precedes an outstanding unrelated action.
        for (var id : java.util.List.of("limited", "limited-late")) {
            var first = host.read(id).response().getCommands(0);
            if (id.equals("limited")) {
                host.complete(id, wide(first, 64), 22);
            } else {
                check(host.publish(id, first.getOperationId(), command -> {}), id);
                var attempt = host.describe(id).outstanding().getFirst().attempts().getFirst();
                host.confirm(id, attempt.id(), wide(first, 64), "verified", 22);
            }
            var refilled = host.read(id).response();
            check(refilled.getState().getResult().getLongValue() == 42 && host.describe(id).archived().size() == 1, id);
            check(refilled.getCommandsCount() == 3 && host.deliveries(id).get(1).eligible(), refilled);
            for (int i = 0; i < 3; i++) check(refilled.getCommands(i).getArgument().getLongValue() == i + 1, refilled);
        }
        var blocked = host.migrate("two-inputs", bits(65)).response();
        check(blocked.getState().getBlockersList().equals(java.util.List.of("ResourceLimit")), blocked);
        check(host.processNext("two-inputs").response().equals(blocked), blocked);
        var description = host.describe("two-inputs");
        check(description.limits().size() == 1 && description.limits().getFirst().bound() == 65
                && description.archived().size() == 1, description);
        host.migrate("two-inputs", bits(81));
        host.processNext("two-inputs");
        var completed = host.processNext("two-inputs").response();
        check(completed.getState().getResolutionCount() == 2 && completed.getState().hasResult(), completed);
        host.processNext("tick-and-wide");
        var won = host.processNext("tick-and-wide").response().getState();
        check(won.getResolutionCount() == 1 && won.getOperations(0).getFailed()
                && won.getResult().getLongValue() == 42 && !host.hasQueuedReply("tick-and-wide"), won);
        host.setDefaultProfile(bits(32));
        check(host.resume("policy", 20).response().getCommandsCount() == 0, "policy");
        check(host.describe("policy").policy().operation().equals("echo"), "lost policy");
        host.revalidatePolicy("policy", java.util.List.of());
        check(host.resume("policy", 21).response().getCommandsCount() == 1, "revalidated");
        var expired = host.read("expired").response().getCommands(0);
        check(!host.publish("expired", expired.getOperationId(), command -> {
            throw new AssertionError("Published after deadline");
        }), expired);
        check(host.read("expired").response().getState().getOperations(0).getFailed(), expired);
        var uncertain = host.read("uncertain").response().getCommands(0);
        host.enqueueTick("uncertain", Long.MAX_VALUE, Long.MAX_VALUE);
        host.processNext("uncertain");
        var attempt = host.describe("uncertain").outstanding().getFirst().attempts().getFirst();
        host.confirm("uncertain", attempt.id(), echo(uncertain), "confirmed", Long.MAX_VALUE);
        check(host.processNext("uncertain").response()
                .getState().getResult().getLongValue() == 7, uncertain);
        for (var id : java.util.List.of("reply-first", "tick-first")) {
            host.processNext(id);
            var outcome = host.processNext(id).response().getState();
            check(!host.hasQueuedReply(id) && outcome.getResolutionCount() == 1
                    && outcome.getOperations(0).getFailed() == id.equals("tick-first"), outcome);
        }
        var original = host.read("closed").response().getCommands(0);
        var over = echo(original).toBuilder().setValue(echo(original).getValue().toBuilder()
                .setBigIntegerValue(com.google.protobuf.ByteString.copyFrom(BigInteger.ONE.shiftLeft(64).toByteArray())));
        host.complete("closed", over.build(), 22);
        var done = host.describe("closed");
        check(done.state().equals("Completed") && done.archived().size() == 1, done);
        var late = host.read("closed-late").response().getCommands(0);
        host.publish("closed-late", late.getOperationId(), command -> {});
        var sent = host.describe("closed-late").outstanding().getFirst().attempts().getFirst();
        host.enqueueTick("closed-late", 12, 12);
        host.confirm("closed-late", sent.id(), wide(late, 64), "verified", 22);
        host.confirm("closed-late", sent.id(), wide(late, 64), "verified", 23);
        var settled = host.describe("closed-late");
        check(settled.archived().size() == 1 && settled.outstanding().isEmpty() && settled.decisions().size() == 1, settled);
        check(host.processNext("closed-late").response().getState().getResult().getLongValue() == 42, settled);
        for (String id : new String[]{INPUT, ENOUGH}) {
            noResend(host, id);
            var saved = store.read(id).journal();
            check(saved.getInboxCount() == 1 && saved.getInbox(0).getNowMillis() == 32, saved);
            var result = host.processNext(id).response();
            check(result.getCommandsCount() == 0, result);
            if (id.equals(INPUT)) {
                var retained = store.read(id).journal();
                check(retained.getCheckpointFrame().equals(saved.getCheckpointFrame())
                        && retained.getInboxList().equals(saved.getInboxList()), retained);
                blocked(host, id, false);
            } else {
                exact(result.getState(), 12);
                check(!host.hasQueuedReply(id), id);
            }
            noResend(host, id);
        }
    }

    private void blocked(WorkflowRunner host, String id, boolean initial) throws Throwable {
        var before = store.read(id).journal();
        check(before.getStartPending() == initial && before.getDiagnosticsCount() == 1, before);
        var cause = before.getDiagnostics(0);
        check(cause.getKind().equals("bits") && cause.getBound() == 64 && cause.getDisposition().equals("suspend"), cause);
        var doc = manifest(id);
        check(doc.get("lifecycle").getAsString().equals("Suspended") && doc.get("checkpoint").isJsonNull() == initial
                && doc.getAsJsonObject("profile").get("magnitudeBits").getAsString().equals("64"), doc);
        var detail = doc.getAsJsonArray("blockers").get(0).getAsJsonObject().getAsJsonObject("diagnostic");
        check(detail.get("bound").getAsString().equals("64") && detail.get("kind").getAsString().equals("bits"), detail);
        if (!initial) {
            var event = doc.getAsJsonArray("inputs").get(0).getAsJsonObject();
            check(event.get("state").getAsString().equals("pending") && event.get("emittedAt").getAsString().equals("32"), event);
            check(before.getInboxCount() == 1 && before.getInbox(0).getNowMillis() == 32, before);
            host.processNext(id);
        }
        host.resume(id, 888);
        check(store.read(id).journal().equals(before), "Blocked execution advanced on replay");
    }

    private void crash(WorkflowRunner host, String phase) throws Throwable {
        var before = host.ready(PANIC).response();
        check(!before.getState().hasPanic() && before.getCommandsCount() == 2, before);
        var queue = store.read(PANIC).journal();
        check(queue.getInboxCount() == 1 && queue.getInbox(0).getNowMillis() == 31, queue);
        var commit = host.prepareNext(PANIC);
        WorkflowStore.commitProbe = point -> {
            if (point.equals(phase + "-manifest-commit")) Runtime.getRuntime().halt(86);
        };
        commit.commit();
        throw new AssertionError("Missing crash hook " + phase);
    }

    private void closed(WorkflowRunner host) throws Throwable {
        var response = host.ready(PANIC).response();
        var state = response.getState();
        check(state.hasPanic() && state.getPanic().getCode().equals("INTEGER_ZERO_DIVISOR"), state);
        check(state.getOperationsCount() == 2 && state.getOperations(1).getCancellationRequested(), state);
        check(response.getCommandsCount() == 1 && response.getCommands(0).getOperationId().equals(
                state.getOperations(0).getCommand().getOperationId()), "Canceled intent escaped panic");
        var saved = store.read(PANIC);
        check(saved.journal().getInboxCount() == 0 && saved.journal().getConsumedCount() == 1, saved.journal());
        var doc = manifest(PANIC);
        check(doc.get("lifecycle").getAsString().equals("Panicked")
                && doc.getAsJsonObject("panic").get("panicId").getAsString().equals(state.getPanic().getPanicId())
                && doc.getAsJsonArray("outbox").size() == 2, doc);
        for (var operation : state.getOperationsList()) {
            check(!host.publish(PANIC, operation.getCommand().getOperationId(), command -> {
                throw new AssertionError("Published after panic " + command);
            }), operation);
        }
        check(host.resume(PANIC, 999).response().equals(response) && store.read(PANIC).equals(saved),
                "Re-entered panicked program");
    }

    private void corruption(WorkflowRunner host) throws Throwable {
        var digest = manifest(INPUT).getAsJsonObject("checkpoint").get("sha256").getAsString();
        var blob = directory.resolve("executions/blobs").resolve(digest);
        var original = Files.readAllBytes(blob);
        var modified = original.clone();
        modified[modified.length - 1] ^= 1;
        Files.write(blob, modified);
        try {
            host.ready(INPUT);
            throw new AssertionError("Recovered a corrupt checkpoint");
        } catch (IOException expected) {
            check(expected.getMessage().contains("IncompatibleCode"), expected);
        } finally {
            Files.write(blob, original);
        }
    }

    private void recover(WorkflowRunner host) throws Throwable {
        host.setDefaultProfile(bits(128));
        closed(host);
        corruption(host);
        blocked(host, START, true);
        blocked(host, INPUT, false);
        var stale = host.prepareNext(CLOCK);
        var result = host.processNext(CLOCK).response().getState().getResult();
        check(result.hasTimestampMillis() && result.getTimestampMillis() == 33, result);
        try {
            stale.commit();
            throw new AssertionError("Stale writer committed");
        } catch (IllegalStateException expected) {
            check(expected.getMessage().contains("Stale"), expected);
        }
        host.migrate(START, bits(65));
        var before = store.read(INPUT).journal();
        host.migrate(INPUT, bits(65));
        var after = store.read(INPUT).journal();
        check(after.getGeneration() == before.getGeneration() + 1
                && after.getInboxList().equals(before.getInboxList())
                && after.getArchivedList().equals(before.getDiagnosticsList())
                && after.getDiagnosticsCount() == 0, after);
        noResend(host, INPUT);
    }

    private void restored(WorkflowRunner host) throws Throwable {
        host.setDefaultProfile(bits(32));
        closed(host);
        exact(host.resume(START, 999).response().getState(), 11);
        exact(host.processNext(INPUT).response().getState(), 12);
        var stored = store.read(INPUT).journal();
        check(stored.getInboxCount() == 0 && stored.getConsumed(0).getNowMillis() == 32, stored);
        exact(host.ready(ENOUGH).response().getState(), 12);
        noResend(host, INPUT);
        noResend(host, ENOUGH);
    }

    private static void exact(StepState state, long createdAt) {
        check(state.getCreatedAt() == createdAt && state.getIntegerProfile().equals(bits(65))
                && state.getResult().hasBigIntegerValue()
                && new BigInteger(state.getResult().getBigIntegerValue().toByteArray()).equals(BigInteger.ONE.shiftLeft(64)), state);
    }

    public static void main(String[] args) throws Throwable {
        var test = new CheckManifest(Path.of(args[1]));
        if (args[0].equals("recover")) {
            try (var wrong = new WorkflowRunner(test.directory, "mismatched bindings")) {
                wrong.ready(PANIC);
                throw new AssertionError("Accepted incompatible host");
            } catch (IOException expected) {
                check(expected.getMessage().contains("IncompatibleCode"), expected);
            }
        }
        try (var host = new WorkflowRunner(test.directory)) {
            switch (args[0]) {
                case "setup" -> test.setup(host, Path.of(args[2], System.mapLibraryName("relang")));
                case "replies" -> test.replies(host);
                case "before", "after" -> test.crash(host, args[0]);
                case "recover" -> test.recover(host);
                case "restored" -> test.restored(host);
                default -> throw new IllegalArgumentException(args[0]);
            }
        }
    }
}
