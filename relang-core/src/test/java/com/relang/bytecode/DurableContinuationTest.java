package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.relang.bytecode.DurableRoot.Site;
import com.relang.bytecode.DurableRoot.Suspension;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.FrameState;
import com.relang.nodes.ResumableState;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class DurableContinuationTest {
    @ParameterizedTest
    @CsvSource({"3, 7", "-9, 0", "111, -21"})
    void restoredExecutionMatchesLiveContinuations(long seed, long payment, @TempDir Path dir) throws IOException {
        var liveLog = dir.resolve("live.log");
        var restoredLog = dir.resolve("restored.log");
        var root = DurableRoot.compile(Site.MAIN).getCallTarget();
        var live = root.call(liveLog, seed, false);
        var snapshot = capture(root.call(restoredLog, seed, false)).toProtoBytes();

        assertEquals(resumeLive(live, payment), resume(ResumableState.fromProtoBytes(snapshot), restoredLog, payment));
        assertEquals(Files.readAllLines(liveLog), Files.readAllLines(restoredLog));
    }

    private static Object resumeLive(Object pending, long payment) {
        if (pending instanceof ContinuationResult continuation) {
            var suspension = (Suspension) continuation.getResult();
            return continuation.continueWith(resumeLive(suspension.pending(), payment));
        }
        var handle = (AwaitableHandle) pending;
        handle.resolve(payment);
        return handle.getResult();
    }

    @Test
    void resumesNestedCallsInFreshJvmWithoutReplayingEffects(@TempDir Path dir) throws Exception {
        var log = dir.resolve("effects.log");
        var checkpoint = dir.resolve("state.pb");
        var firstPid = runJvm(dir, "start", "3");
        assertEquals(List.of("before MAIN", "before ORDER", "before PAYMENT"), Files.readAllLines(log));

        var proto = ResumableStateProto.parseFrom(Files.readAllBytes(checkpoint));
        assertEquals("PENDING", proto.getAwaitablesOrThrow(proto.getAwaitedHandleId()).getStatus());
        assertEquals(List.of(10, 20, 30), proto.getFramesList().stream()
                .map(frame -> frame.getExecutionPath(0)).toList());
        assertEquals(List.of(13L, 33L, 63L), proto.getFramesList().stream()
                .map(frame -> frame.getLocalsOrThrow("saved").getLongValue()).toList());

        var secondPid = runJvm(dir, "resume", "7");
        assertNotEquals(firstPid, secondPid);
        assertEquals("387", Files.readString(dir.resolve("result")));
        assertEquals(List.of("before MAIN", "before ORDER", "before PAYMENT",
                "after PAYMENT 77", "after ORDER 187", "after MAIN 387"), Files.readAllLines(log));
    }

    private static long runJvm(Path dir, String phase, String value) throws Exception {
        var output = dir.resolve(phase + ".log");
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-ea", "-cp", System.getProperty("relang.test.classpath"),
                DurableContinuationTest.class.getName(), phase, dir.toString(), value)
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail(phase + " timed out");
        }
        assertEquals(0, process.exitValue(), Files.readString(output));
        return process.pid();
    }

    public static void main(String[] args) throws IOException {
        var dir = Path.of(args[1]);
        var checkpoint = dir.resolve("state.pb");
        var log = dir.resolve("effects.log");
        var value = Long.parseLong(args[2]);
        switch (args[0]) {
            case "start" -> {
                var result = DurableRoot.compile(Site.MAIN).getCallTarget().call(log, value, false);
                Files.write(checkpoint, capture(result).toProtoBytes());
            }
            case "resume" -> {
                var state = ResumableState.fromProtoBytes(Files.readAllBytes(checkpoint));
                Files.writeString(dir.resolve("result"), resume(state, log, value).toString());
            }
            default -> throw new IllegalArgumentException(args[0]);
        }
    }

    private static ResumableState capture(Object pending) {
        var state = new ResumableState();
        while (pending instanceof ContinuationResult continuation) {
            var suspension = (Suspension) continuation.getResult();
            var location = continuation.getContinuationRootNode().getLocation();
            var locals = location.getBytecodeNode().getLocalValues(
                    location.getBytecodeIndex(), continuation.getFrame());
            state.pushFrame(new FrameState(Map.of("saved", locals[0]), List.of(suspension.site().id)));
            pending = suspension.pending();
        }
        var handle = (AwaitableHandle) pending;
        var table = new AwaitableTable();
        table.register(handle);
        state.setAwaitableTable(table);
        state.setAwaitedHandleId(handle.getId());
        return state;
    }

    private static Object resume(ResumableState state, Path log, long payment) {
        var handle = state.getAwaitableTable().get(state.getAwaitedHandleId());
        handle.resolve(payment);
        var result = handle.getResult();
        while (!state.isEmpty()) {
            var frame = state.popFrame();
            int id = frame.popPathIndex();
            var site = Arrays.stream(Site.values()).filter(s -> s.id == id).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Unknown suspension site " + id));
            // The restore branch reaches the same yield without invoking the child or the effect.
            var target = DurableRoot.compile(site).getCallTarget();
            var continuation = (ContinuationResult) target.call(log, frame.getLocals().get("saved"), true);
            result = continuation.continueWith(result);
        }
        return result;
    }
}
