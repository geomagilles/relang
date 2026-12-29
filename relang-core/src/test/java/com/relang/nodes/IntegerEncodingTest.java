package com.relang.nodes;

import com.google.gson.JsonParser;
import com.google.protobuf.ByteString;
import com.relang.proto.ResumableStateProtos.LocalValue;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IntegerEncodingTest {
    @Test
    void exactValuesHaveOneCanonicalEncoding() {
        for (var input : List.of("9223372036854775808", "-9223372036854775809", "18446744073709551615",
                "18446744073709551616", "-18446744073709551616")) {
            var n = new BigInteger(input);
            var value = new WideInt(n);
            var proto = StateValueCodec.toProto(value);
            assertArrayEquals(n.toByteArray(), proto.getBigIntegerValue().toByteArray());
            assertEquals(value, StateValueCodec.fromProto(proto, null));
            var json = StateValueCodec.toJson(value);
            assertEquals(HexFormat.of().formatHex(n.toByteArray()), json.getAsJsonObject().get("$int").getAsString());
            assertEquals(value, StateValueCodec.fromJson(JsonParser.parseString(json.toString()), null));
            assertEquals(n.abs().bitLength(), IntegerLimits.magnitude(value));
        }
        assertEquals(64, IntegerLimits.magnitude(Long.MIN_VALUE));
        assertEquals(0, IntegerLimits.magnitude(0L));
    }

    @Test
    void rejectsCompactRedundantOrAmbiguousEncodings() {
        for (var bad : List.of("", "01", "000100000000000000", "ffff00000000000000")) {
            var value = LocalValue.newBuilder().setBigIntegerValue(ByteString.copyFrom(HexFormat.of().parseHex(bad))).build();
            assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromProto(value, null));
        }
        for (var bad : List.of("9223372036854775808", "{\"$int\":\"FF7fffffffffffffff\"}",
                "{\"$int\":\"01\"}", "{\"$int\":\"008000000000000000\",\"other\":0}")) {
            assertThrows(IllegalArgumentException.class, () -> StateValueCodec.fromJson(JsonParser.parseString(bad), null));
        }
    }
}
