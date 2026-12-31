package com.relang.conformance;

import com.relang.bytecode.StepWire;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Send exactly one raw step to a fresh process. */
record StepProcess(ProcessBuilder builder, Path input, Path output, Path errors) {
    static StepProcess create(List<String> launcher, Path work) {
        var input = work.resolve("request.pb");
        var output = work.resolve("response.pb");
        var errors = work.resolve("stderr.txt");
        var command = new ArrayList<>(launcher);
        command.addAll(List.of("--step", input.toString()));
        var builder = new ProcessBuilder(command).redirectOutput(output.toFile()).redirectError(errors.toFile());
        return new StepProcess(builder, input, output, errors);
    }

    StepResponse send(StepRequest.Builder request) throws Exception {
        Files.write(input, StepWire.request(request.build()));
        var process = builder.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Step process timed out");
        }
        if (process.exitValue() != 0) throw new AssertionError(Files.readString(errors));
        return StepWire.response(Files.readAllBytes(output));
    }
}
