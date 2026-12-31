import com.relang.proto.RunnerProtos.Publication;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Dispatch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Each phase runs in a fresh process. The first two exit without releasing the writer explicitly. */
final class CheckJournal {
    private static final String ID = "orders";
    private static final Path PROGRAM = Path.of("../../conformance/events/queued/program.re");

    private static void check(boolean valid, Object detail) {
        if (!valid) throw new AssertionError(detail);
    }

    private static Completion echo(Dispatch command) {
        return Completion.newBuilder().setOperationId(command.getOperationId()).setValue(command.getArgument()).build();
    }

    private static void before(Path root, String library) throws Throwable {
        var first = ReferenceRunner.run(0, root.toString(), ID, "start", PROGRAM.toString(), library);
        var host = new WorkflowRunner(root);
        var a = first.getCommands(0);
        var b = first.getCommands(1);
        var sends = new ArrayList<Dispatch>();
        for (var command : first.getCommandsList()) {
            var key = command.getOperationId();
            check(host.publish(ID, key, sends::add), key);
            check(!host.publish(ID, key, sends::add), key);
        }
        check(sends.equals(List.of(a, b)), sends);
        check(host.deliveries(ID).stream().allMatch(d -> d.publication() == Publication.SENT && !d.eligible()), ID);
        host.acknowledge(ID, sends);
        host.enqueue(ID, echo(a), 10);
        host.enqueue(ID, echo(b), 11);
        host.enqueue(ID, echo(a), 12);
        var store = new WorkflowStore(root);
        var queued = store.read(ID);
        check(queued.journal().getInboxCount() == 2, queued);
        try {
            host.complete(ID, echo(b), 13);
            throw new AssertionError("Skipped A");
        } catch (IllegalStateException expected) {
            check(expected.getMessage().contains("oldest"), expected);
        }
        host.prepareNext(ID);
        check(store.read(ID).journal().equals(queued.journal()), "Uncommitted state escaped");
        check(host.ready(ID).response().getCommandsCount() == 0, "C published before commit");
        Runtime.getRuntime().halt(0);
    }

    private static void after(Path root) throws Throwable {
        var host = new WorkflowRunner(root);
        var store = new WorkflowStore(root);
        var previous = store.read(ID).journal();
        var stale = host.prepareNext(ID);
        var current = host.processNext(ID).response();
        var saved = store.read(ID).journal();
        check(saved.getInboxCount() == 1 && saved.getInbox(0).equals(previous.getInbox(1)), saved);
        check(!previous.getWriter().equals(saved.getWriter()) && saved.getRevision() == previous.getRevision() + 1, saved);
        check(current.getCommandsCount() == 1 && current.getCommands(0).getArgument().getLongValue() == 700, current);
        check(current.getState().getOperations(2).getCreatedAt() == 10, current);
        check(current.getState().getCheckpoint().getAwaitedHandleId().equals(
                saved.getInbox(0).getCompletion().getOperationId()), current);
        try {
            stale.commit();
            throw new AssertionError("Stale writer committed");
        } catch (IllegalStateException expected) {
            check(expected.getMessage().contains("Stale"), expected);
        }
        check(store.read(ID).journal().equals(saved), "Stale writer changed state");
        Runtime.getRuntime().halt(0);
    }

    private static void restored(Path root, String library) throws Throwable {
        try (var host = new WorkflowRunner(root)) {
            var recovered = host.read(ID).response();
            check(recovered.getCommandsCount() == 1 && recovered.getState().getOperationsCount() == 3, recovered);
            var calls = new ArrayList<Dispatch>();
            var current = ReferenceRunner.next(host, ID, null, 99, command -> {
                calls.add(command);
                return Optional.of(echo(command));
            });
            check(calls.isEmpty() && current.getCommandsList().equals(recovered.getCommandsList()), current);
            var c = current.getCommands(0);
            check(current.getState().getCheckpoint().getAwaitedHandleId().equals(c.getOperationId()), current);
            var done = ReferenceRunner.next(host, ID, null, 100, command -> {
                calls.add(command);
                return Optional.of(echo(command));
            });
            check(calls.equals(List.of(c)) && done.getState().getResult().getLongValue() == 705, done);
            check(host.deliveries(ID).stream().allMatch(d -> d.resolved() && !d.eligible()), done);
            var saved = new WorkflowStore(root).read(ID).journal();
            try {
                host.enqueue(ID, echo(c).toBuilder().setOperationId("foreign").build(), 12);
                throw new AssertionError("Accepted foreign operation");
            } catch (IllegalArgumentException expected) {
                check(expected.getMessage().contains("Foreign"), expected);
            }
            check(new WorkflowStore(root).read(ID).journal().equals(saved), "Rejected input changed state");
        }
        var initial = ReferenceRunner.run(0, root.toString(), "select", "start", PROGRAM.toString(), library);
        var second = initial.getCommands(1);
        var calls = new ArrayList<Dispatch>();
        try (var host = new WorkflowRunner(root)) {
            var state = ReferenceRunner.next(host, "select", second.getOperationId(), 1, command -> {
                calls.add(command);
                return Optional.of(echo(command));
            });
            check(calls.equals(List.of(second)), calls);
            check(state.getState().getCheckpoint().getAwaitedHandleId().equals(
                    initial.getCommands(0).getOperationId()), state);
        }
        var key = initial.getCommands(0).getOperationId();
        var effects = new java.util.HashSet<String>();
        try (var host = new WorkflowRunner(root)) {
            try {
                host.publish("select", key, command -> {
                    effects.add(command.getOperationId());
                    throw new IllegalStateException("Disconnected after send");
                });
                throw new AssertionError("Expected interrupted send");
            } catch (IllegalStateException expected) {
                check(expected.getMessage().contains("Disconnected"), expected);
            }
        }
        try (var host = new WorkflowRunner(root)) {
            var retry = host.deliveries("select").getFirst();
            check(retry.publication() == Publication.SENDING && !retry.eligible(), retry);
            check(!host.publish("select", key, c -> {
                throw new AssertionError("Replayed an uncertain send");
            }), retry);
            check(effects.size() == 1, effects);
            try {
                host.acknowledge("select", List.of(retry.command()));
                throw new AssertionError("Acknowledgement cleared an unknown attempt");
            } catch (IllegalStateException expected) {
                check(expected.getMessage().contains("uncertain"), expected);
            }
            check(!host.publish("select", key, c -> { throw new AssertionError("Sent twice"); }), key);
            var acknowledged = host.deliveries("select").getFirst();
            check(acknowledged.publication() == Publication.SENDING && !acknowledged.resolved(), acknowledged);
            var missing = echo(retry.command()).toBuilder().clearValue().build();
            try {
                var attempts = host.describe("select").outstanding().getFirst().attempts();
                host.confirm("select", attempts.getFirst().id(), missing, "verified", 3);
                throw new AssertionError("Queued malformed completion");
            } catch (com.relang.bytecode.StepException expected) {
                check(!host.hasQueuedReply("select"), "Malformed reply blocked the inbox");
            }
        }
        System.out.println("Recovered A before B and published C once. Stale and foreign writes refused.");
    }

    private static void sent(Path root, String library, boolean interrupted) throws Throwable {
        var first = ReferenceRunner.run(0, root.toString(), ID, "start", PROGRAM.toString(), library);
        var b = first.getCommands(1);
        try (var host = new WorkflowRunner(root)) {
            try {
                check(host.publish(ID, b.getOperationId(), command -> {
                    check(command.equals(b), command);
                    if (interrupted) throw new IllegalStateException("Disconnected");
                }), b);
                check(!interrupted, "Missing interruption");
            } catch (IllegalStateException failure) {
                check(interrupted && failure.getMessage().equals("Disconnected"), failure);
            }
            var attempt = host.describe(ID).outstanding().getLast().attempts().getFirst();
            host.confirm(ID, attempt.id(), echo(b), "verified", 1);
            host.processNext(ID);
            // Simulate process replacement after durable delivery but before acknowledgement.
        }
        try (var host = new WorkflowRunner(root)) {
            for (var delivery : host.deliveries(ID)) {
                if (delivery.publication() == Publication.SENT
                        || delivery.publication() == Publication.SENDING && delivery.resolved()) {
                    check(delivery.command().equals(b) && delivery.resolved(), delivery);
                    host.acknowledge(ID, List.of(delivery.command()));
                }
            }
            check(host.read(ID).response().getCommandsList().equals(List.of(first.getCommands(0))), ID);
            check(!host.publish(ID, b.getOperationId(), ignored -> {
                throw new AssertionError("Resent resolved command");
            }), b);
            var prior = host.read(ID);
            var attempt = host.describe(ID).decisions().getFirst().attempts().getFirst();
            host.confirm(ID, attempt.id(), echo(b), "verified", 2);
            check(host.read(ID).equals(prior), "Duplicate changed compacted state");
        }
    }

    private static void lock(Path root) throws Throwable {
        try (var writer = new WorkflowRunner(root)) {
            try (var competing = new WorkflowRunner(root)) {
                throw new AssertionError("Second local writer");
            } catch (java.io.IOException expected) {
                check(expected.getMessage().contains("already in use"), expected);
            }
            var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-cp", System.getProperty("java.class.path"), "CheckJournal", "compete", root.toString(), ".")
                    .inheritIO().start();
            check(process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS) && process.exitValue() == 0,
                    "Competing process entered a locked store");
        }
    }

    private static void reentrant(Path root, String library) throws Throwable {
        var first = ReferenceRunner.run(0, root.toString(), ID, "start", PROGRAM.toString(), library);
        var a = first.getCommands(0);
        try (var host = new WorkflowRunner(root)) {
            var commands = new java.util.AbstractCollection<Dispatch>() {
                public int size() { return 1; }
                public java.util.Iterator<Dispatch> iterator() {
                    try {
                        host.enqueue(ID, echo(a), 10);
                    } catch (Throwable failure) {
                        throw new AssertionError(failure);
                    }
                    return List.of(a).iterator();
                }
            };
            host.acknowledge(ID, commands);
            check(host.hasQueuedReply(ID), "Acknowledgement overwrote a newer reply");
        }
    }

    private static void correction(Path root, String library) throws Throwable {
        var first = ReferenceRunner.run(0, root.toString(), ID, "start", PROGRAM.toString(), library);
        var expected = echo(first.getCommands(0));
        var invalid = expected.toBuilder().setValue(expected.getValue().toBuilder().setAwaitableRef("foreign")).build();
        try (var host = new WorkflowRunner(root)) {
            try {
                host.completeLocal(ID, invalid, 41);
                throw new AssertionError("Transferred a foreign handle");
            } catch (IllegalArgumentException rejection) {
                check(rejection.getMessage().contains("awaiting correction"), rejection);
            }
        }
        try (var host = new WorkflowRunner(root)) {
            var store = new WorkflowStore(root);
            var prior = store.read(ID).journal();
            check(prior.getInbox(0).getCorrectable().equals("INVALID_VALUE"), prior);
            check(host.processNext(ID).response().equals(first), prior);
            try {
                host.correctNext(ID, invalid, expected.toBuilder().setValue(expected.getValue().toBuilder()
                        .setLongValue(777)).build());
                throw new AssertionError("Incorrect replacement");
            } catch (IllegalStateException refused) {
                check(store.read(ID).journal().equals(prior), refused);
            }
            host.correctNext(ID, invalid, expected);
            var saved = store.read(ID).journal();
            check(saved.getInboxCount() == 0 && saved.getConsumed(0).equals(prior.getInbox(0).toBuilder()
                    .setCompletion(expected).clearCorrectable().build()), saved);
            check(host.read(ID).response().getState().getResolutionCount() == 1, saved);
        }
    }

    private static void early(Path root, String library) throws Throwable {
        correction(root.resolveSibling("correction"), library);
        var first = ReferenceRunner.run(0, root.toString(), ID, "start", PROGRAM.toString(), library);
        var b = echo(first.getCommands(1));
        var wrong = b.toBuilder().setValue(b.getValue().toBuilder().setStringValue("wrong")).build();
        try (var host = new WorkflowRunner(root)) {
            var altered = b.toBuilder().setValue(b.getValue().toBuilder().setLongValue(6)).build();
            try {
                host.enqueue(ID, altered, 9);
                throw new AssertionError("Echo accepted an altered value of the same type");
            } catch (IllegalArgumentException expected) {
                check(expected.getMessage().contains("echo"), expected);
            }
            for (var queued : List.of(true, false)) {
                try {
                    if (queued) host.enqueue(ID, wrong, 10);
                    else host.complete(ID, wrong, 10);
                    throw new AssertionError("Mistyped early reply committed");
                } catch (IllegalArgumentException expected) {
                    check(expected.getMessage().contains("echo"), expected);
                }
            }
            check(!host.hasQueuedReply(ID) && host.read(ID).response().equals(first), first);
            host.enqueue(ID, b, 11);
            host.processNext(ID);
        }
    }

    private static void rejectOversize(WorkflowRunner host, Completion reply, boolean queued) throws Throwable {
        var state = host.read(ID).response().getState();
        var value = reply.getValue().toBuilder().setStringValue("x".repeat(1024));
        var control = com.relang.proto.StepProtos.Control.newBuilder()
                .setGeneration(1).setRevision(Long.MAX_VALUE).setLifecycle("Running");
        state.getOperationsList().stream().filter(op -> op.getCancellationRequested())
                .map(op -> op.getCommand().getOperationId()).sorted().forEach(control::addCanceledOperationIds);
        var request = com.relang.proto.StepProtos.StepRequest.newBuilder().setState(state)
                .setCompletion(reply.toBuilder().setValue(value)).setNowMillis(18);
        if (queued) request.setControl(control).setIntegerProfile(state.getIntegerProfile());
        // Growing the string adds two bytes each to three nested lengths. Leave one byte free.
        int length = com.relang.bytecode.StepProgram.MAX_REQUEST_BYTES - request.build().getSerializedSize()
                + 1024 - 6 - 1 - (queued ? 8 : 0);
        var huge = reply.toBuilder().setValue(value.setStringValue("x".repeat(length))).build();
        var framed = request.setCompletion(huge).build().getSerializedSize() + (queued ? 8 : 0);
        check(framed <= com.relang.bytecode.StepProgram.MAX_REQUEST_BYTES, framed);
        try {
            host.enqueue(ID, huge, 18);
            throw new AssertionError("Accepted a reply that cannot fit the framed request");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("Oversized queued completion"), expected);
        }
        check(host.hasQueuedReply(ID) == queued, "Oversized reply changed the inbox");
    }

    private static void retry(Path root, String library) throws Throwable {
        Files.createDirectories(root);
        var source = Files.writeString(root.resolve("remote.re"),
                Files.readString(PROGRAM).replace("\"echo\"", "\"remote\""));
        var first = ReferenceRunner.run(0, root.toString(), ID, "start", source.toString(), library);
        var a = echo(first.getCommands(0));
        var b = echo(first.getCommands(1));
        var wrong = a.toBuilder().setValue(a.getValue().toBuilder().setStringValue("wrong")).build();
        try (var host = new WorkflowRunner(root)) {
            host.enqueue(ID, wrong, 10);
            check(host.publish(ID, b.getOperationId(), command -> {}), b);
            try {
                host.processNext(ID);
                throw new AssertionError("Accepted mistyped reply");
            } catch (Runner.Rejection expected) {
                check(expected.code == -4, expected);
            }
        }
        try (var host = new WorkflowRunner(root)) {
            try {
                host.correctNext(ID, wrong, a);
                throw new AssertionError("A guest fault cannot authorize correction");
            } catch (IllegalStateException expected) {
                check(expected.getMessage().contains("unproven"), expected);
            }
            check(host.hasQueuedReply(ID), "Lost the faulting input");
            check(host.describe(ID).reasons().contains("PROGRAM_FAILED"), "Lost quarantine across restart");
            check(host.processNext(ID).response().equals(first), "Retried the quarantined input");
            check(host.cancel(ID, 17).response().getState().hasCanceled(), "Cancellation must remain possible");
            rejectOversize(host, b, true);
            host.processNext(ID);
            check(!host.hasQueuedReply(ID), "Faulting input still blocks the inbox");
        }
        try (var host = new WorkflowRunner(root)) {
            rejectOversize(host, b, false);
            var settled = host.complete(ID, b, 18).response().getState();
            check(settled.hasCanceled() && !host.hasQueuedReply(ID), settled);
            check(!settled.getOperations(1).getReplyDigest().isEmpty(), settled);
            check(host.describe(ID).reasons().contains("PROGRAM_FAILED"), "Lost fault audit record");
        }
    }

    public static void main(String[] args) throws Throwable {
        var root = Path.of(args[1]);
        var library = Path.of(args[2], System.mapLibraryName("relang")).toString();
        switch (args[0]) {
            case "compete" -> {
                try (var writer = new WorkflowRunner(root)) {
                    throw new AssertionError("Unexpected second writer");
                } catch (java.io.IOException expected) {
                    check(expected.getMessage().contains("already in use"), expected);
                }
            }
            case "sent" -> sent(root, library, false);
            case "uncertain" -> sent(root, library, true);
            case "lock" -> lock(root);
            case "reentrant" -> reentrant(root, library);
            case "early" -> early(root, library);
            case "retry" -> retry(root, library);
            case "before" -> before(root, library);
            case "after" -> after(root);
            case "restored" -> restored(root, library);
            default -> throw new IllegalArgumentException(args[0]);
        }
    }
}
