package com.relang.bytecode;

import com.relang.parser.ReLangTypeCheckException;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionSelfTest {
    @Test
    void readsHostIdentityInACalleeBeforeAndAfterRestoringAWait() throws IOException {
        var artifact = StepProgram.compile("""
                fn owner() = self.id
                fn started(): Timestamp = self.createdAt
                let h = dispatch("echo", (owner() & started() & self.parentId));
                let r = await h;
                (owner() & started() & self.parentId & now())
                """);
        var first = StepProgram.load(artifact).step(StepRequest.newBuilder()
                .setStart("root-012").setNowMillis(123).build());
        var command = first.getCommands(0);
        var before = command.getArgument().getProductValue();
        var pair = before.getComponents(0).getProductValue();
        assertEquals("root-012", pair.getComponents(0).getStringValue());
        assertEquals(123, pair.getComponents(1).getTimestampMillis());
        assertTrue(before.getComponents(1).getNoneValue());
        var resume = StepRequest.newBuilder().setState(first.getState()).setNowMillis(456)
                .setCompletion(Completion.newBuilder().setOperationId(command.getOperationId())
                        .setValue(command.getArgument())).build();
        var result = StepProgram.load(artifact).step(StepRequest.parseFrom(resume.toByteArray()));
        var after = result.getState().getResult().getProductValue();
        assertEquals(before, after.getComponents(0).getProductValue());
        assertEquals(456, after.getComponents(1).getTimestampMillis());
    }

    @Test
    void interpolatesIdentityAtANamedEntry() throws IOException {
        var artifact = StepProgram.compileModule("shop.orders", """
                fn identity(): String = "${self.id}/${self.createdAt}/${self.parentId}"
                """, "shop.orders.identity");
        var first = StepProgram.load(artifact).step(StepRequest.newBuilder()
                .setStart("shop-12").setNowMillis(0).build());
        assertEquals("shop-12/1970-01-01T00:00:00Z/none", first.getState().getResult().getStringValue());
    }

    @Test
    void startsANewRootForEveryScriptEvaluation() {
        try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
            var id = context.eval("relang", "self.id").asString();
            assertFalse(id.isBlank());
            assertNotEquals(id, context.eval("relang", "self.id").asString());
        }
    }

    @Test
    void comparesOptionalParentAndCreationTime() throws IOException {
        var artifact = StepProgram.compile("""
                let parent: String? = "p";
                self.parentId == none and none == self.parentId and parent != none and parent != self.parentId and
                    self.createdAt == now() and self.createdAt == self.createdAt
                """);
        var result = StepProgram.load(artifact).step(StepRequest.newBuilder()
                .setStart("root-012").setNowMillis(0).build());
        assertTrue(result.getState().getResult().getBoolValue());
    }

    @Test
    void preservesLocalBindingsNamedSelf() {
        try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
            assertEquals(42, context.eval("relang", """
                    type Item { id: Int }
                    fn read(self: Item): Int = self.id
                    read(Item { id: 42 })
                    """).asInt());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"let id: Int = self.id", "let p: String = self.parentId",
            "let t: Int = self.createdAt", "self", "self.id()", "self.unknown"})
    void rejectsWrongTypesAndUnsupportedAccess(String source) {
        assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(source));
    }
}
