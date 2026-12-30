package com.relang.nodes;

import com.relang.proto.ResumableStateProtos.LocalValue;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FailureSchemaTest {
    @Test
    void refusesUnauthenticatedState() {
        assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromProto(
                LocalValue.newBuilder().setFailureMessage("offline").build(), null));
        assertThrows(IllegalArgumentException.class, () -> ReLangFailure.create(
                "ValueFailed", "job", null, 2, Map.of("operation", "unwrap")));
        assertThrows(IllegalArgumentException.class, () -> ReLangFailure.create(
                "OrFailed", "job", "race", 2, Map.of()));
    }

    @Test
    void rejectsMalformedErrorsIncludingMatchingTags() {
        for (var error : List.of(new ReLangRecord("HostError", Map.of("reason", 42L)),
                new ReLangRecord("HostError", Map.of("reason", "offline", "attempts", 1L)),
                new ReLangRecord("DispatchError", Map.of("reason", "offline")))) {
            assertThrows(IllegalArgumentException.class, () -> ReLangFailure.create("ActionFailed", "job", "a", 3,
                    Map.of("actionType", "host", "actionName", "fetch", "actionError", error)));
        }
    }

    @Test
    void roundTripsEveryTagAndSharedCauses() {
        var time = new ReLangTimestamp(2);
        var timeout = new ReLangDuration(10);
        var leaf = ReLangFailure.host("job", "a", 1, "fetch", "offline");
        var nested = ReLangFailure.create("OrFailed", "job", "race", 2,
                Map.of("causes", new ReLangList(List.of(leaf, leaf))));
        var other = ReLangFailure.dispatch("job", "b", 2, "undo", "unavailable");
        var failures = new ReLangList(List.of(
                leaf, nested, ReLangFailure.create("AndFailed", "job", "join", 3, Map.of("cause", nested)),
                ReLangFailure.create("FunctionFailed", "parent", "call", 4,
                        Map.of("functionName", "fetch", "cause", nested, "childExecutionId", "job")),
                ReLangFailure.create("FunctionPanicked", "job", "panic", 5,
                        Map.of("functionName", "read", "childExecutionId", "child", "panicId", PanicRecords.id("child"))),
                ReLangFailure.create("ActionTimedOut", "job", "late", 2,
                        Map.of("actionType", "host", "actionName", "load", "timeout", timeout)),
                ReLangFailure.create("ActionCanceled", "job", "cancel", 2,
                        Map.of("actionType", "timer", "actionName", ReLangNone.SINGLETON, "canceledAt", time,
                                "reason", new ReLangRecord("CancellationReason", Map.of("code", "requested")))),
                ReLangFailure.create("FunctionTimedOut", "job", "timeout", 2, Map.of("functionName", "f", "timeout", timeout)),
                ReLangFailure.create("FunctionCanceled", "job", "stop", 2, Map.of("functionName", "g", "canceledAt", time)),
                ReLangFailure.create("CompensationFailed", "job", "compensate", 6,
                        Map.of("original", nested, "failures", new ReLangList(List.of(
                                new ReLangRecord("CompensationError", Map.of("operationId", "target", "cause", leaf)),
                                new ReLangRecord("CompensationError", Map.of("operationId", "target", "cause", other))))))));
        assertTrue(new ValueTypeCheck(Map.of(), false).transferableValue(failures));
        assertEquals(failures, StateValueCodec.fromJson(StateValueCodec.toJson(failures), null));
        assertEquals(failures, StateValueCodec.fromProto(StateValueCodec.toProto(failures), null));
    }

    @Test
    void rejectsConflictingEvidenceAndLogicalCycles() {
        var first = ReLangFailure.host("job", "a", 1, "load", "offline");
        var changed = ReLangFailure.host("job", "a", 2, "load", "offline");
        assertEquals(first.id(), changed.id());
        var bad = new ReLangList(List.of(first, changed));
        assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromJson(StateValueCodec.toJson(bad), null));
        assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromProto(StateValueCodec.toProto(bad), null));
        assertThrows(IllegalArgumentException.class, () -> new ReLangFailure(new ReLangRecord("AndFailed",
                Map.of("meta", first.member("meta"), "cause", first))));
        assertThrows(IllegalArgumentException.class, () -> first.requireOrigin("job", "sibling"));
        assertThrows(IllegalArgumentException.class, () -> first.requireOrigin("other", "a"));
    }

    @Test
    void repeatedOperandsUseDirectEdgesAcrossBothCodecs() throws Exception {
        var root = ReLangFailure.host("job", "leaf", 0, "load", "offline");
        for (int i = 0; i < 35; i++) {
            root = ReLangFailure.create("OrFailed", "job", "race" + i, i,
                    Map.of("causes", new ReLangList(List.of(root, root))));
        }
        var bytes = StateValueCodec.toProto(root).toByteArray();
        assertTrue(bytes.length < 32768);
        var json = StateValueCodec.toJson(root);
        var restored = (ReLangFailure) StateValueCodec.fromProto(LocalValue.parseFrom(bytes), null);
        assertEquals(root, restored);
        assertEquals(root, StateValueCodec.fromJson(json, null));
        for (int i = 0; i < 35; i++) {
            var causes = ((ReLangList) restored.member("causes")).elements();
            assertSame(causes.getFirst(), causes.getLast());
            restored = (ReLangFailure) causes.getFirst();
        }
        assertEquals("leaf", restored.sourceId());
        var fields = json.getAsJsonObject().getAsJsonObject("value").getAsJsonObject("fields");
        fields.getAsJsonObject("causes").getAsJsonArray("value").set(0, StateValueCodec.toJson(root.id()));
        assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromJson(json, null));
    }

    @Test
    void rejectsCoercedErrorTextAndFailuresHiddenInCorrectionEntries() {
        var failure = ReLangFailure.host("job", "a", 1, "fetch", "offline");
        var wire = StateValueCodec.toJson(failure);
        wire.getAsJsonObject().getAsJsonObject("value").getAsJsonObject("fields")
                .getAsJsonObject("actionError").getAsJsonObject("fields").getAsJsonObject("reason").addProperty("value", false);
        assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromJson(wire, null));
        var entry = new ReLangRecord("CompensationError", Map.of("operationId", "a", "cause", failure));
        var types = new ValueTypeCheck(Map.of(), false);
        assertTrue(types.transferableValue(entry));
        assertFalse(ValueTypeCheck.transferableValue(entry, () -> types, false));
    }

    @Test
    void rejectsAnotherChildsPanicId() {
        var fields = Map.<String, Object>of("functionName", "fetch", "childExecutionId", "child",
                "panicId", PanicRecords.id("other"));
        assertThrows(IllegalArgumentException.class, () -> ReLangFailure.create("FunctionPanicked", "job", "spawn", 1, fields));
        var detail = new java.util.HashMap<>(fields);
        detail.put("meta", ReLangFailure.host("job", "spawn", 1, "fetch", "offline").member("meta"));
        var forged = StateValueCodec.toProto(new ReLangRecord("FunctionPanicked", detail));
        var wire = LocalValue.newBuilder().setFailure(forged.getRecordValue()).build();
        assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromProto(wire, null));
    }
}
