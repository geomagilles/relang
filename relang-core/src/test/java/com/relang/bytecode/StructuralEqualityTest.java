package com.relang.bytecode;

import com.relang.diagnostics.DiagnosticCodes;
import com.relang.diagnostics.SourceRange;
import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.ReLangTypeError;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangJson;
import com.relang.nodes.ValueEquality;
import com.relang.nodes.ValueTypeCheck;
import com.relang.nodes.StateValueCodec;
import com.relang.parser.ReLangType;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StructuralEqualityTest {
    @Test
    void aFailedHandleStillSatisfiesItsSuccessTypeAcrossCalls() throws IOException {
        var module = ModuleFile.decode(StepProgram.compile("""
                fn pass(h: *Int): *Int = h
                fn inspect(h: *Int, other: *String): Bool {
                    let result: !Int = await h
                    let alias = pass(h as *Int)
                    result is Failure and alias is *Int and alias == h and alias != other
                        and alias.hasFailed() and alias.failure() != none and alias.value() == none
                }
                """));
        var handles = new AwaitableTable();
        handles.beginStep("comparison", 10);
        var failed = handles.dispatch("read", null);
        var other = handles.dispatch("text", null);
        failed.fail(ReLangFailure.dispatch("comparison", failed.getId(), 10, "read", "offline"));
        other.resolve("42");
        var types = new ValueTypeCheck(module.program().declarations(), true);
        var expected = new ReLangType.AwaitableType(ReLangType.IntType.INSTANCE);
        assertTrue(types.accepts(expected, failed));
        assertFalse(types.accepts(expected, other));
        var program = new BytecodeProgram(module, new StepProgram.Actions(handles,
                new ValueTypeCheck(module.program().declarations(), false)));
        assertEquals(true, program.callDirect("inspect", new Object[] {program, 0L, failed, other}));
        assertEquals(1, failed.observations());
        assertEquals(0, other.observations());
    }

    @Test
    void comparesLogicalOperationsAcrossSnapshotsWithoutObservingThem() {
        var first = new AwaitableTable();
        first.beginStep("comparison", 10);
        var pending = first.dispatch("echo", null);
        var later = new AwaitableTable();
        later.beginStep("comparison", 10);
        var settled = later.dispatch("echo", null);
        settled.resolve(42L);
        assertNotSame(pending, settled);
        assertTrue(ValueEquality.equal(pending, settled, null));
        assertTrue(ValueEquality.equal(settled, pending, null));
        assertFalse(ValueEquality.equal(pending, later.dispatch("echo", null), null));
        var other = new AwaitableTable();
        other.beginStep("other", 10);
        assertFalse(ValueEquality.equal(pending, other.dispatch("echo", null), null));
        assertEquals(0, settled.observations());
        assertTrue(pending.isPending());
    }

    private static void check(String source) throws IOException {
        var program = StepProgram.load(StepProgram.compile(source));
        var state = program.step(StepRequest.newBuilder().setStart("comparison").build()).getState();
        assertEquals(StateValueCodec.toProto(true), state.getResult(), source);
    }

    @Test
    void comparesNestedValuesWithoutJavaIdentityOrBoxedFloatRules() throws IOException {
        check("""
                type Box { xs: [Float] }
                let nan = 0.0 / 0.0;
                let b = Box([nan]);
                let m: Map<String,Box> = { "b": b };
                let pair = (b & m);
                nan != nan and b != b and m != m and pair != pair and Box([-0.0]) == Box([0.0])
                """);
    }

    @Test
    void comparesOrderedListsAndUnorderedMapsWithExactKeys() throws IOException {
        check("""
                let a: Map<Int,[Int]> = { 9007199254740993: [1,2], 9007199254740992: [2,1] };
                let b: Map<Int,[Int]> = { 9007199254740992: [2,1], 9007199254740993: [1,2] };
                a == b and a != b.put(9007199254740993, [2,1]) and [1,2] != [2,1]
                """);
    }

    @Test
    void comparesActiveVariantsAndStoredAbsence() throws IOException {
        check("""
                type A { value: Int }
                type B { value: Int }
                type S = A | B
                let a: S = A(1);
                let b: S = B(1);
                let again: S = A(1);
                let first: Map<String,Int?> = { "x": none };
                let second: Map<String,Int?> = { "y": none };
                let left: Int | Float = 42;
                let right: Int | Float = 42.0;
                a != b and a == again and first != second and first["x"] == none
                    and (left & a) != (right & again)
                """);
    }

    @Test
    void comparesRestoredJsonAtArbitraryPrecisionAndDepth() throws IOException {
        var bytes = StepProgram.compile("""
                let a: Json = await dispatch("first", 1);
                let b: Json = await dispatch("second", 2);
                a == b and b == a
                """);
        var first = StepProgram.load(bytes).step(StepRequest.newBuilder().setStart("comparison").build());
        var depth = 1024;
        var prefix = "[".repeat(depth);
        var suffix = "]".repeat(depth);
        var left = prefix + "{\"a\":1e99999999999999999999,\"b\":[-0,1.0,1e0]}" + suffix;
        var right = prefix + "{\"b\":[0,1,1],\"a\":10e99999999999999999998}" + suffix;
        var one = new Completion(first.getCommands(0).getOperationId(), StateValueCodec.toProto(new ReLangJson(left)));
        var next = StepProgram.load(bytes).step(StepProtocol.request(first.getState(), one, 10));
        var state = StepState.parseFrom(next.getState().toByteArray());
        for (var input : new String[]{right, right.replace("0,1,1", "0,1.00000000000000001,1"),
                right.replace("0,1,1", "1,0,1"), right.replace("10e", "11e")}) {
            var two = new Completion(next.getCommands(0).getOperationId(), StateValueCodec.toProto(new ReLangJson(input)));
            var done = StepProgram.load(bytes).step(StepProtocol.request(state, two, 20));
            assertEquals(StateValueCodec.toProto(input.equals(right)), done.getState().getResult());
        }
    }

    @Test
    void comparesProviderObjectsWithoutLosingDuplicateKeys() {
        var a = new ReLangJson("{\"x\":1,\"x\":2,\"b\":null}");
        var b = new ReLangJson("{\"b\":null,\"x\":1.0,\"x\":2e0}");
        var c = new ReLangJson("{\"b\":null,\"x\":2}");
        assertTrue(ValueEquality.equal(a, b, null));
        assertFalse(ValueEquality.equal(a, c, null));
        assertFalse(ValueEquality.equal(new ReLangJson("{}"), new ReLangJson("[]"), null));
        var digits = "9".repeat(4096);
        assertTrue(ValueEquality.equal(new ReLangJson(digits + "e-4000"), new ReLangJson(digits + "0e-4001"), null));
        assertFalse(ValueEquality.equal(new ReLangJson(digits), new ReLangJson(digits + "0"), null));
    }

    @Test
    void comparesInspectedFailureFields() throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                let h = dispatch("load", 1);
                match await h {
                    f: Failure -> f.meta.id == f.meta.id and f.meta.sourceId == h.id,
                    _ -> false
                }
                """));
        var start = program.step(StepRequest.newBuilder().setStart("comparison").build());
        var id = start.getCommands(0).getOperationId();
        var error = ReLangFailure.dispatch("comparison", id, 1, "load", "offline");
        var done = program.step(StepProtocol.request(start.getState(), new Completion(id, StateValueCodec.toProto(error)), 1));
        assertEquals(StateValueCodec.toProto(true), done.getState().getResult());
    }

    @Test
    void comparesAUnionValueWithItsOwnVariantInsideAnInferredUnion() throws IOException {
        check("""
                type S = A | B
                type A { x: Int }
                type B { x: Int }
                fn pick(b: Bool, s: S) = if b { s } else { A(1) }
                pick(true, B(1)) != pick(false, B(1)) and pick(true, A(1)) == pick(false, B(1))
                """);
    }

    @Test
    void failureMetadataAndNestedCausesParticipate() {
        var cause = ReLangFailure.host("child", "a", 5, "fetch", "offline");
        var other = ReLangFailure.host("child", "b", 5, "fetch", "offline");
        var first = failure(cause, 10);
        assertTrue(ValueEquality.equal(first, failure(cause, 10), null));
        assertFalse(ValueEquality.equal(first, failure(other, 10), null));
        assertFalse(ValueEquality.equal(first, failure(cause, 11), null));
    }

    private static ReLangFailure failure(ReLangFailure cause, long at) {
        return ReLangFailure.create("FunctionFailed", "one", "operation", at,
                Map.of("functionName", "fetch", "childExecutionId", "child", "cause", cause));
    }

    @Test
    void rejectsMalformedJsonDuringComparison() throws IOException {
        for (String invalid : new String[]{"[1,]", "\uFEFF1"}) {
            var code = "json(\"" + invalid + "\") == json(\"1\")";
            var failure = assertThrows(StepException.class, () -> check(code));
            var diagnostic = assertInstanceOf(ReLangTypeError.class, failure.getCause()).getDiagnostic();
            assertEquals(DiagnosticCodes.RUNTIME_INVALID_OPERATION, diagnostic.code());
            assertEquals("Cannot compare malformed JSON.", diagnostic.message());
            assertEquals(new SourceRange(1, 0, 1, code.length()), diagnostic.primaryRange());
        }
    }

    @Test
    void comparesJsonByExactValue() throws IOException {
        check("""
                json("1.0") == json("1e0") and json("1") != json("1.00000000000000001")
                """);
    }
}
