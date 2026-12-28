package com.relang.docs;

import com.relang.bytecode.StepProgram;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.parser.ModuleSource;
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
import java.util.Map;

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
        collect(Path.of("../relang-compiler/README.md"), tests);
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

    private Source program(String source) throws IOException {
        var header = source.lines().findFirst().orElseThrow();
        if (!header.startsWith("// Module: ")) return Source.create("relang", source);
        var launch = header.substring("// Module: ".length()).split(" ", 2);
        var entry = launch[0];
        assertTrue(entry.lastIndexOf('.') > 0, "Expected a qualified module entry");
        var module = entry.substring(0, entry.lastIndexOf('.'));
        var args = launch.length == 1 ? "[]" : launch[1];
        var files = source.split("(?m)^// File: ", -1);
        if (files.length == 1) return ModuleLaunch.prepare(module, source, entry, args);

        assertEquals(header, files[0].stripTrailing(), "The first file marker must follow the entry");
        var root = Files.createTempDirectory(temp, "modules");
        for (int i = 1; i < files.length; i++) {
            var parts = files[i].split("\\n", 2);
            assertTrue(parts.length == 2 && parts[0].endsWith(".relang"), "Expected a .relang file and its source");
            var name = parts[0].substring(0, parts[0].length() - ".relang".length()).replace('/', '.');
            ModuleSource.validateName(name);
            assertEquals(ModuleBundle.path(name), parts[0]);
            var path = root.resolve(parts[0]);
            Files.createDirectories(path.getParent());
            Files.writeString(Files.createFile(path), parts[1]);
        }
        ModuleSource.validateName(module);
        var bundle = ModuleBundle.load(root, root.resolve(ModuleBundle.path(module)), Map.of());
        assertEquals(files.length - 1, bundle.sources().size(), "Example has an unused source file");
        return ModuleLaunch.prepare(bundle, entry, args);
    }

    private void verify(String source, String expectation) throws IOException {
        var program = program(source);
        var resumes = java.util.regex.Pattern.compile("// After (?:(\\d+) resumes|resume): (.*)").matcher(expectation);
        if (resumes.matches()) {
            int count = resumes.group(1) == null ? 1 : Integer.parseInt(resumes.group(1));
            assertTrue(count > 0);
            var directory = Files.createTempDirectory(temp, "checkpoint");
            var store = new CheckpointStore(directory.resolve("run.json"), "json");
            var run = new DurableWorker(store, program).run(null);
            for (int i = 0; i < count; i++) {
                assertFalse(run.state().closed());
                assertNull(run.state().getAwaitedHandleId());
                var restarted = new DurableWorker(store, program);
                run = restarted.run(restarted.load());
            }
            assertTrue(run.state().closed());
            assertEquals(resumes.group(2), String.valueOf(run.state().terminalResult()));
        } else if (expectation.startsWith("// After B=20, A=10: ")) {
            var stepProgram = StepProgram.load(StepProgram.compile(source));
            var start = stepProgram.step(StepRequest.newBuilder().setStart("job-1").setNowMillis(123).build());
            assertEquals(2, start.getCommandsCount());
            var state = start.getState();
            for (int i : List.of(1, 0)) {
                assertTrue(state.hasCheckpoint());
                var command = start.getCommands(i);
                assertEquals("load", command.getAction());
                assertEquals(i + 1, command.getArgument().getLongValue());
                var reply = Completion.newBuilder().setOperationId(command.getOperationId())
                        .setValue(LocalValue.newBuilder().setLongValue((i + 1) * 10L));
                var step = stepProgram.step(StepRequest.newBuilder().setState(state)
                        .setNowMillis(i == 1 ? 456 : 789).setCompletion(reply).build());
                assertEquals(0, step.getCommandsCount());
                state = step.getState();
            }
            assertTrue(state.hasResult());
            assertEquals(expectation, "// After B=20, A=10: " + state.getResult().getLongValue());
        } else {
            try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
                if (expectation.startsWith("// Error: ")) {
                    var error = assertThrows(PolyglotException.class, () -> context.eval(program));
                    var code = expectation.substring("// Error: ".length());
                    assertTrue(error.getMessage().contains("[" + code + "]"), error::getMessage);
                } else {
                    assertTrue(expectation.startsWith("// Result: "), "Missing expected result");
                    assertEquals(expectation, "// Result: " + context.eval(program));
                }
            }
        }
    }
}
