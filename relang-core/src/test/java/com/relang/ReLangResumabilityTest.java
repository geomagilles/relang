package com.relang;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.relang.nodes.AwaitableHandle;
import com.relang.nodes.ResumableState;
import com.relang.nodes.SuspendedResult;
import com.relang.proto.ResumableStateProtos.FrameStateProto;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.HostAccess;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Value;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class ReLangResumabilityTest {

    private Context context;

    @BeforeEach
    void setUp() {
        context = Context.newBuilder()
                .option("engine.WarnInterpreterOnly", "false")
                .allowAllAccess(true)
                .allowHostAccess(HostAccess.ALL)
                .build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void testSimpleCheckpoint() {
        String src = """
                let x = 10;
                await timer(0ms);
                x + 20;
                """;

        // First run: hits checkpoint, returns SuspendedResult
        Value result1 = context.eval("relang", src);

        assertTrue(result1.isHostObject(), "Result should be a SuspendedResult");
        SuspendedResult suspended = result1.asHostObject();
        assertNotNull(suspended.state());

        // Resume by passing state back via polyglot bindings
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(suspended));
        Value result2 = context.eval("relang", src);

        assertEquals(30, result2.asLong());
    }

    @Test
    void testCheckpointInFunction() {
        String src = """
                fn work(): Int {
                    let x = 10;
                    await timer(0ms);
                    return x + 20;
                }
                work();
                """;

        // First run: hits checkpoint
        Value result1 = context.eval("relang", src);

        assertTrue(result1.isHostObject(), "Result should be a SuspendedResult");
        SuspendedResult suspended = result1.asHostObject();

        // Resume
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(suspended));
        Value result2 = context.eval("relang", src);

        assertEquals(30, result2.asLong());
    }

    @Test
    void testCheckpointInNestedFunction() {
        String src = """
                fn inner(): Int {
                    let y = 5;
                    await timer(0ms);
                    return y * 2;
                }
                fn outer(): Int {
                    let x = 10;
                    let result = inner();
                    return x + result;
                }
                outer();
                """;

        // First run: hits checkpoint in inner()
        Value result1 = context.eval("relang", src);

        assertTrue(result1.isHostObject(), "Result should be a SuspendedResult");
        SuspendedResult suspended = result1.asHostObject();

        // Verify we have frames for both outer() and inner()
        ResumableState state = suspended.state();
        assertFalse(state.isEmpty(), "State should have captured frames");

        // Resume
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(suspended));
        Value result2 = context.eval("relang", src);

        // inner() returns 5*2=10, outer() returns 10+10=20
        assertEquals(20, result2.asLong());
    }

    @Test
    void testMultipleCheckpoints() {
        String src = """
                var x = 1;
                await timer(0ms);
                x = x + 10;
                await timer(0ms);
                x = x + 100;
                x;
                """;

        // First checkpoint
        Value result1 = context.eval("relang", src);
        assertTrue(result1.isHostObject());
        SuspendedResult suspended1 = result1.asHostObject();

        // Resume to second checkpoint
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(suspended1));
        Value result2 = context.eval("relang", src);
        assertTrue(result2.isHostObject());
        SuspendedResult suspended2 = result2.asHostObject();

        // Resume to completion
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(suspended2));
        Value result3 = context.eval("relang", src);

        assertEquals(111, result3.asLong());
    }

    @Test
    void testCheckpointPreservesLocalVariables() {
        String src = """
                let a = 1;
                let b = 2;
                let c = 3;
                await timer(0ms);
                a + b + c;
                """;

        Value result1 = context.eval("relang", src);
        assertTrue(result1.isHostObject());
        SuspendedResult suspended = result1.asHostObject();

        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(suspended));
        Value result2 = context.eval("relang", src);

        assertEquals(6, result2.asLong());
    }

    @Test
    void testSerializationRoundTrip() throws Exception {
        String src = """
                fn compute(): Int {
                    let x = 42;
                    let y = 100;
                    await timer(0ms);
                    return x + y;
                }
                compute();
                """;

        // First run: hits checkpoint
        Value result1 = context.eval("relang", src);
        assertTrue(result1.isHostObject());
        SuspendedResult original = result1.asHostObject();

        // Serialize to bytes
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(original);
        }
        byte[] serialized = baos.toByteArray();

        // Verify we got some bytes
        assertTrue(serialized.length > 0, "Serialized data should not be empty");

        // Deserialize from bytes
        SuspendedResult deserialized;
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(serialized))) {
            deserialized = (SuspendedResult) ois.readObject();
        }

        // Verify deserialized state
        assertNotNull(deserialized);
        assertNotNull(deserialized.state());
        assertFalse(deserialized.state().isEmpty());

        // Resume with deserialized state
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(deserialized));
        Value result2 = context.eval("relang", src);

        assertEquals(142, result2.asLong());
    }

    @Test
    void testSerializationWithNestedCalls() throws Exception {
        String src = """
                fn inner(): Int {
                    let a = 10;
                    await timer(0ms);
                    return a * 3;
                }
                fn outer(): Int {
                    let b = 5;
                    let result = inner();
                    return b + result;
                }
                outer();
                """;

        // First run: hits checkpoint in inner()
        Value result1 = context.eval("relang", src);
        SuspendedResult original = result1.asHostObject();

        // Verify frame count (should have frames for: top-level, outer, inner)
        assertTrue(original.state().getFrameCount() >= 2,
                "Should have multiple frames for nested calls");

        // Serialize and deserialize
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
            oos.writeObject(original);
        }

        SuspendedResult deserialized;
        try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
            deserialized = (SuspendedResult) ois.readObject();
        }

        // Resume with deserialized state
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(deserialized));
        Value result2 = context.eval("relang", src);

        // inner() returns 10*3=30, outer() returns 5+30=35
        assertEquals(35, result2.asLong());
    }

    @Test
    void testJsonStructureSimple() {
        String src = """
                let x = 42;
                await timer(0ms);
                x;
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        String json = suspended.toJson();
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();

        // Verify root structure
        assertTrue(root.has("frames"), "Root should have 'frames' array");
        JsonArray frames = root.getAsJsonArray("frames");

        // Top-level code has 1 frame
        assertEquals(1, frames.size(), "Should have 1 frame for top-level code");

        // Check the frame structure
        JsonObject frame = frames.get(0).getAsJsonObject();
        assertTrue(frame.has("locals"), "Frame should have 'locals'");
        assertTrue(frame.has("executionPath"), "Frame should have 'executionPath'");

        // Verify locals
        JsonObject locals = frame.getAsJsonObject("locals");
        assertTrue(locals.has("x"), "Locals should contain 'x'");
        assertEquals(42, locals.get("x").getAsLong(), "x should be 42");

        // Verify execution path
        JsonArray path = frame.getAsJsonArray("executionPath");
        assertNotNull(path, "executionPath should be an array");
        assertFalse(path.isEmpty(), "executionPath should not be empty");

        // Verify round-trip works
        SuspendedResult deserialized = SuspendedResult.fromJson(json);
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(deserialized));
        assertEquals(42, context.eval("relang", src).asLong());
    }

    @Test
    void testJsonStructureWithBooleans() {
        String src = """
                var x = 1;
                let flag = 1 < 2;
                await timer(0ms);
                if (flag) { x = x + 100; }
                x;
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        String json = suspended.toJson();
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        JsonArray frames = root.getAsJsonArray("frames");

        // Find the frame with our variables
        JsonObject frameWithVars = frames.get(0).getAsJsonObject();
        JsonObject locals = frameWithVars.getAsJsonObject("locals");

        // Verify Long type
        assertTrue(locals.has("x"), "Locals should contain 'x'");
        assertTrue(locals.get("x").getAsJsonPrimitive().isNumber(), "x should be a number");
        assertEquals(1, locals.get("x").getAsLong());

        // Verify Boolean type
        assertTrue(locals.has("flag"), "Locals should contain 'flag'");
        assertTrue(locals.get("flag").getAsJsonPrimitive().isBoolean(), "flag should be a boolean");
        assertTrue(locals.get("flag").getAsBoolean(), "flag should be true");

        // Verify round-trip preserves types and execution works
        SuspendedResult deserialized = SuspendedResult.fromJson(json);
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(deserialized));
        assertEquals(101, context.eval("relang", src).asLong());
    }

    @Test
    void testJsonStructureNestedCalls() {
        String src = """
                fn inner(): Int {
                    let a = 10;
                    await timer(0ms);
                    return a * 3;
                }
                fn outer(): Int {
                    let b = 5;
                    let result = inner();
                    return b + result;
                }
                outer();
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        String json = suspended.toJson();
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        JsonArray frames = root.getAsJsonArray("frames");

        // Should have multiple frames for nested calls
        assertTrue(frames.size() >= 3, "Should have at least 3 frames (inner, outer, top-level)");

        // Verify inner() frame has 'a'
        boolean foundA = false;
        boolean foundB = false;
        for (int i = 0; i < frames.size(); i++) {
            JsonObject frame = frames.get(i).getAsJsonObject();
            JsonObject locals = frame.getAsJsonObject("locals");
            if (locals.has("a")) {
                assertEquals(10, locals.get("a").getAsLong(), "a should be 10");
                foundA = true;
            }
            if (locals.has("b")) {
                assertEquals(5, locals.get("b").getAsLong(), "b should be 5");
                foundB = true;
            }
        }
        assertTrue(foundA, "Should find variable 'a' from inner()");
        assertTrue(foundB, "Should find variable 'b' from outer()");

        // Each frame should have valid structure
        for (int i = 0; i < frames.size(); i++) {
            JsonObject frame = frames.get(i).getAsJsonObject();
            assertTrue(frame.has("locals"), "Frame " + i + " should have 'locals'");
            assertTrue(frame.has("executionPath"), "Frame " + i + " should have 'executionPath'");
            assertTrue(frame.get("locals").isJsonObject(), "locals should be an object");
            assertTrue(frame.get("executionPath").isJsonArray(), "executionPath should be an array");
        }

        // Verify round-trip works
        SuspendedResult deserialized = SuspendedResult.fromJson(json);
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(deserialized));
        assertEquals(35, context.eval("relang", src).asLong());
    }

    @Test
    void testJsonStructureMultipleVariables() {
        String src = """
                let a = 1;
                let b = 2;
                let c = 3;
                let d = 4;
                let e = 5;
                await timer(0ms);
                a + b + c + d + e;
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        String json = suspended.toJson();
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        JsonArray frames = root.getAsJsonArray("frames");

        // Find frame with all variables
        JsonObject frameWithVars = frames.get(0).getAsJsonObject();
        JsonObject locals = frameWithVars.getAsJsonObject("locals");

        // Verify all variables present with correct values
        assertEquals(1, locals.get("a").getAsLong());
        assertEquals(2, locals.get("b").getAsLong());
        assertEquals(3, locals.get("c").getAsLong());
        assertEquals(4, locals.get("d").getAsLong());
        assertEquals(5, locals.get("e").getAsLong());

        // Verify round-trip
        SuspendedResult deserialized = SuspendedResult.fromJson(json);
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(deserialized));
        assertEquals(15, context.eval("relang", src).asLong());
    }

    @Test
    void testJsonExecutionPathStructure() {
        String src = """
                var x = 1;
                x = x + 1;
                x = x + 1;
                await timer(0ms);
                x = x + 1;
                x;
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        String json = suspended.toJson();
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        JsonArray frames = root.getAsJsonArray("frames");

        // Check execution path contains integers
        JsonObject frame = frames.get(0).getAsJsonObject();
        JsonArray path = frame.getAsJsonArray("executionPath");

        for (int i = 0; i < path.size(); i++) {
            assertTrue(path.get(i).getAsJsonPrimitive().isNumber(),
                    "Path element " + i + " should be a number");
        }

        assertEquals(JsonParser.parseString("[-2, 2]"), path, "Await site after timer creation");

        // Verify round-trip
        SuspendedResult deserialized = SuspendedResult.fromJson(json);
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(deserialized));
        assertEquals(4, context.eval("relang", src).asLong());
    }

    @Test
    void testJsonCompactForSnapshotAccounting() {
        String src = """
                let myVar = 42;
                await timer(0ms);
                myVar;
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        String json = suspended.toJson();

        assertFalse(json.contains("\n"), "Charged JSON should be compact");
        assertEquals(json, suspended.toJson(), "Encoding must be deterministic");

        // Should still be valid JSON
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        assertNotNull(root);
    }

    // ==================== Protobuf Serialization Tests ====================

    @Test
    void testProtoSerializationRoundTrip() throws Exception {
        String src = """
                fn compute(): Int {
                    let x = 42;
                    let y = 100;
                    await timer(0ms);
                    return x + y;
                }
                compute();
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult original = result1.asHostObject();

        // Serialize to protobuf bytes
        byte[] protoBytes = original.toProtoBytes();

        // Verify we got some bytes (should be compact)
        assertTrue(protoBytes.length > 0, "Protobuf bytes should not be empty");
        var proto = original.toProto();
        assertEquals(9, proto.getHeader().getSnapshotVersion());
        assertEquals(32, proto.getChecksum().size());
        assertTrue(proto.toBuilder().clearHeader().clearChecksum().clearAwaitables().clearAwaitedHandleId()
                .build().getSerializedSize() < 200,
                "The original frame and source payload should remain compact");
        assertEquals(1, proto.getAwaitablesCount());
        assertTrue(protoBytes.length < 620, "Bound the v2 snapshot including the timer and its ID: " + protoBytes.length);

        // Deserialize from protobuf bytes
        SuspendedResult deserialized = SuspendedResult.fromProtoBytes(protoBytes);

        // Verify state preserved
        assertNotNull(deserialized);
        assertEquals(original.state().getFrameCount(), deserialized.state().getFrameCount());

        // Resume with deserialized state
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(deserialized));
        Value result2 = context.eval("relang", src);

        assertEquals(142, result2.asLong());
    }

    @Test
    void testProtoStructure() throws Exception {
        String src = """
                let x = 42;
                let flag = 1 < 2;
                await timer(0ms);
                x;
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        // Get the proto message directly
        ResumableStateProto proto = suspended.toProto();

        // Verify structure
        assertEquals(1, proto.getFramesCount(), "Should have 1 frame");

        FrameStateProto frame = proto.getFrames(0);

        // Check locals
        assertTrue(frame.containsLocals("x"), "Should have local 'x'");
        assertTrue(frame.containsLocals("flag"), "Should have local 'flag'");

        LocalValue xValue = frame.getLocalsOrThrow("x");
        assertTrue(xValue.hasLongValue(), "x should be a long");
        assertEquals(42, xValue.getLongValue());

        LocalValue flagValue = frame.getLocalsOrThrow("flag");
        assertTrue(flagValue.hasBoolValue(), "flag should be a boolean");
        assertTrue(flagValue.getBoolValue());

        // Check execution path
        assertTrue(frame.getExecutionPathCount() > 0, "Should have execution path");

        // Verify round-trip works
        SuspendedResult deserialized = SuspendedResult.fromProto(proto);
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(deserialized));
        assertEquals(42, context.eval("relang", src).asLong());
    }

    @Test
    void testProtoWithNestedCalls() throws Exception {
        String src = """
                fn inner(): Int {
                    let a = 10;
                    await timer(0ms);
                    return a * 3;
                }
                fn outer(): Int {
                    let b = 5;
                    let result = inner();
                    return b + result;
                }
                outer();
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult original = result1.asHostObject();

        // Serialize to protobuf
        byte[] protoBytes = original.toProtoBytes();
        ResumableStateProto proto = ResumableStateProto.parseFrom(protoBytes);

        // Verify multiple frames
        assertTrue(proto.getFramesCount() >= 3, "Should have at least 3 frames");

        // Find frames with our variables
        boolean foundA = false;
        boolean foundB = false;
        for (FrameStateProto frame : proto.getFramesList()) {
            if (frame.containsLocals("a")) {
                assertEquals(10, frame.getLocalsOrThrow("a").getLongValue());
                foundA = true;
            }
            if (frame.containsLocals("b")) {
                assertEquals(5, frame.getLocalsOrThrow("b").getLongValue());
                foundB = true;
            }
        }
        assertTrue(foundA, "Should find variable 'a' from inner()");
        assertTrue(foundB, "Should find variable 'b' from outer()");

        // Verify round-trip works
        SuspendedResult deserialized = SuspendedResult.fromProtoBytes(protoBytes);
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(deserialized));
        assertEquals(35, context.eval("relang", src).asLong());
    }

    @Test
    void testProtoSmallerThanJson() {
        String src = """
                let a = 1;
                let b = 2;
                let c = 3;
                let d = 4;
                let e = 5;
                await timer(0ms);
                a + b + c + d + e;
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        byte[] protoBytes = suspended.toProtoBytes();
        String json = suspended.toJson();

        // Protobuf should be significantly smaller
        assertTrue(protoBytes.length < json.length(),
                "Protobuf (" + protoBytes.length + " bytes) should be smaller than JSON (" + json.length() + " bytes)");

        // Typically 3-5x smaller
        double ratio = (double) json.length() / protoBytes.length;
        assertTrue(ratio > 2.0,
                "JSON should be at least 2x larger than protobuf (actual ratio: " + ratio + ")");
    }

    @Test
    void testProtoAndJsonProduceSameResult() throws Exception {
        String src = """
                fn work(): Int {
                    let x = 123;
                    let flag = 1 == 1;
                    await timer(0ms);
                    if (flag) { return x * 2; }
                    return 0;
                }
                work();
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult original = result1.asHostObject();

        // Serialize both ways
        String json = original.toJson();
        byte[] protoBytes = original.toProtoBytes();

        // Deserialize both
        SuspendedResult fromJson = SuspendedResult.fromJson(json);
        SuspendedResult fromProto = SuspendedResult.fromProtoBytes(protoBytes);

        // Both should produce the same result when resumed
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(fromJson));
        long jsonResult = context.eval("relang", src).asLong();

        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(fromProto));
        long protoResult = context.eval("relang", src).asLong();

        assertEquals(246, jsonResult);
        assertEquals(246, protoResult);
        assertEquals(jsonResult, protoResult, "JSON and Protobuf should produce identical results");
    }

    // ==================== Source Hash Validation Tests ====================

    @Test
    void testSourceHashIncludedInState() {
        String src = """
                let x = 42;
                await timer(0ms);
                x;
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        // Verify source hash is set
        String sourceHash = suspended.state().getSourceHash();
        assertNotNull(sourceHash, "Source hash should be set");
        assertEquals(64, sourceHash.length(), "SHA-256 hash should be 64 hex characters");
    }

    @Test
    void testSourceHashInJson() {
        String src = """
                let x = 42;
                await timer(0ms);
                x;
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        String json = suspended.toJson();
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();

        // Verify JSON contains sourceHash
        assertTrue(root.has("sourceHash"), "JSON should contain sourceHash");
        String jsonHash = root.get("sourceHash").getAsString();
        assertEquals(64, jsonHash.length(), "SHA-256 hash should be 64 hex characters");

        // Verify round-trip preserves hash
        SuspendedResult restored = SuspendedResult.fromJson(json);
        assertEquals(jsonHash, restored.state().getSourceHash());
    }

    @Test
    void testSourceHashInProto() throws Exception {
        String src = """
                let x = 42;
                await timer(0ms);
                x;
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        ResumableStateProto proto = suspended.toProto();

        // Verify proto contains sourceHash
        assertTrue(proto.hasSourceHash(), "Proto should contain sourceHash");
        String protoHash = proto.getSourceHash();
        assertEquals(64, protoHash.length(), "SHA-256 hash should be 64 hex characters");

        // Verify round-trip preserves hash
        SuspendedResult restored = SuspendedResult.fromProto(proto);
        assertEquals(protoHash, restored.state().getSourceHash());
    }

    @Test
    void testSameCodeProducesSameHash() {
        String src = """
                let x = 42;
                await timer(0ms);
                x;
                """;

        // Run twice with same code
        Value result1 = context.eval("relang", src);
        SuspendedResult suspended1 = result1.asHostObject();
        String hash1 = suspended1.state().getSourceHash();

        // Resume first, then run again
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(suspended1));
        context.eval("relang", src);

        // Clear and run fresh
        context.getPolyglotBindings().removeMember("resumeState");
        Value result2 = context.eval("relang", src);
        SuspendedResult suspended2 = result2.asHostObject();
        String hash2 = suspended2.state().getSourceHash();

        assertEquals(hash1, hash2, "Same code should produce same hash");
    }

    @Test
    void testDifferentCodeProducesDifferentHash() {
        String src1 = """
                let x = 42;
                await timer(0ms);
                x;
                """;

        String src2 = """
                let x = 43;
                await timer(0ms);
                x;
                """;

        Value result1 = context.eval("relang", src1);
        SuspendedResult suspended1 = result1.asHostObject();

        // Resume to clear state
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(suspended1));
        context.eval("relang", src1);
        context.getPolyglotBindings().removeMember("resumeState");

        Value result2 = context.eval("relang", src2);
        SuspendedResult suspended2 = result2.asHostObject();

        assertNotEquals(
                suspended1.state().getSourceHash(),
                suspended2.state().getSourceHash(),
                "Different code should produce different hash"
        );
    }

    @Test
    void testResumeWithChangedCodeFails() {
        String srcOriginal = """
                let x = 42;
                await timer(0ms);
                x + 10;
                """;

        String srcModified = """
                let x = 42;
                let y = 1;
                await timer(0ms);
                x + 10;
                """;

        // Suspend with original code
        Value result1 = context.eval("relang", srcOriginal);
        SuspendedResult suspended = result1.asHostObject();

        // Try to resume with modified code - should fail
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(suspended));

        // Truffle wraps exceptions in PolyglotException
        PolyglotException ex = assertThrows(
                PolyglotException.class,
                () -> context.eval("relang", srcModified),
                "Resume with changed code should throw exception"
        );
        assertTrue(ex.getMessage().contains("StateCodeMismatchException")
                        || ex.getMessage().contains("Source code has changed"),
                "Exception should indicate source code mismatch");
    }

    @Test
    void testResumeWithSameCodeSucceeds() {
        String src = """
                let x = 42;
                await timer(0ms);
                x + 10;
                """;

        // Suspend
        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        // Resume with same code - should succeed
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(suspended));
        Value result2 = context.eval("relang", src);

        assertEquals(52, result2.asLong());
    }

    // ==================== S5: Awaitables & Await Tests ====================

    @Test
    void testAwaitPendingSuspends() {
        String src = """
                let x = 10;
                let handle = request("echo", 0, 1, 1h);
                let result = await handle;
                x + result;
                """;

        // First run: should suspend on await of pending handle
        Value result1 = context.eval("relang", src);
        assertTrue(result1.isHostObject(), "Should suspend on pending await");
        SuspendedResult suspended = result1.asHostObject();

        // Verify awaitable table and awaited handle ID
        assertNotNull(suspended.state().getAwaitableTable(), "Should have awaitable table");
        assertNotNull(suspended.state().getAwaitedHandleId(), "Should record awaited handle ID");

        // Resolve the pending awaitable
        String awaitedId = suspended.state().getAwaitedHandleId();
        AwaitableHandle handle = suspended.state().getAwaitableTable().get(awaitedId);
        assertNotNull(handle, "Handle should be in the table");
        assertTrue(handle.isPending(), "Handle should be pending before resolve");
        handle.resolve(42L);

        // Resume
        context.getPolyglotBindings().putMember("resumeState", suspended);
        Value result2 = context.eval("relang", src);
        assertEquals(52, result2.asLong()); // 10 + 42
    }

    @Test
    void testDispatchLimitContinuesAfterStandaloneSuccess() {
        var src = """
                let jobs = [1, 2, 3].map { request("echo", it, 1, 1h) }.concurrency(1)
                let first: Int = await jobs[0] catch return
                first
                """;
        SuspendedResult first = context.eval("relang", src).asHostObject();
        var table = first.state().getAwaitableTable();
        var ids = table.dispatchLimits().groups().getFirst().members();
        table.get(ids.getFirst()).resolve(1L);
        context.getPolyglotBindings().putMember("resumeState", first);
        assertEquals(1L, context.eval("relang", src).asLong());
        assertTrue(table.dispatchLimits().admitted(ids.get(1)));
        assertFalse(table.dispatchLimits().admitted(ids.get(2)));
        table.get(ids.get(1)).resolve(2L);
        assertTrue(table.dispatchLimits().admitted(ids.get(2)));
        table.get(ids.get(2)).resolve(3L);
        assertTrue(table.dispatchLimits().groups().getFirst().occupied().isEmpty());
    }

    @Test
    void testDispatchLimitRestoresBeforeAReadyCallerWithdraws() throws Exception {
        var src = """
                let jobs = [1, 2, 3].map { request("echo", it, 1, 1h) }.concurrency(1)
                let second: Int = await jobs[1] catch return
                jobs.concurrency(2)
                jobs[2].cancel()
                second
                """;
        SuspendedResult first = context.eval("relang", src).asHostObject();
        context.getPolyglotBindings().putMember("resumeState", SuspendedResult.fromJson(first.toJson()));
        // An idle poll must preserve the awaited position for subsequent sibling replies.
        SuspendedResult initial = context.eval("relang", src).asHostObject();
        var table = initial.state().getAwaitableTable();
        var group = table.dispatchLimits().groups().getFirst();
        var ids = group.members();
        assertEquals(List.of(ids.getFirst()), group.occupied());
        var queued = table.get(ids.get(1));
        assertThrows(IllegalStateException.class, () -> queued.resolve(2L));
        table.get(ids.getFirst()).resolve(1L);
        initial = SuspendedResult.fromJson(initial.toJson());
        initial = SuspendedResult.fromProtoBytes(initial.toProtoBytes());
        assertTrue(initial.state().getAwaitableTable().dispatchLimits().admitted(ids.get(1)));
        context.getPolyglotBindings().putMember("resumeState", initial);
        SuspendedResult next = context.eval("relang", src).asHostObject();
        var restored = SuspendedResult.fromProtoBytes(next.toProtoBytes());
        table = restored.state().getAwaitableTable();
        assertEquals(List.of(ids.get(1)), table.dispatchLimits().groups().getFirst().occupied());
        table.get(ids.get(1)).resolve(2L);
        assertFalse(table.dispatchLimits().admitted(ids.get(2)));
        context.getPolyglotBindings().putMember("resumeState", restored);
        assertEquals(2L, context.eval("relang", src).asLong());
        assertTrue(table.get(ids.get(2)).isFailed());
        assertEquals(1, table.dispatchLimits().groups().size());
    }

    @Test
    void testAwaitResolvedDoesNotSuspend() {
        String src = "let h = request(\"echo\", 42, 1, 1h); let alias = h; await h; await alias;";
        Value result = TestEvents.echo(context, src, 1);
        assertFalse(result.isHostObject(), "Should NOT suspend on resolved await");
        assertEquals(42, result.asLong());
    }

    @Test
    void testMultipleAwaitsSequential() {
        String src = """
                let a = request("echo", 0, 1, 1h);
                let b = request("echo", 0, 1, 1h);
                let x = await a;
                let y = await b;
                x + y;
                """;

        // First suspension (await a)
        Value result1 = context.eval("relang", src);
        assertTrue(result1.isHostObject());
        SuspendedResult suspended1 = result1.asHostObject();
        suspended1.state().getAwaitableTable()
                .get(suspended1.state().getAwaitedHandleId()).resolve(10L);

        // Resume -> second suspension (await b)
        context.getPolyglotBindings().putMember("resumeState", suspended1);
        Value result2 = context.eval("relang", src);
        assertTrue(result2.isHostObject());
        SuspendedResult suspended2 = result2.asHostObject();
        suspended2.state().getAwaitableTable()
                .get(suspended2.state().getAwaitedHandleId()).resolve(20L);

        // Resume -> completion
        context.getPolyglotBindings().putMember("resumeState", suspended2);
        Value result3 = context.eval("relang", src);
        assertEquals(30, result3.asLong());
    }

    @Test
    void testResolvedAwaitableNotReplayedOnResume() {
        String src = """
                let a = request("echo", 0, 1, 1h);
                let x = await a;
                let b = request("echo", 0, 1, 1h);
                let y = await b;
                x + y;
                """;

        // First suspension (await a)
        Value result1 = context.eval("relang", src);
        SuspendedResult suspended1 = result1.asHostObject();
        String awaitedId1 = suspended1.state().getAwaitedHandleId();
        suspended1.state().getAwaitableTable().get(awaitedId1).resolve(100L);

        // Resume -> hits await b (second suspension)
        context.getPolyglotBindings().putMember("resumeState", suspended1);
        Value result2 = context.eval("relang", src);
        SuspendedResult suspended2 = result2.asHostObject();

        // Verify 'a' is still resolved in the table (not re-created as pending)
        AwaitableHandle handleA = null;
        for (var h : suspended2.state().getAwaitableTable().getAll().values()) {
            if (h.isResolved() && Long.valueOf(100L).equals(h.getResult())) {
                handleA = h;
                break;
            }
        }
        assertNotNull(handleA, "Previously resolved awaitable should still be resolved");

        // Resolve b and complete
        suspended2.state().getAwaitableTable()
                .get(suspended2.state().getAwaitedHandleId()).resolve(200L);
        context.getPolyglotBindings().putMember("resumeState", suspended2);
        Value result3 = context.eval("relang", src);
        assertEquals(300, result3.asLong());
    }

    @Test
    void testAwaitableTableJsonRoundTrip() {
        String src = """
                let h = request("echo", 0, 1, 1h);
                let x = await h;
                x;
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        // Resolve and serialize to JSON
        suspended.state().getAwaitableTable()
                .get(suspended.state().getAwaitedHandleId()).resolve(99L);
        String json = suspended.toJson();

        // Restore from JSON and resume
        SuspendedResult restored = SuspendedResult.fromJson(json);
        context.getPolyglotBindings().putMember("resumeState", restored);
        Value result2 = context.eval("relang", src);
        assertEquals(99, result2.asLong());
    }

    @Test
    void testAwaitableTableProtoRoundTrip() throws Exception {
        String src = """
                let h = request("echo", 0, 1, 1h);
                let x = await h;
                x;
                """;

        Value result1 = context.eval("relang", src);
        SuspendedResult suspended = result1.asHostObject();

        // Resolve and serialize to protobuf
        suspended.state().getAwaitableTable()
                .get(suspended.state().getAwaitedHandleId()).resolve(77L);
        byte[] protoBytes = suspended.toProtoBytes();

        // Restore from protobuf and resume
        SuspendedResult restored = SuspendedResult.fromProtoBytes(protoBytes);
        context.getPolyglotBindings().putMember("resumeState", restored);
        Value result2 = context.eval("relang", src);
        assertEquals(77, result2.asLong());
    }

    @Test
    void testFrameStateWithNewTypes() {
        // Verify FrameState can serialize Double, String, none
        String src = """
                let x = 3.14;
                let s = "hello";
                let n = none;
                await timer(0ms);
                x;
                """;

        Value result1 = context.eval("relang", src);
        assertTrue(result1.isHostObject());
        SuspendedResult suspended = result1.asHostObject();

        // Verify JSON round-trip
        String json = suspended.toJson();
        SuspendedResult restored = SuspendedResult.fromJson(json);
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(restored));
        Value result2 = context.eval("relang", src);
        assertEquals(3.14, result2.asDouble(), 0.001);
    }

    @Test
    void testFrameStateWithNewTypesProto() throws Exception {
        String src = """
                let x = 3.14;
                let s = "hello";
                let n = none;
                await timer(0ms);
                x;
                """;

        Value result1 = context.eval("relang", src);
        assertTrue(result1.isHostObject());
        SuspendedResult suspended = result1.asHostObject();

        // Verify protobuf round-trip
        byte[] protoBytes = suspended.toProtoBytes();
        SuspendedResult restored = SuspendedResult.fromProtoBytes(protoBytes);
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(restored));
        Value result2 = context.eval("relang", src);
        assertEquals(3.14, result2.asDouble(), 0.001);
    }

    @Test
    void testAwaitInNestedFunction() {
        String src = """
                fn inner() {
                    let h = request("echo", 0, 1, 1h);
                    return await h;
                }
                fn outer() {
                    let x = 10;
                    let result = inner();
                    return x + result;
                }
                outer();
                """;

        // First run: suspends in inner() on pending await
        Value result1 = context.eval("relang", src);
        assertTrue(result1.isHostObject(), "Should suspend");
        SuspendedResult suspended = result1.asHostObject();

        // Resolve the awaitable
        suspended.state().getAwaitableTable()
                .get(suspended.state().getAwaitedHandleId()).resolve(5L);

        // Resume -> should complete
        context.getPolyglotBindings().putMember("resumeState", suspended);
        Value result2 = context.eval("relang", src);
        assertEquals(15, result2.asLong()); // 10 + 5
    }

    @Test
    void testMixedCheckpointAndAwait() {
        // A program with both a timer followed by a request
        String src = """
                let x = 10;
                await timer(0ms);
                let h = request("echo", 0, 1, 1h);
                let y = await h;
                x + y;
                """;

        // First suspension: checkpoint
        Value result1 = context.eval("relang", src);
        assertTrue(result1.isHostObject(), "Should suspend at checkpoint");
        SuspendedResult suspended1 = result1.asHostObject();

        // Resume past checkpoint -> second suspension: await pending
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(suspended1));
        Value result2 = context.eval("relang", src);
        assertTrue(result2.isHostObject(), "Should suspend at await");
        SuspendedResult suspended2 = result2.asHostObject();

        // Resolve and resume to completion
        suspended2.state().getAwaitableTable()
                .get(suspended2.state().getAwaitedHandleId()).resolve(20L);
        context.getPolyglotBindings().putMember("resumeState", suspended2);
        Value result3 = context.eval("relang", src);
        assertEquals(30, result3.asLong()); // 10 + 20
    }

    @Test
    void testHashValidationWorksAcrossSerializationFormats() throws Exception {
        String srcOriginal = """
                let x = 42;
                await timer(0ms);
                x;
                """;

        String srcModified = """
                let x = 99;
                await timer(0ms);
                x;
                """;

        // Suspend and serialize to JSON
        Value result1 = context.eval("relang", srcOriginal);
        SuspendedResult original = result1.asHostObject();
        String json = original.toJson();
        byte[] protoBytes = original.toProtoBytes();

        // Deserialize from JSON and try to resume with different code
        SuspendedResult fromJson = SuspendedResult.fromJson(json);
        context.getPolyglotBindings().putMember("resumeState", TestEvents.fireTimer(fromJson));
        PolyglotException jsonEx = assertThrows(
                PolyglotException.class,
                () -> context.eval("relang", srcModified),
                "JSON-deserialized state should validate hash"
        );
        assertTrue(jsonEx.getMessage().contains("StateCodeMismatchException")
                        || jsonEx.getMessage().contains("Source code has changed"),
                "JSON exception should indicate source code mismatch");

        // Deserialize from Proto and try to resume with different code
        SuspendedResult fromProto = SuspendedResult.fromProtoBytes(protoBytes);
        context.getPolyglotBindings().putMember("resumeState", fromProto);
        PolyglotException protoEx = assertThrows(
                PolyglotException.class,
                () -> context.eval("relang", srcModified),
                "Proto-deserialized state should validate hash"
        );
        assertTrue(protoEx.getMessage().contains("StateCodeMismatchException")
                        || protoEx.getMessage().contains("Source code has changed"),
                "Proto exception should indicate source code mismatch");
    }
}
