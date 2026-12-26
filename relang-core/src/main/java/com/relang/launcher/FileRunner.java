package com.relang.launcher;

import com.relang.nodes.CheckpointStore;
import com.relang.nodes.DurableWorker;
import com.relang.nodes.SuspendedResult;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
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
            String stateFormat
    ) {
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
            builder.allowExperimentalOptions(true)
                   .option("inspect", "true")
                   .option("inspect.Port", String.valueOf(config.inspectPort()));
            System.out.println("Debugger listening on port " + config.inspectPort());
            System.out.println("Connect Chrome DevTools to: chrome://inspect");
        }

        try {
            var source = Source.newBuilder("relang", file).build();
            return execute(source, builder, config.stateIn(), config.stateOut(), config.stateFormat());
        } catch (IOException e) {
            System.err.println("Error reading file: " + e.getMessage());
            return ExitCodes.ERROR;
        }
    }

    /** The native interpreter and compiled programs share the same fenced checkpoint protocol. */
    public static int execute(Source source, Context.Builder builder, String input, String output, String format) {
        try {
            var backend = System.getProperty("polyglot.relang.Backend", "ast");
            var loaded = input == null ? null : new CheckpointStore(Path.of(input), format).read();
            if (output != null) {
                var store = new CheckpointStore(Path.of(output), format);
                var worker = new DurableWorker(store, source, backend);
                if (loaded != null && !Path.of(input).toAbsolutePath().normalize().equals(Path.of(output).toAbsolutePath().normalize())) {
                    loaded.state().verify(source.getCharacters().toString(), backend, com.relang.nodes.ResumableState.DEFAULT_BINDINGS);
                    store.commit(null, loaded.state());
                } else if (loaded == null && Files.exists(Path.of(output))) {
                    throw new IOException("State file already exists. Use --state-in to resume.");
                }
                var state = worker.run(loaded, builder).state();
                if (!state.closed()) {
                    System.out.println("State saved to: " + output);
                    return ExitCodes.SUSPENDED;
                }
                System.out.println("Result: " + state.terminalResult());
                return ExitCodes.OK;
            }
            try (var context = builder.build()) {
                if (loaded != null) {
                    var state = loaded.state();
                    state.verify(source.getCharacters().toString(), backend, com.relang.nodes.ResumableState.DEFAULT_BINDINGS);
                    if (state.closed()) {
                        System.out.println("Result: " + state.terminalResult());
                        return ExitCodes.OK;
                    }
                    if (state.getAwaitableTable().blocked()) return ExitCodes.SUSPENDED;
                    context.getPolyglotBindings().putMember("resumeState", new SuspendedResult(state));
                }
                var result = context.eval(source);
                if (result.isHostObject() && result.asHostObject() instanceof SuspendedResult) return ExitCodes.SUSPENDED;
                if (!result.isNull()) System.out.println("Result: " + result);
                return ExitCodes.OK;
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Error: " + e.getMessage());
            return ExitCodes.ERROR;
        }
    }
}
