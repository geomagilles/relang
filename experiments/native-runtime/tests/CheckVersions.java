import com.relang.bytecode.StepProgram;
import com.relang.module.ModuleBundle;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/** Each phase runs in a separate JVM. Only the store survives the last restart. */
public class CheckVersions {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static Completion completion(String operationId, long value) {
        return Completion.newBuilder().setOperationId(operationId)
                .setValue(LocalValue.newBuilder().setLongValue(value)).build();
    }

    private static Completion reply(WorkflowRunner.Execution execution, long value) {
        return completion(execution.response().getState().getCheckpoint().getAwaitedHandleId(), value);
    }

    private static void command(WorkflowRunner.Execution execution, String action, long value) {
        var response = execution.response();
        check(response.getCommandsCount() == 1);
        var command = response.getCommands(0);
        check(command.getAction().equals(action) && command.getArgument().hasLongValue());
        check(command.getArgument().getLongValue() == value);
        check(command.getOperationId().equals(response.getState().getCheckpoint().getAwaitedHandleId()));
    }

    /** Publish the only outstanding command, then deliver its result. */
    private static WorkflowRunner.Execution complete(WorkflowRunner runner, String id, long value, long now)
            throws Throwable {
        var execution = runner.read(id);
        var commands = execution.response().getCommandsList();
        check(commands.size() == 1);
        check(runner.acknowledge(id, commands).response().getCommandsCount() == 0);
        return runner.complete(id, reply(execution, value), now);
    }

    private static void done(WorkflowRunner.Execution execution, WorkflowRunner.RuntimeId expected, long value) {
        check(execution.runtime().equals(expected));
        check(execution.response().getCommandsCount() == 0);
        check(execution.response().getState().getResult().getLongValue() == value);
    }

    private static void start(Path root, Path modules, Path oldLib, Path newLib,
                              String oldVersion, String newVersion, Path futureLib) throws Throwable {
        try (var runner = new WorkflowRunner(root)) {
            var deployment = root.resolve("current.rbc");
            Files.copy(modules.resolve("quote.rbc"), deployment);
            runner.setDefaultRuntime(oldLib);
            var first = runner.start("A", deployment, 1);
            command(first, "quote", 3);
            var linked = root.resolve("linked.rbc");
            var bundle = new ModuleBundle("orders", Map.of(
                    "orders", "import load from shop.items\nfn main(): Int = load()",
                    "shop.items", "fn load(): Int { await dispatch(\"load\", 42) }"));
            Files.write(linked, StepProgram.compileModule(bundle, "orders.main"));
            runner.start("linked", linked, 1);
            Files.delete(linked);
            // The first handle stays reachable, so the core accepts its reply again.
            var repeated = root.resolve("repeated.rbc");
            Files.write(repeated, StepProgram.compile("""
                    let a = dispatch("first", 1);
                    let x = await a;
                    let y = await dispatch("second", x);
                    x + y + (await a);
                    """));
            runner.start("repeated", repeated, 1);
            var pending = complete(runner, "repeated", 4, 2);
            check(pending.response().getCommandsList().getFirst().getAction().equals("second"));

            // Same bytecode on both runtimes. A module digest alone cannot distinguish them.
            runner.setDefaultRuntime(newLib);
            var second = runner.start("B", deployment, 2);
            command(second, "quote", 3);
            if (futureLib != null) {
                runner.setDefaultRuntime(futureLib);
                var future = runner.start("other-line", deployment, 2);
                check(!future.runtime().version().sameLine(first.runtime().version()));
                // Reinstalling an older patch must not lower the latest installed version.
                runner.installRuntime(oldLib);
            }
            Files.delete(deployment);
            check(first.response().getState().getModuleId().equals(second.response().getState().getModuleId()));
            check(first.runtime().abi() == 3 && second.runtime().abi() == 3);
            check(first.runtime().version().toString().equals(oldVersion));
            check(second.runtime().version().toString().equals(newVersion));
            check(!first.runtime().sha256().equals(second.runtime().sha256()));
            var store = new WorkflowStore(root);
            var identity = store.read("A").identity();
            check(identity.equals(store.read("B").identity()));
            var next = complete(runner, "A", 4, 3);
            command(next, "tax", 12);
            check(identity.equals(store.read("A").identity()));
            var expectedRuntime = oldVersion.equals(newVersion) ? first.runtime() : second.runtime();
            check(next.runtime().equals(expectedRuntime) && next.equals(runner.read("A")));
            check(next.startedWith().equals(first.runtime()));
            try {
                runner.start("A", modules.resolve("quote-v2.rbc"), 4);
                throw new AssertionError("Overwrote an existing workflow");
            } catch (IllegalStateException expected) {
                check(next.equals(runner.read("A")));
            }
            System.out.printf("A started on %s and resumed on %s with the same bytecode.%n",
                    first.runtime().version(), next.runtime().version());
            // This phase has its own JVM. Recovery must not depend on close() or a shutdown hook.
            System.out.flush();
            Runtime.getRuntime().halt(0);
        }
    }

    private static void reject(WorkflowRunner runner) throws Throwable {
        var before = runner.read("A");
        try {
            runner.complete("A", reply(before, 2), 5);
            throw new AssertionError("Resumed without the pinned artifacts");
        } catch (IOException expected) {
            check(expected.getMessage().contains("IncompatibleCode"));
            check(before.equals(runner.read("A")));
        }
    }

    private static void rejectTamperedPin(WorkflowRunner runner, Path root, WorkflowRunner.Execution original)
            throws Throwable {
        var pointer = root.resolve("executions").resolve(WorkflowStore.digest(
                "A".getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".run");
        var before = Files.readAllBytes(pointer);
        try {
            runner.complete("A", reply(original, 2), 5);
            throw new AssertionError("Resumed with altered runtime metadata");
        } catch (IOException expected) {
            check(expected.getMessage().contains("IncompatibleCode"));
            check(java.util.Arrays.equals(before, Files.readAllBytes(pointer)));
        }
    }

    private static void unavailable(Path root) throws Throwable {
        var store = new WorkflowStore(root);
        var saved = store.read("A");
        var pin = saved.runtime();
        try (var runner = new WorkflowRunner(root)) {
            var original = runner.read("A");
            var library = store.verifiedLibrary(pin.sha256());
            var backup = Files.move(library, root.resolve("backup"));
            try {
                reject(runner);
                Files.writeString(library, "replaced");
                reject(runner);
            } finally {
                Files.move(backup, library, REPLACE_EXISTING);
            }
            try {
                for (var wrong : new WorkflowRunner.RuntimeId[]{
                        new WorkflowRunner.RuntimeId(99, pin.version(), pin.sha256()),
                        new WorkflowRunner.RuntimeId(pin.abi(), RuntimeVersion.parse("0.999.999"), pin.sha256())}) {
                    store.writeFixture("A", new WorkflowStore.Saved(saved.startedWith(), wrong, saved.moduleId(),
                            saved.identity(), saved.journal()));
                    rejectTamperedPin(runner, root, original);
                }
                if (pin.version().newerPatchThan(saved.startedWith().version())) {
                    var mislabeled = new WorkflowRunner.RuntimeId(pin.abi(), saved.startedWith().version(), pin.sha256());
                    for (var current : new WorkflowRunner.RuntimeId[]{mislabeled, pin}) {
                        store.writeFixture("A", new WorkflowStore.Saved(mislabeled, current, saved.moduleId(),
                                saved.identity(), saved.journal()));
                        rejectTamperedPin(runner, root, original);
                    }
                }
            } finally {
                store.writeFixture("A", saved);
            }
            var module = root.resolve("modules").resolve(saved.moduleId() + ".rbc");
            var bytes = Files.readAllBytes(module);
            try {
                Files.writeString(module, "replaced");
                reject(runner);
            } finally {
                Files.write(module, bytes);
            }
            System.out.println("Missing or altered artifacts and incompatible pins rejected without advancing A.");
        }
    }

    /** The process stopped after saving the second command and before publishing it. */
    private static void redeliver(WorkflowRunner runner) throws Throwable {
        var saved = runner.read("repeated");
        var second = saved.response().getCommandsList();
        check(second.size() == 1);
        var checkpoint = saved.response().getState().getCheckpoint();
        var first = checkpoint.getAwaitablesMap().keySet().stream()
                .filter(id -> !id.equals(checkpoint.getAwaitedHandleId())).findFirst().orElseThrow();
        var duplicate = completion(first, 4);
        check(runner.complete("repeated", duplicate, 6).equals(saved) && runner.read("repeated").equals(saved));
        // Acknowledging an older command leaves the pending one in place.
        var older = second.getFirst().toBuilder().setOperationId(first).build();
        check(runner.acknowledge("repeated", List.of(older)).equals(saved));
        runner.acknowledge("repeated", second);
        check(runner.complete("repeated", duplicate, 7).response().getCommandsCount() == 0);
        var result = runner.complete("repeated", reply(saved, 5), 8);
        check(result.response().getState().getResult().getLongValue() == 13);
        System.out.println("A redelivered reply kept the unpublished command.");
    }

    private static void restart(Path root, Path modules, Path newLib, boolean multipleLines) throws Throwable {
        try (var runner = new WorkflowRunner(root)) {
            try (var ignored = new WorkflowRunner(root)) {
                throw new AssertionError("Allowed a competing writer");
            } catch (IOException expected) {
                check(expected.getMessage().contains("already in use"));
            }
            redeliver(runner);
            if (multipleLines) {
                var other = runner.read("other-line");
                complete(runner, "other-line", 5, 6);
                done(complete(runner, "other-line", 1, 6), other.runtime(), 16);
            }
            var a = runner.read("A");
            var b = runner.read("B");
            // Load in the opposite order, with a different default and a newly deployed module.
            runner.setDefaultRuntime(newLib);
            var c = runner.start("C", modules.resolve("quote-v2.rbc"), 6);
            command(c, "quote", 4);
            check(c.runtime().equals(b.runtime()));
            var store = new WorkflowStore(root);
            check(!store.read("B").identity().codeVersion().equals(store.read("C").identity().codeVersion()));
            var next = complete(runner, "B", 10, 7);
            command(next, "tax", 30);
            check(next.runtime().equals(b.runtime()));
            done(complete(runner, "A", 2, 8), a.runtime(), 14);
            command(complete(runner, "C", 4, 10), "tax", 16);
            done(complete(runner, "C", 2, 11), b.runtime(), 18);
            System.out.println("New default and reversed runtime load order passed.");
        }
    }

    private static void restore(Path root) throws Throwable {
        try (var runner = new WorkflowRunner(root)) {
            var b = runner.read("B");
            done(complete(runner, "B", 3, 12), b.runtime(), 33);
            var a = runner.read("A");
            done(a, a.runtime(), 14);
            var linked = runner.read("linked");
            check(linked.runtime().equals(a.startedWith()));
            var store = new WorkflowStore(root);
            var identity = store.read("linked").identity();
            command(linked, "load", 42);
            var resumed = complete(runner, "linked", 42, 13);
            check(identity.equals(store.read("linked").identity()));
            check(resumed.startedWith().equals(linked.runtime()));
            done(resumed, a.runtime(), 42);
            System.out.printf("Archive-only recovery across JVMs, no default: %s -> %s%n",
                    linked.runtime().version(), resumed.runtime().version());
        }
    }

    public static void main(String[] args) throws Throwable {
        System.out.printf("PID %d, phase %s%n", ProcessHandle.current().pid(), args[0]);
        check(RuntimeVersion.parse("0.1.10").newerPatchThan(RuntimeVersion.parse("0.1.9")));
        check(!RuntimeVersion.parse("0.2.10").newerPatchThan(RuntimeVersion.parse("0.1.9")));
        check(!RuntimeVersion.parse("1.1.10").newerPatchThan(RuntimeVersion.parse("0.1.9")));
        var root = Path.of(args[1]);
        var library = System.mapLibraryName("relang");
        switch (args[0]) {
            case "start" -> start(root, Path.of(args[2]), Path.of(args[3]).resolve(library),
                    Path.of(args[4]).resolve(library), args[5], args[6],
                    args[7].isEmpty() ? null : Path.of(args[7]).resolve(library));
            case "unavailable" -> unavailable(root);
            case "restart" -> restart(root, Path.of(args[2]), Path.of(args[3]).resolve(library), !args[4].isEmpty());
            case "restore" -> restore(root);
            default -> throw new IllegalArgumentException(args[0]);
        }
    }
}
