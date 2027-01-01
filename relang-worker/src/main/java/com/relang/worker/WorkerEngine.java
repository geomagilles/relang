package com.relang.worker;

import com.relang.bytecode.StepProgram;
import com.relang.nodes.IntegerLimits;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StartRecord;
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

    String moduleId() {
        return program.id();
    }

    /** Reconstruct the admission record for a standalone panic without stepping a second time. */
    StepState initialPosition(StepRequest start) {
        var state = StepState.newBuilder().setModuleId(moduleId()).setExecutionId(start.getStart())
                .setCreatedAt(start.getNowMillis()).setRandomCounter(0).addAllBlockers(start.getBlockersList())
                .setIntegerProfile(start.hasIntegerProfile() ? start.getIntegerProfile() : IntegerLimits.defaults())
                .setStart(StartRecord.newBuilder().addAllArguments(start.getArgumentsList()));
        if (start.hasChild()) state.setChild(start.getChild());
        return state.build();
    }

    /** Check the stored position against this deployment without evaluating guest code. */
    public void validate(StepState state) {
        program.validate(state);
    }

    void validateReply(Completion reply, StepState state) {
        var target = state.getOperationsList().stream()
                .filter(op -> op.getCommand().getOperationId().equals(reply.getOperationId()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown operation"));
        program.validateReply(reply, state, target.getCommand());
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
