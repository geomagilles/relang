import com.relang.bytecode.StepProgram;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/** Each phase runs in a separate JVM. Only the store survives the last restart. */
public class CheckVersions {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static Completion reply(WorkflowRunner.Execution execution, long value) {
        var commands = execution.response().getCommandsList();
        check(commands.size() == 1);
        return Completion.newBuilder().setOperationId(commands.getFirst().getOperationId())
                .setValue(LocalValue.newBuilder().setLongValue(value)).build();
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
            var manual = root.resolve("manual.rbc");
            Files.write(manual, StepProgram.compile("checkpoint; 42;"));
            runner.start("manual", manual, 1);
            Files.delete(manual);

            // Same bytecode on both runtimes. A module digest alone cannot distinguish them.
            runner.setDefaultRuntime(newLib);
            var second = runner.start("B", deployment, 2);
            if (futureLib != null) {
                runner.setDefaultRuntime(futureLib);
                var future = runner.start("other-line", deployment, 2);
                check(!future.runtime().version().sameLine(first.runtime().version()));
                // Reinstalling an older patch must not lower the latest installed version.
                runner.installRuntime(oldLib);
            }
            Files.delete(deployment);
            check(first.response().getState().getModuleId().equals(second.response().getState().getModuleId()));
            check(first.runtime().abi() == 1 && second.runtime().abi() == 1);
            check(first.runtime().version().toString().equals(oldVersion));
            check(second.runtime().version().toString().equals(newVersion));
            check(!first.runtime().sha256().equals(second.runtime().sha256()));
            var next = runner.complete("A", reply(first, 4), 3);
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

    private static void reject(WorkflowRunner runner, Class<? extends IOException> error) throws Throwable {
        var before = runner.read("A");
        try {
            runner.complete("A", reply(before, 2), 5);
            throw new AssertionError("Resumed without the pinned artifacts");
        } catch (IOException expected) {
            check(error.isInstance(expected));
            check(before.equals(runner.read("A")));
        }
    }

    private static void unavailable(Path root) throws Throwable {
        var store = new WorkflowStore(root);
        var saved = store.read("A");
        var pin = saved.runtime();
        try (var runner = new WorkflowRunner(root)) {
            var library = store.verifiedLibrary(pin.sha256());
            var backup = Files.move(library, root.resolve("backup"));
            try {
                reject(runner, NoSuchFileException.class);
                Files.writeString(library, "replaced");
                reject(runner, IOException.class);
            } finally {
                Files.move(backup, library, REPLACE_EXISTING);
            }
            try {
                for (var wrong : new WorkflowRunner.RuntimeId[]{
                        new WorkflowRunner.RuntimeId(99, pin.version(), pin.sha256()),
                        new WorkflowRunner.RuntimeId(pin.abi(), RuntimeVersion.parse("0.999.999"), pin.sha256())}) {
                    store.save("A", new WorkflowStore.Saved(saved.startedWith(), wrong, saved.moduleId(), saved.response()));
                    reject(runner, IOException.class);
                }
            } finally {
                store.save("A", saved);
            }
            var module = root.resolve("modules").resolve(saved.moduleId() + ".rbc");
            var bytes = Files.readAllBytes(module);
            try {
                Files.writeString(module, "replaced");
                reject(runner, IOException.class);
            } finally {
                Files.write(module, bytes);
            }
            System.out.println("Missing or altered artifacts and incompatible pins rejected without advancing A.");
        }
    }

    private static void restart(Path root, Path modules, Path newLib, boolean multipleLines) throws Throwable {
        try (var runner = new WorkflowRunner(root)) {
            try (var ignored = new WorkflowRunner(root)) {
                throw new AssertionError("Allowed a competing writer");
            } catch (IOException expected) {
                check(expected.getMessage().contains("already in use"));
            }
            if (multipleLines) {
                var other = runner.read("other-line");
                var first = runner.complete("other-line", reply(other, 5), 6);
                done(runner.complete("other-line", reply(first, 1), 6), other.runtime(), 16);
            }
            var a = runner.read("A");
            var b = runner.read("B");
            // Load in the opposite order, with a different default and a newly deployed module.
            runner.setDefaultRuntime(newLib);
            var c = runner.start("C", modules.resolve("quote-v2.rbc"), 6);
            check(c.runtime().equals(b.runtime()));
            var next = runner.complete("B", reply(b, 10), 7);
            check(next.runtime().equals(b.runtime()));
            done(runner.complete("A", reply(a, 2), 8), a.runtime(), 14);
            var more = runner.complete("C", reply(c, 4), 10);
            done(runner.complete("C", reply(more, 2), 11), b.runtime(), 18);
            System.out.println("New default and reversed runtime load order passed.");
        }
    }

    private static void restore(Path root) throws Throwable {
        try (var runner = new WorkflowRunner(root)) {
            var b = runner.read("B");
            done(runner.complete("B", reply(b, 3), 12), b.runtime(), 33);
            var a = runner.read("A");
            done(a, a.runtime(), 14);
            var manual = runner.read("manual");
            check(manual.runtime().equals(a.startedWith()));
            var resumed = runner.resume("manual", 13);
            check(resumed.startedWith().equals(manual.runtime()));
            done(resumed, a.runtime(), 42);
            System.out.printf("Archive-only recovery across JVMs, no default: %s -> %s%n",
                    manual.runtime().version(), resumed.runtime().version());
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
