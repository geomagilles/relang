import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepResponse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;

public final class Recovery {
    private static final String ID = "order";

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static Completion reply(StepResponse response, int index) {
        return Completion.newBuilder().setOperationId(response.getCommands(index).getOperationId())
                .setValue(LocalValue.newBuilder().setLongValue(index + 1)).build();
    }

    private static Path library(Path release) {
        return release.resolve(System.mapLibraryName("relang"));
    }

    private enum Refusal { FORMAT, MISSING_ARTIFACT, HISTORY }

    private static void reject(Path store, Refusal expected) throws Throwable {
        try (var files = Files.list(store.resolve("executions"));
             var runner = new WorkflowRunner(store)) {
            var record = files.filter(p -> p.toString().endsWith(".run")).findFirst().orElseThrow();
            var before = Files.readAllBytes(record);
            var event = reply(runner.read(ID).response(), 1);
            try {
                runner.complete(ID, event, 2);
                throw new AssertionError("Unexpected resume");
            } catch (Runner.Rejection e) {
                check(expected == Refusal.FORMAT && e.code == -1 && e.getMessage().contains("Incompatible module format"));
            } catch (NoSuchFileException e) {
                check(expected == Refusal.MISSING_ARTIFACT);
            } catch (IOException e) {
                check(e.getMessage().startsWith("IncompatibleCode:"));
                switch (expected) {
                    case MISSING_ARTIFACT -> check(e.getCause() instanceof NoSuchFileException);
                    case HISTORY -> check(e.getMessage().contains("Incompatible runtime history"));
                    case FORMAT -> check(e.getMessage().contains("Incompatible module format"));
                }
            }
            check(Arrays.equals(before, Files.readAllBytes(record)));
        }
    }

    private static void faults(Path root, WorkflowRunner.RuntimeId patch) throws Throwable {
        var store = new WorkflowStore(root);
        var saved = store.read(ID);
        for (var artifact : new Path[]{store.verifiedLibrary(patch.sha256()),
                root.resolve("modules/" + saved.moduleId() + ".rbc")}) {
            var backup = Files.move(artifact, root.resolve("backup"));
            try {
                reject(root, Refusal.MISSING_ARTIFACT);
            } finally {
                Files.move(backup, artifact);
            }
        }
        try {
            for (var bad : new WorkflowRunner.RuntimeId[]{
                    new WorkflowRunner.RuntimeId(99, patch.version(), patch.sha256()),
                    new WorkflowRunner.RuntimeId(1, RuntimeVersion.parse("0.2.0"), patch.sha256())}) {
                store.save(ID, new WorkflowStore.Saved(saved.startedWith(), bad, saved.moduleId(), saved.identity(), saved.response()));
                reject(root, Refusal.HISTORY);
            }
        } finally {
            store.save(ID, saved);
        }
    }

    private static void finish(Path root, WorkflowRunner.RuntimeId expected, boolean legacy, Path future) throws Throwable {
        try (var runner = new WorkflowRunner(root)) {
            if (future != null) runner.setDefaultRuntime(library(future));
            var current = runner.read(ID);
            var origin = current.startedWith();
            var module = current.response().getState().getModuleId();
            var ids = new HashSet<String>();
            for (int i = 0; i < 3; i++) {
                var response = current.response();
                check(response.getCommandsCount() == 2);
                for (int j = 0; j < 2; j++) {
                    var command = response.getCommands(j);
                    check(ids.add(command.getOperationId()));
                    check(command.getAction().equals(j == 0 ? "first" : "second"));
                    check(command.getArgument().getLongValue() == i);
                }
                if (!legacy) runner.acknowledge(ID, response.getCommandsList());
                for (int j = 1; j >= 0; j--) {
                    int event = 2 * i + 2 - j;
                    current = runner.complete(ID, reply(response, j), event + 1);
                    check(current.startedWith().equals(origin) && current.runtime().equals(expected));
                    check(current.response().getState().getModuleId().equals(module));
                    if (j == 1) check(current.response().getCommandsCount() == 0);
                    Files.write(root.resolve(event + ".pb"), current.response().toByteArray());
                }
            }
            check(current.response().getState().getResult().getLongValue() == 9);
            check(current.response().getCommandsCount() == 0);
        }
    }

    public static void main(String[] args) throws Throwable {
        var root = Path.of(args[1]);
        var releases = Path.of(args[2]);
        var old = releases.resolve(args[3]);
        var legacy = args[3].equals("legacy");
        if (args[0].equals("start")) {
            if (legacy) {
                try (var binary = new Runner(library(old))) {
                    var newer = Files.readAllBytes(releases.resolve("old/recovery.rbc"));
                    try {
                        binary.load(newer);
                        throw new AssertionError("Format 2 loader accepted format 3");
                    } catch (IllegalArgumentException expected) {
                        check(expected.getMessage().contains("Module rejected"));
                    }
                }
            }
            try (var runner = new WorkflowRunner(root)) {
                runner.setDefaultRuntime(library(old));
                var first = runner.start(ID, old.resolve("recovery.rbc"), 1);
                check(first.startedWith().equals(first.runtime()));
                check(first.runtime().version().toString().equals("0.1.0"));
                check(first.response().getCommandsCount() == 2);
                Files.write(root.resolve("0.pb"), first.response().toByteArray());
                Runtime.getRuntime().halt(0);
            }
        }
        var store = new WorkflowStore(root);
        var saved = store.read(ID);
        check(Arrays.equals(saved.response(), Files.readAllBytes(root.resolve("0.pb"))));
        check(Arrays.equals(store.verifiedModule(saved.moduleId()), Files.readAllBytes(old.resolve("recovery.rbc"))));
        if (args[0].equals("control")) {
            finish(root, saved.startedWith(), legacy, null);
            return;
        }
        WorkflowRunner.RuntimeId patch;
        try (var runner = new WorkflowRunner(root)) {
            patch = runner.installRuntime(library(releases.resolve("patch")));
            check(patch.version().toString().equals("0.1.1"));
            if (!legacy) {
                check(runner.installRuntime(library(old)).equals(saved.startedWith()));
                // Simulate a distinct build of the same patch at the catalog boundary.
                var rebuild = new WorkflowRunner.RuntimeId(patch.abi(), patch.version(), "0".repeat(64));
                store.register(rebuild);
                check(store.select(saved.runtime()).equals(patch));
                check(store.select(rebuild).equals(rebuild));
            }
        }
        if (legacy) {
            reject(root, Refusal.FORMAT);
            return;
        }
        faults(root, patch);
        finish(root, patch, false, releases.resolve("future"));
    }
}
