package com.relang.compiler;

import com.relang.launcher.FileRunner;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Generic runner for compiled ReLang executables.
 * The source code is embedded as a resource and executed at runtime.
 */
public class EmbeddedRunner {

    // Exit codes following sysexits.h conventions
    public static final int EX_OK = 0;
    public static final int EX_ERROR = 1;
    public static final int EX_TEMPFAIL = 75;  // Suspended at checkpoint

    private static final String EMBEDDED_SOURCE_RESOURCE = "/embedded_source.re";

    public static void main(String[] args) {
        String stateIn = null;
        String stateOut = null;
        String stateFormat = "json";

        // Parse arguments
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--state-in":
                    if (i + 1 < args.length) {
                        stateIn = args[++i];
                    }
                    break;
                case "--state-out":
                    if (i + 1 < args.length) {
                        stateOut = args[++i];
                    }
                    break;
                case "--state-format":
                    if (i + 1 < args.length) {
                        stateFormat = args[++i];
                        if (!stateFormat.equals("json") && !stateFormat.equals("protobuf")) {
                            System.err.println("Invalid state format: " + stateFormat);
                            System.err.println("Valid formats: json, protobuf");
                            System.exit(EX_ERROR);
                        }
                    }
                    break;
                case "--help":
                case "-h":
                    printHelp();
                    return;
                default:
                    if (args[i].startsWith("-")) {
                        System.err.println("Unknown option: " + args[i]);
                        System.exit(EX_ERROR);
                    }
                    break;
            }
        }

        int exitCode = run(stateIn, stateOut, stateFormat);
        System.exit(exitCode);
    }

    private static int run(String stateIn, String stateOut, String stateFormat) {
        // Load embedded source
        String sourceCode;
        try {
            sourceCode = loadEmbeddedSource();
        } catch (IOException e) {
            System.err.println("Error loading embedded source: " + e.getMessage());
            return EX_ERROR;
        }

        var source = Source.newBuilder("relang", sourceCode, "embedded.re").buildLiteral();
        var builder = Context.newBuilder("relang").allowAllAccess(true).option("engine.WarnInterpreterOnly", "false");
        return FileRunner.execute(source, builder, stateIn, stateOut, stateFormat);
    }

    private static String loadEmbeddedSource() throws IOException {
        try (InputStream is = EmbeddedRunner.class.getResourceAsStream(EMBEDDED_SOURCE_RESOURCE)) {
            if (is == null) {
                throw new IOException("Embedded source not found");
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append("\n");
                }
                return sb.toString();
            }
        }
    }

    private static void printHelp() {
        System.out.println("Compiled ReLang program");
        System.out.println();
        System.out.println("Usage: <program> [options]");
        System.out.println();
        System.out.println("Options:");
        System.out.println("  --state-in <file>     Load execution state before running");
        System.out.println("  --state-out <file>    Save state when checkpoint is hit");
        System.out.println("  --state-format <fmt>  State format: json (default) | protobuf");
        System.out.println("  --help, -h            Show this help");
        System.out.println();
        System.out.println("Exit codes:");
        System.out.println("  0   Program completed successfully");
        System.out.println("  1   Runtime or parse error");
        System.out.println("  75  Suspended at checkpoint (state saved)");
    }
}
