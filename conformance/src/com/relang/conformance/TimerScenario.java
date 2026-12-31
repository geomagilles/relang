package com.relang.conformance;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.TimerFired;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** One explicit UTC observation per process, shared by JVM, native and compiled launchers. */
public final class TimerScenario {
    private TimerScenario() {}

    public static Path source(Path work) throws Exception {
        return Files.writeString(work.resolve("timers.re"), """
                let saved = now()
                let first = timer(1m)
                let fired = await first catch return
                let resumed = now()
                let past = timer(at: saved)
                let again = await first catch return
                let pending = not past.isResolved()
                let last = await past catch return
                pending and fired == saved + 61s and again == fired and resumed == saved + 62s
                    and last == saved + 63s and now() == last
                """);
    }

    public static void checkStep(List<String> launcher, Path work) throws Exception {
        var process = StepProcess.create(launcher, work);
        var first = process.send(StepRequest.newBuilder().setStart("clock").setNowMillis(1000));
        if (first.getTimersCount() != 1 || first.getTimers(0).getDeadlineMillis() != 61_000) {
            throw new AssertionError(first);
        }
        var past = process.send(StepRequest.newBuilder().setState(first.getState()).setNowMillis(63_000)
                .setTimerFired(TimerFired.newBuilder().setOperationId(first.getTimers(0).getOperationId()).setFiredAt(62_000)));
        if (past.getTimersCount() != 1 || past.getTimers(0).getDeadlineMillis() != 1000) {
            throw new AssertionError(past);
        }
        var done = process.send(StepRequest.newBuilder().setState(past.getState()).setNowMillis(64_000)
                .setTimerFired(TimerFired.newBuilder().setOperationId(past.getTimers(0).getOperationId()).setFiredAt(64_000)));
        if (!done.getState().getResult().equals(StateValueCodec.toProto(true))) throw new AssertionError(done);
    }

    public static void check(List<String> launcher, Path work) throws Exception {
        var path = work.resolve("clock.pb");
        var first = registration(run(launcher, path, 75, "--input", CliEvents.START), 61_000);
        var event = CliEvents.envelope(CliEvents.EXECUTION, "late", 63_000, "TimerFired");
        event.addProperty("operationId", first);
        event.addProperty("firedAt", 60_999);
        var prior = Files.readAllBytes(path);
        run(launcher, path, 1, "--event", event.toString());
        if (!Arrays.equals(prior, Files.readAllBytes(path))) throw new AssertionError("Early firing changed state");

        event.addProperty("firedAt", 62_000);
        var past = registration(run(launcher, path, 75, "--event", event.toString()), 1000);
        var saved = Files.readAllBytes(path);
        var retry = run(launcher, path, 75, "--event", event.toString());
        if (!retry.get("phase").getAsString().equals("duplicate") || !retry.getAsJsonArray("commands").isEmpty()
                || !Arrays.equals(saved, Files.readAllBytes(path))) throw new AssertionError(retry);
        var done = run(launcher, path, 0, "--event", CliEvents.fire(past, 64_000, "past"));
        if (done.get("revision").getAsLong() != 3) throw new AssertionError(done);
    }

    private static String registration(JsonObject trace, long deadline) {
        var commands = trace.getAsJsonArray("commands");
        if (commands.size() != 1) throw new AssertionError(trace);
        var timer = commands.get(0).getAsJsonObject();
        if (!timer.get("kind").getAsString().equals("RegisterTimer")
                || timer.get("deadline").getAsLong() != deadline) throw new AssertionError(trace);
        return timer.get("operationId").getAsString();
    }

    private static JsonObject run(List<String> launcher, Path path, int expected, String flag, String input) throws Exception {
        var command = new ArrayList<>(launcher);
        if (flag.equals("--event")) command.addAll(List.of("--state-in", path.toString()));
        command.addAll(List.of("--trace", "--state-format", "protobuf", "--state-out", path.toString(), flag, input));
        var stdout = path.resolveSibling("stdout");
        var stderr = path.resolveSibling("stderr");
        var process = new ProcessBuilder(command).redirectOutput(stdout.toFile()).redirectError(stderr.toFile()).start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Timed out delivering " + input);
        }
        var result = Files.readString(stdout).strip();
        var trace = Files.readString(stderr);
        if (process.exitValue() != expected || (expected == 0 && !result.equals("Result: true"))) {
            throw new AssertionError(input + " exited " + process.exitValue() + " " + result + " " + trace);
        }
        if (expected == 1) return null;
        var lines = trace.lines().filter(line -> line.startsWith("{")).toList();
        if (lines.size() != 1) throw new AssertionError(trace);
        return JsonParser.parseString(lines.getFirst()).getAsJsonObject();
    }
}
