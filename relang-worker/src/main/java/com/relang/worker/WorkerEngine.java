package com.relang.worker;

import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;

import java.io.IOException;

/** One deployed program. The caller owns persistence and publication of committed commands. */
public final class WorkerEngine {
    private final StepProgram program;

    private WorkerEngine(StepProgram program) {
        this.program = program;
    }

    /** Load trusted compiler output. */
    public static WorkerEngine load(byte[] compiledModule) throws IOException {
        return new WorkerEngine(StepProgram.load(compiledModule));
    }

    /** Check the stored position against this deployment without evaluating guest code. */
    public void validate(StepState state) {
        program.validate(state);
    }

    /** Apply one explicit input. No command may be delivered until its state commits. */
    public StepResponse step(StepRequest request) {
        return program.step(request);
    }

    /** Apply standalone panic evidence to the prior admitted position. */
    public StepState closePanic(StepState previous, StepResponse response) {
        return program.closePanic(previous, response);
    }

    /** Apply detached receipts without reopening a terminal execution. */
    public StepState settleClosed(StepState previous, StepResponse response) {
        return program.settleClosed(previous, response);
    }
}
