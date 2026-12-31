package com.relang.launcher;

import com.relang.bytecode.StepException;
import com.relang.bytecode.StepProgram;
import com.relang.bytecode.StepWire;
import com.relang.diagnostics.CliDiagnosticRenderer;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.diagnostics.SourceRange;
import com.relang.proto.ResumableStateProtos.PanicRecord;
import com.relang.nodes.ReLangTypeError;
import com.relang.nodes.CheckpointStore;
import com.relang.nodes.CliEvent;
import com.relang.nodes.DurableWorker;
import com.relang.nodes.SuspendedResult;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * Executes ReLang source files with support for checkpointing and resumption.
 */
public final class FileRunner {

    private FileRunner() {}

    /**
     * Configuration for file execution.
     */
    public record Config(
            String filePath,
            boolean inspect,
            int inspectPort,
            String stateIn,
            String stateOut,
            String stateFormat,
            String root,
            String entry,
            String arguments,
            String stepRequest,
            boolean trace,
            String envelope
    ) {
        public Config(String filePath, boolean inspect, int inspectPort, String stateIn, String stateOut, String stateFormat) {
            this(filePath, inspect, inspectPort, stateIn, stateOut, stateFormat, null, null, null, null, false, null);
        }

        public Config(String filePath) {
            this(filePath, false, 4711, null, null, "json");
        }
    }

    /**
     * Runs a ReLang source file with the given configuration.
     *
     * @param config execution configuration
     * @return exit code (0 = success, 1 = error, 75 = suspended)
     */
    public static int run(Config config) {
        File file = new File(config.filePath());
        if (!file.exists()) {
            System.err.println("File not found: " + config.filePath());
            return ExitCodes.ERROR;
        }

        var builder = Context.newBuilder("relang")
                .allowAllAccess(true)
                .option("engine.WarnInterpreterOnly", "false");

        if (config.inspect()) {
            var port = config.inspectPort();
            // Graal's inspector can wait indefinitely after an asynchronous bind failure.
            // Probe fixed ports first. For port 0 the inspector chooses its own free port.
            if (port != 0) {
                try (var probe = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))) {
                    // Release the socket before the inspector binds.
                } catch (IOException | IllegalArgumentException e) {
                    System.err.println("Cannot start Chrome DevTools inspector on port " + port + ": " + e.getMessage());
                    return ExitCodes.ERROR;
                }
            }
            builder.allowExperimentalOptions(true)
                    .option("inspect", Integer.toString(port));
        }

        try {
            var target = LaunchTarget.resolve(file.toPath(), config.root(), config.entry());
            if (config.stepRequest() != null) {
                return executeStep(config.stepRequest(), target.compileStep(file.toPath()),
                        target.bundle() == null ? config.filePath() : null);
            }
            var source = target.bundle() == null
                    ? LaunchTarget.prepareScript(Source.newBuilder("relang", file).build(), config.arguments())
                    : target.prepareModule(config);
            return execute(source, builder, config);
        } catch (IOException e) {
            System.err.println("Error reading file: " + e.getMessage());
            return ExitCodes.ERROR;
        } catch (RuntimeException e) {
            return report(e);
        }
    }

    /** One RLS3 transaction. The caller owns persistence and dispatch, including on suspension. */
    public static int executeStep(String request, byte[] module, String scriptName) throws IOException {
        try (var input = Files.newInputStream(Path.of(request))) {
            int limit = StepProgram.MAX_REQUEST_BYTES + 8;
            var bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) throw new IOException("Oversized RLS3 step request");
            var response = StepWire.step(StepProgram.load(module), bytes);
            System.out.write(response);
            if (System.out.checkError()) throw new IOException("Cannot write step response");
            return ExitCodes.OK;
        } catch (StepException failure) {
            // The portable script always uses module.re. Only the launcher knows its original name.
            if (scriptName != null && failure.getCause() instanceof ReLangTypeError error && error.getLocation() != null) {
                var section = error.getLocation().getSourceSection();
                if (section != null && section.isAvailable()) {
                    System.err.println(CliDiagnosticRenderer.renderUtf16(error.getDiagnostic(), scriptName,
                            section.getSource().getCharacters().toString()));
                    return ExitCodes.ERROR;
                }
            }
            throw failure;
        }
    }

    /** The native interpreter and compiled programs share the same fenced checkpoint protocol. */
    public static int execute(Source source, Context.Builder builder, Config config) {
        var input = config.stateIn();
        var output = config.stateOut();
        var format = config.stateFormat();
        try {
            if (output != null) {
                if (config.envelope() == null) throw new IllegalArgumentException("Missing explicit input");
                var event = CliEvent.read(config.envelope(), input == null);
                var sourceStore = input == null ? null : new CheckpointStore(Path.of(input), format);
                var loaded = sourceStore == null ? null : sourceStore.read(saved -> {
                    if (!saved.revision().executionId().equals(event.executionId())) {
                        throw new IllegalArgumentException("Event belongs to another execution");
                    }
                    saved.state().verify(source.getCharacters().toString(), com.relang.nodes.ResumableState.DEFAULT_BINDINGS);
                });
                var envelope = event.bind(loaded);
                var destination = stateOutput(Path.of(output));
                var inPlace = loaded != null && Path.of(input).toAbsolutePath().normalize().equals(destination);
                // An acknowledged Start can be retried after a crash between publication and stdout.
                // Only an existing managed store can authenticate that retry.
                var retry = input == null && Files.isRegularFile(
                        destination.resolveSibling(destination.getFileName() + ".inbox"), LinkOption.NOFOLLOW_LINKS);
                if (!inPlace && !retry && !Files.notExists(destination, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("State file already exists. Use --state-in to resume.");
                }
                var store = new CheckpointStore(destination, format);
                var worker = new DurableWorker(store, source);
                if (config.trace()) worker = worker.withTrace(System.err::println);
                if (loaded != null && !inPlace) {
                    sourceStore.copyTo(loaded.revision(), store);
                }
                var state = worker.runExplicit(loaded, envelope, builder).state();
                if (!state.closed()) {
                    System.out.println("State saved to: " + output);
                    return ExitCodes.SUSPENDED;
                }
                if (state.header().hasPanic()) return panic(source, state.header().getPanic());
                System.out.println(state.header().getLifecycle().equals("CANCELED")
                        ? "Canceled" : "Result: " + state.terminalResult());
                return ExitCodes.OK;
            }
            if (input != null || config.envelope() != null) throw new IllegalArgumentException("Missing --state-out");
            try (var context = builder.build()) {
                var result = context.eval(source);
                if (result.isHostObject() && result.asHostObject() instanceof SuspendedResult) return ExitCodes.SUSPENDED;
                if (!result.isNull()) System.out.println("Result: " + result);
                return ExitCodes.OK;
            }
        } catch (IOException | RuntimeException e) {
            return report(e);
        }
    }

    private static int panic(Source source, PanicRecord panic) {
        var message = "Panicked " + panic.getPanicId() + " " + panic.getCode();
        if (panic.hasRecordError()) message += " " + panic.getRecordError();
        if (panic.getModule().equals("module.re") && panic.getEndUtf16() <= source.getLength()) {
            int start = panic.getStartUtf16();
            int last = panic.getEndUtf16() - 1;
            var range = new SourceRange(source.getLineNumber(start), source.getColumnNumber(start) - 1,
                    source.getLineNumber(last), source.getColumnNumber(last));
            var diagnostic = ReLangDiagnostic.error(DiagnosticCodes.RUNTIME_INVALID_OPERATION, message, range);
            System.err.println(CliDiagnosticRenderer.renderUtf16(diagnostic, source.getName(), source.getCharacters().toString()));
        } else {
            System.err.println(message + " at " + panic.getModule() + ":" + panic.getStartUtf16());
        }
        return ExitCodes.ERROR;
    }

    private static Path stateOutput(Path requested) throws IOException {
        var path = requested.toAbsolutePath();
        var parent = path.getParent();
        // CheckpointStore normalizes its path and replaces the leaf when committing.
        if (parent == null || !Files.isSameFile(parent, parent.normalize())) {
            throw new IOException("Ambiguous state output directory: " + requested);
        }
        var destination = path.normalize();
        if (Files.isSymbolicLink(destination)
                || Files.isSymbolicLink(destination.resolveSibling(destination.getFileName() + ".lock"))
                || Files.isSymbolicLink(destination.resolveSibling(destination.getFileName() + ".inbox"))) {
            throw new IOException("State output, inbox and lock must not be symbolic links: " + requested);
        }
        return destination;
    }

    public static int report(Exception e) {
        var message = e.getMessage();
        System.err.println(message != null && message.startsWith("error[") ? message : "Error: " + message);
        return ExitCodes.ERROR;
    }
}
