package com.relang.worker;

import com.google.protobuf.ByteString;
import com.relang.worker.Envelope.Kind;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EnvelopeTest {
    private static final ByteString EVENT = ByteString.copyFrom(HexFormat.of().parseHex(
            "524c4d31" + "01" + "00000001" + "65" + "00000001" + "6d" + "00000000" + "00000002" + "00ff"));

    @Test
    void knownWireBytesAndOpaquePayload() {
        var event = new Envelope(Kind.EVENT, "e", "m", "", ByteString.copyFrom(new byte[]{0, -1}));
        assertEquals(EVENT, event.encode());
        assertEquals(event, Envelope.decode(EVENT));
        var command = new Envelope(Kind.COMMAND, "実行", "étape", "🚲".repeat(256), ByteString.EMPTY);
        assertEquals(2, command.encode().byteAt(4));
        assertEquals(command, Envelope.decode(command.encode()));
    }

    @Test
    void rejectsUnknownVersionsKindsAndTruncation() {
        rejectByte(3, '0');
        rejectByte(3, '2');
        for (int kind : List.of(0, 3, 255)) rejectByte(4, kind);
        for (int end = 0; end < EVENT.size(); end++) {
            var prefix = EVENT.substring(0, end);
            assertThrows(IllegalArgumentException.class, () -> Envelope.decode(prefix));
        }
        assertThrows(IllegalArgumentException.class, () -> Envelope.decode(EVENT.concat(EVENT)));
    }

    private static void rejectByte(int index, int value) {
        var bytes = EVENT.toByteArray();
        bytes[index] = (byte) value;
        assertThrows(IllegalArgumentException.class, () -> Envelope.decode(ByteString.copyFrom(bytes)));
    }

    @Test
    void rejectsMalformedTextAndLengthsBeforeAllocating() {
        for (int value : List.of(0, 32, 0x80, 0xff)) rejectByte(9, value);
        for (int offset : List.of(5, 10, 15, 19)) {
            for (int length : List.of(-1, 1025, Integer.MAX_VALUE)) {
                var bytes = EVENT.toByteArray();
                ByteBuffer.wrap(bytes).putInt(offset, length);
                assertThrows(IllegalArgumentException.class, () -> Envelope.decode(ByteString.copyFrom(bytes)));
            }
        }
        for (var id : List.of("", " ", "\ud800", "🚲".repeat(256) + "a")) {
            assertThrows(IllegalArgumentException.class, () -> new Envelope(Kind.EVENT, id, "m", "", EVENT));
            assertThrows(IllegalArgumentException.class, () -> new Envelope(Kind.EVENT, "e", id, "", EVENT));
            if (!id.isEmpty()) {
                assertThrows(IllegalArgumentException.class, () -> new Envelope(Kind.EVENT, "e", "m", id, EVENT));
            }
        }
    }

    @Test
    void frameBoundIncludesIdentifiersAndLengthPrefixes() {
        // Share immutable chunks so this boundary case need not allocate two 64 MiB buffers.
        var chunk = ByteString.copyFrom(new byte[1024]);
        while (chunk.size() < Envelope.MAX_FRAME_BYTES) chunk = chunk.concat(chunk);
        var payload = chunk.substring(23);
        var event = new Envelope(Kind.EVENT, "e", "m", "", payload);
        var frame = event.encode();
        assertEquals(Envelope.MAX_FRAME_BYTES, frame.size());
        assertEquals(payload.size(), Envelope.decode(frame).payload().size());
        assertThrows(IllegalArgumentException.class, () -> new Envelope(Kind.EVENT, "é", "m", "", payload));
        assertThrows(IllegalArgumentException.class, () -> Envelope.decode(frame.concat(EVENT)));
    }
}
