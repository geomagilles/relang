package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

class OptionalExecutionTest {
    @ParameterizedTest
    @ValueSource(strings = {"(x ?? if true { return 0 } else { return 0 }) > 0",
            "if x is None { return 0 } else { true }"})
    void breakBypassesTheNextPresenceCheck(String condition) throws IOException {
        var module = StepProgram.compile("""
                fn f(stop: Bool): Int {
                    var x: Int? = 1
                    while %s {
                        if stop { x = none; break }
                    }
                    await dispatch("gate", 1)
                    x ?? 7
                }
                f(true)
                """.formatted(condition));
        var waiting = start(module);
        StepProgram.load(module).validate(waiting.getState());
        done(7L, resume(module, waiting, "gate", 1));
    }

    private static StepResponse start(byte[] module) throws IOException {
        return StepProgram.load(module).step(StepRequest.newBuilder().setStart("optional").build());
    }

    private static StepResponse resume(byte[] module, StepResponse suspended, String action, long value) throws IOException {
        assertEquals(1, suspended.getCommandsCount());
        var command = suspended.getCommands(0);
        assertEquals(action, command.getAction());
        assertEquals(StateValueCodec.toProto(value), command.getArgument());
        var saved = StepState.parseFrom(suspended.getState().toByteArray());
        var event = new Completion(command.getOperationId(), command.getArgument());
        return StepProgram.load(module).step(StepProtocol.request(saved, event, 1));
    }

    private static void done(Object expected, StepResponse response) {
        assertEquals(0, response.getCommandsCount());
        assertEquals(StateValueCodec.toProto(expected), response.getState().getResult(), response::toString);
    }

    @Test
    void testsAbsenceInBothOrdersAndPreservesPresentValues() throws IOException {
        done(true, start(StepProgram.compile("""
                type Maybe = (Int?)?
                let absent: Maybe = none;
                let present: Maybe = 0;
                let missing: None = none;
                let flag: Bool? = false;
                let first = present != none;
                let second = none != present;
                absent == missing and missing == absent and first and second
                    and (present ?? 1 / 0) == 0 and (flag ?? true) == false
                """)));
    }

    @Test
    void skipsMissingFieldsAndFlattensOptionalChains() throws IOException {
        done(ReLangNone.SINGLETON, start(StepProgram.compile("""
                type Name { text: String? }
                type Person { name: Name? }
                let person: Person? = none;
                person?.name?.text
                """)));
        done("Ada", start(StepProgram.compile("""
                type Name { text: String? }
                type Person { name: Name? }
                let person: Person? = Person(Name("Ada"));
                person?.name?.text ?? "unexpected"
                """)));
    }

    @Test
    void evaluatesEachReceiverOnceAndSkipsUnusedDefaultsAndTheirArguments() throws IOException {
        var module = StepProgram.compile("""
                type Box { value: Int? }
                type Item = Box?
                fn load(n: Int): Item {
                    let received: Int = await dispatch("receiver", n);
                    if received == 0 { none } else { Box(received) }
                }
                fn fallback(n: Int): Int = await dispatch("fallback", n)
                let left = load(40)?.value ?? fallback(await dispatch("skipped", 9));
                let right = load(0)?.value ?? fallback(2) ?? fallback(99);
                left + right
                """);
        var present = resume(module, start(module), "receiver", 40);
        var absent = resume(module, present, "receiver", 0);
        done(42L, resume(module, absent, "fallback", 2));
    }

    @Test
    void skipsAnAbsentTraversalAndRunsAPresentPredicate() throws IOException {
        done(42L, start(StepProgram.compile("""
                type Values = [Int]?
                let absent: Values = none;
                let present: Values = [1, 42];
                absent?.find { 1 / 0 == it } ?? present?.find { it > 1 } ?? 0
                """)));
    }

    @Test
    void skipsAnAbsentHandleAndReadsAPresentOne() throws IOException {
        var module = ModuleFile.decode(StepProgram.compile("""
                fn resolved(h: *Int?) = h?.isResolved()
                """));
        var handles = new AwaitableTable();
        handles.beginStep("optional", 0);
        var program = new BytecodeProgram(module, new StepProgram.Actions(handles,
                new com.relang.nodes.ValueTypeCheck(module.program().declarations(), false)));
        assertEquals(ReLangNone.SINGLETON, program.callDirect("resolved", new Object[] {program, 0L, ReLangNone.SINGLETON}));
        var handle = handles.dispatch("read", null);
        var args = new Object[] {program, 0L, handle};
        assertEquals(false, program.callDirect("resolved", args));
        handle.resolve(42L);
        assertEquals(true, program.callDirect("resolved", args));
    }

    @Test
    void protectsGuardedDynamicRepliesBeforeAnotherDispatch() throws IOException {
        var module = StepProgram.compile("""
                let x = await dispatch("read", 40);
                if x is Int {
                    await dispatch("gate", 1);
                    await dispatch("send", x)
                } else { 0 }
                """);
        var gate = resume(module, start(module), "read", 40);
        var forged = gate.getState().toBuilder();
        forged.getCheckpointBuilder().getFramesBuilder(0).putLocals("x", StateValueCodec.toProto(ReLangNone.SINGLETON));
        var program = StepProgram.load(module);
        assertThrows(StepException.class, () -> program.validate(forged.build()));
        var send = resume(module, gate, "gate", 1);
        done(40L, resume(module, send, "send", 40));
    }

    @Test
    void rejectsForgedAbsenceBeforeDispatchInsideAPresentBranch() throws IOException {
        var module = StepProgram.compile("""
                let value: Int? = 40;
                if value != none {
                    await dispatch("gate", 1);
                    await dispatch("send", value)
                } else { 0 }
                """);
        var first = start(module);
        var saved = StepState.parseFrom(first.getState().toByteArray());
        var forged = saved.toBuilder();
        var frame = forged.getCheckpointBuilder().getFramesBuilder(0);
        assertEquals(StateValueCodec.toProto(40L), frame.getLocalsOrThrow("value"));
        frame.putLocals("value", StateValueCodec.toProto(ReLangNone.SINGLETON));
        var gate = first.getCommands(0);
        var reply = new Completion(gate.getOperationId(), gate.getArgument());
        var program = StepProgram.load(module);
        var request = StepProtocol.request(forged.build(), reply, 1);
        assertEquals(StepException.Kind.INVALID_REQUEST,
                assertThrows(StepException.class, () -> program.step(request)).kind());
        assertThrows(StepException.class, () -> program.validate(forged.build()));
        var second = resume(module, first, "gate", 1);
        done(40L, resume(module, second, "send", 40));
    }

    @Test
    void preservesTheGuardOnAShadowedCallerParameterAfterItsDefault() throws IOException {
        var module = StepProgram.compile("""
                fn delay(n: Int = await dispatch("gate", 1)): Int = n
                fn send(value: Int? = 40): Int {
                    if value != none {
                        if true {
                            let value: Int? = none;
                            value ?? delay();
                        }
                        return await dispatch("send", value);
                    }
                    0
                }
                send()
                """);
        var first = start(module);
        var forged = first.getState().toBuilder();
        var caller = forged.getCheckpointBuilder().getFramesBuilder(1);
        assertFalse(caller.containsLocals("$omitted0"));
        assertEquals(StateValueCodec.toProto(40L), caller.getLocalsOrThrow("value"));
        assertEquals(StateValueCodec.toProto(ReLangNone.SINGLETON), caller.getLocalsOrThrow("value#2"));
        var program = StepProgram.load(module);
        caller.putLocals("value#2", StateValueCodec.toProto(1L));
        assertThrows(StepException.class, () -> program.validate(forged.build()));
        caller.putLocals("value#2", StateValueCodec.toProto(ReLangNone.SINGLETON));
        caller.putLocals("value", StateValueCodec.toProto(ReLangNone.SINGLETON));
        assertThrows(StepException.class, () -> program.validate(forged.build()));
        caller.putLocals("$omitted0", StateValueCodec.toProto(true));
        assertThrows(StepException.class, () -> program.validate(forged.build()));
        var second = resume(module, first, "gate", 1);
        done(40L, resume(module, second, "send", 40));
    }

    @Test
    void rejectsForgedAbsenceInAnArgumentSavedBeforeALaterWait() throws IOException {
        var module = StepProgram.compile("""
                fn send(x: Int, gate: Int): Int = await dispatch("send", x)
                let value: Int? = 40;
                if value != none { send(value, await dispatch("gate", 1)) } else { 0 }
                """);
        checkCapturedArgument(module, start(module));
    }

    @Test
    void keepsTheRequiredTypeOfAnAlreadyCheckedDynamicArgument() throws IOException {
        var module = StepProgram.compile("""
                fn send(x: Int, gate: Int): Int = await dispatch("send", x)
                send(await dispatch("read", 40), await dispatch("gate", 1))
                """);
        checkCapturedArgument(module, resume(module, start(module), "read", 40));
    }

    private static void checkCapturedArgument(byte[] module, StepResponse first) throws IOException {
        var forged = first.getState().toBuilder();
        var frame = forged.getCheckpointBuilder().getFramesBuilder(0);
        var copy = frame.getLocalsMap().entrySet().stream().filter(e -> e.getKey().startsWith("$")
                && e.getValue().equals(StateValueCodec.toProto(40L))).findFirst().orElseThrow().getKey();
        frame.putLocals(copy, StateValueCodec.toProto(ReLangNone.SINGLETON));
        var program = StepProgram.load(module);
        assertThrows(StepException.class, () -> program.validate(forged.build()));
        var second = resume(module, first, "gate", 1);
        done(40L, resume(module, second, "send", 40));
    }

    @ParameterizedTest
    @CsvSource({"any,it", "all,it", "find,it", "any,item"})
    void rejectsForgedAbsenceInASuspendedTraversal(String method, String name) throws IOException {
        var module = StepProgram.compile("""
                fn pause(): Bool {
                    await dispatch("gate", 1);
                    true
                }
                let xs: [Int?] = [42];
                xs.%s { %s%s != none and pause() and %s > 0 }
                """.formatted(method, name.equals("it") ? "" : name + " -> ", name, name));
        var first = start(module);
        var forged = first.getState().toBuilder();
        var caller = forged.getCheckpointBuilder().getFramesBuilder(0);
        assertEquals(StateValueCodec.toProto(42L), caller.getLocalsOrThrow(name));
        caller.putLocals(name, StateValueCodec.toProto(ReLangNone.SINGLETON));
        var program = StepProgram.load(module);
        assertEquals(StepException.Kind.INVALID_REQUEST,
                assertThrows(StepException.class, () -> program.validate(forged.build())).kind());
        done(method.equals("find") ? 42L : true, resume(module, first, "gate", 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"xs", "load()"})
    void safeTraversalRequiresTheCapturedListAfterResume(String receiver) throws IOException {
        var module = StepProgram.compile("""
                fn load(): [Int]? = [1, 2]
                fn pause(): Bool { await dispatch("gate", 1); true }
                let xs: [Int]? = load();
                %s?.all { pause() }
                """.formatted(receiver));
        var first = start(module);
        var forged = first.getState().toBuilder();
        var caller = forged.getCheckpointBuilder().getFramesBuilder(0);
        var captured = caller.getLocalsMap().entrySet().stream()
                .filter(e -> e.getKey().startsWith("$") && e.getValue().hasListValue())
                .findFirst().orElseThrow().getKey();
        var none = StateValueCodec.toProto(ReLangNone.SINGLETON);
        caller.putLocals("xs", none);
        var program = StepProgram.load(module);
        program.validate(forged.build());
        caller.putLocals(captured, none);
        assertEquals(StepException.Kind.INVALID_REQUEST,
                assertThrows(StepException.class, () -> program.validate(forged.build())).kind());
        var second = resume(module, first, "gate", 1);
        done(true, resume(module, second, "gate", 1));
    }

    @Test
    void readsGuardedValuesAfterResumingOnThePresentBranch() throws IOException {
        var module = StepProgram.compile("""
                let value: Int? = 40;
                if none != value {
                    let delta: Int = await dispatch("delta", 2);
                    value + delta
                } else { 0 }
                """);
        var suspended = start(module);
        var corrupt = suspended.getState().toBuilder();
        corrupt.getCheckpointBuilder().getFramesBuilder(0).putLocals("value", StateValueCodec.toProto("invalid"));
        var program = StepProgram.load(module);
        assertThrows(StepException.class, () -> program.validate(corrupt.build()));
        done(42L, resume(module, suspended, "delta", 2));
    }
}
