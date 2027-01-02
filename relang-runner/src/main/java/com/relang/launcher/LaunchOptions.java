package com.relang.launcher;

import java.util.HashSet;

/** Runtime options shared by the interpreter and compiled programs. */
public final class LaunchOptions {
    private LaunchOptions() {}

    public record Inspection(String path, String format) {}

    /** A separate command, with no executable target or writer options. */
    public static Inspection inspection(String[] args) {
        String path = null;
        String format = null;
        var usage = "Usage: relang --inspect-state <file> [--state-format json|protobuf]";
        for (int i = 0; i < args.length; i += 2) {
            if (i + 1 == args.length) throw new IllegalArgumentException(usage);
            var value = args[i + 1];
            if (value.isBlank() || value.startsWith("-")) throw new IllegalArgumentException(usage);
            if (args[i].equals("--inspect-state") && path == null) path = value;
            else if (args[i].equals("--state-format") && format == null
                    && (value.equals("json") || value.equals("protobuf"))) format = value;
            else throw new IllegalArgumentException(usage);
        }
        if (path == null) throw new IllegalArgumentException(usage);
        return new Inspection(path, format == null ? "json" : format);
    }

    /** Returns null for a help request. Compiled programs already have a fixed entry. */
    public static FileRunner.Config parse(String[] args, boolean embedded) {
        return parse(args, embedded, "--step");
    }

    public static FileRunner.Config parseStep(String[] args) {
        return parse(args, false, "--request");
    }

    private static FileRunner.Config parse(String[] args, boolean embedded, String stepOption) {
        String root = null;
        String entry = null;
        String arguments = null;
        boolean inspect = false;
        boolean trace = false;
        Integer inspectPort = null;
        String filePath = null;
        String stateIn = null;
        String stateOut = null;
        String stateFormat = null;
        String stepRequest = null;
        String start = null;
        String event = null;

        var seen = new HashSet<String>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].startsWith("--") && !seen.add(args[i])) {
                throw new IllegalArgumentException("Expected one " + args[i]);
            }
            if (embedded && switch (args[i]) {
                case "--inspect", "--inspect.port", "--root", "--entry" -> true;
                default -> false;
            }) throw new IllegalArgumentException("Unknown option: " + args[i]);
            switch (args[i]) {
                case "--trace" -> trace = true;
                case "--inspect" -> inspect = true;
                case "--inspect.port" -> {
                    if (i + 1 == args.length) throw new IllegalArgumentException("Missing port for --inspect.port");
                    var port = args[++i];
                    try {
                        inspectPort = Integer.parseInt(port);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Invalid port for --inspect.port: " + port);
                    }
                }
                case "--step", "--request" -> {
                    if (!args[i].equals(stepOption)) throw new IllegalArgumentException("Unknown option: " + args[i]);
                    stepRequest = value(args, i++);
                }
                case "--input" -> start = value(args, i++);
                case "--event" -> event = value(args, i++);
                case "--state-in" -> stateIn = value(args, i++);
                case "--state-out" -> stateOut = value(args, i++);
                case "--state-format" -> stateFormat = value(args, i++);
                case "--root" -> root = value(args, i++);
                case "--entry" -> entry = value(args, i++);
                case "--args" -> arguments = value(args, i++);
                case "--help", "-h" -> {
                    return null;
                }
                default -> {
                    if (embedded || args[i].startsWith("-")) throw new IllegalArgumentException("Unknown option: " + args[i]);
                    if (filePath != null) throw new IllegalArgumentException("Multiple input files specified");
                    filePath = args[i];
                }
            }
        }
        if (!embedded && filePath == null && args.length != 0) throw new IllegalArgumentException("Missing input file");
        if (trace && stateOut == null) throw new IllegalArgumentException("--trace requires --state-out");
        if (stepRequest != null && (stateIn != null || stateOut != null || stateFormat != null
                || start != null || event != null || arguments != null || inspect || inspectPort != null)) {
            throw new IllegalArgumentException(stepOption + " cannot be combined with state, arguments or inspector options");
        }
        if (stateIn != null) {
            if (start != null || event == null || stateOut == null) {
                throw new IllegalArgumentException("--state-in requires --event and --state-out. Use relang --inspect-state for a read-only summary.");
            }
        } else if (event != null) {
            throw new IllegalArgumentException("--event requires --state-in and --state-out");
        } else if ((start == null) != (stateOut == null)) {
            throw new IllegalArgumentException("Starting a managed execution requires --input and --state-out");
        }
        if (stateFormat == null) stateFormat = "json";
        if (!stateFormat.equals("json") && !stateFormat.equals("protobuf")) {
            throw new IllegalArgumentException("Invalid state format: " + stateFormat);
        }
        return new FileRunner.Config(filePath, inspect, inspectPort == null ? 4711 : inspectPort,
                stateIn, stateOut, stateFormat, root, entry, arguments, stepRequest, trace, start == null ? event : start);
    }

    public static String value(String[] args, int index) {
        if (index + 1 == args.length || args[index + 1].startsWith("-") || args[index + 1].isBlank()) {
            throw new IllegalArgumentException("Missing value for " + args[index]);
        }
        return args[index + 1];
    }
}
