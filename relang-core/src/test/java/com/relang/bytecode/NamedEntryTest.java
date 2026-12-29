package com.relang.bytecode;

import com.relang.diagnostics.ReLangDiagnostic;
import com.relang.module.ModuleLaunch;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.ManagedProtocol;
import com.relang.nodes.StateValueCodec;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.ResumableStateProtos.RecordField;
import com.relang.proto.ResumableStateProtos.RecordValue;
import com.relang.proto.ResumableStateProtos.ResumableStateProto;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NamedEntryTest {
    private static final String SOURCE = """
            const N = 3
            fn total(x: Int = N): Int { await dispatch("echo", x); x + N }
            fn log(x: Float): Float { return await dispatch("echo", x); }
            """;

    private static StepRequest start(String args) {
        return StepRequest.newBuilder().setStart("run").addAllArguments(ModuleLaunch.arguments(args).stream()
                .map(StateValueCodec::toProto).toList()).build();
    }

    private static byte[] compile(String source, String entry) throws IOException {
        return StepProgram.compileModule("shop.orders", source, "shop.orders." + entry);
    }

    private static void rejected(StepProgram program, StepRequest request) {
        var problem = assertThrows(StepException.class, () -> program.step(request));
        assertEquals(StepException.Kind.INVALID_REQUEST, problem.kind());
    }

    @Test
    void reportsModuleWarningsToTheBuildHostWithoutChangingTheArtifact() throws Exception {
        var source = "fn main(): Int { var x = 1; x }";
        var warnings = new ArrayList<ReLangDiagnostic>();
        var bytes = StepProgram.compileModule("shop.orders", source, "shop.orders.main", warnings::add);
        assertEquals(1, warnings.size());
        assertEquals("RL2027", warnings.getFirst().code().value());
        assertEquals(source.indexOf("x"), warnings.getFirst().primaryRange().startColumn());
        assertArrayEquals(compile(source, "main"), bytes);
    }

    @Test
    void pinsModuleAndEntryAndResumesWithoutResupplyingValues() throws Exception {
        var bytes = compile(SOURCE, "total");
        var program = StepProgram.load(bytes);
        var other = StepProgram.load(compile(SOURCE, "log"));
        assertNotEquals(program.id(), other.id());
        assertNotEquals(program.id(), StepProgram.load(StepProgram.compileModule("orders", SOURCE, "orders.total")).id());
        for (var input : List.of("[]", "[39]")) {
            var step = StepWire.response(program.step(StepWire.request(start(input))));
            assertTrue(step.getState().hasCheckpoint());
            assertEquals(1, step.getCommandsCount());
            var gate = step.getCommands(0);
            assertEquals(input.equals("[]") ? 3 : 39, gate.getArgument().getLongValue());
            var resume = StepRequest.newBuilder().setState(step.getState()).setCompletion(
                    Completion.newBuilder().setOperationId(gate.getOperationId()).setValue(gate.getArgument())).build();
            rejected(program, resume.toBuilder().addArguments(LocalValue.newBuilder().setLongValue(39)).build());
            assertEquals(StepException.Kind.WRONG_MODULE, assertThrows(StepException.class, () -> other.step(resume)).kind());
            var done = StepProgram.load(bytes).step(resume);
            assertEquals(input.equals("[]") ? 6 : 42, done.getState().getResult().getLongValue());
            assertEquals(0, done.getCommandsCount());
        }
        bytes[2] ^= 1;
        assertThrows(IOException.class, () -> StepProgram.load(bytes));
    }

    @Test
    void rejectsWrongTagsBeforeDispatchAndPreservesWireTypes() throws Exception {
        var log = StepProgram.load(compile(SOURCE, "log"));
        for (var input : List.of("[42]", "[]", "[null]", "[42.0,0]")) rejected(log, start(input));
        var request = log.step(start("[42.0]"));
        assertEquals(1, request.getCommandsCount());
        var cmd = request.getCommands(0);
        assertEquals(42.0, cmd.getArgument().getDoubleValue());
        var done = log.step(StepRequest.newBuilder().setState(request.getState()).setCompletion(
                Completion.newBuilder().setOperationId(cmd.getOperationId()).setValue(cmd.getArgument())).build());
        assertEquals(42.0, done.getState().getResult().getDoubleValue());
        rejected(StepProgram.load(compile(SOURCE, "total")), start("[42.0]"));
        rejected(StepProgram.load(StepProgram.compile("1")), start("[42]"));
    }

    @Test
    void validatesEveryParameterBeforeEvaluatingDefaults() throws Exception {
        var code = """
                fn f(x: Int, y: Int = await dispatch("echo", 2)): Int = x + y
                """;
        var bytes = compile(code, "f");
        var program = StepProgram.load(bytes);
        rejected(program, start("[null]"));
        rejected(program, start("[1.0]"));
        var pending = program.step(start("[40]"));
        assertEquals(1, pending.getCommandsCount());
        var command = pending.getCommands(0);
        var reply = Completion.newBuilder().setOperationId(command.getOperationId()).setValue(command.getArgument());
        var completed = StepProgram.load(bytes).step(StepRequest.newBuilder()
                .setState(pending.getState()).setCompletion(reply).build());
        assertEquals(42, completed.getState().getResult().getLongValue());
        assertEquals(0, completed.getCommandsCount());
        assertEquals(42, program.step(start("[40,2]")).getState().getResult().getLongValue());
    }

    @Test
    void unsafeSignaturesAreRejectedEvenForEmptyOrUnusedAlternatives() {
        for (var source : List.of("fn f(x: [*Int]): Int = 1", "fn f(x: Int | *Int): Int = 1",
                "type Box { h: *Int } fn f(x: Box): Int = 1", "fn f() = timer(1s)",
                "private fn f(): Int = 1")) {
            assertThrows(IllegalArgumentException.class, () -> compile(source, "f"), source);
            assertThrows(IllegalArgumentException.class, () -> ModuleLaunch.prepare("orders", source, "orders.f", "[[]]"));
        }
        assertDoesNotThrow(() -> compile("fn f(): Int { let h = dispatch(\"echo\", 1); await h }", "f"));
    }

    @Test
    void validatesNestedValuesAndUsesDataWithoutSourceInterpolation() throws Exception {
        var source = "type Box { xs: [Int] } fn f(box: Box, s: String): String = s";
        var program = StepProgram.load(compile(source, "f"));
        var args = start("[{\"$type\":\"Box\",\"xs\":[1]},\"$notAVariable\"]");
        assertEquals("$notAVariable", program.step(args).getState().getResult().getStringValue());
        rejected(program, start("[{\"$type\":\"Box\",\"xs\":[1.0]},\"a\"]"));
        rejected(program, start("[{\"$type\":\"Box\",\"xs\":[],\"n\":0},\"a\"]"));
        for (var input : List.of("true", "[1,]", "[1] false", "[1e900]", "[01]", "[1-2]", "[3.]", "[+4]", "[2e]",
                "[{\"$type\":\"Box\",\"xs\":[],\"xs\":[]}]")) {
            assertThrows(IllegalArgumentException.class, () -> ModuleLaunch.arguments(input), input);
        }
    }

    @Test
    void checksRawNumericInputsAtTheirOriginalPaths() {
        var profile = IntegerLimits.defaults().toBuilder().setNumericInputBytes(1).build();
        var breach = assertThrows(IntegerLimits.Breach.class, () ->
                IntegerLimits.evaluate(profile, () -> ModuleLaunch.arguments("[12]")));
        assertEquals(IntegerLimits.diagnostic("input", 1, "arguments[0]", "reject"), breach.diagnostic());
        for (var raw : List.of("-0", "-1", "1.0", "1e+000", "1E900", "8".repeat(4096))) {
            var json = "[\"escaped \\\" 123\",{\"$type\":\"Box\",\"items\":[0," + raw + "]}]";
            var issue = assertThrows(IntegerLimits.Breach.class, () ->
                    IntegerLimits.evaluate(profile, () -> ModuleLaunch.arguments(json)), raw);
            assertEquals(IntegerLimits.diagnostic("input", 1, "arguments[1].items[1]", "reject"), issue.diagnostic());
        }
        var allowed = profile.toBuilder().setNumericInputBytes(6).build();
        assertEquals(List.of("12", 1.0, -1L), IntegerLimits.evaluate(allowed,
                () -> ModuleLaunch.arguments("[\"12\",1e+000,-1]")));
    }

    @Test
    void replayUsesTheStoredProfileAndIgnoresTheCurrentDefault() {
        var initial = ResumableStateProto.newBuilder();
        var header = initial.getHeaderBuilder().setExecutionId("job").setStartEntry("orders.f").setStartArguments("[12]");
        var small = IntegerLimits.defaults().toBuilder().setNumericInputBytes(1).build();
        var exact = small.toBuilder().setNumericInputBytes(2).build();
        header.setIntegerProfile(small);
        var issue = assertThrows(IntegerLimits.Breach.class, () -> ManagedProtocol.start(initial.build()));
        assertEquals(IntegerLimits.diagnostic("input", 1, "arguments[0]", "reject"), issue.diagnostic());
        header.setIntegerProfile(exact);
        var event = IntegerLimits.evaluate(small, () -> ManagedProtocol.start(initial.build()));
        assertEquals(12, event.arguments().getFirst().getLongValue());
    }

    @Test
    void rejectsBothSignsBeyondTheMagnitudeBoundBeforeBinding() {
        var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(64).build();
        for (var number : List.of("18446744073709551616", "-18446744073709551616")) {
            var json = "[0,{\"$type\":\"Box\",\"items\":[" + number + "]}]";
            var breach = assertThrows(IntegerLimits.Breach.class, () -> IntegerLimits.evaluate(profile,
                    () -> ModuleLaunch.prepare("orders", "type Box { items: [Int] } fn f(i: Int, b: Box): Int = i",
                            "orders.f", json)));
            assertEquals(IntegerLimits.diagnostic("bits", 64, "arguments[1].items[0]", "reject"), breach.diagnostic());
        }
        var product = "[{\"$type\":\"$product\",\"value\":[0,18446744073709551616]}]";
        var breach = assertThrows(IntegerLimits.Breach.class, () ->
                IntegerLimits.evaluate(profile, () -> ModuleLaunch.arguments(product)));
        assertEquals(IntegerLimits.diagnostic("bits", 64, "arguments[0][1]", "reject"), breach.diagnostic());
    }

    @Test
    void admitsExactWideArgumentsIncludingNumbersBeyondTheJsonReaderBuffer() throws Exception {
        var program = StepProgram.load(compile("fn identity(n: Int): Int = n", "identity"));
        for (var literal : List.of("18446744073709551615", "1" + "0".repeat(2048))) {
            var args = "[" + literal + "]";
            var exact = new java.math.BigInteger(literal);
            var profile = IntegerLimits.defaults().toBuilder().setMagnitudeBits(exact.bitLength())
                    .setNumericInputBytes(literal.length()).build();
            var request = IntegerLimits.evaluate(profile, () -> start(args)).toBuilder().setIntegerProfile(profile).build();
            var result = program.step(request).getState().getResult();
            assertTrue(result.hasBigIntegerValue());
            assertEquals(exact, new java.math.BigInteger(result.getBigIntegerValue().toByteArray()));
        }
    }

    @Test
    void rejectsDuplicateProtobufFieldsBeforeDecoding() throws Exception {
        var program = StepProgram.load(compile("type Box { x: Int } fn f(b: Box): Int = 1", "f"));
        var box = RecordValue.newBuilder().setTypeName("Box")
                .addFields(RecordField.newBuilder().setName("x").setValue(LocalValue.newBuilder().setDoubleValue(1)))
                .addFields(RecordField.newBuilder().setName("x").setValue(LocalValue.newBuilder().setLongValue(1)));
        rejected(program, start("[]").toBuilder().addArguments(LocalValue.newBuilder().setRecordValue(box)).build());
    }

    @Test
    void nominalNamesCannotCollideWithHostTags() throws Exception {
        var source = "type Product { value: [Int] } fn f(p: Product): Int = 1";
        var args = "[{\"$type\":\"Product\",\"value\":[1,2]}]";
        assertDoesNotThrow(() -> ModuleLaunch.prepare("orders", source, "orders.f", args));
        assertEquals(1, StepProgram.load(compile(source, "f")).step(start(args)).getState().getResult().getLongValue());
        assertDoesNotThrow(() -> ModuleLaunch.prepare("orders", "fn pair(p: Int & Int): Int = 1",
                "orders.pair", "[{\"$type\":\"$product\",\"value\":[1,2]}]"));
    }

    @Test
    void pathsUseIdentifierSegmentsAndStayInsideTheRoot(@TempDir Path temp) throws Exception {
        var root = Files.createDirectory(temp.resolve("src"));
        assertEquals("shop.orders", ModuleLaunch.name(root, root.resolve("shop/orders.relang")));
        for (var path : List.of("x.y.relang", "bad-name/x.relang", "../outside.relang", "1.relang", "x.re")) {
            assertThrows(IllegalArgumentException.class, () -> ModuleLaunch.name(root, root.resolve(path)));
        }
        Files.createSymbolicLink(root.resolve("escape"), Files.createDirectory(temp.resolve("outside")));
        Files.writeString(temp.resolve("outside.relang"), "fn main() = 0");
        assertThrows(IllegalArgumentException.class, () -> ModuleLaunch.name(root, root.resolve("escape/../outside.relang")));
    }
}
