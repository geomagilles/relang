package com.relang.bytecode;

import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.SourceRange;
import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.ReLangJson;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.ReLangTypeError;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapExecutionTest {
    private static StepResponse start(byte[] module) throws IOException {
        return StepProgram.load(module).step(StepRequest.newBuilder().setStart("maps").build());
    }

    private static StepResponse answer(byte[] module, StepResponse suspended, String name, Object value) throws IOException {
        assertEquals(1, suspended.getCommandsCount());
        var command = suspended.getCommands(0);
        assertEquals(name, command.getAction());
        var saved = StepState.parseFrom(suspended.getState().toByteArray());
        var reply = new Completion(command.getOperationId(), StateValueCodec.toProto(value));
        return StepProgram.load(module).step(StepProtocol.request(saved, reply, 10));
    }

    private static void done(Object expected, StepResponse response) {
        assertEquals(0, response.getCommandsCount());
        assertEquals(StateValueCodec.toProto(expected), response.getState().getResult(), response::toString);
    }

    @Test
    void immutableUpdateAndLookupPreserveAbsence() throws IOException {
        done(true, start(StepProgram.compile("""
                let original: Map<Int, Int> = { 1: 2 };
                let updated = original.put(1, 3);
                let counts: Map<String, Int?> = { "pending": 2, "unknown": none };
                let key: String? = none;
                let missing: Map<Int, Int>? = none;
                (original[1] ?? 0) == 2 and (updated?[1] ?? 0) == 3 and
                    (counts?["pending"] ?? 0) == 2 and counts["unknown"] == none and
                    counts["missing"] == none and counts?[key] == none and missing?[1 / 0] == none
                """)));
    }

    @Test
    void taggedArgumentsRequireAKeyKindEvenWhenEmpty() throws IOException {
        var source = "fn read(m: Map<Int,Int>): Int = m[1] ?? 0";
        var module = StepProgram.compileModule("shop", source, "shop.read");
        var json = "[{\"keyKind\":\"INT\",\"$map\":[[1,42]]}]";
        ModuleLaunch.prepare("shop", source, "shop.read", json);
        var request = StepRequest.newBuilder().setStart("run").addAllArguments(ModuleLaunch.arguments(json).stream()
                .map(StateValueCodec::toProto).toList()).build();
        done(42L, StepProgram.load(module).step(request));
        ModuleLaunch.prepare("shop", source, "shop.read", "[{\"keyKind\":\"INT\",\"$map\":[]}]");
        for (var invalid : List.of(
                "{\"$map\":[]}", "{\"$map\":[[1,42]]}", "{\"keyKind\":\"STRING\",\"$map\":[]}",
                "{\"keyKind\":\"INT\",\"$map\":[[1]]}", "{\"keyKind\":\"INT\",\"$map\":[[1,42],[1,43]]}",
                "{\"keyKind\":\"INT\",\"$map\":[[\"1\",42]]}", "{\"keyKind\":\"INT\",\"$map\":[[1,false]]}")) {
            assertThrows(IllegalArgumentException.class,
                    () -> ModuleLaunch.prepare("shop", source, "shop.read", "[" + invalid + "]"), invalid);
        }
    }

    @Test
    void resumedPutReplacesInPlaceAndRejectsDuplicateSavedKeys() throws IOException {
        var module = StepProgram.compile("""
                fn read(n: Int): Int = await dispatch("read", n)
                let m: Map<Int,Int> = { 2: read(20), 1: read(10) };
                m.put(read(2), read(42))
                """);
        var first = answer(module, start(module), "read", 20L);
        var key = answer(module, first, "read", 10L);
        var forged = key.getState().toBuilder();
        var caller = forged.getCheckpointBuilder().getFramesBuilder(0);
        var captured = caller.getLocalsMap().entrySet().stream()
                .filter(e -> e.getKey().startsWith("$") && e.getValue().hasMapValue())
                .findFirst().orElseThrow();
        var map = captured.getValue().getMapValue();
        caller.putLocals(captured.getKey(), captured.getValue().toBuilder()
                .setMapValue(map.toBuilder().addEntries(map.getEntries(0))).build());
        var program = StepProgram.load(module);
        assertThrows(StepException.class, () -> program.validate(forged.build()));
        caller.putLocals(captured.getKey(), StateValueCodec.toProto(ReLangNone.SINGLETON));
        assertThrows(StepException.class, () -> program.validate(forged.build()));
        var item = answer(module, key, "read", 2L);
        var result = answer(module, item, "read", 42L).getState().getResult().getMapValue();
        assertEquals(2, result.getEntriesCount());
        assertEquals(StateValueCodec.toProto(2L), result.getEntries(0).getKey());
        assertEquals(StateValueCodec.toProto(42L), result.getEntries(0).getValue());
        assertEquals(StateValueCodec.toProto(1L), result.getEntries(1).getKey());
        assertEquals(StateValueCodec.toProto(10L), result.getEntries(1).getValue());
    }

    @Test
    void rejectsMalformedImportedFragmentsAndKeepsLongNumbers() {
        for (var bad : List.of("\uFEFF1", "01", "1,\"injected\":true", "[1-2]", "true false", "", "[1,]")) {
            assertThrows(ReLangTypeError.class, () -> ReLangJson.insert(new ReLangJson(bad), null), bad);
        }
        var huge = "9".repeat(4096);
        assertEquals(huge, ReLangJson.insert(new ReLangJson(huge), null).getJsonText());
        assertEquals("5E-324", ReLangJson.insert(Double.MIN_VALUE, null).getJsonText());
    }

    @Test
    void computedLookupResumesOnceAndSkipsAbsentReceivers() throws IOException {
        for (var access : List.of("[", "?[")) {
            var module = StepProgram.compile("""
                    fn key(): String = await dispatch("key", 1)
                    let absent: Map<String,Int>? = none;
                    absent?[key()];
                    let m: Map<String,Int> = { "hit": 42 };
                    m%skey()]
                    """.formatted(access));
            var first = start(module);
            done(42L, answer(module, first, "key", "hit"));
            done(ReLangNone.SINGLETON, answer(module, first, "key", "miss"));
        }
        var module = StepProgram.compile("""
                fn key(): String? { await dispatch("key", 1); none }
                let empty: Map<String,Int> = {};
                empty?[key()]
                """);
        done(ReLangNone.SINGLETON, answer(module, start(module), "key", 0L));
    }

    @Test
    void wideKeysAndEscapedDollarKeysRemainDistinctAcrossRestore() throws IOException {
        var module = StepProgram.compile("""
                let a: Map<Int,Int> = { 18446744073709551617: 40, 1: 0 };
                let b: Map<String,Int> = { "\\$map": 2 };
                await dispatch("pause", 1);
                (a[18446744073709551617] ?? 0) + (b["\\$map"] ?? 0)
                """);
        done(42L, answer(module, start(module), "pause", 0L));
    }

    @Test
    void nestedMapRecordsAndObjectsInMatchArmsKeepTheirCheckedShape() throws IOException {
        done("Ada", start(StepProgram.compile("""
                type User { name: String }
                let users: Map<Int,User>? = { 7: User("Ada") };
                users?[7]?.name ?? ""
                """)));
        done(new ReLangJson("{\"name\":\"Ada\"}"), start(StepProgram.compile("""
                match true { true -> { "name": "Ada" }, false -> ({}) }
                """)));
    }

    @Test
    void validatesImportedJsonBeforeRunningLaterEntries() throws IOException {
        var module = StepProgram.compile("""
                fn later(): Int = await dispatch("later", 1)
                let raw: Json = await dispatch("raw", 1);
                { "value": raw, "after": later() }
                """);
        var first = start(module);
        var invalid = new ReLangJson("1,\"injected\":true");
        var failure = assertThrows(StepException.class, () -> answer(module, first, "raw", invalid));
        assertEquals(StepException.Kind.PROGRAM_FAILED, failure.kind());
        assertFalse(failure.getMessage().contains("injected"));
        var diagnostic = assertInstanceOf(ReLangTypeError.class, failure.getCause()).getDiagnostic();
        assertEquals(DiagnosticCodes.RUNTIME_INVALID_OPERATION, diagnostic.code());
        assertEquals(new SourceRange(3, 11, 3, 14), diagnostic.primaryRange());
        var next = answer(module, first, "raw", new ReLangJson("0.1"));
        done(new ReLangJson("{\"value\":0.1,\"after\":42}"), answer(module, next, "later", 42L));
    }

    @Test
    void deeplyNestedJsonEmbedsIdenticallyAfterResume() throws IOException {
        var source = """
                var v: Json = ({});
                for i in 0..260 { v = { "v": v }; }
                %s
                { "out": v }
                """;
        var expected = new ReLangJson("{\"out\":" + "{\"v\":".repeat(260) + "{}" + "}".repeat(261));
        done(expected, start(StepProgram.compile(source.formatted(""))));
        var module = StepProgram.compile(source.formatted("await dispatch(\"pause\", 1);"));
        done(expected, answer(module, start(module), "pause", 1L));
    }

    @Test
    void nestedJsonPreservesExactNumbers() throws IOException {
        var module = StepProgram.compile("""
                let raw: Json = await dispatch("raw", 1);
                { "int": 18446744073709551617, "nested": { "decimal": 1.0 / 10.0, "source": raw },
                  "values": [0.1, -0.0, 0.0] }
                """);
        var expected = new ReLangJson("""
                {"int":18446744073709551617,"nested":{"decimal":0.1,"source":0.10000000000000000001},"values":[0.1,0,0]}""");
        done(expected, answer(module, start(module), "raw", new ReLangJson("0.10000000000000000001")));
    }

    @Test
    void nonfiniteInsertionPanicsBeforePublishingAnyEnclosingCommand() throws IOException {
        var source = """
                let x: Float = await dispatch("float", 1);
                dispatch("publish", { "bad": x, "late": 1 / 0 }); unit
                """;
        var module = StepProgram.compile(source);
        var first = start(module);
        for (var value : new double[] {Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NaN}) {
            var result = answer(module, first, "float", value);
            assertEquals(0, result.getCommandsCount());
            var panic = result.getState().getPanic();
            assertEquals("NONFINITE_JSON", panic.getCode());
            assertEquals(source.lastIndexOf('x'), panic.getStartUtf16());
            StepProgram.load(module).validate(result.getState());
        }
    }
}
