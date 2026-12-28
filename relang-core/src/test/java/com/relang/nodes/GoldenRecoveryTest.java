package com.relang.nodes;

import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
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
            if (!row[0].equals("NONE")) run(RecoveryProcess.class, dir, format, row[0], 86);
            run(RecoveryProcess.class, dir, format, "NONE", 0);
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

    private static DurableWorker interpolationWorker(Path dir, String format) throws IOException {
        var program = Files.readString(Path.of("../conformance/durability/interpolation/program.re"));
        return new DurableWorker(new CheckpointStore(dir.resolve("state"), format), Source.create("relang", program));
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "protobuf"})
    void restoresInterpolationPrefixWithoutRepeatingEffects(String format) throws Exception {
        var worker = interpolationWorker(temp, format);
        worker.run(null);
        var saved = worker.load().state();
        assertEquals(2, saved.getFrameCount());
        var caller = saved.framesInnermostFirst().getLast().getLocals();
        assertEquals(1L, caller.get("effects"));
        assertTrue(caller.containsValue("1 + "), caller::toString);
        assertTrue(saved.getAwaitableTable().getAll().isEmpty());

        run(InterpolationProcess.class, temp, format, "resume", 0);
        var done = worker.load().state();
        assertTrue(done.closed());
        assertEquals("1 + 2 = 3, count=1", done.terminalResult());
        assertTrue(done.getAwaitableTable().getAll().isEmpty());

        var control = interpolationWorker(Files.createDirectory(temp.resolve("control")), format);
        assertEquals(done.terminalResult(), control.run(control.run(null)).state().terminalResult());
    }

    static class InterpolationProcess {
        public static void main(String[] args) throws Exception {
            var worker = interpolationWorker(Path.of(args[0]), args[1]);
            worker.run(worker.load());
        }
    }

    private static DurableWorker scalarWorker(Path dir, String format) {
        var source = Source.create("relang", """
                let original = 9_007_199_254_740_992 + 1;
                var evaluations = 0;
                let rounded = (if true { evaluations = evaluations + 1; original } else { 0 }) as Float;
                let cursor = 9007199254740992.0;
                let tiny = 4.9e-32_4;
                checkpoint;
                original & rounded & cursor & tiny & (rounded > cursor) & evaluations
                """);
        return new DurableWorker(new CheckpointStore(dir.resolve("state"), format), source);
    }

    @ParameterizedTest
    @ValueSource(strings = {"json", "protobuf"})
    void restoresIntegerAndRoundedFloat(String format) throws Exception {
        var worker = scalarWorker(temp, format);
        worker.run(null);
        var saved = worker.load().state();
        var locals = saved.peekFrame().getLocals();
        assertEquals(9_007_199_254_740_993L, locals.get("original"));
        assertEquals(9_007_199_254_740_992.0, locals.get("rounded"));
        assertEquals(Double.MIN_VALUE, locals.get("tiny"));
        assertEquals(1L, locals.get("evaluations"));
        assertTrue(saved.getAwaitableTable().getAll().isEmpty());

        run(ScalarProcess.class, temp, format, "resume", 0);
        var done = worker.load().state();
        assertTrue(done.closed());
        assertTrue(done.getAwaitableTable().getAll().isEmpty());
        var result = assertInstanceOf(ReLangProduct.class, done.terminalResult());
        assertEquals(9_007_199_254_740_993L, result.get(0));
        assertEquals(9_007_199_254_740_992.0, result.get(1));
        assertEquals(result.get(1), result.get(2));
        assertEquals(1L, Double.doubleToRawLongBits(assertInstanceOf(Double.class, result.get(3))));
        assertEquals(false, result.get(4));
        assertEquals(1L, result.get(5));
    }

    static class ScalarProcess {
        public static void main(String[] args) throws Exception {
            var worker = scalarWorker(Path.of(args[0]), args[1]);
            worker.run(worker.load());
        }
    }

    @ParameterizedTest
    @CsvSource({"json,1m", "json,1min", "protobuf,1m", "protobuf,1min"})
    void minuteTimerSurvivesRestart(String format, String literal) throws Exception {
        var clock = new AtomicLong(1000);
        var worker = timerWorker(temp, format, literal, clock);
        var waiting = worker.run(null).state();
        var id = waiting.getAwaitedHandleId();
        assertEquals(1, waiting.getAwaitableTable().getAll().size());
        var handle = waiting.getAwaitableTable().get(id);
        assertTrue(handle.isPending());
        assertEquals(Operation.Kind.TIMER, handle.operation().kind());
        assertEquals(1000, handle.getCreatedAt());
        assertEquals(61_000, handle.operation().deadline());

        run(TimerProcess.class, temp, format, literal, 0);
        var done = worker.load().state();
        assertTrue(done.closed());
        assertEquals(1, done.getAwaitableTable().getAll().size());
        assertEquals(1, done.getAwaitableTable().get(id).observations());
        var result = assertInstanceOf(ReLangProduct.class, done.terminalResult());
        assertEquals(new ReLangDuration(600_000), result.get(0));
        assertEquals(new ReLangTimestamp(61_000), result.get(1));
        assertEquals(new ReLangDuration(600_000), result.get(2));

        var control = timerWorker(Files.createDirectory(temp.resolve("control")), format, "1min", clock);
        var pending = control.run(null);
        clock.set(61_000);
        var completed = control.run(pending).state();
        assertEquals(result, completed.terminalResult());
        assertEquals(1, completed.getAwaitableTable().getAll().size());
    }

    private static DurableWorker timerWorker(Path dir, String format, String literal, AtomicLong clock) {
        var code = """
                let saved = %s;
                let t = timer(%s);
                saved & (await t) & saved;
                """.formatted(literal.equals("1min") ? "10min" : "1_0m", literal);
        return new DurableWorker(new CheckpointStore(dir.resolve("state"), format), Source.create("relang", code),
                "test-binding", clock::get, ignored -> {});
    }

    static class TimerProcess {
        public static void main(String[] args) throws Exception {
            var clock = new AtomicLong(60_999);
            var worker = timerWorker(Path.of(args[0]), args[1], args[2], clock);
            var waiting = worker.load();
            assertEquals(waiting.revision(), worker.fireTimers().revision());
            clock.incrementAndGet();
            var fired = worker.fireTimers();
            assertNotEquals(waiting.revision(), fired.revision());
            assertEquals(fired.revision(), worker.fireTimers().revision());
            worker.run(fired);
        }
    }

    private static void run(Class<?> entry, Path dir, String format, String argument, int expected) throws Exception {
        var out = dir.resolve("worker.log");
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-ea", "-cp", System.getProperty("relang.test.classpath"), entry.getName(),
                dir.toString(), format, argument)
                .redirectErrorStream(true).redirectOutput(out.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Worker stalled at " + argument);
        }
        assertEquals(expected, process.exitValue(), () -> argument + " " + read(out));
    }

    private static String read(Path file) {
        try { return Files.readString(file); }
        catch (IOException e) { return e.getMessage(); }
    }
}
