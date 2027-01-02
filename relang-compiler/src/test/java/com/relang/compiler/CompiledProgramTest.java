package com.relang.compiler;

import com.google.gson.JsonParser;
import com.relang.conformance.CliEvents;
import com.relang.conformance.TimerScenario;
import com.relang.nodes.ResumableState;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for compiled ReLang programs.
 * These tests compile programs using native-image and verify the resulting executables.
 * <p>
 * Note: These tests are slow (~30s per compilation) and require GraalVM with native-image.
 * They are automatically skipped if native-image is not available.
 */
@EnabledIf("isNativeImageAvailable")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class CompiledProgramTest {

    private static final int EX_OK = 0;
    private static final int EX_ERROR = 1;
    private static final int EX_TEMPFAIL = 75;

    private static String compilerJar;
    private static Path tempDir;
    private static Path fibonacciBinary;
    private static Path checkpointBinary;
    private static String expectedResult;

    static boolean isNativeImageAvailable() {
        return findNativeImage() != null;
    }

    private static String findNativeImage() {
        // Try GRAALVM_HOME
        var graalHome = System.getenv("GRAALVM_HOME");
        if (graalHome != null) {
            var nativeImage = Path.of(graalHome, "bin", "native-image");
            if (Files.isExecutable(nativeImage)) {
                return nativeImage.toString();
            }
        }

        // Try JAVA_HOME
        var javaHome = System.getenv("JAVA_HOME");
        if (javaHome != null) {
            var nativeImage = Path.of(javaHome, "bin", "native-image");
            if (Files.isExecutable(nativeImage)) {
                return nativeImage.toString();
            }
        }

        // Try PATH
        var path = System.getenv("PATH");
        if (path != null) {
            for (var dir : path.split(File.pathSeparator)) {
                var nativeImage = Path.of(dir, "native-image");
                if (Files.isExecutable(nativeImage)) {
                    return nativeImage.toString();
                }
            }
        }

        return null;
    }

    @BeforeAll
    static void setUp(@TempDir Path temp) throws Exception {
        tempDir = temp;

        compilerJar = System.getProperty("relang.compiler.jar");
        assertNotNull(compilerJar, "relang.compiler.jar system property must be set");

        Path samplesDir = Path.of("src/test/resources/samples");
        assertTrue(Files.isDirectory(samplesDir), "Samples directory not found: " + samplesDir);

        // Compile test programs once (this is slow but we reuse them)
        System.out.println("Compiling fibonacci program...");
        // Source identity must survive embedding, including CRLF and a missing final newline.
        var fibonacci = Files.readString(samplesDir.resolve("fibonacci.re")).stripTrailing()
                .replace("\r\n", "\n").replace("\n", "\r\n");
        fibonacciBinary = compileProgram(Files.writeString(temp.resolve("fibonacci.re"), fibonacci), "fibonacci");
        assertNotNull(fibonacciBinary, "Fibonacci binary should be compiled");

        System.out.println("Compiling checkpoint program...");
        var nested = Path.of(System.getProperty("relang.nested"));
        var expected = JsonParser.parseString(Files.readString(nested.resolve("expected.json"))).getAsJsonObject();
        assertEquals(1, expected.get("suspensions").getAsInt());
        expectedResult = expected.get("result").getAsString();
        checkpointBinary = compileProgram(nested.resolve("program.re"), "checkpoint");
        assertNotNull(checkpointBinary, "Checkpoint binary should be compiled");
    }

    private static Path compileProgram(Path source, String outputName) throws Exception {
        var outputPath = tempDir.resolve(outputName);

        var launcher = System.getProperty("relang.compiler.launcher");
        var command = switch (outputName) {
            case "checkpoint" -> new String[]{"java", "-jar", compilerJar, source.toString(), "-o", outputPath.toString()};
            case "fibonacci" -> new String[]{launcher, source.toString()};
            default -> new String[]{launcher, source.toString(), "-o", outputPath.toString()};
        };
        return compile(outputPath, command);
    }

    private static Path compile(Path outputPath, String... command) throws Exception {

        // Native Image can fill a pipe before waitFor returns, especially on failure.
        var log = tempDir.resolve(outputPath.getFileName() + ".log");
        var process = new ProcessBuilder(command).directory(outputPath.getParent().toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        var completed = process.waitFor(300, TimeUnit.SECONDS);

        if (!completed) {
            process.destroyForcibly();
            fail("Compilation timed out after 300 seconds");
        }

        assertEquals(0, process.exitValue(), Files.readString(log));
        assertTrue(Files.exists(outputPath), "Compiled binary should exist: " + outputPath);
        assertTrue(Files.isExecutable(outputPath), "Compiled binary should be executable: " + outputPath);

        return outputPath;
    }

    @Test
    @Order(1)
    void testFibonacciExecution() throws Exception {
        var state = tempDir.resolve("fibonacci.pb");
        var result = runProgram(fibonacciBinary, "--state-format", "protobuf", "--state-out", state.toString(),
                "--input", CliEvents.START);

        assertEquals(EX_OK, result.exitCode(), "Exit code should be 0");
        assertEquals(ResumableState.computeSourceHash(Files.readString(tempDir.resolve("fibonacci.re"))),
                ResumableStateProto.parseFrom(Files.readAllBytes(state)).getSourceHash());
        assertTrue(result.stdout().contains("Result: 55"),
                "Expected fibonacci(10) = 55, got: " + result.stdout());
    }

    @Test
    @Order(2)
    void testCompiledProgramHelp() throws Exception {
        var result = runProgram(fibonacciBinary, "--help");

        assertEquals(EX_OK, result.exitCode());
        assertTrue(result.stdout().contains("Compiled ReLang program"));
        assertTrue(result.stdout().contains("--state-in"));
        assertTrue(result.stdout().contains("--input"));
        assertTrue(result.stdout().contains("--event"));
        assertTrue(result.stdout().contains("Save state when execution suspends"));
        assertTrue(result.stdout().contains("use --state-out to save"));
        assertTrue(result.stdout().contains("Exit codes"));
    }

    @Test
    @Order(3)
    void testCheckpointSuspension() throws Exception {
        var stateFile = tempDir.resolve("state.json");

        var result = runProgram(checkpointBinary, "--input", CliEvents.START, "--state-out", stateFile.toString());

        assertEquals(EX_TEMPFAIL, result.exitCode(), "Should suspend at checkpoint with exit code 75");
        assertTrue(Files.exists(stateFile), "State file should be created");
        assertTrue(result.stdout().contains("State saved to:"), "Should confirm state was saved");

        var stateContent = Files.readString(stateFile);
        assertTrue(stateContent.contains("sourceHash"), "State should contain sourceHash");
        assertTrue(stateContent.contains("frames"), "State should contain frames");
    }

    @Test
    @Order(4)
    void testCheckpointResume() throws Exception {
        var stateFile = tempDir.resolve("state_resume.json");

        // First run: suspend at checkpoint
        var start = Files.writeString(tempDir.resolve("start.json"), CliEvents.START);
        var suspendResult = runProgram(checkpointBinary, "--trace", "--input", start.toString(),
                "--state-out", stateFile.toString());
        assertEquals(EX_TEMPFAIL, suspendResult.exitCode());
        assertTrue(Files.exists(stateFile));

        // Second run: resume from checkpoint
        var event = Files.writeString(tempDir.resolve("event.json"), new CliEvents().nextFiring(suspendResult.stderr()));
        var resumeResult = runProgram(checkpointBinary, "--state-in", stateFile.toString(),
                "--state-out", stateFile.toString(), "--event", event.toString());

        assertEquals(EX_OK, resumeResult.exitCode(), "Resume should complete successfully");
        // process(5): result = 5*2 = 10, then a timer fires, then result = 10+10 = 20
        assertTrue(resumeResult.stdout().contains("Result: " + expectedResult),
                "Expected result 20 after resume, got: " + resumeResult.stdout());
    }

    @Test
    void tracesTimerAcrossCompiledProcessRestarts() throws Exception {
        var state = tempDir.resolve("trace.json").toString();
        var paused = runProgram(checkpointBinary, "--trace", "--input", CliEvents.START, "--state-out", state);
        assertEquals(EX_TEMPFAIL, paused.exitCode(), paused.stderr());
        assertEquals("State saved to: " + state, paused.stdout().strip());
        var start = JsonParser.parseString(paused.stderr()).getAsJsonObject();
        assertEquals("Suspended", start.get("state").getAsString());
        var timer = start.getAsJsonArray("commands").get(0).getAsJsonObject();
        assertEquals("RegisterTimer", timer.get("kind").getAsString());
        assertEquals(1000, timer.get("deadline").getAsLong());

        var snapshot = Files.readAllBytes(Path.of(state));
        var journal = Files.readAllBytes(Path.of(state + ".inbox"));
        var preview = runProgram(checkpointBinary, "--state-in", state);
        assertEquals(EX_ERROR, preview.exitCode(), preview.stderr());
        assertTrue(preview.stdout().isEmpty());
        var missing = runProgram(checkpointBinary, "--trace", "--state-in", state, "--state-out", state);
        assertEquals(EX_ERROR, missing.exitCode(), missing.stderr());
        assertTrue(missing.stdout().isEmpty());
        assertArrayEquals(snapshot, Files.readAllBytes(Path.of(state)));
        assertArrayEquals(journal, Files.readAllBytes(Path.of(state + ".inbox")));

        var resumed = runProgram(checkpointBinary, "--trace", "--state-in", state, "--state-out", state,
                "--event", new CliEvents().nextFiring(paused.stderr()));
        assertEquals(EX_OK, resumed.exitCode(), resumed.stderr());
        assertEquals("Result: " + expectedResult, resumed.stdout().strip());
        var end = JsonParser.parseString(resumed.stderr()).getAsJsonObject();
        assertEquals("Completed", end.get("state").getAsString());
        assertEquals("TimerFired", end.get("event").getAsString());
        assertEquals(2, end.get("revision").getAsLong());
        assertEquals(start.get("executionId").getAsString(), end.get("executionId").getAsString());
        assertEquals(timer.get("operationId").getAsString(), end.get("operationId").getAsString());
    }

    @Test
    void preservesTimerObservationsAcrossProcesses(@TempDir Path work) throws Exception {
        var binary = compileProgram(TimerScenario.source(work), "timers");
        TimerScenario.check(List.of(binary.toString()), work);
    }

    @ParameterizedTest
    @ValueSource(strings = {"defaults", "list-loop", "ordered-pairs", "numeric-casts", "constructor-defaults",
            "sealed-variants", "typed-match", "product-pattern", "optional-navigation", "list-access", "map-access",
            "equality", "record-decoding", "transfer-boundary", "bound-handler", "optional-unwrap", "transitive-calls",
            "handle-identity", "wait-await", "explicit-cancel", "direct-join", "direct-race", "positional-await",
            "optional-positions", "suspended-predicates", "fold-sort", "dispatch-limit"})
    void resumesAcrossProcesses(String name) throws Exception {
        var fixture = Path.of(System.getProperty("relang." + name));
        var expected = JsonParser.parseString(Files.readString(fixture.resolve("expected.json"))).getAsJsonObject();
        var binary = compileProgram(fixture.resolve("program.re"), name);
        var state = tempDir.resolve(name + ".pb").toString();
        var events = new CliEvents();
        var result = runProgram(binary, "--trace", "--input", CliEvents.START, "--state-format", "protobuf",
                "--state-out", state);
        for (int step = 0; step < expected.get("suspensions").getAsInt(); step++) {
            assertEquals(EX_TEMPFAIL, result.exitCode(), "At suspension " + step + ": " + result.stdout() + result.stderr());
            result = runProgram(binary, "--trace", "--event", events.nextFiring(result.stderr()),
                    "--state-format", "protobuf", "--state-in", state, "--state-out", state);
        }
        assertEquals(EX_OK, result.exitCode(), result.stdout() + result.stderr());
        assertEquals("Result: " + expected.get("result").getAsString(), result.stdout().strip());
    }

    @Test
    @Order(5)
    void testProtobufStateFormat() throws Exception {
        var stateFile = tempDir.resolve("state.pb");

        // Suspend with protobuf format
        var suspendResult = runProgram(checkpointBinary,
                "--trace", "--input", CliEvents.START,
                "--state-out", stateFile.toString(),
                "--state-format", "protobuf");

        assertEquals(EX_TEMPFAIL, suspendResult.exitCode());
        assertTrue(Files.exists(stateFile));

        // Resume with protobuf format
        var resumeResult = runProgram(checkpointBinary,
                "--event", new CliEvents().nextFiring(suspendResult.stderr()),
                "--state-in", stateFile.toString(), "--state-out", stateFile.toString(),
                "--state-format", "protobuf");

        assertEquals(EX_OK, resumeResult.exitCode());
        assertTrue(resumeResult.stdout().contains("Result: " + expectedResult));
    }

    @Test
    void compiledExecutablePersistsTerminalState() throws Exception {
        var state = tempDir.resolve("bytecode.pb");
        var start = runProgram(checkpointBinary, "--trace", "--input", CliEvents.START,
                "--state-format", "protobuf", "--state-out", state.toString());
        assertEquals(EX_TEMPFAIL, start.exitCode(), start.stderr());
        var bytes = Files.readAllBytes(state);
        var waiting = ResumableStateProto.parseFrom(bytes);
        assertEquals("bytecode", waiting.getHeader().getBackend());
        assertEquals("WAITING", waiting.getHeader().getLifecycle());
        assertEquals("TIMER", waiting.getAwaitablesOrThrow(waiting.getAwaitedHandleId()).getOperation().getKind());
        var resumed = runProgram(checkpointBinary, "--state-format", "protobuf", "--state-in", state.toString(),
                "--state-out", state.toString(), "--event", new CliEvents().nextFiring(start.stderr()));
        assertEquals(EX_OK, resumed.exitCode(), resumed.stderr());
        assertTrue(resumed.stdout().contains("Result: " + expectedResult), resumed.stdout());
        assertEquals("COMPLETED", ResumableStateProto.parseFrom(Files.readAllBytes(state)).getHeader().getLifecycle());
    }

    @Test
    @Order(6)
    void testInvalidStateFormat() throws Exception {
        var result = runProgram(fibonacciBinary, "--state-format", "invalid");

        assertEquals(EX_ERROR, result.exitCode());
        assertTrue(result.stderr().contains("Invalid state format"));
    }

    @Test
    @Order(7)
    void testStateFileNotFound() throws Exception {
        var path = tempDir.resolve("nonexistent.json").toString();
        var result = runProgram(fibonacciBinary, "--state-in", path, "--state-out", path, "--event", CliEvents.RESUME);

        assertEquals(EX_ERROR, result.exitCode());
        assertTrue(result.stderr().contains("State file not found") ||
                        result.stderr().contains("Error loading state"),
                "Expected state file not found error, got: " + result.stderr());
    }

    @Test
    @Order(8)
    void testUnknownOption() throws Exception {
        var result = runProgram(fibonacciBinary, "--unknown-option");

        assertEquals(EX_ERROR, result.exitCode());
        assertTrue(result.stderr().contains("Unknown option"),
                "Expected unknown option error, got: " + result.stderr());
    }

    @Test
    void movedModuleRunsAndResumesWithItsOriginalContract() throws Exception {
        var shop = Files.createDirectory(tempDir.resolve("shop"));
        var source = Files.writeString(shop.resolve("orders.relang"), """
                import add from catalog
                fn main(): Int = 0
                fn total(n: Int, price: Float): Int = add(n)
                """);
        var catalog = Files.writeString(tempDir.resolve("catalog.relang"), "export adjust as add from shop.items");
        var items = Files.writeString(shop.resolve("items.relang"), """
                private const N = 3
                fn adjust(n: Int): Int { await timer(0ms); n + N }
                """);
        var bytes = Files.readAllBytes(source);
        var catalogBytes = Files.readAllBytes(catalog);
        var itemsBytes = Files.readAllBytes(items);
        var compiled = compile(shop.resolve("orders"), System.getProperty("relang.compiler.launcher"),
                "--root", "..", "--entry", "shop.orders.total", "orders.relang");
        assertArrayEquals(bytes, Files.readAllBytes(source));
        assertArrayEquals(catalogBytes, Files.readAllBytes(catalog));
        assertArrayEquals(itemsBytes, Files.readAllBytes(items));
        Files.delete(items);
        Files.delete(catalog);
        var binary = Files.move(compiled, Files.createDirectory(tempDir.resolve("bin")).resolve("total"));
        Files.delete(source);
        var state = tempDir.resolve("orders.pb");
        for (var values : new String[]{"[42.0,42.0]", "[42,42]", "[null,42.0]", "[]", "not-json"}) {
            var rejected = runProgram(binary, "--args", values, "--input", CliEvents.START,
                    "--state-format", "protobuf", "--state-out", state.toString());
            assertEquals(EX_ERROR, rejected.exitCode(), rejected.stdout());
            assertFalse(Files.exists(state));
        }
        assertEquals(EX_ERROR, runProgram(binary, "--entry", "shop.orders.main").exitCode());
        var start = runProgram(binary, "--args", "[42,42.0]", "--trace", "--input", CliEvents.START,
                "--state-format", "protobuf", "--state-out", state.toString());
        assertEquals(EX_TEMPFAIL, start.exitCode(), start.stderr());
        var event = new CliEvents().nextFiring(start.stderr());
        var snapshot = Files.readAllBytes(state);
        var wrong = runProgram(binary, "--args", "[41,42.0]", "--state-format", "protobuf",
                "--state-in", state.toString(), "--state-out", state.toString(), "--event", event);
        assertEquals(EX_ERROR, wrong.exitCode());
        assertArrayEquals(snapshot, Files.readAllBytes(state));
        var resumed = runProgram(binary, "--args", "[42,42.0]", "--state-format", "protobuf",
                "--state-in", state.toString(), "--state-out", state.toString(), "--event", event);
        assertEquals(EX_OK, resumed.exitCode(), resumed.stderr());
        assertEquals("Result: 45", resumed.stdout().strip());
    }

    private ProcessResult runProgram(Path binary, String... args) throws Exception {
        var command = new String[args.length + 1];
        command[0] = binary.toString();
        System.arraycopy(args, 0, command, 1, args.length);

        var builder = new ProcessBuilder(command)
                .redirectErrorStream(false);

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

    private record ProcessResult(int exitCode, String stdout, String stderr) {
    }
}
