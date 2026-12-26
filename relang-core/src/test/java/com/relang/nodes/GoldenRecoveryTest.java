package com.relang.nodes;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class GoldenRecoveryTest {
    @TempDir Path temp;

    @TestFactory
    Stream<DynamicTest> compareUninterruptedAndCrashedWorkers() throws IOException {
        var rows = Files.readAllLines(Path.of("src/test/resources/recovery/golden-v1.tsv")).stream()
                .filter(row -> !row.startsWith("#")).map(row -> row.split("\\s+")).toList();
        assertEquals(Stream.concat(Stream.of("NONE"), Arrays.stream(DurableWorker.Boundary.values()).map(Enum::name))
                .sorted().toList(), rows.stream().map(row -> row[0]).sorted().toList());
        return rows.stream().map(row -> DynamicTest.dynamicTest(row[0], () -> {
            var dir = Files.createDirectory(temp.resolve(row[0]));
            var format = rows.indexOf(row) % 2 == 0 ? "protobuf" : "json";
            if (!row[0].equals("NONE")) run(dir, format, row[0], 86);
            run(dir, format, "NONE", 0);
            var state = new CheckpointStore(dir.resolve("state"), format).read().state();
            assertEquals("COMPLETED", state.header().getLifecycle());
            var trace = List.of(Files.readAllLines(dir.resolve("sends")).size(),
                    Files.readAllLines(dir.resolve("effects")).size(),
                    state.getAwaitableTable().getAll().values().stream()
                            .filter(h -> h.operation().kind() == Operation.Kind.REQUEST)
                            .mapToInt(h -> Math.toIntExact(h.observations())).sum());
            assertEquals(Arrays.stream(row).skip(1).map(Integer::parseInt).toList(), trace);
        }));
    }

    private static void run(Path dir, String format, String fault, int expected) throws Exception {
        var out = dir.resolve("worker.log");
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-ea", "-cp", System.getProperty("relang.test.classpath"), RecoveryProcess.class.getName(),
                dir.toString(), System.getProperty("polyglot.relang.Backend", "ast"), format, fault)
                .redirectErrorStream(true).redirectOutput(out.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Worker stalled at " + fault);
        }
        assertEquals(expected, process.exitValue(), () -> fault + " " + read(out));
    }

    private static String read(Path file) {
        try { return Files.readString(file); }
        catch (IOException e) { return e.getMessage(); }
    }
}
