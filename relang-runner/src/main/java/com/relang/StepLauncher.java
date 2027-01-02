package com.relang;

import com.relang.launcher.ExitCodes;
import com.relang.launcher.FileRunner;
import com.relang.launcher.LaunchOptions;

/** A single framed Core request. Never fall back to the REPL or managed execution. */
public final class StepLauncher {
    private StepLauncher() {}

    public static void main(String[] args) {
        try {
            for (int i = 0; i < args.length; i++) {
                if (args[i].equals("--request")) args[i] = "--step";
            }
            var config = LaunchOptions.parse(args, false);
            if (config == null) {
                System.out.println("Usage: relang-step FILE --request PATH [--root DIR] [--entry NAME]");
                return;
            }
            if (config.stepRequest() == null) throw new IllegalArgumentException("Expected --request PATH");
            System.exit(FileRunner.run(config));
        } catch (IllegalArgumentException error) {
            System.err.println(error.getMessage());
            System.exit(ExitCodes.ERROR);
        }
    }
}
