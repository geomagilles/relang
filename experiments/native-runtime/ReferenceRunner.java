import com.relang.bytecode.StepProgram;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.HttpBinding;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.RunnerProtos.Publication;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StepResponse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** Single-transition reference host. Only deterministic, replayable handlers belong here. */
public final class ReferenceRunner {
    private static Optional<Completion> execute(String execution, long now, Dispatch command) {
        var value = switch (command.getAction()) {
            case "echo" -> command.getArgument();
            case "fail" -> StateValueCodec.toProto(com.relang.nodes.ReLangFailure.dispatch(execution,
                    command.getOperationId(), now, command.getAction(), command.getArgument().getStringValue()));
            case "http.get" -> StateValueCodec.toProto(HttpBinding.fixture(execution, command.getOperationId(),
                    now, command.getArgument().getStringValue()));
            default -> null; // No local handler. Leave the command in the outbox.
        };
        return Optional.ofNullable(value).map(reply -> Completion.newBuilder()
                .setOperationId(command.getOperationId()).setValue(reply).build());
    }

    static StepResponse next(WorkflowRunner host, String id, String operation, long now) throws Throwable {
        return next(host, id, operation, now, command -> execute(id, now, command));
    }

    static StepResponse next(WorkflowRunner host, String id, String operation, long now,
                             java.util.function.Function<Dispatch, Optional<Completion>> handler) throws Throwable {
        var previous = host.ready(id).response();
        if (previous.getState().getBlockersCount() > 0 && operation == null) return previous;
        if (host.hasQueuedReply(id)) {
            if (operation != null) throw new IllegalStateException("Process the oldest queued reply first");
            return host.processNext(id).response();
        }
        // Expire unsent work before calling a local handler. A completed owner stays closed.
        // The journal excludes uncertain attempts from this clock event.
        var state = previous.getState();
        if ((state.hasCheckpoint() || state.hasResult() && !state.getResult().hasFailure())
                && host.deliveries(id).stream().anyMatch(d -> !d.resolved()
                && !d.cancellationRequested() && d.publication() == Publication.UNSENT
                && d.command().hasDeadlineMillis() && d.command().getDeadlineMillis() <= now
                && (operation == null || operation.equals(d.command().getOperationId())))) {
            host.enqueueTick(id, now, now);
            return host.processNext(id).response();
        }
        for (var command : previous.getCommandsList()) {
            var key = command.getOperationId();
            if (operation != null && !operation.equals(key)) continue;
            if (!host.locallyEligible(id, key, now)) continue;
            var reply = handler.apply(command);
            if (reply.isEmpty()) continue;
            if (!reply.get().getOperationId().equals(key)) throw new IllegalArgumentException("Uncorrelated reply");
            return host.completeLocal(id, reply.get(), now).response();
        }
        if (operation != null) throw new IllegalArgumentException("No ready command for " + operation);
        return previous;
    }

    static StepResponse run(long now, String... args) throws Throwable {
        if (args.length < 3) throw usage();
        var store = Path.of(args[0]);
        var id = args[1];
        try (var host = new WorkflowRunner(store)) {
            return switch (args[2]) {
                case "start", "create" -> {
                    if (args.length != 5 && args.length != 8) throw usage();
                    var file = Path.of(args[3]);
                    var named = file.toString().endsWith(".relang");
                    if (named != (args.length == 8)) throw usage();
                    var bytes = named
                            ? StepProgram.compileModule(ModuleBundle.load(Path.of(args[5]), file, java.util.Map.of()), args[6])
                            : StepProgram.compile(Files.readString(file));
                    var values = named ? ModuleLaunch.arguments(args[7]).stream().map(StateValueCodec::toProto).toList()
                            : java.util.List.<LocalValue>of();
                    host.setDefaultRuntime(Path.of(args[4]));
                    var module = Files.createTempFile(store, "program-", ".rbc");
                    try {
                        Files.write(module, bytes);
                        if (args[2].equals("create")) yield host.create(id, module, now, values, java.util.List.of()).response();
                        yield host.start(id, module, now, values).response();
                    } finally {
                        Files.deleteIfExists(module);
                    }
                }
                case "status" -> {
                    if (args.length != 3) throw usage();
                    yield host.read(id).response();
                }
                case "signal" -> {
                    if (args.length != 6) throw usage();
                    var values = ModuleLaunch.arguments("[" + args[5] + "]");
                    if (values.size() != 1) throw usage();
                    yield host.signal(id, args[3], args[4], StateValueCodec.toProto(values.getFirst()), now).response();
                }
                case "match" -> {
                    if (args.length != 5) throw usage();
                    yield host.match(id, args[3], args[4], now).response();
                }
                case "fire" -> {
                    if (args.length != 5 && args.length != 6) throw usage();
                    host.enqueueTimer(id, args[3], Long.parseLong(args[4]),
                            args.length == 6 ? Long.parseLong(args[5]) : now);
                    yield host.read(id).response();
                }
                case "next" -> {
                    if (args.length > 4) throw usage();
                    yield next(host, id, args.length == 4 ? args[3] : null, now);
                }
                case "cancel" -> {
                    if (args.length != 3) throw usage();
                    yield host.cancel(id, now).response();
                }
                case "resume" -> {
                    if (args.length != 3) throw usage();
                    yield host.resume(id, now).response();
                }
                default -> throw usage();
            };
        }
    }

    private static IllegalArgumentException usage() {
        return new IllegalArgumentException("ReferenceRunner STORE ID (start|create SOURCE LIBRARY [ROOT ENTRY ARGS_JSON] | describe | status | signal SIGNAL_ID TYPE PAYLOAD_JSON | match SIGNAL_ID OPERATION_ID | fire OPERATION_ID FIRED_AT_MILLIS [EMITTED_AT_MILLIS] | next [OPERATION_ID] | resume | cancel)");
    }

    public static void main(String[] args) throws Throwable {
        if (args.length == 3 && args[2].equals("describe")) {
            try (var host = new WorkflowRunner(Path.of(args[0]))) {
                System.out.println(new com.google.gson.Gson().toJson(host.describe(args[1])));
            }
            return;
        }
        System.out.print(run(Long.getLong("relang.nowMillis", System.currentTimeMillis()), args));
    }
}
