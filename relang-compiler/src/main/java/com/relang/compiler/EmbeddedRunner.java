package com.relang.compiler;

import com.relang.launcher.FileRunner;
import com.relang.launcher.LaunchOptions;
import com.relang.launcher.LaunchTarget;
import com.relang.module.ModuleBundle;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Generic runner for compiled ReLang executables.
 * Loads embedded source or a compiled step module from the executable resource.
 */
public class EmbeddedRunner {

    // Exit codes following sysexits.h conventions
    public static final int EX_OK = 0;
    public static final int EX_ERROR = 1;
    public static final int EX_TEMPFAIL = 75;  // Execution suspended

    public static void main(String[] args) {
        try {
            var config = LaunchOptions.parse(args, true);
            if (config == null) {
                printHelp();
                return;
            }
            System.exit(run(config));
        } catch (IOException | RuntimeException e) {
            System.exit(FileRunner.report(e));
        }
    }

    private static int run(FileRunner.Config config) throws IOException {
        var resource = EmbeddedRunner.class.getResourceAsStream("/embedded_source.re");
        if (resource == null) throw new IOException("Embedded source not found");
        try (var data = new DataInputStream(resource)) {
            if (data.readBoolean()) {
                if (config.stepRequest() == null) throw new IOException("This program requires --step <request.pb>");
                var name = data.readUTF();
                return FileRunner.executeStep(config.stepRequest(), data.readAllBytes(), name.isEmpty() ? null : name);
            }
            if (config.stepRequest() != null) throw new IOException("Recompile with relangc --step");
            var entry = data.readBoolean() ? data.readUTF() : null;
            // Keep the exact script text or bundle, including line endings, for resume checks.
            var text = new String(data.readAllBytes(), StandardCharsets.UTF_8);
            var source = entry == null
                    ? LaunchTarget.prepareScript(Source.newBuilder("relang", text, "embedded.re").buildLiteral(), config.arguments())
                    : new LaunchTarget(ModuleBundle.decode(text), entry).prepareModule(config);
            var builder = Context.newBuilder("relang").allowAllAccess(true).option("engine.WarnInterpreterOnly", "false");
            return FileRunner.execute(source, builder, config);
        }
    }

    private static void printHelp() {
        System.out.println("Compiled ReLang program");
        System.out.println();
        System.out.println("Usage: <program> [options]");
        System.out.println();
        System.out.println("Options:");
        System.out.println("  --args <json>         Module arguments as a JSON array (default: [])");
        System.out.println("  --step <file>         Submit one protobuf StepRequest to a step program");
        System.out.println("  --input <json|file>   Start a managed execution (requires --state-out)");
        System.out.println("  --event <json|file>   Deliver one event (requires --state-in and --state-out)");
        System.out.println("  --state-in <file>     Load state for the supplied event");
        System.out.println("  --state-out <file>    Save state when execution suspends");
        System.out.println("  --state-format <fmt>  State format: json (default) | protobuf");
        System.out.println("  --trace               Trace managed transitions to stderr (requires --state-out)");
        System.out.println("  --help, -h            Show this help");
        System.out.println();
        System.out.println("Exit codes:");
        System.out.println("  0   Program completed, was canceled or --step returned a response (including a wait)");
        System.out.println("  1   Runtime or parse error");
        System.out.println("  75  Execution suspended outside --step mode (use --state-out to save)");
    }
}
