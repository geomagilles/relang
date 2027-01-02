package com.relang.bytecode;

import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.ProductValue;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OrderedProductTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("products").build();

    private static StepResponse answer(StepProgram program, StepState state, LocalValue value) {
        var reply = Completion.newBuilder().setOperationId(state.getCheckpoint().getAwaitedHandleId()).setValue(value);
        return program.step(StepRequest.newBuilder().setState(state).setCompletion(reply).build());
    }

    private static LocalValue number(long n) {
        return LocalValue.newBuilder().setLongValue(n).build();
    }

    @Test
    void savesAReassignedComponentWithItsInferredAlternatives() throws IOException {
        var bytes = StepProgram.compile("""
                var (x & y) = if true { (1 & 2) } else { ("s" & 3) };
                let original = x + y;
                x = "s";
                await dispatch("gate", original);
                (x & y)
                """);
        var first = StepProgram.load(bytes).step(START);
        assertEquals(number(3), first.getCommands(0).getArgument());
        var saved = StepState.parseFrom(first.getState().toByteArray());
        var result = answer(StepProgram.load(bytes), saved, number(0));
        assertEquals(ReLangProduct.combine("s", 2L), StateValueCodec.fromProto(result.getState().getResult(), null));
    }

    @Test
    void declaredRowAndInferredListKeepDifferentElementTypesAcrossReload() throws IOException {
        var bytes = StepProgram.compile("""
                type Row = [Int] & Int | [String] & Bool
                fn row(b: Bool): Row = if b { ([] & 1) } else { (["s"] & true) }
                let saved: Row = row(true);
                var (xs & n) = if true { ([] & 2) } else { ([1] & 3) };
                xs = [2];
                await dispatch("gate", n);
                var total = 0;
                for item in xs { total = total + 1 }
                (saved & (xs & total))
                """);
        var first = StepProgram.load(bytes).step(START);
        assertEquals(number(2), first.getCommands(0).getArgument());
        var saved = StepState.parseFrom(first.getState().toByteArray());
        var result = answer(StepProgram.load(bytes), saved, number(0)).getState().getResult().getProductValue();
        var right = result.getComponents(1).getProductValue();
        assertEquals(List.of(number(2)), right.getComponents(0).getListValue().getElementsList());
        assertEquals(number(1), right.getComponents(1));
        var row = result.getComponents(0).getProductValue();
        assertTrue(row.getComponents(0).hasListValue());
        assertEquals(0, row.getComponents(0).getListValue().getElementsCount());
        assertEquals(number(1), row.getComponents(1));
    }

    @Test
    void nestedProductAndTheFirstReadOfAMutableChoiceSurviveReload() throws IOException {
        var bytes = StepProgram.compile("""
                type Row = [Int] & Int | [String] & Bool
                fn take(r: Row): Int = 1
                fn row(b: Bool) = if b { ([] & 1) } else { ([1] & 2) }
                let b = true;
                var r = if b { ([] & 1) } else { (["s"] & true) };
                let ((xs & n) & m) = (row(false) & 3);
                await dispatch("gate", m);
                var total = take(r);
                for x in xs { total = total + x + n }
                r = (["a"] & false);
                (total & r)
                """);
        var first = StepProgram.load(bytes).step(START);
        assertEquals(number(3), first.getCommands(0).getArgument());
        var saved = StepState.parseFrom(first.getState().toByteArray());
        var result = answer(StepProgram.load(bytes), saved, number(0)).getState().getResult().getProductValue();
        assertEquals(number(4), result.getComponents(0));
        assertEquals("a", result.getComponents(1).getProductValue().getComponents(0)
                .getListValue().getElements(0).getStringValue());
    }

    @Test
    void matchesTheSameProductTreeAfterResume() throws IOException {
        var bytes = StepProgram.compile("""
                let row = (1 & (2 & 3));
                await dispatch("gate", 1);
                match row {
                    ((1 & 2) & 3) -> 0,
                    (1 & (3 & 2)) -> 1,
                    (1 & (2 & 3)) -> 2,
                    _ -> 3
                }
                """);
        var saved = StepProgram.load(bytes).step(START).getState();
        var result = answer(StepProgram.load(bytes), StepState.parseFrom(saved.toByteArray()), number(1));
        assertEquals(number(2), result.getState().getResult());
    }

    @Test
    void finalOperandSuspendsOnceAndPreservesBothTrees() throws IOException {
        var bytes = StepProgram.compile("""
                type Triple = Int & Int & Int
                var count = 0;
                let (a & b & c): Triple = (if true { count = count + 1; count; } else { 0; }
                        & 1 & await dispatch("answer", count));
                let (d & (e & f)) = (a & (b & c));
                (count & (a & b & c) & (d & (e & f)))
                """);
        var first = StepProgram.load(bytes).step(START);
        assertEquals(1, first.getCommandsCount());
        assertEquals(number(1), first.getCommands(0).getArgument());
        var saved = StepState.parseFrom(first.getState().toByteArray());
        var resumed = answer(StepProgram.load(bytes), saved, number(3));
        assertEquals(0, resumed.getCommandsCount());
        var result = StateValueCodec.fromProto(resumed.getState().getResult(), null);
        assertEquals("((1 & ((1 & 1) & 3)) & (1 & (1 & 3)))", result.toString());
    }

    @Test
    void destructuresEachLoopElementAndRestoresShadowedBindings() throws IOException {
        var bytes = StepProgram.compile("""
                var total = 0;
                let a = 99;
                for (a & (b & c)) in [(1 & (2 & 3)), (4 & (5 & 6))] {
                    total = total + a + b;
                    await dispatch("gate", c);
                    total = total + c;
                }
                (a & total)
                """);
        var step = StepProgram.load(bytes).step(START);
        for (long value : List.of(3L, 6L)) {
            assertEquals(1, step.getCommandsCount());
            assertEquals(number(value), step.getCommands(0).getArgument());
            step = answer(StepProgram.load(bytes), StepState.parseFrom(step.getState().toByteArray()), number(value));
        }
        assertEquals("(99 & 21)", StateValueCodec.fromProto(step.getState().getResult(), null).toString());
    }

    @Test
    void restoresRecordShapeAndRejectsChangedGroupingBeforeDispatch() throws IOException {
        var bytes = StepProgram.compile("""
                type Triple = Int & (Int & Int)
                type Box { payload: Triple }
                type Container = Box
                let box = Container(payload: (1 & (2 & 3)));
                await dispatch("gate", 1);
                dispatch("send", box.payload);
                box
                """);
        var saved = StepProgram.load(bytes).step(START).getState();
        var program = StepProgram.load(bytes);
        var valid = answer(program, saved, number(1));
        assertEquals("Box", valid.getState().getResult().getRecordValue().getTypeName());
        assertEquals(1, valid.getCommandsCount());
        var corrupt = saved.toBuilder();
        var frame = corrupt.getCheckpointBuilder().getFramesBuilder(0);
        var box = frame.getLocalsOrThrow("box").toBuilder();
        var wrong = StateValueCodec.toProto(ReLangProduct.fold(List.of(1L, 2L, 3L)));
        box.getRecordValueBuilder().getFieldsBuilder(0).setValue(wrong);
        frame.putLocals("box", box.build());
        assertThrows(StepException.class, () -> program.validate(corrupt.build()));
        assertThrows(StepException.class, () -> answer(program, corrupt.build(), number(1)));
    }

    @Test
    void propagationPreservesNoneWhileOptionalUnwrapPanics() throws IOException {
        var fallible = StepProgram.load(StepProgram.compile("""
                fn read(x: Int? | Failure) = x catch return;
                read(none)
                """));
        assertTrue(fallible.step(START).getState().getResult().getNoneValue());
        var source = """
                fn read(x: Int | None) = x!;
                read(none)
                """;
        var module = StepProgram.compile(source);
        var state = StepProgram.load(module).step(START).getState();
        assertEquals("ABSENT_OPTIONAL", state.getPanic().getCode());
        assertEquals(source.indexOf('!'), state.getPanic().getStartUtf16());
        assertEquals(source.indexOf('!') + 1, state.getPanic().getEndUtf16());
        var restored = StepProgram.load(module);
        restored.validate(state);
        var forged = state.toBuilder().setPanic(state.getPanic().toBuilder().setStartUtf16(0).setEndUtf16(1));
        assertThrows(StepException.class, () -> restored.validate(forged.build()));
    }

    @Test
    void optionalUnwrapCannotWidenTheScriptResultToFailure() throws IOException {
        var program = StepProgram.load(StepProgram.compile("let x: Int? = 1; x!; 42"));
        var state = program.step(START).getState();
        assertEquals(number(42), state.getResult());
        var failure = ReLangFailure.dispatch("products", "unrelated", 0, "fetch", "offline");
        var forged = state.toBuilder().setResult(StateValueCodec.toProto(failure)).build();
        assertThrows(StepException.class, () -> program.validate(forged));
    }

    @Test
    void completedDefaultCannotBecomeOmittedAgainDuringALaterSuspension() throws IOException {
        var bytes = StepProgram.compile("""
                fn f(a: Int = 1, b: Int = await dispatch("gate", 2)): Int {
                    dispatch("send", a);
                    b;
                }
                f()
                """);
        var saved = StepProgram.load(bytes).step(START).getState();
        var program = StepProgram.load(bytes);
        var valid = answer(program, saved, number(3));
        assertEquals(number(1), valid.getCommands(0).getArgument());
        assertEquals(number(3), valid.getState().getResult());

        var corrupt = saved.toBuilder();
        var frame = corrupt.getCheckpointBuilder().getFramesBuilder(1);
        assertEquals(number(1), frame.getLocalsOrThrow("a"));
        frame.putLocals("a", LocalValue.newBuilder().setNoneValue(true).build());
        frame.putLocals("$omitted0", LocalValue.newBuilder().setBoolValue(true).build());
        assertThrows(StepException.class, () -> answer(program, corrupt.build(), number(3)));
        assertFalse(saved.getCheckpoint().getFrames(1).containsLocals("$omitted0"));
        frame.removeLocals("$omitted0");
        assertThrows(StepException.class, () -> program.validate(corrupt.build()));
    }

    @Test
    void malformedProductCannotEnterThroughAReply() throws IOException {
        var program = StepProgram.load(StepProgram.compile("await dispatch(\"answer\", 1);"));
        var first = program.step(START);
        for (int count : List.of(0, 1, 3)) {
            var product = ProductValue.newBuilder();
            for (int i = 0; i < count; i++) product.addComponents(number(i));
            var value = LocalValue.newBuilder().setProductValue(product).build();
            assertEquals(StepException.Kind.INVALID_REQUEST,
                    assertThrows(StepException.class, () -> answer(program, first.getState(), value)).kind());
        }
    }

    @Test
    void checkpointDepthAccountsForTheEnclosingFrameBeforePublishingWork() throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                let p = await dispatch("source", 1);
                await dispatch("gate", 2);
                p;
                """));
        var first = program.step(START);
        var fits = StateValueCodec.toProto(ReLangProduct.fold(java.util.Collections.nCopies(48, 1L)));
        var middle = answer(program, first.getState(), fits);
        var saved = StepWire.response(StepWire.frame(middle)).getState();
        assertEquals(fits, answer(program, saved, number(1)).getState().getResult());
        var tooDeep = StateValueCodec.toProto(ReLangProduct.fold(java.util.Collections.nCopies(49, 1L)));
        assertEquals(StepException.Kind.TOO_LARGE,
                assertThrows(StepException.class, () -> answer(program, first.getState(), tooDeep)).kind());
    }

    @Test
    void rejectsUnsupportedCompiledProductLayouts() throws IOException {
        var bytes = StepProgram.compile("1;");
        try (var input = new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes))) {
            var version = input.readUTF();
            assertTrue(version.contains("/20/"));
            var body = input.readAllBytes();
            for (var unsupported : new String[]{"/10/", "/11/", "/12/", "/13/", "/14/", "/15/", "/16/", "/17/", "/18/", "/19/", "/21/"}) {
                var out = new java.io.ByteArrayOutputStream();
                new java.io.DataOutputStream(out).writeUTF(version.replace("/20/", unsupported));
                out.write(body);
                assertThrows(IOException.class, () -> StepProgram.load(out.toByteArray()));
            }
        }
    }
}
