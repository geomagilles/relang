package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.source.Source;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.ResumableState;
import com.relang.parser.ReLangTypeChecker;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.function.Consumer;

/** Standalone entry point shared by the child JVM and the Native Image executable. */
public final class BytecodeRunner {
    public static void main(String[] args) throws IOException {
        var dir = Path.of(args[0]);
        var file = dir.resolve("state.pb");
        boolean start = args[1].equals("start");
        var source = Files.readString(dir.resolve("program.re"));
        // The instrumented probe owns its effect trace and exercises the semantic codec directly.
        var state = start ? new ResumableState() : ResumableState.fromProtoBytes(Files.readAllBytes(file));
        if (!start) {
            state.verify(source, ResumableState.DEFAULT_BINDINGS);
            var handle = state.getAwaitableTable().get(state.getAwaitedHandleId());
            if (!handle.operation().name().equals("quote")) throw new IllegalStateException("Unexpected operation");
            handle.resolve(Long.parseLong(args[1]));
        }
        var program = probe(source, state, value -> {
            try {
                Files.writeString(dir.resolve("effects.log"), value + "\n",
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        var result = start ? program.start() : program.resume(state);
        if (result instanceof ContinuationResult) {
            Files.write(file, program.capture(result, state).toProtoBytes());
        } else {
            Files.writeString(dir.resolve("result"), result.toString());
        }
    }

    // Type-check the probe like any other function, then replace just its target to record external effects.
    static BytecodeProgram probe(String source, ResumableState state, Consumer<Object> effect) {
        var input = Source.newBuilder("relang", source + "\nfn effect(x: Int): Int { return x; }", "program.re").build();
        var checked = ReLangTypeChecker.parseAndCheck(input);
        var program = BytecodeCompiler.compile(null, BytecodeLowering.lower(checked));
        var roots = new HashMap<>(program.roots());
        roots.put("effect", new RootNode(null) {
            @Override
            public Object execute(VirtualFrame frame) {
                var value = frame.getArguments()[2];
                effect.accept(value);
                return value;
            }
        }.getCallTarget());
        var handles = state.getAwaitableTable();
        return new BytecodeProgram(source, new BytecodeCompiler.Program(roots, program.points(), program.declarations()),
                handles == null ? new AwaitableTable() : handles);
    }
}
