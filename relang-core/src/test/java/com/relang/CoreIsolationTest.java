package com.relang;

import com.relang.bytecode.StepProgram;
import com.relang.proto.StepProtos.StepRequest;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CoreIsolationTest {
    @Test
    void compilesAndExecutesWithoutManagedHostClasses() throws IOException {
        for (var name : List.of("com.relang.ReLangLauncher", "com.relang.launcher.FileRunner",
                "com.relang.nodes.DurableWorker", "com.relang.nodes.CheckpointStore", "com.relang.proto.RunnerProtos")) {
            assertThrows(ClassNotFoundException.class, () -> Class.forName(name, false, getClass().getClassLoader()), name);
        }
        assertNull(getClass().getResource("/runner_journal.proto"));
        var program = StepProgram.load(StepProgram.compile("1 + 2;"));
        var response = program.step(StepRequest.newBuilder().setStart("isolated").build());
        assertEquals(3, response.getState().getResult().getLongValue());
        assertTrue(response.getCommandsList().isEmpty());
    }
}
