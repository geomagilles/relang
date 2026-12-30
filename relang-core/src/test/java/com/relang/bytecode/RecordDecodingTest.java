package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.module.ModuleBundle;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker.DeclarationKind;
import com.relang.parser.ReLangTypeChecker.UserTypeInfo;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.ReLangJson;
import com.relang.nodes.StateValueCodec;
import com.relang.nodes.WideInt;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RecordDecodingTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("decode").build();

    private static StepResponse evaluate(String source) throws IOException {
        return StepProgram.load(StepProgram.compile(source)).step(START);
    }

    private static StepResponse provide(byte[] module, String text) throws IOException {
        var request = StepProgram.load(module).step(START);
        var state = StepState.parseFrom(request.getState().toByteArray());
        var reply = new Completion(request.getCommands(0).getOperationId(), StateValueCodec.toProto(new ReLangJson(text)));
        return StepProgram.load(module).step(StepProtocol.request(state, reply, 10));
    }

    private static byte[] compile(String type, String op) throws IOException {
        return StepProgram.compile("""
                type Box { x: %s }
                let raw: Json = await dispatch("raw", 1);
                %s
                """.formatted(type, op.equals("as") ? "(raw as Box).x" : "(raw as? Box)?.x"));
    }

    @Test
    void exactIntegerTokensAfterResume() throws IOException {
        var expected = StateValueCodec.toProto(WideInt.compact(new BigInteger("18446744073709551617")));
        for (var op : List.of("as", "as?")) {
            var module = compile("Int", op);
            for (var text : List.of("18446744073709551617", "184467440737095516170e-1", "184467440737095516.17e2")) {
                assertEquals(expected, provide(module, "{\"x\":" + text + "}").getState().getResult());
            }
        }
    }

    @Test
    void roundsBinary64OnceAndPreservesUnderflowSign() throws IOException {
        var inputs = Map.of("-0.000e500", 0.0, "-1e-400", -0.0, "1e400", Double.POSITIVE_INFINITY,
                "-1e400", Double.NEGATIVE_INFINITY, "9007199254740993", 9007199254740992.0,
                "1.00000000000000011102230246251565404236316680908203125", 1.0,
                "1.00000000000000011102230246251565404236316680908203126", Math.nextUp(1.0));
        for (var op : List.of("as", "as?")) {
            var module = compile("Float", op);
            for (var entry : inputs.entrySet()) {
                var response = provide(module, "{\"x\":" + entry.getKey() + "}");
                assertEquals(StateValueCodec.toProto(entry.getValue()), response.getState().getResult(), entry.getKey());
            }
        }
    }

    @Test
    void aPresentFractionFailsTheEntireRecordIncludingAnOptionalField() throws IOException {
        for (var type : List.of("Int", "Int?")) {
            var prefix = "type Box { x: " + type + " } let raw: Json = await dispatch(\"raw\", 1); raw ";
            var input = "{\"x\":1.00000000000000001}";
            var strict = StepProgram.compile(prefix + "as Box");
            var state = provide(strict, input).getState();
            assertEquals("INVALID_RECORD_CAST", state.getPanic().getCode());
            assertEquals("$.x expected " + type + " observed number", state.getPanic().getRecordError());
            assertEquals(prefix.length(), state.getPanic().getStartUtf16());
            assertEquals(prefix.length() + 2, state.getPanic().getEndUtf16());
            StepProgram.load(strict).validate(state);
            var optional = provide(StepProgram.compile(prefix + "as? Box"), input).getState();
            assertTrue(optional.getResult().hasNoneValue());
            assertFalse(optional.hasPanic());
        }
    }

    @Test
    void pathsContainOnlyDeclaredFieldsAndListIndices() throws IOException {
        var prefix = """
                type Item { id: Int }
                type Order { items: [Item] }
                let raw: Json = await dispatch("raw", 1);
                raw""";
        var strict = StepProgram.compile(prefix + " as Order");
        var safe = StepProgram.compile(prefix + " as? Order");
        for (var test : Map.of(
                "{\"items\":[{\"id\":1},{\"secret\":\"payload\"}]}", "$.items[1].id expected Int observed missing",
                "{\"items\":[{\"id\":\"payload\"}]}", "$.items[0].id expected Int observed string",
                "{\"items\":[{\"id\":null}]}", "$.items[0].id expected Int observed null",
                "{\"items\":[{\"id\":1,\"id\":1}]}", "$.items[0].id expected Int observed malformed",
                "{\"items\":{}}", "$.items expected [Item] observed object",
                "payload", "$ expected Order observed malformed").entrySet()) {
            var state = provide(strict, test.getKey()).getState();
            assertEquals(test.getValue(), state.getPanic().getRecordError());
            assertTrue(provide(safe, test.getKey()).getState().getResult().hasNoneValue());
        }
    }

    @Test
    void preservesJsonNullExactDecimalsAndOptionalElements() throws IOException {
        var module = StepProgram.compile("""
                type Node { z: Json, a: [String?], child: Node?, flag: Bool }
                let raw: Json = await dispatch("raw", 1);
                raw as Node
                """);
        var value = provide(module, """
                {"flag":true,"extra":2,"extra":4,"a":["ok",null],"z":[1.00000000000000001,1e400],
                 "child":{"z":null,"flag":false,"a":[]}}
                """).getState().getResult();
        var record = assertInstanceOf(ReLangRecord.class, StateValueCodec.fromProto(value, null));
        assertEquals(List.of("z", "a", "child", "flag"), List.copyOf(record.getFields().keySet()));
        assertEquals(new ReLangJson("[1.00000000000000001,1e400]"), record.getField("z"));
        var nested = assertInstanceOf(ReLangRecord.class, record.getField("child"));
        assertEquals(new ReLangJson("null"), nested.getField("z"));
    }

    @Test
    void inheritedProfileChargesTheTokenButNotItsExpansion() throws IOException {
        for (var op : List.of("as", "as?")) {
            var request = START.toBuilder().setIntegerProfile(IntegerLimits.defaults().toBuilder()
                    .setMagnitudeBits(64).setNumericInputBytes(20)).build();
            for (var entry : Map.of("1e20", "bits", "1e99999999999999999", "bits", "0e" + "0".repeat(19), "input",
                    "18446744073709551616", "bits").entrySet()) {
                var module = StepProgram.compile("type R { id: Int } json(\"{\\\"id\\\":" + entry.getKey() + "}\") " + op + " R");
                assertEquals(entry.getValue(), StepProgram.load(module).step(request).getResourceLimit().getKind());
            }
        }
    }

    @Test
    void chargesFullInputSpellingAndOnlyExpandedIntegralMagnitude() throws IOException {
        var request = START.toBuilder().setIntegerProfile(IntegerLimits.defaults().toBuilder()
                .setMagnitudeBits(64).setNumericInputBytes(20)).build();
        var module = StepProgram.compile("""
                type Box { x: Int }
                let raw: Json = await dispatch("raw", 1);
                (raw as? Box)?.x
                """);
        var first = StepProgram.load(module).step(request);
        for (var entry : Map.of("18446744073709551615", "18446744073709551615",
                "-10e18", "-10000000000000000000", "1e19", "10000000000000000000",
                "0e999999999999999999", "0").entrySet()) {
            var json = new ReLangJson("{\"x\":" + entry.getKey() + "}");
            var reply = new Completion(first.getCommands(0).getOperationId(), StateValueCodec.toProto(json));
            var done = StepProgram.load(module).step(StepProtocol.request(first.getState(), reply, 10));
            var expected = WideInt.compact(new BigInteger(entry.getValue()));
            assertEquals(StateValueCodec.toProto(expected), done.getState().getResult(), entry.getKey());
        }
        var compact = START.toBuilder().setIntegerProfile(IntegerLimits.defaults().toBuilder()
                .setMagnitudeBits(8).setNumericInputBytes(3)).build();
        for (var token : List.of("0.00", "1e40", "-0.0")) {
            var source = "type R { x: Float } json(\"{\\\"x\\\":" + token + "}\") as? R";
            var result = StepProgram.load(StepProgram.compile(source)).step(compact);
            assertEquals("input", result.getResourceLimit().getKind(), token);
        }
    }

    @Test
    void ignoresSkippedNumericFieldsAndRetainsAbsenceOfAnOptionalSource() throws IOException {
        var source = """
                type R { name: String }
                let absent: Json? = none;
                let b = json("{\\"extra\\":1e99999999,\\"name\\":\\"ok\\"}") as R;
                b.name == "ok" and (absent as? R) == none
                """;
        var compact = START.toBuilder().setIntegerProfile(IntegerLimits.defaults().toBuilder()
                .setMagnitudeBits(8).setNumericInputBytes(3)).build();
        var result = StepProgram.load(StepProgram.compile(source)).step(compact);
        assertEquals(StateValueCodec.toProto(true), result.getState().getResult());
    }

    @Test
    void checksDeepDecodedRecordsOnlyWhenTheyCrossTheStepBoundary() throws IOException {
        var prefix = """
                type Node { child: Node? }
                let raw: Json = await dispatch("raw", 1);
                let node = raw as Node;
                """;
        var text = "{\"child\":".repeat(20_000) + "{}" + "}".repeat(20_000);
        var local = StepProgram.compile(prefix + "node.child != none");
        assertEquals(StateValueCodec.toProto(true), provide(local, text).getState().getResult());
        for (var body : List.of("node", "await dispatch(\"pause\", 1); node.child != none",
                "dispatch(\"send\", node); unit")) {
            var module = StepProgram.compile(prefix + body);
            var failure = assertThrows(StepException.class, () -> provide(module, text), body);
            assertEquals(StepException.Kind.TOO_LARGE, failure.kind(), body);
        }
    }

    @Test
    void rejectsUnpairedEscapesInStringsAndJsonBeforeCheckpointing() throws IOException {
        for (var type : List.of("String", "Json")) {
            var prefix = "type Box { x: " + type + " } let raw: Json = await dispatch(\"raw\", 1); raw ";
            var strict = StepProgram.compile(prefix + "as Box");
            var safe = StepProgram.compile(prefix + "as? Box");
            for (var value : List.of("\"\\ud800\"", "\"\\udc00\"", "\"\\ud800a\"", "{\"\\ud800\":1}", "[\"\\udc00\"]")) {
                if (type.equals("String") && !value.startsWith("\"")) continue;
                var text = "{\"x\":" + value + "}";
                assertEquals("$.x expected " + type + " observed malformed",
                        provide(strict, text).getState().getPanic().getRecordError(), value);
                assertTrue(provide(safe, text).getState().getResult().hasNoneValue(), value);
            }
        }
    }

    @Test
    void pairedSurrogatesSurviveCheckpointingInStringAndJsonFields() throws IOException {
        var module = StepProgram.compile("""
                type Box { s: String, raw: Json }
                let raw: Json = await dispatch("raw", 1);
                let box = raw as Box;
                await dispatch("pause", 1);
                box.s == "🍋" and box.raw == { "🍋": "🍋" }
                """);
        var pair = "\\ud83c\\udf4b";
        var saved = provide(module, "{\"s\":\"" + pair + "\",\"raw\":{\"" + pair + "\":\"" + pair + "\"}}");
        var reply = new Completion(saved.getCommands(0).getOperationId(), StateValueCodec.toProto(0L));
        var state = StepState.parseFrom(saved.getState().toByteArray());
        var result = StepProgram.load(module).step(StepProtocol.request(state, reply, 11));
        assertEquals(StateValueCodec.toProto(true), result.getState().getResult());
    }

    @Test
    void descriptorConstructionWalksLongDeclarationChainsWithoutJavaRecursion() {
        var declarations = new java.util.HashMap<String, UserTypeInfo>();
        int count = 8000;
        for (int i = 0; i < count; i++) {
            var next = new ReLangType.OptionalType(new ReLangType.UserType("R" + (i + 1) % count));
            declarations.put("R" + i, new UserTypeInfo("R" + i, DeclarationKind.RECORD, null, Map.of("next", next), null));
        }
        var encoded = ModuleFile.encodeDecoderType(new ReLangType.UserType("R0"), declarations);
        assertEquals(count, ModuleFile.decodeBindingType(encoded).declarations().size());
    }

    @Test
    void resolvesLinkedRecordAliases() throws IOException {
        var bundle = new ModuleBundle("app", Map.of(
                "app", "import User as Person from model\nfn main(): Int = (({ \"id\":7 }) as Person).id",
                "model", "type User { id: Int }"));
        var module = StepProgram.compileModule(bundle, "app.main");
        assertEquals(StateValueCodec.toProto(7L), StepProgram.load(module).step(START).getState().getResult());
    }

    @Test
    void ignoresExtraFieldsAndSuppliesOnlyAbsentOptionals() throws IOException {
        var result = evaluate("""
                type User { id: Int, name: String? }
                let a = ({ "id": 7, "extra": 0 }) as User;
                let b = ({ "id": 7, "name": none }) as User;
                a == b and a.id == 7 and a.name == none
                """);
        assertEquals(StateValueCodec.toProto(true), result.getState().getResult());
    }
}
