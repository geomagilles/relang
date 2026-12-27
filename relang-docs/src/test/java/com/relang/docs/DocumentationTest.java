package com.relang.docs;

import com.relang.bytecode.StepProgram;
import com.relang.nodes.CheckpointStore;
import com.relang.nodes.DurableWorker;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DocumentationTest {
    @TempDir Path temp;

    @TestFactory
    List<DynamicTest> examples() throws IOException {
        var tests = new ArrayList<DynamicTest>();
        try (var topics = Files.walk(Path.of("topics"))) {
            for (var file : topics.filter(p -> p.toString().endsWith(".md")).sorted().toList()) {
                collect(file, tests);
            }
        }
        assertFalse(tests.isEmpty(), "No ReLang examples in Writerside topics");
        collect(Path.of("../README.md"), tests);
        collect(Path.of("../relang-core/README.md"), tests);
        return tests;
    }

    private void collect(Path file, List<DynamicTest> tests) throws IOException {
        var lines = Files.readAllLines(file);
        for (int i = 0; i < lines.size(); i++) {
            if (!lines.get(i).strip().equals("```relang")) continue;
            var name = file + ":" + (i + 1);
            int start = ++i;
            while (i < lines.size() && !lines.get(i).strip().equals("```")) i++;
            assertTrue(i < lines.size() && i > start, name + " empty or unclosed program");
            var source = String.join("\n", lines.subList(start, i));
            var expectation = lines.get(i - 1).strip();
            tests.add(DynamicTest.dynamicTest(name, () -> verify(source, expectation)));
        }
    }

    private void verify(String source, String expectation) throws IOException {
        if (expectation.startsWith("// After resume: ")) {
            var directory = Files.createTempDirectory(temp, "checkpoint");
            var store = new CheckpointStore(directory.resolve("run.json"), "json");
            var program = Source.create("relang", source);
            var first = new DurableWorker(store, program).run(null);
            assertFalse(first.state().closed());
            assertNull(first.state().getAwaitedHandleId());
            var restarted = new DurableWorker(store, program);
            var done = restarted.run(restarted.load());
            assertTrue(done.state().closed());
            assertEquals(expectation, "// After resume: " + done.state().terminalResult());
        } else if (expectation.startsWith("// After B=20, A=10: ")) {
            var program = StepProgram.load(StepProgram.compile(source));
            var start = program.step(StepRequest.newBuilder().setStart("job-1").setNowMillis(123).build());
            assertEquals(2, start.getCommandsCount());
            var state = start.getState();
            for (int i : List.of(1, 0)) {
                assertTrue(state.hasCheckpoint());
                var command = start.getCommands(i);
                assertEquals("load", command.getAction());
                assertEquals(i + 1, command.getArgument().getLongValue());
                var reply = Completion.newBuilder().setOperationId(command.getOperationId())
                        .setValue(LocalValue.newBuilder().setLongValue((i + 1) * 10L));
                var step = program.step(StepRequest.newBuilder().setState(state)
                        .setNowMillis(i == 1 ? 456 : 789).setCompletion(reply).build());
                assertEquals(0, step.getCommandsCount());
                state = step.getState();
            }
            assertTrue(state.hasResult());
            assertEquals(expectation, "// After B=20, A=10: " + state.getResult().getLongValue());
        } else {
            try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
                if (expectation.startsWith("// Error: ")) {
                    var error = assertThrows(PolyglotException.class, () -> context.eval("relang", source));
                    var code = expectation.substring("// Error: ".length());
                    assertTrue(error.getMessage().contains("[" + code + "]"), error::getMessage);
                } else {
                    assertTrue(expectation.startsWith("// Result: "), "Missing expected result");
                    assertEquals(expectation, "// Result: " + context.eval("relang", source));
                }
            }
        }
    }
}
