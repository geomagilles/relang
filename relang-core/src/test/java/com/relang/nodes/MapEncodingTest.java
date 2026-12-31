package com.relang.nodes;

import com.google.gson.JsonParser;
import com.google.protobuf.ByteString;
import com.oracle.truffle.api.source.Source;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.MapValue;
import com.relang.proto.ResumableStateProtos.RecordField;
import com.relang.proto.ResumableStateProtos.RecordValue;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import static com.relang.nodes.ReLangMap.KeyKind.INT;
import static com.relang.nodes.ReLangMap.KeyKind.STRING;
import static org.junit.jupiter.api.Assertions.*;

class MapEncodingTest {
    private static final WideInt BIG = new WideInt(BigInteger.ONE.shiftLeft(80).negate());

    @Test
    void preservesOrderAndKeyKindWithoutMakingOrderPartOfEquality() {
        var original = ReLangMap.empty(INT).put(1L, 2L).put(BIG, ReLangNone.SINGLETON);
        var updated = original.put(1L, 3L).put(-1L, "last");
        var reordered = ReLangMap.empty(INT).put(-1L, "last").put(BIG, ReLangNone.SINGLETON).put(1L, 3L);
        assertEquals(2L, original.get(1L));
        assertNull(original.get(-1L));
        assertSame(ReLangNone.SINGLETON, original.get(BIG));
        assertEquals(updated, reordered);
        assertEquals(updated.hashCode(), reordered.hashCode());
        assertEquals(List.of(1L, BIG, -1L), List.copyOf(updated.entries().keySet()));
        assertThrows(UnsupportedOperationException.class, () -> original.entries().clear());
        assertThrows(IllegalArgumentException.class, () -> updated.put("1", 1L));
        assertNotEquals(ReLangMap.empty(INT), ReLangMap.empty(STRING));
        var nested = ReLangMap.empty(STRING).put("1", updated).put("$int", ReLangMap.empty(STRING));
        for (var input : List.of(original, updated, nested, ReLangMap.empty(INT), ReLangMap.empty(STRING))) {
            var proto = StateValueCodec.toProto(input);
            assertEquals(18, proto.getValueCase().getNumber());
            assertEquals(input.keyKind().name(), proto.getMapValue().getKeyKind().name());
            var json = StateValueCodec.toJson(input);
            assertEquals("map", json.getAsJsonObject().get("__type").getAsString());
            assertEquals(input, StateValueCodec.fromProto(proto, null));
            assertEquals(input, StateValueCodec.fromJson(JsonParser.parseString(json.toString()), null));
            assertEquals(proto, StateValueCodec.toProto(StateValueCodec.fromJson(json, null)));
            assertEquals(json.toString(), StateValueCodec.toJson(StateValueCodec.fromProto(proto, null)).toString());
        }
    }

    @Test
    void rejectsMalformedPairsAndDuplicateOrMismatchedKeys() {
        var entry = MapValue.Entry.newBuilder().setKey(StateValueCodec.toProto(1L))
                .setValue(StateValueCodec.toProto(ReLangNone.SINGLETON)).build();
        var map = MapValue.newBuilder().setKeyKind(MapValue.KeyKind.INT).addEntries(entry).build();
        var invalidInteger = LocalValue.newBuilder().setBigIntegerValue(ByteString.copyFrom(new byte[]{1}));
        for (var bad : List.of(map.toBuilder().clearKeyKind(), map.toBuilder().setKeyKindValue(100),
                map.toBuilder().setKeyKind(MapValue.KeyKind.STRING), map.toBuilder().addEntries(entry),
                map.toBuilder().setEntries(0, entry.toBuilder().clearKey()),
                map.toBuilder().setEntries(0, entry.toBuilder().clearValue()),
                map.toBuilder().setEntries(0, entry.toBuilder().setKey(invalidInteger)),
                map.toBuilder().setEntries(0, entry.toBuilder().setValue(LocalValue.newBuilder().setNoneValue(false))))) {
            var proto = LocalValue.newBuilder().setMapValue(bad).build();
            assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromProto(proto, null));
        }
        for (var body : List.of("[[1,2],[1,3]]", "[[1]]", "[[1,2,3]]", "[[1,null]]", "[[null,1]]",
                "[[1.0,2]]", "[[\"1\",2]]", "[[{\"$int\":\"01\"},2]]", "[[1,{\"__type\":\"other\"}]]",
                "[[1,{\"__type\":\"none\",\"extra\":1}]]", "{}", "[],\"extra\":1")) {
            var json = JsonParser.parseString("{\"__type\":\"map\",\"keyKind\":\"INT\",\"value\":" + body + "}");
            assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromJson(json, null), body);
        }
    }

    @Test
    void requiresExplicitAbsenceInsideNestedRecordFields() {
        var record = LocalValue.newBuilder().setRecordValue(RecordValue.newBuilder().setTypeName("Box")
                .addFields(RecordField.newBuilder().setName("x").setValue(LocalValue.getDefaultInstance())));
        var value = LocalValue.newBuilder().setMapValue(MapValue.newBuilder().setKeyKind(MapValue.KeyKind.INT)
                .addEntries(MapValue.Entry.newBuilder().setKey(StateValueCodec.toProto(1L)).setValue(record))).build();
        var json = JsonParser.parseString("""
                {"__type":"map","keyKind":"INT","value":[[1,{"__type":"record","name":"Box","fields":{"x":null}}]]}
                """);
        assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromProto(value, null));
        assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromJson(json, null));
    }

    @Test
    void restoresOneLocalHandleAndRejectsCrossExecutionOrExternalReferences() throws IOException {
        var table = new AwaitableTable();
        table.beginManaged("owner", 0);
        var handle = table.timer(new ReLangDuration(10));
        var handles = ReLangMap.empty(STRING).put("first", handle).put("second", handle);
        var state = new ResumableState();
        state.pushFrame(new FrameState(Map.of("handles", handles), List.of(1)));
        state.setAwaitedHandleId(handle.getId());
        state.capture("code", "bindings", null, table, null);
        assertEquals(7, state.header().getSnapshotVersion());
        for (var copy : List.of(ResumableState.fromJson(state.toJson()), ResumableState.fromProtoBytes(state.toProtoBytes()))) {
            var stored = (ReLangMap) copy.peekFrame().getLocals().get("handles");
            assertSame(copy.getAwaitableTable().get(handle.getId()), stored.get("first"));
            assertSame(stored.get("first"), stored.get("second"));
            assertArrayEquals(state.toProtoBytes(), copy.toProtoBytes());
            assertEquals(state.toJson(), copy.toJson());
        }
        assertSame(handle, StateValueCodec.findUnsupported(handles, new AwaitableTable()));
        assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromProto(StateValueCodec.toProto(handles), null));
        assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromJson(StateValueCodec.toJson(handles), null));
    }

    @Test
    void checksEmptyKeyKindsAndEveryValueAtTypedBoundaries() {
        var check = new ValueTypeCheck(Map.of(), false);
        var type = new ReLangType.MapType(ReLangType.IntType.INSTANCE, new ReLangType.FloatType());
        assertTrue(check.accepts(type, ReLangMap.empty(INT)));
        assertFalse(check.accepts(type, ReLangMap.empty(STRING)));
        assertTrue(check.accepts(type, ReLangMap.empty(INT).put(1L, 1.0)));
        assertFalse(check.accepts(type, ReLangMap.empty(INT).put(1L, 1.0).put(2L, 2L)));
    }

    @Test
    void chargesBothKeysAndNestedValues() {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(8).build();
        var map = ReLangMap.empty(INT).put(BIG, 1L);
        var key = assertThrows(IntegerLimits.Breach.class, () ->
                IntegerLimits.checkValue(StateValueCodec.toProto(map), profile, "input", "reject"));
        assertEquals("input[0].key", key.diagnostic().getLocation());
        var nested = ReLangMap.empty(STRING).put("n", ReLangMap.empty(INT).put(0L, BIG));
        var value = assertThrows(IntegerLimits.Breach.class, () ->
                IntegerLimits.checkValue(StateValueCodec.toProto(nested), profile, "input", "reject"));
        assertEquals("input[0].value[0].value", value.diagnostic().getLocation());
    }

    @Test
    void chargesSignedLiteralKeyBytesAndMagnitudeAtItsOwnOffset() {
        var text = "let icon = \"😀\"; let m: Map<Int,Int> = { - 2_56: 1 }; m";
        var checked = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "module.re").build());
        var first = NumericRequirements.of(checked, null).literals().getFirst();
        assertEquals(new NumericRequirements.Literal("", text.indexOf("-"), 5, 9), first);
        for (var profile : List.of(IntegerLimits.defaults().toBuilder().setNumericInputBytes(4).build(),
                IntegerLimits.defaults().toBuilder().setMagnitudeBits(8).build())) {
            var error = assertThrows(IntegerLimits.Breach.class, () -> NumericRequirements.check(checked, profile));
            assertEquals(first.location(), error.diagnostic().getLocation());
        }
    }
}
