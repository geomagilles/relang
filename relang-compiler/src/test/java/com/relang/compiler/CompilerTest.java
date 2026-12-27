package com.relang.compiler;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for the ReLang compiler CLI.
 * These tests verify argument parsing, help output, and syntax validation
 * without actually running native-image (to keep tests fast).
 */
public class CompilerTest {

    @TempDir Path logs;
    private static String compilerJar;
    private static Path samplesDir;

    @BeforeAll
    static void setUp() {
        compilerJar = System.getProperty("relang.compiler.jar");
        assertNotNull(compilerJar, "relang.compiler.jar system property must be set");

        samplesDir = Path.of("src/test/resources/samples");
        assertTrue(Files.isDirectory(samplesDir), "Samples directory not found: " + samplesDir);
    }

    @Test
    void testHelpOption() throws Exception {
        var result = runCompiler("--help");

        assertEquals(0, result.exitCode());
        assertTrue(result.stdout().contains("ReLang Compiler"));
        assertTrue(result.stdout().contains("-o, --output"));
        assertTrue(result.stdout().contains("-v, --verbose"));
        assertTrue(result.stdout().contains("--help"));
    }

    @Test
    void testShortHelpOption() throws Exception {
        var result = runCompiler("-h");

        assertEquals(0, result.exitCode());
        assertTrue(result.stdout().contains("ReLang Compiler"));
    }

    @Test
    void testNoArguments() throws Exception {
        var result = runCompiler();

        assertEquals(1, result.exitCode());
        assertTrue(result.stdout().contains("ReLang Compiler") || result.stderr().contains("No input file"),
                "Expected help or error message");
    }

    @Test
    void testFileNotFound() throws Exception {
        var result = runCompiler("nonexistent.re");

        assertEquals(1, result.exitCode());
        assertTrue(result.stderr().contains("not found") || result.stderr().contains("Input file"),
                "Expected file not found error, got: " + result.stderr());
    }

    @Test
    void testSyntaxError() throws Exception {
        var result = runCompiler(samplesDir.resolve("syntax_error.re").toString());

        assertEquals(1, result.exitCode());
        assertTrue(result.stderr().contains("error[RL1001]") && result.stderr().contains("syntax_error.re:1:11"),
                "Expected syntax error, got: " + result.stderr());
    }

    @Test
    void testUnknownOption() throws Exception {
        var result = runCompiler("--unknown-option", "input.re");

        assertEquals(1, result.exitCode());
        assertTrue(result.stderr().contains("Unknown option"),
                "Expected unknown option error, got: " + result.stderr());
    }

    @Test
    void testMultipleInputFiles() throws Exception {
        var result = runCompiler("file1.re", "file2.re");

        assertEquals(1, result.exitCode());
        assertTrue(result.stderr().contains("Multiple input files"),
                "Expected multiple input files error, got: " + result.stderr());
    }

    @Test
    void testOutputOptionWithoutValue() throws Exception {
        var result = runCompiler("-o");

        assertEquals(1, result.exitCode());
        assertTrue(result.stderr().contains("requires") || result.stderr().contains("output"),
                "Expected output option error, got: " + result.stderr());
    }

    @Test
    void testValidSyntaxShowsProgress(@TempDir Path tempDir) throws Exception {
        // This test will fail when trying to find native-image, but that's OK
        // We just want to verify that syntax validation passes
        var result = runCompiler(
                samplesDir.resolve("hello.re").toString(),
                "-o", tempDir.resolve("test").toString());

        assertEquals(1, result.exitCode());
        assertTrue(result.stderr().contains("native-image not found"), result.stderr());
    }

    @Test
    void typeFailureIsNotASyntaxError() throws Exception {
        var input = logs.resolve("invalid.re");
        Files.writeString(input, "let x: Int = \"bad\";");
        var result = runCompiler(input.toString());
        assertEquals(1, result.exitCode());
        assertTrue(result.stderr().contains("error[RL2001]") && result.stderr().contains("invalid.re:1:14\n"), result.stderr());
        assertFalse(result.stderr().contains("Syntax error"), result.stderr());
    }

    private ProcessResult runCompiler(String... args) throws Exception {
        var command = new String[args.length + 3];
        command[0] = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        command[1] = "-jar";
        command[2] = compilerJar;
        System.arraycopy(args, 0, command, 3, args.length);

        var stdout = logs.resolve("stdout");
        var stderr = logs.resolve("stderr");
        var builder = new ProcessBuilder(command)
                .redirectOutput(stdout.toFile())
                .redirectError(stderr.toFile());
        builder.environment().remove("JAVA_HOME");
        builder.environment().remove("GRAALVM_HOME");
        builder.environment().put("PATH", logs.toString());
        var process = builder.start();
        var completed = process.waitFor(60, TimeUnit.SECONDS);

        if (!completed) {
            process.destroyForcibly();
            fail("Process timed out after 60 seconds");
        }

        return new ProcessResult(process.exitValue(), Files.readString(stdout), Files.readString(stderr));
    }

    private record ProcessResult(int exitCode, String stdout, String stderr) {}
}
