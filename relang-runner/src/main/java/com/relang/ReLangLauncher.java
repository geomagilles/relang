package com.relang;

import com.relang.launcher.ExitCodes;
import com.relang.launcher.FileRunner;
import com.relang.launcher.LaunchOptions;
import com.relang.launcher.Repl;
import com.relang.nodes.StateInspection;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Main entry point for the ReLang interpreter.
 * Dispatches to REPL or file execution based on command-line arguments.
 */
public class ReLangLauncher {

    /** @deprecated Use {@link ExitCodes#OK} instead. */
    @Deprecated(forRemoval = true)
    public static final int EX_OK = ExitCodes.OK;

    /** @deprecated Use {@link ExitCodes#ERROR} instead. */
    @Deprecated(forRemoval = true)
    public static final int EX_ERROR = ExitCodes.ERROR;

    /** @deprecated Use {@link ExitCodes#SUSPENDED} instead. */
    @Deprecated(forRemoval = true)
    public static final int EX_TEMPFAIL = ExitCodes.SUSPENDED;

    public static void main(String[] args) {
        try {
            if (Arrays.asList(args).contains("--inspect-state")) {
                System.exit(inspect(LaunchOptions.inspection(args)));
                return;
            }
            var config = LaunchOptions.parse(args, false);
            if (config == null) {
                printHelp();
                return;
            }
            if (config.filePath() == null) {
                Repl.run();
            } else {
                System.exit(FileRunner.run(config));
            }
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(ExitCodes.ERROR);
        }
    }

    private static int inspect(LaunchOptions.Inspection options) {
        try {
            var summary = StateInspection.read(Path.of(options.path()), options.format());
            System.out.println(summary);
            return System.out.checkError() ? ExitCodes.ERROR : ExitCodes.OK;
        } catch (IOException e) {
            // The read-only store translates validation failures into fixed diagnostics.
            System.err.println("Error: " + e.getMessage());
        } catch (RuntimeException e) {
            System.err.println("Error: Damaged checkpoint");
        }
        return ExitCodes.ERROR;
    }

    private static void printHelp() {
        System.out.println("""
                ReLang - A resumable programming language

                Usage: relang [options] [file.re | file.relang]
                       relang --inspect-state <file> [--state-format json|protobuf]

                Options:
                  --root <dir>          Module root (default: source directory)
                  --entry <name>        Qualified function (default: <module>.main)
                  --args <json>         Module arguments as a JSON array (default: [])
                  --step <file>         Submit one protobuf StepRequest and write a StepResponse to stdout
                  --input <json|file>   Start a managed execution (requires --state-out)
                  --event <json|file>   Deliver one event (requires --state-in and --state-out)
                  --state-in <file>     Load state for the supplied event
                  --state-out <file>    Save state when execution suspends
                  --state-format <fmt>  State format: json (default) | protobuf
                  --trace               Trace managed transitions to stderr (requires --state-out)
                  --inspect-state <file>  Print a read-only JSON summary of a managed checkpoint
                  --inspect             Enable Chrome DevTools debugger
                  --inspect.port <p>    Inspector port (default 4711, use 0 for a free port)
                  --help, -h            Show this help

                Exit codes:
                  0   Program completed, was canceled, inspection succeeded or --step returned a response (including a wait)
                  1   Runtime or parse error
                  75  Execution suspended outside --step mode (use --state-out to save)

                Examples:
                  relang --entry orders.total --args '[1,2.0]' orders.relang
                  relang program.re                          Run a file
                  relang program.re --input start.json --state-out state.json
                  relang program.re --state-in state.json --event event.json --state-out state.json
                  relang --inspect prog.re                   Run with Chrome DevTools
                  relang                                     Start REPL""");
    }
}
