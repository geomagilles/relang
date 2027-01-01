package com.relang;

import com.google.gson.JsonParser;
import com.relang.conformance.CliEvents;
import com.relang.conformance.ApprovalScenario;
import com.relang.conformance.RandomScenario;
import com.relang.conformance.SpawnScenario;
import com.relang.conformance.EventScenario;
import com.relang.conformance.HttpScenario;
import com.relang.conformance.PaymentScenario;
import com.relang.conformance.TimerScenario;
import com.relang.execution.ExecutionProtocol.Envelope;
import com.relang.execution.ExecutionProtocol.Start;
import com.relang.execution.ExecutionProtocol.TimerFired;
import com.relang.nodes.CheckpointStore;
import com.relang.nodes.DurableWorker;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.ResumableState;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for the native ReLang interpreter.
 * These tests execute the native binary and verify its behavior.
 */
public class NativeInterpreterTest {

    private static final int EX_OK = 0;
    private static final int EX_ERROR = 1;
    private static final int EX_TEMPFAIL = 75;  // Execution suspended

    private static Path nativeBinary;
    private static Path samplesDir;

    @BeforeAll
    static void setUp() {
        var binaryPath = System.getProperty("relang.native.binary");
        assertNotNull(binaryPath, "relang.native.binary system property must be set");

        nativeBinary = Path.of(binaryPath);
        assertTrue(Files.exists(nativeBinary), "Native binary not found at: " + nativeBinary);
        assertTrue(Files.isExecutable(nativeBinary), "Native binary is not executable: " + nativeBinary);

        samplesDir = Path.of("src/test/resources/samples");
        assertTrue(Files.isDirectory(samplesDir), "Samples directory not found: " + samplesDir);
    }

    @Test
    void preservesTimerObservationsAcrossProcesses(@TempDir Path work) throws Exception {
        var launcher = List.of(nativeBinary.toString(), TimerScenario.source(work).toString());
        TimerScenario.check(launcher, work);
        TimerScenario.checkStep(launcher, work);
    }

    @Test
    void randomRestarts(@TempDir Path work) throws Exception {
        RandomScenario.check(List.of(nativeBinary.toString(), RandomScenario.source(work),
                "--entry", RandomScenario.ENTRY), work);
    }

    @Test
    void spawnRestarts(@TempDir Path work) throws Exception {
        SpawnScenario.check(List.of(nativeBinary.toString(), SpawnScenario.source(work),
                "--entry", SpawnScenario.ENTRY), work);
    }

    @Test
    void approvalRestarts(@TempDir Path work) throws Exception {
        ApprovalScenario.check(List.of(nativeBinary.toString(), ApprovalScenario.SOURCE,
                "--entry", ApprovalScenario.ENTRY), work);
    }

    @Test
    void linkedHttpRestarts(@TempDir Path work) throws Exception {
        HttpScenario.check(List.of(nativeBinary.toString(), HttpScenario.SOURCE,
                "--entry", HttpScenario.ENTRY), work);
    }

    @Test
    void linkedPaymentRestarts(@TempDir Path work) throws Exception {
        PaymentScenario.check(List.of(nativeBinary.toString(), PaymentScenario.SOURCE,
                "--entry", PaymentScenario.ENTRY), work);
    }

    @Test
    void replaysEventsAcrossInterpreterRestarts(@TempDir Path work) throws Exception {
        for (var scenario : EventScenario.discover(Path.of("../conformance/events"))) {
            scenario.checkProcess(List.of(nativeBinary.toString(), scenario.directory().resolve("program.re").toString()), work);
        }
    }

    @Test
    void tracesTheSameAdmittedEventsAsTheJvm(@TempDir Path temp) throws Exception {
        var program = samplesDir.resolve("checkpoint.re");
        var source = Source.create("relang", Files.readString(program));
        var original = Files.createDirectory(temp.resolve("jvm"));
        var store = new CheckpointStore(original.resolve("state.pb"), "protobuf");
        var trace = new ArrayList<String>();
        var worker = new DurableWorker(store, source).withTrace(trace::add);
        CheckpointStore.Loaded previous = null;
        for (var event : List.of("Start", "TimerFired")) {
            // Interrupt after admission so both processes replay identical IDs and event times.
            var start = previous == null;
            long time = start ? 1000 : 2000;
            var execution = CliEvents.EXECUTION;
            var operation = start ? null : previous.state().getAwaitedHandleId();
            var input = start
                    ? new Envelope(execution, "start", time, new Start(execution, List.of(), List.of(), false))
                    : new Envelope(execution, "fire", time, new TimerFired(operation, time));
            class InterruptedCommit extends RuntimeException {}
            var interrupted = new DurableWorker(store, source, ResumableState.DEFAULT_BINDINGS, () -> time, boundary -> {
                if (boundary == DurableWorker.Boundary.BEFORE_CREATION
                        || boundary == DurableWorker.Boundary.BEFORE_TERMINAL) throw new InterruptedCommit();
            });
            var current = previous;
            assertThrows(InterruptedCommit.class, () -> interrupted.runExplicit(current, input, Context.newBuilder("relang")));
            var copy = temp.resolve(event);
            try (var files = Files.walk(original)) {
                for (var path : files.toList()) Files.copy(path, copy.resolve(original.relativize(path)));
            }
            trace.clear();
            previous = worker.runExplicit(previous, input, Context.newBuilder("relang"));
            assertEquals(1, trace.size());
            var state = copy.resolve("state.pb").toString();
            var journal = Path.of(state + ".inbox");
            var admitted = Files.readAllBytes(journal);
            var missing = start
                    ? runRelang(program, "--state-format", "protobuf", "--state-out", state)
                    : runRelang(program, "--state-format", "protobuf", "--state-in", state, "--state-out", state);
            assertEquals(EX_ERROR, missing.exitCode(), missing.stderr());
            assertArrayEquals(admitted, Files.readAllBytes(journal));
            var result = start
                    ? runRelang(program, "--trace", "--state-format", "protobuf", "--state-out", state,
                            "--input", CliEvents.START)
                    : runRelang(program, "--trace", "--state-format", "protobuf", "--state-in", state,
                            "--state-out", state, "--event", CliEvents.fire(operation, time, "fire"));
            assertEquals(start ? EX_TEMPFAIL : EX_OK, result.exitCode(), result.stderr());
            assertEquals(start ? "State saved to: " + state : "Result: 20", result.stdout().strip());
            var observed = JsonParser.parseString(result.stderr()).getAsJsonObject();
            assertEquals(JsonParser.parseString(trace.getFirst()), observed);
            assertEquals(event, observed.get("event").getAsString());
            assertEquals(time, observed.get("timestamp").getAsLong());
            assertEquals(start ? "Suspended" : "Completed", observed.get("state").getAsString());
        }
    }

    @Test
    void inspectsDueTimerWithoutFiringIt(@TempDir Path temp) throws Exception {
        var program = samplesDir.resolve("checkpoint.re");
        for (var format : List.of("json", "protobuf")) {
            var state = temp.resolve("state." + format);
            var start = Files.writeString(temp.resolve("start-" + format + ".json"), CliEvents.START);
            var paused = runRelang(program, "--trace", "--state-format", format, "--state-out", state.toString(),
                    "--input", start.toString());
            assertEquals(EX_TEMPFAIL, paused.exitCode(), paused.stderr());
            var trace = JsonParser.parseString(paused.stderr()).getAsJsonObject();
            var operation = trace.getAsJsonArray("commands").get(0).getAsJsonObject().get("operationId");
            var before = Files.readAllBytes(state);
            var inbox = Path.of(state + ".inbox");
            var journal = Files.readAllBytes(inbox);
            var missing = runRelang(program, "--state-format", format, "--state-in", state.toString());
            assertEquals(EX_ERROR, missing.exitCode(), missing.stderr());
            assertTrue(missing.stdout().isEmpty());
            var read = runRelang("--inspect-state", state.toString(), "--state-format", format);
            assertEquals(EX_OK, read.exitCode(), read.stderr());
            var summary = JsonParser.parseString(read.stdout()).getAsJsonObject();
            assertEquals("Suspended", summary.get("state").getAsString());
            assertEquals(trace.get("executionId"), summary.get("executionId"));
            assertEquals(trace.get("revision"), summary.get("revision"));
            assertEquals(operation, summary.getAsJsonArray("waitIds").get(0));
            assertEquals(operation, summary.getAsJsonArray("outstanding").get(0).getAsJsonObject().get("operationId"));
            assertArrayEquals(before, Files.readAllBytes(state));
            assertArrayEquals(journal, Files.readAllBytes(inbox));
            var input = new CliEvents().nextFiring(paused.stderr());
            var event = Files.writeString(temp.resolve("event-" + format + ".json"), input);
            var resumed = runRelang(program, "--state-format", format, "--state-in", state.toString(),
                    "--state-out", state.toString(), "--event", event.toString());
            assertEquals(EX_OK, resumed.exitCode(), resumed.stderr());
            assertEquals("Result: 20", resumed.stdout().strip());
            var retry = runRelang(program, "--state-format", format, "--state-in", state.toString(),
                    "--state-out", state.toString(), "--event", input);
            assertEquals(EX_OK, retry.exitCode(), retry.stderr());
            var done = runRelang("--inspect-state", state.toString(), "--state-format", format);
            assertEquals(EX_OK, done.exitCode(), done.stderr());
            var terminal = JsonParser.parseString(done.stdout()).getAsJsonObject();
            assertEquals("Completed", terminal.get("state").getAsString());
            assertEquals(2, terminal.get("revision").getAsLong());
            assertTrue(terminal.getAsJsonArray("outstanding").isEmpty());
            assertEquals(operation, terminal.getAsJsonArray("history").get(0).getAsJsonObject().get("operationId"));
        }
    }

    @Test
    void testSimpleProgram() throws Exception {
        var result = runRelang(samplesDir.resolve("hello.re"));

        assertEquals(EX_OK, result.exitCode());
        assertTrue(result.stdout().contains("Result: 30"), "Expected result 30, got: " + result.stdout());
    }

    @Test
    void reopensManagedJournalWithNestedCommandValues(@TempDir Path temp) throws Exception {
        var program = temp.resolve("nested.re");
        Files.writeString(program, "await request(\"echo\", ([1, 2] & 3), 1, 3600s);");
        var state = temp.resolve("nested.pb");
        var first = runRelang(program, "--input", CliEvents.START, "--state-format", "protobuf", "--state-out", state.toString());
        assertEquals(EX_TEMPFAIL, first.exitCode(), first.stderr());
        var store = new CheckpointStore(state, "protobuf");
        var original = store.read().revision();
        var commands = store.commands();
        assertEquals(1, commands.size());
        var again = runRelang(program, "--state-format", "protobuf", "--state-in", state.toString(),
                "--state-out", state.toString(), "--event", CliEvents.RESUME);
        assertEquals(EX_TEMPFAIL, again.exitCode(), again.stderr());
        assertEquals(original, store.read().revision());
        assertEquals(commands, store.commands());
    }

    @Test
    void testFibonacci() throws Exception {
        var result = runRelang(samplesDir.resolve("fibonacci.re"));

        assertEquals(EX_OK, result.exitCode());
        assertTrue(result.stdout().contains("Result: 55"), "Expected fibonacci(10) = 55, got: " + result.stdout());
    }

    @Test
    void testFileNotFound() throws Exception {
        var result = runRelang(Path.of("nonexistent.re"));

        assertEquals(EX_ERROR, result.exitCode());
        assertTrue(result.stderr().contains("File not found"), "Expected file not found error, got: " + result.stderr());
    }

    @Test
    void testSyntaxError() throws Exception {
        var result = runRelang(samplesDir.resolve("syntax_error.re"));

        assertEquals(EX_ERROR, result.exitCode());
        assertFalse(result.stderr().isEmpty(), "Expected error output for syntax error");
    }

    @Test
    void reportsTheFaultingExpressionAfterRestart(@TempDir Path tempDir) throws Exception {
        var input = Files.writeString(tempDir.resolve("fault.re"), "await timer(0ms);\r\nlet tag = \"😀\"; (1 % 0);");
        var state = tempDir.resolve("fault.json");
        var paused = runRelang(input, "--trace", "--input", CliEvents.START, "--state-out", state.toString());
        assertEquals(EX_TEMPFAIL, paused.exitCode(), paused.stderr());
        var failed = runRelang(input, "--state-in", state.toString(), "--state-out", state.toString(),
                "--event", new CliEvents().nextFiring(paused.stderr()));
        assertEquals(EX_ERROR, failed.exitCode(), failed.stderr());
        assertTrue(failed.stderr().contains("error[RL3001]"), failed.stderr());
        assertTrue(failed.stderr().contains("Panicked p1.") && failed.stderr().contains("INTEGER_ZERO_DIVISOR"),
                failed.stderr());
        assertTrue(failed.stderr().contains("fault.re:2:20\n"), failed.stderr());
        assertTrue(failed.stderr().contains("  | " + " ".repeat(19) + "^\n"), failed.stderr());
    }

    @Test
    void testCheckpointSuspendsExecution(@TempDir Path tempDir) throws Exception {
        var stateFile = tempDir.resolve("state.json");

        var result = runRelang(samplesDir.resolve("checkpoint.re"),
                "--input", CliEvents.START, "--state-out", stateFile.toString());

        assertEquals(EX_TEMPFAIL, result.exitCode(), "Expected EX_TEMPFAIL (75) for checkpoint suspension");
        assertTrue(Files.exists(stateFile), "State file should be created");
        assertTrue(result.stdout().contains("State saved to:"), "Should confirm state was saved");

        var stateContent = Files.readString(stateFile);
        assertTrue(stateContent.contains("sourceHash"), "State should contain sourceHash");
        assertTrue(stateContent.contains("frames"), "State should contain frames");
    }

    @Test
    void testCheckpointResume(@TempDir Path tempDir) throws Exception {
        var stateFile = tempDir.resolve("state.json");

        // First run waits for the timer
        var suspendResult = runRelang(samplesDir.resolve("checkpoint.re"),
                "--input", CliEvents.START, "--trace", "--state-out", stateFile.toString());

        assertEquals(EX_TEMPFAIL, suspendResult.exitCode());
        assertTrue(Files.exists(stateFile));

        // Second run: resume from checkpoint
        var resumeResult = runRelang(samplesDir.resolve("checkpoint.re"),
                "--state-in", stateFile.toString(), "--state-out", stateFile.toString(),
                "--event", new CliEvents().nextFiring(suspendResult.stderr()));

        assertEquals(EX_OK, resumeResult.exitCode(), "Resume should complete successfully");
        // process(5): result = 5*2 = 10, then a timer fires, then result = 10+10 = 20
        assertTrue(resumeResult.stdout().contains("Result: 20"),
                "Expected result 20 after resume, got: " + resumeResult.stdout());
    }

    @Test
    void testCheckpointProtobufFormat(@TempDir Path tempDir) throws Exception {
        var stateFile = tempDir.resolve("state.pb");

        // Suspend with protobuf format
        var suspendResult = runRelang(samplesDir.resolve("checkpoint.re"),
                "--input", CliEvents.START, "--trace",
                "--state-out", stateFile.toString(),
                "--state-format", "protobuf");

        assertEquals(EX_TEMPFAIL, suspendResult.exitCode());
        assertTrue(Files.exists(stateFile));

        var state = ResumableStateProto.parseFrom(Files.readAllBytes(stateFile));
        assertEquals("bytecode", state.getHeader().getBackend());
        assertEquals("WAITING", state.getHeader().getLifecycle());
        var timer = state.getAwaitablesOrThrow(state.getAwaitedHandleId());
        assertEquals("TIMER", timer.getOperation().getKind());
        assertEquals("PENDING", timer.getStatus());
        assertEquals(-2, state.getFrames(0).getExecutionPath(0));

        // Resume with protobuf format
        var resumeResult = runRelang(samplesDir.resolve("checkpoint.re"),
                "--state-in", stateFile.toString(), "--state-out", stateFile.toString(),
                "--event", new CliEvents().nextFiring(suspendResult.stderr()),
                "--state-format", "protobuf");

        assertEquals(EX_OK, resumeResult.exitCode());
        assertTrue(resumeResult.stdout().contains("Result: 20"));
    }

    @Test
    void nativeInspectorCanAttachOnResume(@TempDir Path tempDir) throws Exception {
        var source = samplesDir.resolve("checkpoint.re");
        var state = tempDir.resolve("debug.pb").toString();
        var paused = runRelang(source, "--input", CliEvents.START, "--trace", "--state-format", "protobuf", "--state-out", state);
        assertEquals(EX_TEMPFAIL, paused.exitCode(), paused.stderr());
        var resumed = runRelang("-Dpolyglot.inspect.Suspend=false", source.toString(), "--inspect", "--inspect.port", "0",
                "--state-format", "protobuf", "--state-in", state, "--state-out", state,
                "--event", new CliEvents().nextFiring(paused.stderr()));
        var log = resumed.stdout() + resumed.stderr();
        assertEquals(EX_OK, resumed.exitCode(), log);
        assertTrue(log.contains("Debugger listening on ws://127.0.0.1:"), log);
        assertTrue(log.contains("Result: 20"), log);
    }

    @Test
    void resumesTypedBytecodeInFreshNativeProcesses(@TempDir Path tempDir) throws Exception {
        var program = tempDir.resolve("two-awaits.re");
        Files.writeString(program, """
                signal Answer { value: Int }
                fn twice(x: Int): Int { return x * 2; }
                fn work(n: Int): Int | Failure {
                    return twice(n + (await receive<Answer>() catch return).value) + (await receive<Answer>() catch return).value;
                }
                fn outer(n: Int): Int | Failure { return (work(n) catch return) + 1; }
                outer(10);
                """);
        var file = tempDir.resolve("state.pb");
        var step = runRelang(program, "--state-format", "protobuf", "--state-out", file.toString(),
                "--input", CliEvents.START);
        int waits = 0;
        for (long answer : new long[]{5, 11}) {
            assertEquals(EX_TEMPFAIL, step.exitCode(), step.stderr());
            var state = ResumableStateProto.parseFrom(Files.readAllBytes(file));
            assertEquals(3, state.getFramesCount());
            assertEquals(++waits, state.getAwaitablesCount());
            var id = state.getAwaitedHandleId();
            var handle = state.getAwaitablesOrThrow(id);
            assertEquals("PENDING", handle.getStatus());
            var source = Source.create("relang", Files.readString(program));
            var host = new DurableWorker(new CheckpointStore(file, "protobuf"), source,
                    ResumableState.DEFAULT_BINDINGS, () -> 1000, ignored -> {});
            assertEquals("RECEIVE", handle.getOperation().getKind());
            host.signal("reply-" + waits, "Answer", new ReLangRecord("Answer", Map.of("value", answer)));
            var match = CliEvents.envelope(CliEvents.EXECUTION, "match-" + waits, 1000, "SignalMatched");
            match.addProperty("operationId", id);
            match.addProperty("signalId", "reply-" + waits);
            step = runRelang(program, "--state-format", "protobuf",
                    "--state-in", file.toString(), "--state-out", file.toString(), "--event", match.toString());
        }
        assertEquals(EX_OK, step.exitCode(), step.stderr());
        assertTrue(step.stdout().contains("Result: 42"), step.stdout());
    }

    @Test
    void sharesSignalAndTimerStateAcrossJvmAndNativeWorkers(@TempDir Path tempDir) throws Exception {
        var program = tempDir.resolve("approval.re");
        Files.writeString(program, """
                signal Approval { amount: Int }
                fn approve(n: Int): Int | Failure {
                    let t = timer(at: now());
                    let approval = receive<Approval>();
                    let answer = await approval catch return;
                    let fired = await t catch return;
                    return n + answer.amount;
                }
                approve(40);
                """);
        var file = tempDir.resolve("state.json");
        var host = new DurableWorker(new CheckpointStore(file, "json"),
                Source.create("relang", Files.readString(program)),
                ResumableState.DEFAULT_BINDINGS, () -> 1000, ignored -> {});
        var initial = host.run(null);
        var waiting = initial.state().getAwaitedHandleId();
        assertNotNull(waiting);
        var approval = new ReLangRecord("Approval", Map.of("amount", 2L));
        var accepted = host.signal("A", "Approval", approval);
        var missing = runRelang(program, "--state-in", file.toString(), "--state-out", file.toString());
        assertEquals(EX_ERROR, missing.exitCode(), missing.stderr());
        assertEquals(accepted.revision(), host.load().revision());
        var match = CliEvents.envelope(initial.revision().executionId(), "match", 1000, "SignalMatched");
        match.addProperty("operationId", waiting);
        match.addProperty("signalId", "A");
        var step = runRelang(program, "--state-in", file.toString(), "--state-out", file.toString(),
                "--event", match.toString());
        assertEquals(EX_TEMPFAIL, step.exitCode(), step.stderr());
        var checkpoint = host.load();
        assertEquals("WAITING", checkpoint.state().header().getLifecycle());
        assertNotEquals(waiting, checkpoint.state().getAwaitedHandleId());
        assertEquals(checkpoint.revision(), host.signal("A", "Approval", approval).revision());
        var table = checkpoint.state().getAwaitableTable();
        assertEquals(2, table.getAll().size());
        assertEquals(waiting, table.signals().getFirst().consumedBy());
        var completed = host.fireTimers();
        assertEquals(42L, completed.state().terminalResult());
        var replay = runRelang(program, "--state-in", file.toString(), "--state-out", file.toString(),
                "--event", match.toString());
        assertEquals(EX_OK, replay.exitCode(), replay.stderr());
        assertTrue(replay.stdout().contains("Result: 42"), replay.stdout());
        assertEquals(completed.revision(), host.load().revision());
    }

    @Test
    void testInvalidStateFormat() throws Exception {
        var result = runRelang(samplesDir.resolve("hello.re"),
                "--state-format", "invalid");

        assertEquals(EX_ERROR, result.exitCode());
        assertTrue(result.stderr().contains("Invalid state format"));
    }

    @Test
    void testHelpOption() throws Exception {
        var result = runRelang("--help");

        assertEquals(EX_OK, result.exitCode());
        assertTrue(result.stdout().contains("ReLang - A resumable programming language"));
        assertTrue(result.stdout().contains("--state-in"));
        assertTrue(result.stdout().contains("--state-out"));
        assertTrue(result.stdout().contains("--input"));
        assertTrue(result.stdout().contains("--event"));
        assertTrue(result.stdout().contains("Exit codes:"));
    }

    @Test
    void testInlineProgram(@TempDir Path tempDir) throws Exception {
        // Create a temporary program file
        var program = tempDir.resolve("inline.re");
        Files.writeString(program, "let x = 42; x");

        var result = runRelang(program);

        assertEquals(EX_OK, result.exitCode());
        assertTrue(result.stdout().contains("Result: 42"));
    }

    @Test
    void testArithmeticOperations(@TempDir Path tempDir) throws Exception {
        var program = tempDir.resolve("arithmetic.re");
        Files.writeString(program, """
                let a = 10 + 5;
                let b = a * 2;
                let c = b - 3;
                let result = c / 3;
                result
                """);

        var result = runRelang(program);

        assertEquals(EX_OK, result.exitCode());
        // (10+5)*2 = 30, 30-3 = 27, 27/3 = 9
        assertTrue(result.stdout().contains("Result: 9"), "Got: " + result.stdout());
    }

    @Test
    void testWhileLoop(@TempDir Path tempDir) throws Exception {
        var program = tempDir.resolve("loop.re");
        Files.writeString(program, """
                var sum = 0;
                var i = 1;
                while (i < 6) {
                    sum = sum + i;
                    i = i + 1;
                }
                let result = sum;
                result
                """);

        var result = runRelang(program);

        assertEquals(EX_OK, result.exitCode());
        // 1+2+3+4+5 = 15
        assertTrue(result.stdout().contains("Result: 15"), "Got: " + result.stdout());
    }

    @Test
    void testConditional(@TempDir Path tempDir) throws Exception {
        var program = tempDir.resolve("conditional.re");
        Files.writeString(program, """
                let x = 10;
                var result = 0;
                if (x < 5) {
                    result = 1;
                } else {
                    result = 2;
                }
                result
                """);

        var result = runRelang(program);

        assertEquals(EX_OK, result.exitCode());
        assertTrue(result.stdout().contains("Result: 2"), "Got: " + result.stdout());
    }

    @Test
    void testFunctionDefinitionAndCall(@TempDir Path tempDir) throws Exception {
        var program = tempDir.resolve("function.re");
        Files.writeString(program, """
                fn double(n: Int): Int {
                    return n * 2;
                }
                let result = double(21);
                result
                """);

        var result = runRelang(program);

        assertEquals(EX_OK, result.exitCode());
        assertTrue(result.stdout().contains("Result: 42"), "Got: " + result.stdout());
    }

    @Test
    void testRecursiveFunction(@TempDir Path tempDir) throws Exception {
        var program = tempDir.resolve("factorial.re");
        Files.writeString(program, """
                fn factorial(n: Int): Int {
                    if (n < 2) {
                        return 1;
                    } else {
                        return n * factorial(n - 1);
                    }
                }
                let result = factorial(5);
                result
                """);

        var result = runRelang(program);

        assertEquals(EX_OK, result.exitCode());
        // 5! = 120
        assertTrue(result.stdout().contains("Result: 120"), "Got: " + result.stdout());
    }

    @Test
    void testStateFileNotFound(@TempDir Path tempDir) throws Exception {
        var path = tempDir.resolve("nonexistent.json").toString();
        var result = runRelang(samplesDir.resolve("hello.re"),
                "--state-in", path, "--state-out", path, "--event", CliEvents.RESUME);

        assertEquals(EX_ERROR, result.exitCode());
        assertTrue(result.stderr().contains("State file not found") ||
                        result.stderr().contains("Error loading state"),
                "Expected state file not found error, got: " + result.stderr());
    }

    private ProcessResult runRelang(Path programFile, String... args) throws Exception {
        var command = new String[args.length + 2];
        command[0] = nativeBinary.toString();
        command[1] = programFile.toString();
        System.arraycopy(args, 0, command, 2, args.length);
        return execute(command);
    }

    private ProcessResult runRelang(String... args) throws Exception {
        var command = new String[args.length + 1];
        command[0] = nativeBinary.toString();
        System.arraycopy(args, 0, command, 1, args.length);
        return execute(command);
    }

    private ProcessResult execute(String... command) throws Exception {
        var builder = new ProcessBuilder(command).redirectErrorStream(false);

        var process = builder.start();
        var completed = process.waitFor(30, TimeUnit.SECONDS);

        if (!completed) {
            process.destroyForcibly();
            fail("Process timed out after 30 seconds");
        }

        var stdout = new String(process.getInputStream().readAllBytes());
        var stderr = new String(process.getErrorStream().readAllBytes());

        return new ProcessResult(process.exitValue(), stdout, stderr);
    }

    private record ProcessResult(int exitCode, String stdout, String stderr) {}
}
