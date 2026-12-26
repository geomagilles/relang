package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.relang.nodes.ResumableState;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Standalone entry point shared by the child JVM and the Native Image executable. */
public final class BytecodeRunner {
    public static void main(String[] args) throws IOException {
        var dir = Path.of(args[0]);
        var file = dir.resolve("state.pb");
        var program = new BytecodeProgram(Files.readString(dir.resolve("program.re")), value -> {
            try {
                Files.writeString(dir.resolve("effects.log"), value + "\n",
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        boolean start = args[1].equals("start");
        var state = start ? new ResumableState() : ResumableState.fromProtoBytes(Files.readAllBytes(file));
        var result = start ? program.start() : program.resume(state, Long.parseLong(args[1]));
        if (result instanceof ContinuationResult) {
            Files.write(file, program.capture(result, state).toProtoBytes());
        } else {
            Files.writeString(dir.resolve("result"), result.toString());
        }
    }
}
