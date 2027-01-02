package com.relang.nodes;

import com.google.gson.JsonParser;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.Source;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DispatchLimitSnapshotTest {
    private static ResumableStateProto waiting() {
        var source = Source.create("relang", """
                let tasks = [1, 2].map { request("echo", it, 1, 1h) }.concurrency(1)
                await tasks
                """);
        var start = new Envelope("batch", "start", 100, new Start("batch", List.of(), List.of(), false));
        var result = ManagedTransition.apply(source, "v1", null, start);
        if (result instanceof Applied<ResumableStateProto> applied) return applied.state();
        throw new AssertionError(result);
    }

    private static void rejected(ResumableStateProto.Builder snapshot) {
        snapshot.setChecksum(SnapshotCodec.checksum(snapshot.clearChecksum().build()));
        assertThrows(IllegalArgumentException.class, () -> ResumableState.fromProto(snapshot.build()));
    }

    @Test
    void refusesMissingOrInvalidMembershipEvenWithRecomputedChecksum() {
        var state = waiting();
        assertEquals(9, state.getHeader().getSnapshotVersion());
        var group = state.getDispatchLimits().getGroups(0);
        var a = group.getMembers(0);
        var b = group.getMembers(1);
        assertEquals(List.of(a), group.getOccupiedList());
        rejected(state.toBuilder().clearDispatchLimits());
        for (var invalid : List.of(group.toBuilder().setLimit(StateValueCodec.toProto(0L)),
                group.toBuilder().setLimit(StateValueCodec.toProto(1.0)),
                group.toBuilder().clearMembers(), group.toBuilder().addMembers(a),
                group.toBuilder().setMembers(1, "unknown"),
                group.toBuilder().setMembers(0, b).setMembers(1, a),
                group.toBuilder().clearOccupied(), group.toBuilder().addOccupied(b),
                group.toBuilder().setOccupied(0, b), group.toBuilder().setOccupied(0, "unknown"))) {
            var changed = state.toBuilder();
            changed.getDispatchLimitsBuilder().setGroups(0, invalid);
            rejected(changed);
        }
        var copy = ResumableState.fromProto(state);
        var json = JsonParser.parseString(copy.toJson()).getAsJsonObject();
        var savedGroup = json.getAsJsonArray("dispatchLimits").get(0).getAsJsonObject();
        savedGroup.addProperty("extra", "ignored");
        assertThrows(IllegalArgumentException.class, () -> ResumableState.fromJson(json.toString()));
        savedGroup.remove("extra");
        savedGroup.remove("occupied");
        assertThrows(IllegalArgumentException.class, () -> ResumableState.fromJson(json.toString()));
        json.remove("dispatchLimits");
        assertThrows(SnapshotException.class, () -> ResumableState.fromJson(json.toString()));
        assertEquals(state.getDispatchLimits(), copy.checkpointView().toProto().getDispatchLimits());
    }
}
