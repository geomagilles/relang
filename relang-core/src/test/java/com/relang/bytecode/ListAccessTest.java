package com.relang.bytecode;

import com.relang.execution.ExecutionProtocol.Completion;
import com.relang.module.ModuleBundle;
import com.relang.nodes.PanicRecords;
import com.relang.nodes.ReLangList;
import com.relang.nodes.ReLangNone;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ListAccessTest {
    private static final ReLangNone NONE = ReLangNone.SINGLETON;

    private static StepResponse start(byte[] module) throws IOException {
        return StepProgram.load(module).step(StepRequest.newBuilder().setStart("list").build());
    }

    private static StepResponse answer(byte[] module, StepResponse suspended, String action, long value) throws IOException {
        assertEquals(1, suspended.getCommandsCount());
        var command = suspended.getCommands(0);
        assertEquals(action, command.getAction());
        assertEquals(StateValueCodec.toProto(value), command.getArgument());
        var saved = StepState.parseFrom(suspended.getState().toByteArray());
        var reply = new Completion(command.getOperationId(), command.getArgument());
        return StepProgram.load(module).step(StepProtocol.request(saved, reply, 10));
    }

    private static void done(Object expected, StepResponse response) {
        assertEquals(0, response.getCommandsCount());
        assertEquals(StateValueCodec.toProto(expected), response.getState().getResult(), response::toString);
    }

    private static void check(Object expected, String code) throws IOException {
        done(expected, start(StepProgram.compile(code)));
    }

    private static ReLangList list(Object... values) {
        return new ReLangList(List.of(values));
    }

    @Test
    void readsAndAppendsWithoutChangingTheOriginalList() throws IOException {
        check(ReLangProduct.combine(list(10L, 20L), list(10L, 20L, 30L)),
                "let xs = [10, 20]; (xs & xs.append(30))");
        check(list(42L), "let xs: [Int] = []; xs.append(42)");
        check(20L, "[10, 20][-1]");
        check(20L, "[10, 20]?[-1]");
        check(10L, "[10, 20]?[-2]");
        check(list(10L), "[10, 20]?[..1]");
        check(list(10L, 20L), "[10, 20]?[0..=1]");
        check(list(20L), "[10, 20][-1..]");
        check(list(20L), "[10, 20][1..=]");
        check(list(10L), "[10, 20][..=-2]");
        check(list(), "[10, 20][2..2]");
        check(list(), "[10, 20][2..=]");
        check(NONE, "[10, 20]?[none..1]");
        check(list(10L), "[10, 20]?[..1]?[0..1]");
        check(42L, "[[1], [42]]?[1]?[0] ?? 0");
        check(list(), "let xs: [Int] = []; xs[..0]");
        check(list(1L), "let xs = [10, 20]; xs\n[1]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"2", "-3", "2..1", "1..=0", "..=2", "0..3",
            "18446744073709551616", "-18446744073709551616",
            "18446744073709551616..1", "-18446744073709551616..1",
            "0..18446744073709551616", "0..=-18446744073709551616"})
    void checksExactBoundsBeforeNarrowing(String selector) throws IOException {
        var strict = "[10, 20][" + selector + "]";
        var module = StepProgram.compile(strict);
        var state = start(module).getState();
        assertEquals("LIST_BOUNDS", state.getPanic().getCode());
        assertEquals(strict.lastIndexOf('['), state.getPanic().getStartUtf16());
        assertEquals(strict.lastIndexOf('[') + 1, state.getPanic().getEndUtf16());
        var program = StepProgram.load(module);
        program.validate(state);
        var forged = state.toBuilder().setPanic(state.getPanic().toBuilder().setStartUtf16(0).setEndUtf16(1));
        assertThrows(StepException.class, () -> program.validate(forged.build()));
        check(NONE, "[10, 20]?[" + selector + "]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[1][2]", "xs![2]"})
    void rejectsATypeBracketAsTheSiteOfABoundsPanic(String access) throws IOException {
        var source = "let xs: [Int]? = [1]; " + access;
        var program = StepProgram.load(StepProgram.compile(source));
        var state = program.step(StepRequest.newBuilder().setStart("list").build()).getState();
        assertBoundsSite(program, state, source);
    }

    @ParameterizedTest
    @ValueSource(strings = {"type Marker {} [7][1]", "type Alias = Int [7][1]", "\"😀 ${[7][1]}\""})
    void rejectsListLiteralsAsPanicSites(String source) throws IOException {
        var program = StepProgram.load(StepProgram.compile(source));
        var state = program.step(StepRequest.newBuilder().setStart("list").build()).getState();
        assertBoundsSite(program, state, source);
    }

    @Test
    void checksIndexLocationsInsideLinkedModuleInterpolations() throws IOException {
        var source = "import * as ns from lib\nfn main(): String = \"😀 ${ns.load(7, 8)[2]}\"";
        var bundle = new ModuleBundle("app", Map.of("app", source,
                "lib", "fn load(a: Int, b: Int): [Int] = [a, b]"));
        var program = StepProgram.load(StepProgram.compileModule(bundle, "app.main"));
        var state = program.step(StepRequest.newBuilder().setStart("list").build()).getState();
        assertEquals("app.relang", state.getPanic().getModule());
        assertEquals(source.lastIndexOf('['), state.getPanic().getStartUtf16());
        program.validate(state);
    }

    @Test
    void rejectsAnOptionalBracketInsideAnImportedFile() throws IOException {
        var source = "fn read(): Int = [7]?[1] ?? [7][1]";
        var bundle = new ModuleBundle("app", Map.of(
                "app", "import read as load from lib.data\nfn main(): Int = load()",
                "lib.data", source));
        var program = StepProgram.load(StepProgram.compileModule(bundle, "app.main"));
        var state = program.step(StepRequest.newBuilder().setStart("list").build()).getState();
        assertEquals("lib/data.relang", state.getPanic().getModule());
        assertBoundsSite(program, state, source);
        int safe = source.indexOf("?[") + 1;
        var forged = state.toBuilder().setPanic(state.getPanic().toBuilder()
                .setStartUtf16(safe).setEndUtf16(safe + 1));
        assertThrows(StepException.class, () -> program.validate(forged.build()));
    }

    private static void assertBoundsSite(StepProgram program, StepState state, String source) {
        assertEquals("LIST_BOUNDS", state.getPanic().getCode());
        assertEquals(source.lastIndexOf('['), state.getPanic().getStartUtf16());
        program.validate(state);
        int literal = source.indexOf('[');
        var forged = state.toBuilder().setPanic(state.getPanic().toBuilder()
                .setStartUtf16(literal).setEndUtf16(literal + 1));
        assertThrows(StepException.class, () -> program.validate(forged.build()));
    }

    @Test
    void rejectsAWideBoundsSpanEvenWithoutSource() throws IOException {
        var state = start(StepProgram.compile("[1][2]")).getState();
        var panic = state.getPanic();
        PanicRecords.validate(panic, state.getExecutionId());
        var wide = panic.toBuilder().setEndUtf16(panic.getEndUtf16() + 1).build();
        assertThrows(IllegalArgumentException.class, () -> PanicRecords.validate(wide, state.getExecutionId()));
    }

    @Test
    void distinguishesAbsentEmptyAndPresentReceivers() throws IOException {
        check(NONE, "let xs: [Int]? = none; xs?[1 / 0]");
        check(NONE, "let xs: [Int]? = none; xs?[0..1 / 0]");
        check(NONE, "let xs: [Int]? = none; xs?.append(1 / 0)");
        check(NONE, "let m: [[Int]?] = [none]; m?[0]?[1 / 0]");
        check(NONE, "let n: Int? = none; [1, 2]?[n]");
        check(NONE, "let n: Int? = none; [1, 2]?[..n]");
        check(NONE, "type Person { name: String }\nlet xs: [Person?] = []; xs?[0]?.name");
        var strict = start(StepProgram.compile("type Person { name: String }\nlet xs: [Person?] = []; xs[0]?.name"));
        assertEquals("LIST_BOUNDS", strict.getState().getPanic().getCode());
        var panic = start(StepProgram.compile("let xs: [Int] = []; xs?[1 / 0]"));
        assertEquals("INTEGER_ZERO_DIVISOR", panic.getState().getPanic().getCode());
        var bytes = StepProgram.compile("""
                fn index(): Int = await dispatch("index", 1)
                let absent: [Int]? = none;
                let empty: [Int] = [];
                absent?[index()..index()];
                empty?[index()]
                """);
        done(NONE, answer(bytes, start(bytes), "index", 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"xs", "load()"})
    void requiresTheCapturedListWhenASelectorSuspends(String receiver) throws IOException {
        var module = StepProgram.compile("""
                fn load(): [Int]? = [10, 20]
                fn index(): Int = await dispatch("index", 1)
                let xs: [Int]? = load();
                %s?[index()]
                """.formatted(receiver));
        var first = start(module);
        var forged = first.getState().toBuilder();
        var caller = forged.getCheckpointBuilder().getFramesBuilder(0);
        var captured = caller.getLocalsMap().entrySet().stream()
                .filter(e -> e.getKey().startsWith("$") && e.getValue().hasListValue())
                .findFirst().orElseThrow().getKey();
        var program = StepProgram.load(module);
        caller.putLocals(captured, StateValueCodec.toProto(NONE));
        assertEquals(StepException.Kind.INVALID_REQUEST,
                assertThrows(StepException.class, () -> program.validate(forged.build())).kind());
        done(20L, answer(module, first, "index", 1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"[10, 20]?[reply]", "[10, 20][reply..]", "[10, 20]?[0..reply]", "[10, 20].append(reply)"})
    void rejectsDynamicNonIntegerValues(String source) throws IOException {
        var module = StepProgram.compile(source.replace("reply", "(await dispatch(\"read\", 1))"));
        var first = start(module);
        var reply = new Completion(first.getCommands(0).getOperationId(), StateValueCodec.toProto("wrong"));
        var program = StepProgram.load(module);
        var failure = assertThrows(StepException.class,
                () -> program.step(StepProtocol.request(first.getState(), reply, 10)));
        assertEquals(StepException.Kind.PROGRAM_FAILED, failure.kind());
        assertTrue(failure.getMessage().contains("got String"), failure::getMessage);
    }

    @Test
    void preservesEarlierReadsAndStopsAfterAnEarlyReturnOrPanic() throws IOException {
        var module = StepProgram.compile("""
                var xs: [Int]? = [10, 20];
                var low = 1;
                xs?[low..if true {
                    xs = none;
                    low = 0;
                    let end: Int = await dispatch("upper", 2);
                    end
                } else { 1 }]
                """);
        done(list(20L), answer(module, start(module), "upper", 2));
        check(42L, """
                fn early(): Int {
                    [10, 20]?[if true { return 42; } else { 1 }..1 / 0];
                    0
                }
                early()
                """);
        var panic = start(StepProgram.compile("""
                fn high(): Int = await dispatch("skipped", 1)
                [10, 20]?[1 / 0..high()]
                """));
        assertEquals(0, panic.getCommandsCount());
        assertEquals("INTEGER_ZERO_DIVISOR", panic.getState().getPanic().getCode());
    }

    @Test
    void reloadsAfterAnOmittedLowerBoundAndAppendArgument() throws IOException {
        var bytes = StepProgram.compile("""
                fn read(n: Int): Int = await dispatch("read", n)
                let xs: [Int]? = [10, 20];
                xs?[..read(1)]?.append(read(42))
                """);
        var second = answer(bytes, start(bytes), "read", 1);
        done(list(10L, 42L), answer(bytes, second, "read", 42));
    }

    @Test
    void reloadsBothBoundsWithExactNumericAlternatives() throws IOException {
        var bytes = StepProgram.compile("""
                fn bound(n: Int): Int = await dispatch("bound", n)
                let xs: [Int | Float] = [10, 20.0, 30];
                let ys = xs?[bound(1)..bound(3)];
                (ys & xs[bound(0)])
                """);
        var second = answer(bytes, start(bytes), "bound", 1);
        var third = answer(bytes, second, "bound", 3);
        done(ReLangProduct.combine(list(20.0, 30L), 10L), answer(bytes, third, "bound", 0));
    }
}
