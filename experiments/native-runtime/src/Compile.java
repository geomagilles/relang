package com.relang.bytecode;

import java.nio.file.Files;
import java.nio.file.Path;

public final class Compile {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected input.re output.rbc");
        var program = BytecodeCompiler.compile(Files.readString(Path.of(args[0])));
        var bytes = ModuleFile.encode(program);
        var module = ModuleFile.decode(bytes);
        Files.write(Path.of(args[1]), bytes);
        System.out.printf("%s  %d bytes  %s%n", args[1], bytes.length, module.id());
    }
}
