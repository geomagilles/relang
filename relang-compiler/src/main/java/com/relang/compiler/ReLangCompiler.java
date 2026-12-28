package com.relang.compiler;

import com.relang.launcher.LaunchOptions;
import com.relang.launcher.LaunchTarget;
import com.relang.module.ModuleLaunch;
import org.graalvm.nativeimage.ImageInfo;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

/**
 * Compiler for ReLang programs.
 * Produces standalone native executables from scripts and modules.
 * <p>
 * Requires: GraalVM with native-image installed and GRAALVM_HOME set,
 * or native-image available in PATH.
 */
public class ReLangCompiler {

    public static void main(String[] args) {
        if (args.length == 0) {
            printHelp();
            System.exit(1);
        }

        boolean verbose = false;
        boolean step = false;
        try {
            String inputFile = null;
            String outputFile = null;
            String root = null;
            String entry = null;
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "-o", "--output" -> {
                        if (i + 1 == args.length) throw new CompilationException("-o requires an output file name");
                        outputFile = LaunchOptions.value(args, i++);
                    }
                    case "--root" -> root = LaunchOptions.value(args, i++);
                    case "--entry" -> entry = LaunchOptions.value(args, i++);
                    case "--step" -> step = true;
                    case "-v", "--verbose" -> verbose = true;
                    case "-h", "--help" -> {
                        printHelp();
                        return;
                    }
                    default -> {
                        if (args[i].startsWith("-")) throw new CompilationException("Unknown option: " + args[i]);
                        if (inputFile != null) throw new CompilationException("Multiple input files specified");
                        inputFile = args[i];
                    }
                }
            }
            if (inputFile == null) throw new CompilationException("No input file specified");
            compile(inputFile, outputFile, verbose, root, entry, step);
        } catch (CompilationException e) {
            System.err.println("Compilation error: " + e.getMessage());
            System.exit(1);
        } catch (Exception e) {
            System.err.println("Error: " + e.getMessage());
            if (verbose) {
                e.printStackTrace();
            }
            System.exit(1);
        }
    }

    public static void compile(String inputFile, String outputFile, boolean verbose)
            throws CompilationException, IOException, InterruptedException {

        compile(inputFile, outputFile, verbose, null, null, false);
    }

    private static void compile(String inputFile, String outputFile, boolean verbose, String root, String entry, boolean step)
            throws CompilationException, IOException, InterruptedException {
        Path inputPath = Path.of(inputFile);
        if (!Files.exists(inputPath)) {
            throw new CompilationException("Input file not found: " + inputFile);
        }

        var target = LaunchTarget.resolve(inputPath, root, entry);
        var name = inputPath.getFileName().toString();
        var requested = Path.of(outputFile == null ? name.substring(0, name.lastIndexOf('.')) : outputFile);
        var output = resolveOutput(requested);

        // Read and validate source
        byte[] program;
        if (verbose) {
            System.out.println("Validating syntax...");
        }
        if (step) {
            program = target.compileStep(inputPath);
        } else if (target.bundle() == null) {
            var sourceCode = Files.readString(inputPath);
            validateSource(sourceCode, inputFile);
            program = sourceCode.getBytes(StandardCharsets.UTF_8);
        } else {
            var checked = ModuleLaunch.validate(target.bundle(), target.entry());
            ModuleLaunch.printWarnings(target.bundle(), checked, System.err);
            program = target.bundle().encode().getBytes(StandardCharsets.UTF_8);
        }

        // Find native-image command
        String nativeImageCmd = findNativeImage();
        if (nativeImageCmd == null) {
            throw new CompilationException(
                    "native-image not found. Please ensure GraalVM is installed and either:\n" +
                            "  - GRAALVM_HOME is set, or\n" +
                            "  - native-image is in PATH");
        }

        if (verbose) {
            System.out.println("Using native-image: " + nativeImageCmd);
        }

        // Stage on the destination filesystem for atomic create-only publication.
        Path tempDir = Files.createTempDirectory(output.getParent(), ".relangc-");
        try {
            Path jarFile = tempDir.resolve("app.jar");
            createProgramJar(jarFile, target, step, name, program);

            if (verbose) {
                System.out.println("Building native executable...");
            }

            // Build classpath from current runtime
            String classpath = buildClasspath(jarFile);

            // Run native-image
            List<String> command = new ArrayList<>();
            command.add(nativeImageCmd);
            command.add("-H:+ReportExceptionStackTraces");
            command.add("-H:+UnlockExperimentalVMOptions");
            // Initialize Truffle and ReLang classes at build time
            command.add("--initialize-at-build-time=com.relang");
            command.add("--initialize-at-build-time=org.antlr.v4.runtime");
            command.add("--initialize-at-build-time=com.google.gson");
            command.add("--initialize-at-build-time=com.google.protobuf");
            command.add("-cp");
            command.add(classpath);
            command.add("-o");
            // Native Image never opens a user-supplied path for writing.
            var executable = tempDir.resolve("program");
            command.add(executable.toString());
            command.add("com.relang.compiler.EmbeddedRunner");

            if (verbose) {
                System.out.println("Command: " + String.join(" ", command));
            }

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.inheritIO();

            Process process = pb.start();
            int exitCode = process.waitFor();

            if (exitCode != 0) {
                throw new CompilationException("native-image failed with exit code: " + exitCode);
            }

            // Even a target created during compilation must survive intact.
            Files.createLink(output, executable);
            System.out.println("Compiled: " + output.toAbsolutePath());

        } finally {
            // Clean up temp directory
            if (!verbose) {
                deleteDirectory(tempDir);
            } else {
                System.out.println("Temp directory preserved: " + tempDir);
            }
        }
    }

    private static Path resolveOutput(Path requested) throws IOException, CompilationException {
        var path = requested.toAbsolutePath();
        var parent = path.getParent();
        // A symlink followed by ".." can direct lexical and filesystem resolution to different files.
        if (parent == null || !Files.isSameFile(parent, parent.normalize())) {
            throw new CompilationException("Output must have an unambiguous directory: " + requested);
        }
        // A regular file can itself be the target of an unrelated source symlink.
        var output = parent.toRealPath().resolve(path.getFileName());
        var name = output.toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".re") || name.endsWith(".relang") || !Files.notExists(output, LinkOption.NOFOLLOW_LINKS)) {
            throw new CompilationException("Output must be a new path without a source suffix: " + output);
        }
        return output;
    }

    private static void validateSource(String sourceCode, String inputFile) throws CompilationException {
        try (Context context = Context.newBuilder("relang")
                .allowAllAccess(true)
                .option("engine.WarnInterpreterOnly", "false")
                .build()) {

            Source source = Source.newBuilder("relang", sourceCode, inputFile).build();
            context.parse(source);

        } catch (Exception e) {
            throw new CompilationException(e.getMessage());
        }
    }

    private static String findNativeImage() {
        // Try GRAALVM_HOME first
        String graalHome = System.getenv("GRAALVM_HOME");
        if (graalHome != null) {
            Path nativeImage = Path.of(graalHome, "bin", "native-image");
            if (Files.isExecutable(nativeImage)) {
                return nativeImage.toString();
            }
        }

        // Try JAVA_HOME (might be GraalVM)
        String javaHome = System.getenv("JAVA_HOME");
        if (javaHome != null) {
            Path nativeImage = Path.of(javaHome, "bin", "native-image");
            if (Files.isExecutable(nativeImage)) {
                return nativeImage.toString();
            }
        }

        // Try PATH
        String path = System.getenv("PATH");
        if (path != null) {
            for (String dir : path.split(File.pathSeparator)) {
                Path nativeImage = Path.of(dir, "native-image");
                if (Files.isExecutable(nativeImage)) {
                    return nativeImage.toString();
                }
            }
        }

        return null;
    }

    private static void createProgramJar(Path jarFile, LaunchTarget target, boolean step, String name, byte[] program)
            throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS,
                "com.relang.compiler.EmbeddedRunner");

        try (JarOutputStream jos = new JarOutputStream(new FileOutputStream(jarFile.toFile()), manifest)) {
            jos.putNextEntry(new JarEntry("embedded_source.re"));
            var data = new DataOutputStream(jos);
            data.writeBoolean(step);
            if (step) {
                // Keep the display name outside the module digest and omit host directories.
                data.writeUTF(target.bundle() == null ? name : "");
            } else {
                data.writeBoolean(target.bundle() != null);
                if (target.bundle() != null) data.writeUTF(target.entry());
            }
            data.write(program);
            jos.closeEntry();
        }
    }

    private static String buildClasspath(Path additionalJar) throws CompilationException {
        List<String> classpathEntries = new ArrayList<>();

        // Add the additional JAR with embedded source
        classpathEntries.add(additionalJar.toString());

        // A native launcher has no JVM classpath. Use its packaged compiler JAR,
        // whose manifest points Native Image to the original dependency modules.
        if (ImageInfo.inImageRuntimeCode()) {
            var executable = ProcessHandle.current().info().command()
                    .orElseThrow(() -> new CompilationException("Could not locate native compiler"));
            var launcher = Path.of(executable).resolveSibling("../lib/relang-compiler.jar").normalize();
            if (!Files.isRegularFile(launcher)) throw new CompilationException("Missing compiler runtime: " + launcher);
            return additionalJar + File.pathSeparator + launcher;
        }

        // Get classpath from system property (when running from Gradle/IDE)
        String javaClasspath = System.getProperty("java.class.path");
        if (javaClasspath != null && !javaClasspath.isEmpty()) {
            for (String entry : javaClasspath.split(File.pathSeparator)) {
                if (!classpathEntries.contains(entry)) {
                    classpathEntries.add(entry);
                }
            }
        }

        if (classpathEntries.size() <= 1) {
            throw new CompilationException("Could not determine runtime classpath");
        }

        return String.join(File.pathSeparator, classpathEntries);
    }

    private static void deleteDirectory(Path dir) {
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted((a, b) -> -a.compareTo(b))
                    .forEach(p -> {
                        try {
                            Files.delete(p);
                        } catch (IOException ignored) {
                        }
                    });
        } catch (IOException ignored) {
        }
    }

    private static void printHelp() {
        System.out.println("ReLang Compiler - Compile scripts and modules to native executables");
        System.out.println();
        System.out.println("Usage: relangc [options] <input.re | input.relang>");
        System.out.println();
        System.out.println("Options:");
        System.out.println("  -o, --output <file>   New executable path (default: input name without extension)");
        System.out.println("  --root <dir>          Source root for imports (default: source directory)");
        System.out.println("  --step                Build a one-event program accepting --step <request.pb>");
        System.out.println("  --entry <name>        Qualified function (default: <module>.main)");
        System.out.println("  -v, --verbose         Verbose output");
        System.out.println("  -h, --help            Show this help");
        System.out.println();
        System.out.println("Requirements:");
        System.out.println("  GraalVM with native-image installed.");
        System.out.println("  Set GRAALVM_HOME or ensure native-image is in PATH.");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  relangc program.re                Compile to ./program");
        System.out.println("  relangc program.re -o myapp       Compile to ./myapp");
        System.out.println("  relangc -v program.re             Compile with verbose output");
    }

    public static class CompilationException extends Exception {
        public CompilationException(String message) {
            super(message);
        }
    }
}
