package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.ReLangUnit;
import com.relang.nodes.StateValueCodec;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExhaustiveMatchTest {
    private static final String DECISIONS = """
            type Decision = Approved | Declined
            type Approved {}
            type Declined { reason: Int }
            """;
    private static final StepRequest START = StepRequest.newBuilder().setStart("match").build();

    private static StepResponse answer(byte[] bytes, StepResponse current, String name, long value) throws IOException {
        assertEquals(1, current.getCommandsCount());
        var command = current.getCommands(0);
        assertEquals(name, command.getAction());
        assertEquals(StateValueCodec.toProto(value), command.getArgument());
        var saved = StepState.parseFrom(current.getState().toByteArray());
        var reply = new Completion(command.getOperationId(), command.getArgument());
        return StepProgram.load(bytes).step(StepProtocol.request(saved, reply, 10));
    }

    private static Object result(String source) throws IOException {
        var response = StepProgram.load(StepProgram.compile(source)).step(START);
        assertTrue(response.getState().hasResult(), response::toString);
        return StateValueCodec.fromProto(response.getState().getResult(), null);
    }

    @Test
    void testsNormalizedTypesAndNarrowsANamedSubject() throws IOException {
        assertEquals(ReLangProduct.fold(List.of(true, true, true, 42L)), result(DECISIONS + """
                type Denied = Declined
                let x: Decision = Declined(42);
                let reason = match x { is Approved -> 0, is Denied -> x.reason };
                (x is Denied & x is not Approved & x is Decision & reason)
                """));
        assertEquals(ReLangProduct.fold(List.of(false, true, true)), result("""
                let n: Int | Float = 42.0;
                (n is Int & n is Float & n is (Bool | Float))
                """));
    }

    @Test
    void listTestsCoverTheWholeUnionEvenWhenEmpty() throws IOException {
        assertEquals(true, result(DECISIONS + """
                fn accepts(xs: [Decision]): Bool = xs is [Approved | Declined]
                fn classify(xs: [Decision]): Bool = match xs { is [Declined | Approved] -> true }
                accepts([]) and accepts([Approved()]) and accepts([Declined(2)])
                    and classify([]) and classify([Approved(), Declined(42)])
                """));
        var failure = assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(
                DECISIONS + "fn partial(xs: [Decision]): Bool = xs is [Approved | String]"));
        assertTrue(failure.getMessage().contains("RL2015"), failure::getMessage);
    }

    @Test
    void listTestsCoverUnionVariantsInProductElements() throws IOException {
        assertEquals(true, result(DECISIONS + """
                fn accepts(xs: [Decision & Int]): Bool = xs is [(Approved | Declined) & Int]
                fn split(xs: [Decision & Int]): Bool = xs is [(Approved & Int) | (Declined & Int)]
                let rows: [Decision & Int] = [(Approved() & 1), (Declined(2) & 3)];
                accepts([]) and accepts(rows) and split([]) and split(rows)
                """));
        var failure = assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(DECISIONS + """
                fn partial(xs: [Decision & Int]): Bool = xs is [(Approved & Int) | (Declined & String)]
                """));
        assertTrue(failure.getMessage().contains("RL2015"), failure::getMessage);
    }

    @Test
    void handleTestsRequireEquivalentPayloads() throws IOException {
        var module = ModuleFile.decode(StepProgram.compile(DECISIONS + """
                fn accepts(h: *Decision): Bool = h is *(Approved | Declined)
                fn reverse(h: *(Approved | Declined)): Bool = h is *Decision
                """));
        var handles = new AwaitableTable();
        handles.beginStep("match", 0);
        var program = new BytecodeProgram(module, new StepProgram.Actions(handles,
                new com.relang.nodes.ValueTypeCheck(module.program().declarations(), false)));
        var pending = handles.dispatch("decide", null);
        var arguments = new Object[] {program, 0L, pending};
        assertEquals(true, program.callDirect("accepts", arguments));
        assertEquals(true, program.callDirect("reverse", arguments));
        pending.resolve(new ReLangRecord("Approved", Map.of()));
        assertEquals(true, program.callDirect("accepts", arguments));
        for (var target : List.of("*Approved", "*(Approved | Declined | String)")) {
            var failure = assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(
                    DECISIONS + "fn invalid(h: *Decision): Bool = h is " + target));
            assertTrue(failure.getMessage().contains("RL2015"), failure::getMessage);
        }
    }

    @Test
    void distinguishesAbsenceFromAnExistingFailureAndAnInteger() throws IOException {
        var program = StepProgram.load(StepProgram.compile("""
                fn classify(x: !Int?): Int = match x {
                    is None -> 0,
                    n: Int -> n,
                    err: Failure -> if err is Failure { -1 } else { -2 }
                };
                (classify(none) & classify(3) & classify(await dispatch("load", 1)) & none is None)
                """));
        var start = program.step(START);
        var id = start.getCommands(0).getOperationId();
        var failure = com.relang.nodes.ReLangFailure.dispatch("match", id, 1, "load", "offline");
        var done = program.step(StepProtocol.request(start.getState(), new Completion(id, StateValueCodec.toProto(failure)), 1));
        assertEquals(ReLangProduct.fold(List.of(0L, 3L, -1L, true)), StateValueCodec.fromProto(done.getState().getResult(), null));
    }

    @Test
    void restoresTheSelectedArmAndWholeValueWithoutRepeatingTheSubject() throws IOException {
        var bytes = StepProgram.compile(DECISIONS + """
                fn decide(): Decision = Declined(await dispatch("subject", 40));
                match decide() {
                    is Approved -> 0,
                    d: Declined -> {
                        let { reason } = d;
                        let n: Int = await dispatch("arm", 2);
                        (d & reason + n)
                    }
                }
                """);
        var first = StepProgram.load(bytes).step(START);
        var second = answer(bytes, first, "subject", 40);
        var locals = second.getState().getCheckpoint().getFrames(0).getLocalsMap();
        var denied = new ReLangRecord("Declined", Map.of("reason", 40L));
        assertEquals(StateValueCodec.toProto(denied), locals.get("d"));
        assertEquals(StateValueCodec.toProto(40L), locals.get("reason"));
        var done = answer(bytes, second, "arm", 2);
        assertEquals(0, done.getCommandsCount());
        assertEquals(StateValueCodec.toProto(ReLangProduct.combine(denied, 42L)), done.getState().getResult());
    }

    @Test
    void nestedTypedProductBindingsSurviveSuspensionAndShadowOnlyInTheArm() throws IOException {
        var bytes = StepProgram.compile("""
                let left = 100;
                let pair = (40 & (2 & true));
                let sum = match pair {
                    (40 & (1 & _)) -> 0,
                    (left: Int & (right: Int & true)) -> {
                        await dispatch("gate", left);
                        left + right
                    },
                    _ -> -1
                };
                (sum & left)
                """);
        var done = answer(bytes, StepProgram.load(bytes).step(START), "gate", 40);
        assertEquals(StateValueCodec.toProto(ReLangProduct.combine(42L, 100L)), done.getState().getResult());
    }

    @Test
    void reloadsBothProductChildrenWhenALiteralSuspends() throws IOException {
        var bytes = StepProgram.compile("""
                let action = "echo";
                match ("1" & 42) {
                    ("${await dispatch(action, 1)}" & n) -> n,
                    _ -> 0
                }
                """);
        var done = answer(bytes, StepProgram.load(bytes).step(START), "echo", 1);
        assertEquals(StateValueCodec.toProto(42L), done.getState().getResult());
    }

    @Test
    void reloadsNestedPatternAndOuterSiblingsAcrossSuccessiveSuspensions() throws IOException {
        var bytes = StepProgram.compile("""
                let action = "echo";
                match (("1" & 40) & "2" & 2) {
                    (("${await dispatch(action, 1)}" & a) & "${await dispatch(action, 2)}" & b) -> a + b,
                    _ -> 0
                }
                """);
        var second = answer(bytes, StepProgram.load(bytes).step(START), "echo", 1);
        var done = answer(bytes, second, "echo", 2);
        assertEquals(StateValueCodec.toProto(42L), done.getState().getResult());
    }

    @Test
    void controlArmsExitTheirFunctionOrLoop() throws IOException {
        assertEquals(42L, result("""
                fn total(): Int {
                    var n = 0;
                    for i in [1, 2, 3, 4] {
                        match i {
                            1 -> continue,
                            3 -> break,
                            _ -> { n = n + i; }
                        };
                    }
                    match n { 2 -> return 42, _ -> 0 }
                }
                total()
                """));
    }

    @Test
    void aProductPatternCanFallThroughOnShapeOrTypedChild() throws IOException {
        assertEquals(ReLangProduct.fold(List.of(0L, 1L, 2L)), result("""
                fn choose(x: Bool | (Int & (Int | String))): Int = match x {
                    (_ & n: Int) -> n,
                    (n & is String) -> n,
                    is Bool -> 0
                };
                (choose(false) & choose((7 & 1)) & choose((2 & "x")))
                """));
    }

    @Test
    void respectsOrderedLiteralsAbsenceAndUnitBlocks() throws IOException {
        assertEquals(42L, result("let x: Int? = 40; match x { none -> 0, 40 -> 42, n: Int -> n };"));
        assertEquals(1L, result("let x: Int? = none; match x { n: Int -> n, none -> 1 };"));
        assertEquals(ReLangUnit.SINGLETON, result("match unit { unit -> {} }"));
        assertEquals(1L, result("match 2s { 2000ms -> 1, _ -> 0 }"));
        assertEquals(1L, result("match b\"ok\" { b\"ok\" -> 1, _ -> 0 }"));
        assertEquals(3L, result("match (1 & 2 & 3) { (a & 2 & b) -> b, _ -> 0 }"));
    }
}
