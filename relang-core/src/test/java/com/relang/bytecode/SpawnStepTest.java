package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.ChildReported;
import com.relang.execution.ExecutionProtocol.Cancel;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpawnStepTest {
    @Test
    void checksCreationIdentityBoundArgumentsAndReportKindAcrossRestarts() throws Exception {
        var bytes = StepProgram.compile("""
                fn child(n: Int = 7) = n + 1
                await spawn child()
                """);
        var program = StepProgram.load(bytes);
        var parent = program.step(StepRequest.newBuilder().setStart("parent").build()).getState();
        var command = parent.getOperations(0).getCommand();
        assertTrue(command.getIsSpawn());
        var id = command.getOperationId();
        var start = StepProtocol.childStart(parent, id, 100);
        assertEquals(7, start.getArguments(0).getLongValue());
        assertThrows(StepException.class, () -> program.step(start.toBuilder().clearArguments().build()));
        assertThrows(StepException.class, () -> program.step(start.toBuilder().setStart("wrong").build()));
        var child = StepProgram.load(bytes).step(start).getState();
        assertEquals(8, child.getResult().getLongValue());
        assertThrows(StepException.class, () -> program.step(StepRequest.newBuilder().setState(parent)
                .setCompletion(Completion.newBuilder().setOperationId(id).setValue(child.getResult())).build()));
        assertThrows(StepException.class, () -> program.step(StepProtocol.request(parent,
                new ChildReported(id, StateValueCodec.toProto("bad"), null, null), 101)));
        var report = StepProtocol.request(parent, new ChildReported(id, child.getResult(), null, null), 102);
        var done = StepProgram.load(bytes).step(report).getState();
        assertEquals(child.getResult(), done.getResult());
        program.validate(done);
        assertThrows(StepException.class, () -> StepProtocol.childStart(done, id, 103));
    }

    @Test
    void wrapsForwardedFailuresWithoutRewritingTheirOrigin() throws Exception {
        var program = StepProgram.load(StepProgram.compileModule("forward", """
                fn relay(problem: Failure): Failure = problem
                fn run(problem: Failure): !Int { await spawn relay(problem) catch return; 1 }
                """, "forward.run"));
        var original = ReLangFailure.dispatch("upstream", "op", 1, "read", "offline");
        var parent = program.step(StepRequest.newBuilder().setStart("parent")
                .addArguments(StateValueCodec.toProto(original)).build()).getState();
        var id = parent.getOperations(0).getCommand().getOperationId();
        var child = program.step(StepProtocol.childStart(parent, id, 2)).getState();
        var result = program.step(StepProtocol.request(parent,
                new ChildReported(id, child.getResult(), null, null), 3)).getState();
        var failure = (ReLangFailure) StateValueCodec.fromProto(result.getResult(), null);
        assertEquals("FunctionFailed", failure.getMessage());
        assertEquals(id, failure.member("childExecutionId"));
        assertEquals(original, failure.member("cause"));
        program.validate(result);
    }

    @Test
    void parentCancellationOnlyAppliesToChildExecutions() throws Exception {
        var program = StepProgram.load(StepProgram.compile("""
                fn child(): Int { await dispatch("read", 1); 1 }
                await spawn child()
                """));
        var parent = program.step(StepRequest.newBuilder().setStart("parent").build()).getState();
        var id = parent.getOperations(0).getCommand().getOperationId();
        var cancel = new Cancel(true);
        assertThrows(StepException.class, () -> program.step(StepProtocol.request(parent, cancel, 2)));
        var child = program.step(StepProtocol.childStart(parent, id, 2)).getState();
        var event = StepProtocol.request(child, cancel, 3);
        assertEquals(cancel, StepProtocol.event(event));
        var stopped = program.step(event).getState();
        assertTrue(stopped.hasCanceled());
        assertEquals("parent", stopped.getOperations(0).getCancellationReason());
        program.validate(stopped);
    }

    @Test
    void namedChildrenCanShareAQualifiedNameWithAnAction() throws Exception {
        var bundle = new com.relang.module.ModuleBundle("main", java.util.Map.of(
                "main", "import * as h from http\nfn run(): !Int = await spawn h.get(42)",
                "http", "fn get(x: Int): Int = x"));
        var program = StepProgram.load(StepProgram.compileModule(bundle, "main.run"));
        var parent = program.step(StepRequest.newBuilder().setStart("parent").build()).getState();
        program.validate(parent);
        var command = parent.getOperations(0).getCommand();
        assertEquals("http.get", command.getAction());
        assertTrue(command.getIsSpawn());
        var id = command.getOperationId();
        var child = program.step(StepProtocol.childStart(parent, id, 2)).getState();
        var result = program.step(StepProtocol.request(parent,
                new ChildReported(id, child.getResult(), null, null), 3)).getState();
        assertEquals(42, result.getResult().getLongValue());
        program.validate(result);
    }

    @Test
    void distinguishesTerminalReportsAndPreservesFirstResolution() throws Exception {
        var program = StepProgram.load(StepProgram.compile("fn child() = 1\nawait spawn child()"));
        var parent = program.step(StepRequest.newBuilder().setStart("parent").build()).getState();
        var id = parent.getOperations(0).getCommand().getOperationId();
        var panic = new ChildReported(id, null, com.relang.nodes.PanicRecords.id(id), null);
        var canceled = new ChildReported(id, null, null, 2L);
        var panicked = program.step(StepProtocol.request(parent, panic, 10)).getState();
        var failure = (ReLangFailure) StateValueCodec.fromProto(panicked.getResult(), null);
        assertEquals("FunctionPanicked", failure.getMessage());
        assertEquals(com.relang.nodes.PanicRecords.id(id), failure.member("panicId"));
        assertEquals(panicked, program.step(StepProtocol.request(panicked, canceled, 11)).getState());
        var result = program.step(StepProtocol.request(parent, canceled, 12)).getState();
        assertEquals("FunctionCanceled", ((ReLangFailure) StateValueCodec.fromProto(result.getResult(), null)).getMessage());
    }
}
