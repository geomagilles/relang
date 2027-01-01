package com.relang.nodes;

import com.google.protobuf.ByteString;
import com.google.protobuf.UnknownFieldSet;
import com.relang.proto.ResumableStateProtos.MapValue;
import com.relang.execution.ExecutionProtocol.*;
import com.relang.proto.ResumableStateProtos.ListValue;
import com.relang.proto.ResumableStateProtos.LocalValue;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class JournalCodecTest {
    private static final LocalValue VALUE = LocalValue.newBuilder().setListValue(ListValue.newBuilder()
            .addElements(LocalValue.newBuilder().setLongValue(-17))
            .addElements(LocalValue.newBuilder().setStringValue("déjà 🎈"))).build();
    private static final List<String> BLOCKERS = List.of("zone/1", "β", "zone/1");

    @Test
    void preservesEveryEventAndRejectsEveryIncompletePrefix() {
        for (var event : List.<Event>of(
                new Start("x", List.of(VALUE, LocalValue.getDefaultInstance()), BLOCKERS, true),
                new Start("x", List.of(), List.of(), false),
                new Resume(), new Cancel(), new Cancel(true), new SetBlockers(BLOCKERS),
                new ChildReported("op", VALUE, null, null), new ChildReported("op", null, "panic", null),
                new ChildReported("op", null, null, Long.MIN_VALUE),
                new Completion("op", VALUE), new TimerFired("op", Long.MAX_VALUE),
                new SignalAccepted("id", "type", VALUE), new SignalMatched("op", "id"),
                new Confirmed("op", "attempt", VALUE, "receipt"),
                new Invalidated("op", "attempt", "proof", true, false), new Withdrawn("op", "attempt"))) {
            var input = new Envelope("x", "e", Long.MIN_VALUE, event);
            var bytes = JournalCodec.encode(input);
            assertEquals(input, JournalCodec.envelope(bytes));
            assertEquals(bytes, JournalCodec.encode(JournalCodec.envelope(bytes)));
            assertThrows(IllegalArgumentException.class, () -> JournalCodec.issued(bytes));
            rejectIncompleteAndExtended(bytes, JournalCodec::envelope);
        }
    }

    @Test
    void preservesEveryCommandAndRejectsEveryIncompletePrefix() {
        for (var command : List.<Command>of(
                new Dispatch("op", "send", VALUE, new External()),
                new Spawn("op", "child", VALUE, IntegerLimits.defaults()),
                new Spawn("op", "child", VALUE, IntegerLimits.defaults(), 10L, Long.MAX_VALUE),
                new Dispatch("op", "send", VALUE, new Managed("provider", 7, Long.MAX_VALUE)),
                new RegisterTimer("op", -1), new RegisterReceive("op", "type"),
                new Release("op"), new RequestCancellation("op"))) {
            var issued = new Issued(new CommandId("x", "e", 27), command);
            var bytes = JournalCodec.encode(issued);
            assertEquals(issued, JournalCodec.issued(bytes));
            assertEquals(bytes, JournalCodec.encode(JournalCodec.issued(bytes)));
            assertThrows(IllegalArgumentException.class, () -> JournalCodec.envelope(bytes));
            rejectIncompleteAndExtended(bytes, JournalCodec::issued);
        }
    }

    private static void rejectIncompleteAndExtended(ByteString bytes, Consumer<ByteString> decode) {
        for (int i = 0; i < bytes.size(); i++) {
            var prefix = bytes.substring(0, i);
            assertThrows(IllegalArgumentException.class, () -> decode.accept(prefix));
        }
        assertThrows(IllegalArgumentException.class, () -> decode.accept(bytes.concat(bytes)));
    }

    @Test
    void pinsVersionAndRejectsMalformedFields() {
        var prefix = "524c4531 00000001 78 00000001 65 0000000000000001 ";
        assertEquals(hex(prefix + "02"), JournalCodec.encode(new Envelope("x", "e", 1, new Resume())));
        for (var tail : List.of(
                "ff",                            // unknown event
                "01 00000000 00000000 02",       // boolean must be zero or one
                "04 ffffffff", "04 7fffffff",    // invalid counts
                "04 00000001 ffffffff", "04 00000001 7fffffff",
                "04 00000001 00000001 ff",       // malformed UTF-8
                "05 00000001 6f 00000001 08",    // truncated protobuf
                "05 00000001 6f 00000004 08010802", // repeated oneof
                "05 00000001 6f 00000003 880101",   // unknown field
                "05 00000001 6f 00000008 8201050a03880101")) {
            assertThrows(IllegalArgumentException.class, () -> JournalCodec.envelope(hex(prefix + tail)), tail);
        }
        assertThrows(IllegalArgumentException.class,
                () -> JournalCodec.envelope(hex(prefix.replace("4531", "4532") + "02")));
    }

    @Test
    void checksEveryLevelOfJournaledMaps() {
        var unknown = UnknownFieldSet.newBuilder().mergeVarintField(99, 1).build();
        var key = LocalValue.newBuilder().setStringValue("k").build();
        var entry = MapValue.Entry.newBuilder().setKey(key).setValue(VALUE).build();
        var map = MapValue.newBuilder().setKeyKind(MapValue.KeyKind.STRING).addEntries(entry).build();
        var good = new Envelope("x", "e", 1, new Completion("op", LocalValue.newBuilder().setMapValue(map).build()));
        assertEquals(good, JournalCodec.envelope(JournalCodec.encode(good)));
        for (int kind : List.of(0, 99)) {
            var value = LocalValue.newBuilder().setMapValue(map.toBuilder().setKeyKindValue(kind)).build();
            var event = new Envelope("x", "e", 1, new Completion("op", value));
            assertThrows(IllegalArgumentException.class, () -> JournalCodec.envelope(JournalCodec.encode(event)));
        }
        for (var bad : List.of(
                map.toBuilder().setUnknownFields(unknown),
                map.toBuilder().setEntries(0, entry.toBuilder().setUnknownFields(unknown)),
                map.toBuilder().setEntries(0, entry.toBuilder().setKey(key.toBuilder().setUnknownFields(unknown))),
                map.toBuilder().setEntries(0, entry.toBuilder().setValue(VALUE.toBuilder().setUnknownFields(unknown))))) {
            var value = LocalValue.newBuilder().setMapValue(bad).build();
            var event = new Envelope("x", "e", 1, new Completion("op", value));
            var error = assertThrows(IllegalArgumentException.class,
                    () -> JournalCodec.envelope(JournalCodec.encode(event)));
            assertEquals("Unknown journal field", error.getMessage());
        }
    }

    @Test
    void rejectsNegativeIndexAndUnknownCommandOrPolicy() {
        var policy = new External(PaymentBinding.VERSION, 2, 0, 1000L);
        var issued = new Issued(new CommandId("x", "e", 0), new Dispatch("op", "payments.charge", VALUE, policy));
        assertThrows(IllegalArgumentException.class, () -> JournalCodec.encode(issued));
        var prefix = "524c4331 00000001 78 00000001 65 ";
        assertEquals(hex(prefix + "00000000 00000001 6f 04"),
                JournalCodec.encode(new Issued(new CommandId("x", "e", 0), new Release("o"))));
        for (var tail : List.of("ffffffff 00000001 6f 04", "00000000 00000001 6f ff",
                "00000000 00000001 6f 01 00000001 61 00000002 0801 ff")) {
            assertThrows(IllegalArgumentException.class, () -> JournalCodec.issued(hex(prefix + tail)));
        }
    }

    @Test
    void utf8IsLosslessBeyondModifiedUtfLimit() {
        var input = new Envelope("x", "é".repeat(40_000), 0, new SetBlockers(List.of("a\0b")));
        assertEquals(input, JournalCodec.envelope(JournalCodec.encode(input)));
        assertThrows(IllegalArgumentException.class, () -> JournalCodec.encode(
                new Envelope("x", "\uD800", 0, new Cancel())));
    }

    private static ByteString hex(String value) {
        return ByteString.copyFrom(HexFormat.of().parseHex(value.replace(" ", "")));
    }
}
