package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.module.ModuleBundle;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RecordConstructionTest {
    private static final StepRequest START = StepRequest.newBuilder().setStart("records").build();

    private static Object result(String code) throws IOException {
        var terminal = StepProgram.load(StepProgram.compile(code)).step(START);
        assertTrue(terminal.getState().hasResult(), terminal::toString);
        return StateValueCodec.fromProto(terminal.getState().getResult(), null);
    }

    private static StepResponse echo(byte[] bytes, StepResponse current, String name, long value) throws IOException {
        assertEquals(1, current.getCommandsCount());
        var command = current.getCommands(0);
        assertEquals(name, command.getAction());
        assertEquals(StateValueCodec.toProto(value), command.getArgument());
        var saved = StepState.parseFrom(current.getState().toByteArray());
        var reply = new Completion(command.getOperationId(), command.getArgument());
        return StepProgram.load(bytes).step(StepProtocol.request(saved, reply, 10));
    }

    @Test
    void suppliedFieldsPrecedeDefaultsAndEachResumesExactlyOnce() throws IOException {
        var bytes = StepProgram.compile("""
                type P {
                    x: Int,
                    y: Int = await dispatch("defaultY", x + 1),
                    z: Int,
                    end: Int = await dispatch("defaultEnd", y + z),
                    absent: Int?
                }
                let x = 777;
                P(z: await dispatch("first", 30), x: await dispatch("second", 10))
                """);
        var step = StepProgram.load(bytes).step(START);
        step = echo(bytes, step, "first", 30);
        step = echo(bytes, step, "second", 10);
        step = echo(bytes, step, "defaultY", 11);
        step = echo(bytes, step, "defaultEnd", 41);
        assertEquals(0, step.getCommandsCount());
        var result = step.getState().getResult();
        var value = assertInstanceOf(ReLangRecord.class, StateValueCodec.fromProto(result, null));
        assertEquals("P", value.getTypeName());
        assertEquals(Map.of("x", 10L, "y", 11L, "z", 30L, "end", 41L, "absent", ReLangNone.SINGLETON),
                value.getFields());
    }

    @Test
    void presentNoneSkipsDefaultAndOptionalDefaultsBeatImplicitAbsence() throws IOException {
        var record = assertInstanceOf(ReLangRecord.class, result("""
                type Marker {}
                type Box { marker: Marker, a: Int? = 1, b: Int? = await dispatch("skip", 2), c: Int? }
                type Alias = Box
                Alias(Marker(), b: none)
                """));
        assertEquals("Box", record.getTypeName());
        assertEquals(new ReLangRecord("Marker", Map.of()), record.getField("marker"));
        assertEquals(1L, record.getField("a"));
        assertSame(ReLangNone.SINGLETON, record.getField("b"));
        assertSame(ReLangNone.SINGLETON, record.getField("c"));
    }

    @Test
    void mutableFieldBindingsLeaveTheRecordIntact() throws IOException {
        var bytes = StepProgram.compile("""
                type Book { price: Int, quantity: Int }
                let book = Book(price: 4, quantity: 2);
                var { quantity, price } = book;
                quantity = quantity + 1;
                (price * quantity & book.quantity)
                """);
        var step = StepProgram.load(bytes).step(START);
        assertEquals(ReLangProduct.fold(List.of(12L, 2L)),
                StateValueCodec.fromProto(step.getState().getResult(), null));
    }

    @Test
    void recordProjectionsUseFieldNamesAndRestoreTheSurroundingScope() throws IOException {
        var bytes = StepProgram.compile("""
                type Point { y: Int = 9, x: Int }
                let x = 100;
                let points = [Point(x: 2), Point(x: 3)];
                var sum = 0;
                for { x } in points {
                    await dispatch("gate", x);
                    sum = sum + x;
                }
                let { y } = Point(x: 0);
                (sum & x & y)
                """);
        var step = StepProgram.load(bytes).step(START);
        step = echo(bytes, step, "gate", 2);
        step = echo(bytes, step, "gate", 3);
        assertEquals(ReLangProduct.fold(List.of(5L, 100L, 9L)),
                StateValueCodec.fromProto(step.getState().getResult(), null));
    }

    @Test
    void linkedAliasUsesTheDeclaringModulesDefaultAndFieldNames() throws IOException {
        var bundle = new ModuleBundle("app", Map.of(
                "app", """
                        import Point as P from lib
                        fn main(): Int {
                            let { x, y } = P(y: 2)
                            x + y
                        }
                        """,
                "lib", """
                        private fn load(): Int = await dispatch("load", 40)
                        type Point { x: Int = load(), y: Int }
                        """));
        var bytes = StepProgram.compileModule(bundle, "app.main");
        var first = StepProgram.load(bytes).step(START);
        var done = echo(bytes, first, "load", 40);
        assertEquals(42, done.getState().getResult().getLongValue());
    }

    @Test
    void invalidDynamicDefaultIsRejectedBeforeTheNextEffect() throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                type P { x: Int = await dispatch("x", 1), y: Int = await dispatch("y", 2) }
                P()
                """));
        var first = program.step(START);
        var command = first.getCommands(0);
        var reply = new Completion(command.getOperationId(), StateValueCodec.toProto("bad"));
        var request = StepProtocol.request(first.getState(), reply, 10);
        assertEquals(StepException.Kind.PROGRAM_FAILED,
                assertThrows(StepException.class, () -> program.step(request)).kind());
    }

    @Test
    void nestedRecordPatternProjectsOnceFromAProduct() throws IOException {
        assertEquals(ReLangProduct.combine(2L, 3L), result("""
                type P { x: Int }
                let ({ x } & y) = (P(2) & 3);
                (x & y)
                """));
    }

    @Test
    void constructsSignalsVariantsAndInterpolatedRecordsByDeclaredName() throws IOException {
        assertEquals("42", result("""
                sealed type Choice = Yes
                type Yes : Choice { n: Int }
                signal Payload { item: Yes }
                "${Payload(Yes(n: 42)).item.n}"
                """));
    }
}
