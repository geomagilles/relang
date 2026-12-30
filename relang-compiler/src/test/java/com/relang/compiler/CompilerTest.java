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

        samplesDir = Path.of("src/test/resources/samples").toAbsolutePath();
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

    @Test
    void rejectsExplicitAndDefaultSourceAliasesBeforeNativeImage() throws Exception {
        var input = Files.writeString(logs.resolve("orders.relang"), "fn main(): Int = 3");
        var other = Files.writeString(logs.resolve("other.re"), "1 + 2");
        var original = Files.readAllBytes(input);
        var originalOther = Files.readAllBytes(other);
        var symlink = Files.createSymbolicLink(logs.resolve("orders"), input);
        var hardLink = Files.createLink(logs.resolve("other"), other);
        for (var output : new Path[]{input, other, symlink, hardLink}) {
            var result = runCompiler("orders.relang", "-o", output.toString());
            assertEquals(1, result.exitCode());
            assertTrue(result.stderr().contains("Output must"), result.stderr());
        }
        var result = runCompiler("orders.relang");
        assertEquals(1, result.exitCode());
        assertTrue(result.stderr().contains("Output must"), result.stderr());
        assertArrayEquals(original, Files.readAllBytes(input));
        assertArrayEquals(originalOther, Files.readAllBytes(other));
    }

    @Test
    void refusesRegularTargetsEvenWhenOnlyASiblingPointsToThem() throws Exception {
        Files.writeString(logs.resolve("orders.relang"), "fn main(): Int = 3");
        var target = Files.writeString(logs.resolve("orders"), "fn main(): Int = 9");
        var sibling = Files.createSymbolicLink(logs.resolve("other.relang"), target);
        var unrelated = Files.writeString(logs.resolve("notes"), "keep me");
        var dangling = Files.createSymbolicLink(logs.resolve("dangling"), logs.resolve("absent"));
        for (var result : new ProcessResult[]{runCompiler("orders.relang"),
                runCompiler("orders.relang", "-o", "orders"),
                runCompiler("orders.relang", "-o", "notes"),
                runCompiler("orders.relang", "-o", "dangling")}) {
            assertEquals(1, result.exitCode());
            assertTrue(result.stderr().contains("Output must"), result.stderr());
        }
        assertEquals("fn main(): Int = 9", Files.readString(sibling));
        assertEquals("keep me", Files.readString(unrelated));
        assertTrue(Files.isSymbolicLink(dangling));
    }

    @Test
    void rejectsAliasesThroughSourceLinksAndAmbiguousParents() throws Exception {
        var directory = Files.createDirectory(logs.resolve("real"));
        var source = Files.writeString(directory.resolve("orders"), "fn main(): Int = 3");
        Files.createSymbolicLink(logs.resolve("orders.relang"), source);
        Files.createSymbolicLink(logs.resolve("jump"), Files.createDirectory(directory.resolve("child")));
        for (var output : new String[]{"real/orders", "jump/../orders", "jump/../other"}) {
            var result = runCompiler("orders.relang", "--output", output);
            assertEquals(1, result.exitCode());
            assertTrue(result.stderr().contains("Output must"), result.stderr());
        }
        assertEquals("fn main(): Int = 3", Files.readString(source));
    }

    @Test
    void validatesTransitiveImportsBeforeBuildingAndProtectsAllSources() throws Exception {
        Files.writeString(logs.resolve("orders.relang"), """
                import price as cost from catalog
                fn main(): Int = cost()
                """);
        Files.writeString(logs.resolve("catalog.relang"), "export price from shop.items");
        var imported = Files.writeString(Files.createDirectory(logs.resolve("shop")).resolve("items.relang"),
                "fn price(): Int { var n = 3; n }");
        var original = Files.readAllBytes(imported);
        var output = logs.resolve("binary");
        var result = runCompiler("orders.relang", "-o", output.toString());
        assertTrue(result.stderr().contains("native-image not found"), result.stderr());
        assertTrue(result.stderr().contains("warning[RL2027]") && result.stderr().contains("items.relang:1:"),
                result.stderr());
        assertFalse(Files.exists(output));
        var symlink = Files.createSymbolicLink(logs.resolve("orders"), imported);
        var hardLink = Files.createLink(logs.resolve("alias"), imported);
        for (var target : new Path[]{imported, symlink, hardLink}) {
            var rejected = runCompiler("orders.relang", "-o", target.toString());
            assertEquals(1, rejected.exitCode());
            assertTrue(rejected.stderr().contains("Output must"), rejected.stderr());
        }
        assertArrayEquals(original, Files.readAllBytes(imported));
        Files.writeString(imported, "fn price(): Int = \"wrong\"");
        var invalid = runCompiler("orders.relang", "-o", output.toString());
        assertTrue(invalid.stderr().contains("RL2001") && invalid.stderr().contains("items.relang:1:"), invalid.stderr());
        assertFalse(Files.exists(output));
    }

    @Test
    void rejectsCyclesAndAmbiguousNamesBeforeCreatingOutput() throws Exception {
        var input = logs.resolve("orders.relang");
        var catalog = logs.resolve("catalog.relang");
        Files.writeString(logs.resolve("items.relang"), "fn price(): Int = 1");
        Files.writeString(input, "import * from catalog\nimport * from items\nfn main(): Int = price()");
        for (var text : new String[]{"fn price(): Int = 2", "export * from orders"}) {
            Files.writeString(catalog, text);
            var result = runCompiler("orders.relang");
            assertEquals(1, result.exitCode());
            assertTrue(result.stderr().contains("RL2020"), result.stderr());
            assertFalse(result.stderr().contains("native-image not found"), result.stderr());
            assertFalse(Files.exists(logs.resolve("orders")));
        }
    }

    @Test
    void priceExampleWarnsOnlyWhenTheNamesAreSwapped() throws Exception {
        var fixture = samplesDir.resolve("ligne.re");
        var exact = runCompiler(fixture.toString()).stderr();
        assertTrue(exact.contains("native-image not found"), exact);
        assertFalse(exact.contains("RL2023"), exact);

        Files.writeString(logs.resolve("swapped.re"), Files.readString(fixture)
                .replace("ligne(prix, quantite)", "ligne(quantite, prix)"));
        var swapped = runCompiler("swapped.re").stderr();
        assertTrue(swapped.contains("native-image not found"), swapped);
        assertTrue(swapped.contains("warning[RL2023]"), swapped);
        assertTrue(swapped.contains("prix: quantite, quantite: prix"), swapped);
    }

    @Test
    void reportsModuleWarningsBeforeNativeImage() throws Exception {
        Files.writeString(logs.resolve("orders.relang"), """
                fn total(a: Int, b: Int): Int {
                  var x = 1
                  a + b + x
                }
                fn main(): Int = total(1, 2)
                """);
        for (var result : java.util.List.of(runCompiler("orders.relang"), runCompiler("--step", "orders.relang"))) {
            var error = result.stderr();
            assertTrue(error.contains("native-image not found"), error);
            assertTrue(error.contains("warning[RL2027]") && error.contains("orders.relang:2:"), error);
            assertTrue(error.contains("warning[RL2023]") && error.contains("orders.relang:5:"), error);
        }
    }

    @Test
    void reportsStepScriptErrorsAtOriginalPath() throws Exception {
        Files.writeString(logs.resolve("actual.re"), "let n: Int = \"oops\";");
        var result = runCompiler("--step", "actual.re");
        assertEquals(1, result.exitCode());
        assertTrue(result.stderr().contains("actual.re:1:14"), result.stderr());
        assertTrue(result.stderr().contains("error[RL2001]"), result.stderr());
    }

    @Test
    void validatesTargetWithoutRequiringLaunchArguments() throws Exception {
        var file = Files.writeString(logs.resolve("orders.relang"), "fn total(n: Int): Int = n");
        var valid = runCompiler("--root", logs.toString(), "--entry", "orders.total", file.toString());
        assertTrue(valid.stderr().contains("native-image not found"), valid.stderr());
        for (var entry : new String[]{"orders.unknown", "wrong.total"}) {
            var result = runCompiler("--entry", entry, file.toString());
            assertEquals(1, result.exitCode());
            assertFalse(result.stderr().contains("native-image not found"), result.stderr());
        }
        var script = runCompiler("--entry", "hello.main", samplesDir.resolve("hello.re").toString());
        assertEquals(1, script.exitCode());
        assertTrue(script.stderr().contains("require a .relang module"), script.stderr());
    }

    private ProcessResult runCompiler(String... args) throws Exception {
        var command = new String[args.length + 3];
        command[0] = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        command[1] = "-jar";
        command[2] = compilerJar;
        System.arraycopy(args, 0, command, 3, args.length);

        var stdout = logs.resolve("stdout");
        var stderr = logs.resolve("stderr");
        var builder = new ProcessBuilder(command).directory(logs.toFile())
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
