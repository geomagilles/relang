package com.relang.nodes;

import com.google.gson.JsonParser;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.execution.ReplayRandom;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.ResumableStateProtos.SnapshotHeader;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RandomTransitionTest {
    private static final Envelope START = new Envelope("job", "start", 10,
            new Start("job", List.of(), List.of(), false));

    private static ResumableStateProto run(String code, ResumableStateProto before, Envelope input) {
        var result = ManagedTransition.apply(Source.create("relang", code), "v1", before, input);
        if (result instanceof Applied<ResumableStateProto> applied) return applied.state();
        throw new AssertionError(result);
    }

    private static Envelope fire(ResumableStateProto waiting) {
        return new Envelope("job", "due", 11, new TimerFired(waiting.getAwaitedHandleId(), 11));
    }

    @Test
    void capturedLeftOperandSurvivesBothCodecsAndUncommittedRetry() throws IOException {
        var code = """
                fn later(): Float { await timer(1ms); random() }
                (random() & later())
                """;
        var waiting = run(code, null, START);
        assertEquals(1, waiting.getHeader().getRandomCounter());
        var direct = run("(random() & random())", null, START);
        var expected = run(code, waiting, fire(waiting));
        assertEquals(2, expected.getHeader().getRandomCounter());
        assertEquals(direct.getTerminalResult(), expected.getTerminalResult());
        var pair = expected.getTerminalResult().getProductValue();
        assertEquals(ReplayRandom.draw("job", 0), pair.getComponents(0).getDoubleValue());
        assertEquals(ReplayRandom.draw("job", 1), pair.getComponents(1).getDoubleValue());
        var saved = ResumableState.fromProto(waiting);
        for (var restored : List.of(ResumableState.fromJson(saved.toJson()), ResumableState.fromProtoBytes(saved.toProtoBytes()))) {
            assertEquals(expected, run(code, restored.toProto(), fire(waiting)));
        }
        assertEquals(expected, run(code, expected, fire(waiting)));
    }

    @Test
    void panicKeepsOnlyPreviouslyCommittedDraws() {
        var code = "random(); await timer(1ms); random(); [10][1]";
        var waiting = run(code, null, START);
        var terminal = run(code, waiting, fire(waiting));
        assertTrue(terminal.getHeader().hasPanic());
        assertEquals(1, terminal.getHeader().getRandomCounter());
    }

    @Test
    void childrenStartAtTheirOwnPositionZero() {
        var code = "fn child() = random()\nrandom(); await spawn child()";
        var parent = run(code, null, START);
        var id = parent.getAwaitedHandleId();
        var child = ManagedTransition.admitChild(parent, id,
                new Envelope(id, "create", 20, new Start(id, List.of(), List.of(), true)));
        assertEquals(1, parent.getHeader().getRandomCounter());
        assertTrue(child.getHeader().hasRandomCounter());
        assertEquals(0, child.getHeader().getRandomCounter());
        var result = run(code, child, new Envelope(id, "run", 30, new Resume()));
        assertEquals(ReplayRandom.draw(id, 0), result.getTerminalResult().getDoubleValue());
        assertEquals(1, result.getHeader().getRandomCounter());
        assertThrows(SnapshotException.class, () -> ResumableState.fromProto(
                withHeader(child, child.getHeader().toBuilder().setRandomCounter(1))));
    }

    private static ResumableStateProto withHeader(ResumableStateProto state, SnapshotHeader.Builder header) {
        var changed = state.toBuilder().setHeader(header).clearChecksum();
        return changed.setChecksum(SnapshotCodec.checksum(changed.build())).build();
    }

    @Test
    void rejectsMissingOrLossyCounterEvenWhenZero() {
        var waiting = run("await timer(1ms); random()", null, START);
        var header = waiting.getHeader();
        assertTrue(header.hasRandomCounter());
        for (var changed : List.of(header.toBuilder().clearRandomCounter(), header.toBuilder().setRandomCounter(-1))) {
            assertThrows(SnapshotException.class, () -> ResumableState.fromProto(withHeader(waiting, changed)));
        }
        var root = JsonParser.parseString(ResumableState.fromProto(waiting).toJson()).getAsJsonObject();
        var json = root.getAsJsonObject("header");
        json.remove("randomCounter");
        assertThrows(SnapshotException.class, () -> ResumableState.fromJson(root.toString()));
        json.addProperty("randomCounter", 0);
        assertThrows(SnapshotException.class, () -> ResumableState.fromJson(root.toString()));
        for (var invalid : List.of("0.5", "-0", "00", "18446744073709551616", "1")) {
            json.addProperty("randomCounter", invalid);
            assertThrows(SnapshotException.class, () -> ResumableState.fromJson(root.toString()), invalid);
        }
    }

    @Test
    void lastRepresentableIncrementDoesNotWrap() {
        var waiting = run("await timer(1ms); random()", null, START);
        var high = withHeader(waiting, waiting.getHeader().toBuilder().setRandomCounter(Long.MAX_VALUE - 1));
        var table = ResumableState.fromJson(ResumableState.fromProto(high).toJson()).getAwaitableTable();
        assertEquals(ReplayRandom.draw("job", Long.MAX_VALUE - 1), table.draw());
        assertThrows(IllegalStateException.class, table::draw);
        assertEquals(Long.MAX_VALUE, table.randomCounter());
    }
}
