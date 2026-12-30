package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.module.ModuleBundle;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.StateValueCodec;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SealedVariantTest {
    private static final String FAMILY = """
            sealed type S = A | B
            type A : S {}
            type B : S { n: Int }
            """;
    private static final StepRequest START = StepRequest.newBuilder().setStart("variants").build();

    @Test
    void linkedGroupAcceptsOnlyTheDeclaringModulesVariantsAndRestoresTheirTags() throws IOException {
        var bundle = new ModuleBundle("app", Map.of(
                "left", FAMILY, "right", FAMILY,
                "app", """
                        import S as Choice, A as Empty from left
                        import S as Other, B as Neighbor from right
                        fn main(input: Choice): Choice {
                            let other: Other = Neighbor(42);
                            let saved: Choice = input;
                            await dispatch("hold", Empty());
                            saved
                        }
                        """));
        var bytes = StepProgram.compileModule(bundle, "app.main");
        var program = StepProgram.load(bytes);
        for (var invalid : List.of(new ReLangRecord("left.S", Map.of()),
                new ReLangRecord("B", Map.of("n", 1L)), new ReLangRecord("right.B", Map.of("n", 1L)),
                new ReLangRecord("left.B", Map.of("n", true)), new ReLangRecord("left.A", Map.of("n", 1L)))) {
            var request = START.toBuilder().addArguments(StateValueCodec.toProto(invalid)).build();
            assertEquals(StepException.Kind.INVALID_REQUEST,
                    assertThrows(StepException.class, () -> program.step(request)).kind());
        }

        var b = StateValueCodec.toProto(new ReLangRecord("left.B", Map.of("n", 42L)));
        var first = program.step(START.toBuilder().addArguments(b).build());
        var hold = first.getCommands(0);
        assertEquals(StateValueCodec.toProto(new ReLangRecord("left.A", Map.of())), hold.getArgument());
        var saved = StepState.parseFrom(first.getState().toByteArray());
        var restored = StepProgram.load(bytes);
        var forged = saved.toBuilder();
        var frame = forged.getCheckpointBuilder().getFramesBuilder(0);
        assertEquals(b, frame.getLocalsOrThrow("saved"));
        // This is a genuine member of a different compiled family with exactly the same fields.
        var other = frame.getLocalsOrThrow("other");
        assertEquals("right.B", other.getRecordValue().getTypeName());
        frame.putLocals("saved", other);
        assertThrows(StepException.class, () -> restored.validate(forged.build()));

        var reply = new Completion(hold.getOperationId(), hold.getArgument());
        var done = restored.step(StepProtocol.request(saved, reply, 10));
        assertEquals(0, done.getCommandsCount());
        assertEquals(b, done.getState().getResult());
    }

    @Test
    void recursiveGroupValidatesNestedMembersOnRestore() throws IOException {
        var bytes = StepProgram.compile("""
                sealed type Tree = Leaf | Branch
                type Leaf : Tree { n: Int }
                type Branch : Tree { child: Tree }
                let tree: Tree = Branch(Leaf(42));
                await dispatch("hold", 1);
                tree
                """);
        var first = StepProgram.load(bytes).step(START);
        var saved = StepState.parseFrom(first.getState().toByteArray());
        var restored = StepProgram.load(bytes);
        restored.validate(saved);
        var forged = saved.toBuilder();
        var frame = forged.getCheckpointBuilder().getFramesBuilder(0);
        var tree = frame.getLocalsOrThrow("tree").toBuilder();
        var child = tree.getRecordValueBuilder().getFieldsBuilder(0).getValueBuilder().getRecordValueBuilder();
        assertEquals("Leaf", child.getTypeName());
        child.setTypeName("Tree");
        frame.putLocals("tree", tree.build());
        assertThrows(StepException.class, () -> restored.validate(forged.build()));
    }

    @Test
    void checksConcreteTagsAndFieldTypesWhenReceivingADynamicValue() throws IOException {
        var program = StepProgram.load(StepProgram.compile(FAMILY + """
                let answer: S = await dispatch("read", 1);
                dispatch("send", answer);
                answer
                """));
        var first = program.step(START);
        var id = first.getCommands(0).getOperationId();
        for (var invalid : List.of(new ReLangRecord("S", Map.of()), new ReLangRecord("B", Map.of("n", "42")),
                new ReLangRecord("C", Map.of("n", 42L)))) {
            var reply = new Completion(id, StateValueCodec.toProto(invalid));
            assertEquals(StepException.Kind.INVALID_REQUEST, assertThrows(StepException.class,
                    () -> program.step(StepProtocol.request(first.getState(), reply, 10))).kind());
        }
        var b = StateValueCodec.toProto(new ReLangRecord("B", Map.of("n", 42L)));
        var done = program.step(StepProtocol.request(first.getState(), new Completion(id, b), 10));
        assertEquals(b, done.getCommands(0).getArgument());
        assertEquals(b, done.getState().getResult());
    }

    @ParameterizedTest
    @ValueSource(strings = {"value", "dispatch(\"send\", value); unit"})
    void rejectsInactiveNonTransferableVariantsAtStepBoundaries(String use) {
        var code = """
                sealed type S = A | B
                type A : S {}
                type B : S { pending: *Int }
                let value: S = A();
                """ + use;
        var error = assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(code));
        assertTrue(error.getMessage().contains(use.equals("value") ? "cannot contain an awaitable" : "RL2030"),
                error::getMessage);
    }
}
