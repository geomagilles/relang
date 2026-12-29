import com.relang.bytecode.StepProgram;
import com.relang.module.ModuleBundle;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Dispatch;
import com.relang.proto.StepProtos.StepResponse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/** Exercise the actual outbox boundary with a counter independent of committed state. */
final class CheckIdentity {
    private static final String ID = "orders";
    private static final String CODE = "IncompatibleCode";
    private static final String FORMAT = "UnsupportedSnapshotFormat";

    private final Path root;
    private final WorkflowStore store;
    private final Path record;
    private final WorkflowStore.Saved saved;
    private int calls;

    CheckIdentity(Path root, String library) throws Throwable {
        this.root = root;
        store = new WorkflowStore(root);
        var prices = Files.writeString(root.resolve("prices.relang"), """
                fn load(): Int { return await dispatch("echo", 42) }
                """);
        var orders = Files.writeString(root.resolve("orders.relang"), """
                import load from prices
                fn main(): Int = load()
                """);
        var pending = ReferenceRunner.run(0, root.toString(), ID, "start", orders.toString(), library,
                root.toString(), "orders.main", "[]");
        if (!pending.getState().hasCheckpoint() || pending.getCommandsCount() != 1) throw new AssertionError(pending);
        saved = store.read(ID);
        try (var files = Files.list(root.resolve("executions"))) {
            record = files.filter(path -> path.toString().endsWith(".run")).findFirst().orElseThrow();
        }
        Files.writeString(prices, Files.readString(prices).replace("42", "43"));
        var changed = StepProgram.compileModule(ModuleBundle.load(root, orders, Map.of()), "orders.main");
        Files.write(root.resolve("changed.rbc"), changed);
        Files.delete(orders);
        Files.delete(prices);
    }

    private Optional<Completion> echo(Dispatch command) {
        calls++;
        return Optional.of(Completion.newBuilder().setOperationId(command.getOperationId())
                .setValue(command.getArgument()).build());
    }

    private void refuse(WorkflowRunner host, String diagnostic, String scenario) throws Throwable {
        var before = Files.readAllBytes(record);
        try {
            ReferenceRunner.next(host, ID, null, 2, this::echo);
            throw new AssertionError("Accepted " + scenario);
        } catch (IOException expected) {
            if (!expected.getMessage().contains(diagnostic)) throw new AssertionError(scenario, expected);
        }
        if (calls != 0 || !Arrays.equals(before, Files.readAllBytes(record))) {
            throw new AssertionError("Handler ran or evidence changed for " + scenario);
        }
    }

    private void invalidRecord(WorkflowRunner host, WorkflowRunner.Identity identity, byte[] response,
                               String diagnostic, String scenario) throws Throwable {
        store.writeFixture(ID, new WorkflowStore.Saved(saved.startedWith(), saved.runtime(), saved.moduleId(), identity,
                saved.journal().toBuilder().setResponse(com.google.protobuf.ByteString.copyFrom(response)).build()));
        refuse(host, diagnostic, scenario);
    }

    private void corruptRecords(WorkflowRunner host) throws Throwable {
        var original = Files.readAllBytes(record);
        var pin = saved.identity();
        try {
            // Damage the runner envelope independently of the checkpoint format.
            var bad = original.clone();
            bad[2] ^= 1;
            Files.write(record, bad);
            refuse(host, FORMAT, "unknown runner envelope");

            var damaged = original.clone();
            damaged[damaged.length - 1] ^= 1;
            Files.write(record, damaged);
            refuse(host, CODE, "altered committed response");
            Files.write(record, original);

            for (var format : new int[]{0, pin.snapshotFormat() - 1, pin.snapshotFormat() + 1}) {
                invalidRecord(host, new WorkflowRunner.Identity(format, pin.semantics(), pin.bindings(), pin.codeVersion()),
                        saved.response(), FORMAT, "snapshot format " + format);
            }
            invalidRecord(host, new WorkflowRunner.Identity(pin.snapshotFormat(), "0".repeat(64), pin.bindings(),
                    pin.codeVersion()), saved.response(), CODE, "different language semantics");
            invalidRecord(host, new WorkflowRunner.Identity(pin.snapshotFormat(), pin.semantics(), pin.bindings(),
                    "0".repeat(64)), saved.response(), CODE, "different code version");

            invalidRecord(host, pin, new byte[]{(byte) 0x80}, CODE, "truncated step response");
            var response = StepResponse.parseFrom(saved.response());
            var invalid = response.toBuilder();
            invalid.getStateBuilder().getCheckpointBuilder().clearFrames();
            invalidRecord(host, pin, invalid.build().toByteArray(), CODE, "absent continuation stack");
            var terminal = response.toBuilder();
            terminal.getStateBuilder().setResult(LocalValue.newBuilder().setAwaitableRef("missing"));
            invalidRecord(host, pin, terminal.build().toByteArray(), CODE, "terminal handle reference");
        } finally {
            Files.write(record, original);
        }
    }

    // Move the library first. A loaded image may still be mapped into this process.
    private void unavailable(WorkflowRunner host, Path archive, byte[] replacement) throws Throwable {
        var backup = Files.move(archive, root.resolve("backup"));
        try {
            refuse(host, CODE, "missing " + archive.getFileName());
            Files.write(archive, replacement);
            refuse(host, CODE, "changed " + archive.getFileName());
        } finally {
            Files.move(backup, archive, REPLACE_EXISTING);
        }
    }

    private void diagnostics(WorkflowRunner host) throws Throwable {
        try {
            ReferenceRunner.next(host, "typo", null, 2, this::echo);
            throw new AssertionError("Accepted unknown target");
        } catch (IOException expected) {
            if (!"Unknown execution: typo".equals(expected.getMessage())) throw expected;
        }
        var internal = new Runner.Rejection(-7, "Internal runtime error");
        try {
            throw WorkflowRunner.admissionFailure(internal);
        } catch (Runner.Rejection expected) {
            if (expected != internal) throw expected;
        }
    }

    private void otherBuild(WorkflowRunner host, Path library, Path module) throws Throwable {
        String semantics;
        RuntimeVersion version;
        try (var other = new Runner(library)) {
            semantics = other.semantics();
            version = RuntimeVersion.parse(other.version());
        }
        var pin = saved.runtime();
        if (semantics.equals(saved.identity().semantics()) || !version.newerPatchThan(pin.version())) {
            throw new AssertionError("Expected a patch with different semantics");
        }
        var alternate = new WorkflowStore(root, semantics);
        var foreign = new WorkflowRunner.RuntimeId(pin.abi(), version, store.installLibrary(library));
        try {
            host.installRuntime(library);
            throw new AssertionError("Installed incompatible library");
        } catch (IOException expected) {
            if (!expected.getMessage().contains(CODE)) throw expected;
        }
        if (!store.select(pin).equals(pin) || !alternate.select(pin).equals(pin)) {
            throw new AssertionError("Failed installation changed the catalog");
        }
        // A second host registered its own build while this execution was suspended.
        alternate.register(foreign);
        if (!alternate.select(pin).equals(foreign) || !store.select(pin).equals(pin)) {
            throw new AssertionError("Patch selection crossed language identities");
        }
        try {
            store.writeFixture(ID, new WorkflowStore.Saved(foreign, foreign, saved.moduleId(), saved.identity(), saved.journal()));
            refuse(host, CODE, "pinned library with incompatible semantics");
        } finally {
            store.writeFixture(ID, saved);
        }
        host.setDefaultRuntime(store.verifiedLibrary(pin.sha256()));
        if (!host.start("same-build", module, 2).runtime().equals(pin)) {
            throw new AssertionError("New start selected the foreign patch");
        }
    }

    void verify(String incompatibleLibrary) throws Throwable {
        var original = Files.readAllBytes(record);
        var module = root.resolve("modules").resolve(saved.moduleId() + ".rbc");
        try (var changed = new WorkflowRunner(root, "echo(Int): Float")) {
            refuse(changed, CODE, "changed action signature");
            try {
                changed.acknowledge(ID, StepResponse.parseFrom(saved.response()).getCommandsList());
                throw new AssertionError("Mismatched host acknowledged a command");
            } catch (IOException expected) {
                if (!expected.getMessage().contains(CODE) || !Arrays.equals(original, Files.readAllBytes(record))) {
                    throw new AssertionError("Rejected acknowledgement lost evidence", expected);
                }
            }
            changed.setDefaultRuntime(store.verifiedLibrary(saved.runtime().sha256()));
            changed.start("signature", module, 1);
            var alternate = store.read("signature");
            if (!alternate.moduleId().equals(saved.moduleId()) ||
                    alternate.identity().codeVersion().equals(saved.identity().codeVersion())) {
                throw new AssertionError("Action signatures must participate in codeVersion");
            }
        }
        try (var host = new WorkflowRunner(root)) {
            // No handler accepts this command yet. A successful preflight primes both caches.
            var ready = ReferenceRunner.next(host, ID, null, 1, ignored -> Optional.empty());
            if (!ready.equals(StepResponse.parseFrom(saved.response()))) throw new AssertionError(ready);
            diagnostics(host);
            otherBuild(host, Path.of(incompatibleLibrary), module);
            corruptRecords(host);
            unavailable(host, module, Files.readAllBytes(root.resolve("changed.rbc")));
            unavailable(host, store.verifiedLibrary(saved.runtime().sha256()), new byte[]{1, 2, 3});
            if (!Arrays.equals(original, Files.readAllBytes(record))) throw new AssertionError("Snapshot changed");
        }
        try (var restored = new WorkflowRunner(root)) {
            var result = ReferenceRunner.next(restored, ID, null, 3, this::echo);
            if (calls != 1 || result.getState().getResult().getLongValue() != 42 || result.getCommandsCount() != 0) {
                throw new AssertionError(result);
            }
            var terminal = Files.readAllBytes(record);
            if (!ReferenceRunner.next(restored, ID, null, 4, this::echo).equals(result) || calls != 1
                    || !Arrays.equals(terminal, Files.readAllBytes(record))) throw new AssertionError("Reopened terminal run");
        }
        System.out.println("Imported call recovered once after preflight refusals with zero premature sends.");
    }
}
