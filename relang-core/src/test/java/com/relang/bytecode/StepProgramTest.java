package com.relang.bytecode;

import com.google.protobuf.ByteString;
import com.relang.nodes.ReLangFailure;
import com.relang.nodes.ReLangList;
import com.relang.nodes.ReLangMap;
import com.relang.nodes.ReLangProduct;
import com.relang.nodes.ReLangRecord;
import com.relang.nodes.StateValueCodec;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.proto.ResumableStateProtos.ListValue;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.Continue;
import com.relang.proto.StepProtos.Control;
import com.relang.proto.StepProtos.SetBlockers;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepResponse;
import com.relang.proto.StepProtos.StepState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.relang.bytecode.StepException.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class StepProgramTest {
    @Test
    void compilesReferenceRunnerExamples() throws IOException {
        var root = Path.of("../experiments/native-runtime/examples");
        try (var files = Files.newDirectoryStream(root, "*.re")) {
            var programs = files.iterator();
            assertTrue(programs.hasNext(), "Expected reference runner examples");
            while (programs.hasNext()) {
                var file = programs.next();
                assertDoesNotThrow(() -> StepProgram.load(StepProgram.compile(Files.readString(file))), file.toString());
            }
        }
    }

    @Test
    void rejectsUnsupportedDeclarationMetadataOnLoad() throws IOException {
        var bytes = StepProgram.compile("type Packet {} Packet()");
        StepProgram.load(bytes);
        // ISO-8859-1 maps each byte to one character so the fixture can replace only this UTF tuple.
        var charset = java.nio.charset.StandardCharsets.ISO_8859_1;
        var encoded = new String(bytes, charset);
        var tuple = "\000\006Packet\000\006RECORD\000\000";
        assertTrue(encoded.contains(tuple));
        for (var kind : List.of("SEALED", "FUTURE")) {
            var changed = encoded.replace(tuple, tuple.replace("RECORD", kind)).getBytes(charset);
            assertEquals("Unknown declaration kind", assertThrows(IOException.class, () -> StepProgram.load(changed)).getMessage());
        }
        var parent = encoded.replace(tuple, "\000\006Packet\000\006RECORD\000\001S").getBytes(charset);
        assertEquals("Unexpected declaration metadata", assertThrows(IOException.class, () -> StepProgram.load(parent)).getMessage());
    }

    @Test
    void rejectsUnsupportedParameterDeclarationOnLoad() throws IOException {
        var bytes = StepProgram.compileModule("shop", "type Packet {} fn f(p: Packet): Int = 1", "shop.f");
        try (var header = new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes))) {
            header.readUTF(); // version
            header.readUTF(); // build
            assertTrue(header.readBoolean());
            header.readUTF(); // module
            header.readUTF(); // selector
            header.readUTF(); // function
            assertEquals(1, header.readInt());
            header.readBoolean(); // default
            int length = header.readInt();
            int offset = bytes.length - header.available();
            var charset = java.nio.charset.StandardCharsets.ISO_8859_1;
            var descriptor = new String(java.util.Base64.getDecoder().decode(header.readNBytes(length)), charset);
            assertTrue(descriptor.contains("RECORD"));
            var altered = java.util.Base64.getEncoder().encode(descriptor.replace("RECORD", "SEALED").getBytes(charset));
            System.arraycopy(altered, 0, bytes, offset, length);
            assertEquals("Unknown declaration kind", assertThrows(IOException.class, () -> StepProgram.load(bytes)).getMessage());
        }
    }

    @Test
    void recordBindingsDoNotProjectAfterReturn() throws IOException {
        var exit = "if b { return 1 } else { return 2 }";
        for (var binding : List.of("let { x } = " + exit + "; x", "for { x } in " + exit + " { x }; 0")) {
            var source = "type P { x: Int } fn f(b: Bool): Int { " + binding + " } ";
            assertEquals(number(1), program(source + "f(true)").step(START).getState().getResult());
            assertEquals(number(2), program(source + "f(false)").step(START).getState().getResult());
        }
    }

    private static final StepRequest START = StepRequest.newBuilder().setStart("job-1").setNowMillis(123).build();

    private static LocalValue failure(StepResponse response, int index) {
        var command = response.getCommands(index);
        return StateValueCodec.toProto(ReLangFailure.dispatch(response.getState().getExecutionId(),
                command.getOperationId(), START.getNowMillis(), command.getAction(), "unavailable"));
    }

    private static StepResponse failFirstAction(StepProgram program) {
        var start = program.step(START);
        return program.step(reply(start.getState(), start.getCommands(0).getOperationId(), failure(start, 0)));
    }

    private static StepProgram program(String source) throws IOException {
        return StepProgram.load(StepProgram.compile(source));
    }

    @Test
    void restoresTheSelectedHandleEvenWhenItsPayloadIsAbsent() throws IOException {
        var bytes = StepProgram.compile("""
                let h = dispatch("read", 1)
                let selected = wait h catch return
                let same = selected == h and selected.hasSucceeded()
                await dispatch("gate", 2)
                let value: Int? = await selected
                if same and selected == h { value ?? 42 } else { 0 }
                """);
        var first = StepProgram.load(bytes).step(START);
        assertEquals(1, first.getCommandsCount());
        var read = first.getCommands(0).getOperationId();
        var state = StepState.parseFrom(first.getState().toByteArray());
        assertEquals(read, state.getCheckpoint().getAwaitedHandleId());
        var none = LocalValue.newBuilder().setNoneValue(true).build();
        var next = StepProgram.load(bytes).step(reply(state, read, none));
        assertEquals(1, next.getCommandsCount());
        assertEquals("gate", next.getCommands(0).getAction());
        var saved = StepState.parseFrom(next.getState().toByteArray());
        var checkpoint = saved.getCheckpoint();
        assertEquals(1, checkpoint.getAwaitablesOrThrow(read).getObservations());
        assertEquals(read, checkpoint.getFrames(0).getLocalsOrThrow("selected").getAwaitableRef());
        var done = StepProgram.load(bytes).step(reply(saved, next.getCommands(0).getOperationId(), number(2)));
        assertEquals(0, done.getCommandsCount());
        assertEquals(2, done.getState().getOperationsCount());
        assertEquals(number(42), done.getState().getResult());

        var original = failure(first, 0);
        var failed = StepProgram.load(bytes).step(reply(state, read, original));
        assertEquals(0, failed.getCommandsCount());
        assertEquals(original, failed.getState().getResult());
    }

    @ParameterizedTest
    @ValueSource(strings = {"await dispatch(\"read\", 1)", "await wait dispatch(\"read\", 1)",
            "await (wait dispatch(\"read\", 1))"})
    void nestedPrefixesIssueOnlyOneCommandAndPreserveOutcomes(String source) throws IOException {
        var bytes = StepProgram.compile(source);
        var first = StepProgram.load(bytes).step(START);
        assertEquals(1, first.getCommandsCount());
        var state = StepState.parseFrom(first.getState().toByteArray());
        var read = first.getCommands(0).getOperationId();
        for (var outcome : List.of(number(42), LocalValue.newBuilder().setNoneValue(true).build(), failure(first, 0))) {
            var done = StepProgram.load(bytes).step(reply(state, read, outcome));
            assertEquals(0, done.getCommandsCount());
            assertEquals(1, done.getState().getOperationsCount());
            assertEquals(outcome, done.getState().getResult());
        }
    }

    @Test
    void rejectsASwappedSelectionBeforeAdmittingAReply() throws IOException {
        var program = program("""
                let a = dispatch("first", 1)
                let b = dispatch("other", 2)
                let selected = wait a catch return
                selected == a
                """);
        var first = program.step(START);
        var a = first.getCommands(0).getOperationId();
        var b = first.getCommands(1).getOperationId();
        var forged = first.getState().toBuilder();
        var frame = forged.getCheckpointBuilder().getFramesBuilder(0);
        assertEquals(a, frame.getLocalsOrThrow(BytecodePlan.SELECTION).getAwaitableRef());
        frame.putLocals(BytecodePlan.SELECTION, LocalValue.newBuilder().setAwaitableRef(b).build());
        assertRejected(INVALID_REQUEST, program, reply(forged.build(), a, number(1)));
        var done = program.step(reply(first.getState(), a, number(1)));
        assertEquals(StateValueCodec.toProto(true), done.getState().getResult());
    }

    @Test
    void checksTheCollectedReplyAfterSelectingADynamicOperation() throws IOException {
        var program = program("""
                let selected = wait dispatch("read", 1) catch return
                let n: Int = await selected
                n
                """);
        var first = program.step(START);
        var read = first.getCommands(0).getOperationId();
        assertEquals(number(42), program.step(reply(first.getState(), read, number(42))).getState().getResult());
        var error = assertRejected(PROGRAM_FAILED, program, reply(first.getState(), read, StateValueCodec.toProto("42")));
        assertTrue(error.getMessage().contains("requires Int, got String"), error::getMessage);
        assertTrue(error.getMessage().contains("module.re:2:14"), error::getMessage);
    }

    @ParameterizedTest
    @ValueSource(strings = {"await acquire()", "await wait acquire()", "let h = wait acquire() catch return; await h"})
    void failedAcquisitionPreservesTheOriginalFailureAndSkipsTheAction(String observation) throws IOException {
        var bytes = StepProgram.compile("""
                fn acquire() {
                    await dispatch("admit", 1) catch return
                    dispatch("read", 2)
                }
                """ + observation);
        var start = StepProgram.load(bytes).step(START);
        assertEquals(1, start.getCommandsCount());
        var command = start.getCommands(0);
        assertEquals("admit", command.getAction());
        var original = failure(start, 0);
        var state = StepState.parseFrom(start.getState().toByteArray());
        var done = StepProgram.load(bytes).step(reply(state, command.getOperationId(), original));
        assertEquals(0, done.getCommandsCount());
        assertEquals(1, done.getState().getOperationsCount());
        assertEquals(original, done.getState().getResult());
    }

    @Test
    void comparesRestoredHandlesWithoutSubmittingOrConsumingWork() throws IOException {
        var bytes = StepProgram.compile("""
                let a = dispatch("echo", 42)
                let b = dispatch("echo", 42)
                let alias = a
                let id = a.id
                let created = a.createdAt
                let before = a.isResolved()
                let saved = a.value()
                let pending = alias == a and b != a and a.resolvedAt() == none
                    and not a.hasSucceeded() and not a.hasFailed() and a.failure() == none
                await a
                let value: Int? = alias.value()
                let changed = not before and saved == none and alias.isResolved()
                    and alias.hasSucceeded() and not alias.hasFailed() and alias.resolvedAt() != none
                    and (value ?? 0) == 42 and alias.failure() == none and not b.isResolved()
                    and alias == a and a != b and alias.id == id and alias.createdAt == created
                await b
                pending and changed and a == alias and a != b and b.hasFailed()
                    and b.failure() != none and not b.hasSucceeded() and b.value() == none
                """);
        var start = StepProgram.load(bytes).step(START);
        assertEquals(2, start.getCommandsCount());
        var a = start.getCommands(0).getOperationId();
        var b = start.getCommands(1).getOperationId();
        assertNotEquals(a, b);
        var state = StepState.parseFrom(start.getState().toByteArray());
        assertEquals(a, state.getCheckpoint().getAwaitedHandleId());
        assertEquals(0, state.getCheckpoint().getAwaitablesOrThrow(a).getObservations());
        var next = StepProgram.load(bytes).step(reply(state, a, number(42)));
        assertEquals(0, next.getCommandsCount());
        var saved = StepState.parseFrom(next.getState().toByteArray());
        assertEquals(b, saved.getCheckpoint().getAwaitedHandleId());
        assertEquals(1, saved.getCheckpoint().getAwaitablesOrThrow(a).getObservations());
        assertEquals(0, saved.getCheckpoint().getAwaitablesOrThrow(b).getObservations());
        var done = StepProgram.load(bytes).step(reply(saved, b, failure(start, 1)));
        assertEquals(0, done.getCommandsCount());
        assertEquals(2, done.getState().getOperationsCount());
        assertEquals(StateValueCodec.toProto(true), done.getState().getResult());
    }

    @Test
    void rejectsSwappedCreationSequencesOnRestore() throws IOException {
        var program = program("let a = dispatch(\"echo\", 42); let b = dispatch(\"echo\", 42); await a; await b");
        var start = program.step(START);
        var forged = start.getState().toBuilder();
        var checkpoint = forged.getCheckpointBuilder();
        for (int i = 0; i < 2; i++) {
            var id = start.getCommands(i).getOperationId();
            var handle = checkpoint.getAwaitablesOrThrow(id);
            assertEquals(i + 1, handle.getSequence());
            checkpoint.putAwaitables(id, handle.toBuilder().setSequence(2 - i).build());
        }
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(forged.build())).kind());
    }

    private static LocalValue packet(Object item) {
        return StateValueCodec.toProto(new ReLangRecord("Packet", Map.of("items", new ReLangList(List.of(item)))));
    }

    @Test
    void checksTheWholeResultTypeOnRestore() throws IOException {
        var source = "type Packet { items: [Int] } ";
        for (var bytes : List.of(StepProgram.compile(source + "Packet([42])"),
                StepProgram.compileModule("shop", source + "fn main(): Packet = Packet([42])", "shop.main"))) {
            var state = StepProgram.load(bytes).step(START).getState();
            assertEquals(packet(42L), state.getResult());
            var program = StepProgram.load(bytes);
            program.validate(state);
            for (var wrong : List.of(number(42), packet(42.0), LocalValue.newBuilder().setUnitValue(true).build())) {
                var forged = state.toBuilder().setResult(wrong).build();
                assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(forged)).kind());
            }
        }
    }

    @Test
    void lowersUnreachableOuterCatchReturn() throws IOException {
        var nested = program("fn only(x: Failure): Failure = (x catch return) catch return; 42");
        assertEquals(number(42), nested.step(START).getState().getResult());
    }

    @Test
    void syntheticScriptSlotDoesNotWidenTheResultToUnitOrFailure() throws IOException {
        var integer = program("42");
        var done = integer.step(START).getState();
        var unit = LocalValue.newBuilder().setUnitValue(true).build();
        var fallible = program("await dispatch(\"read\", 1) catch return; 42");
        var first = fallible.step(START);
        var failure = failure(first, 0);
        for (var value : List.of(unit, failure)) {
            var forged = done.toBuilder().setResult(value).build();
            assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> integer.validate(forged)).kind());
        }

        var id = first.getCommands(0).getOperationId();
        var propagated = fallible.step(reply(first.getState(), id, failure)).getState();
        assertEquals(failure, propagated.getResult());
        fallible.validate(propagated);
        var success = fallible.step(reply(first.getState(), id, number(1))).getState();
        assertEquals(number(42), success.getResult());
        fallible.validate(success);
        assertThrows(StepException.class, () -> fallible.validate(success.toBuilder().setResult(unit).build()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "if n is Int { n } else { 42 }",
            "if n is Int { return n }; 42",
            "if n is Int { return (n) }; 42",
            "if n is Float { return 42 }; n"
    })
    void narrowedScriptResultRejectsInactiveDeclaredAlternative(String body) throws IOException {
        var bytes = StepProgram.compile("let n: Int | Float = 42; " + body);
        var state = StepProgram.load(bytes).step(START).getState();
        assertEquals(number(42), state.getResult());
        var wrong = state.toBuilder().setResult(LocalValue.newBuilder().setDoubleValue(42.0)).build();
        var program = StepProgram.load(bytes);
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(wrong)).kind());
    }

    @Test
    void guardedDynamicReplyKeepsOnlyTheCheckedAlternative() throws IOException {
        var program = program("let n = await dispatch(\"load\", 1); if n is Int { return n }; 42");
        var first = program.step(START);
        var state = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), number(7))).getState();
        assertEquals(number(7), state.getResult());
        var wrong = state.toBuilder().setResult(LocalValue.newBuilder().setDoubleValue(7.0)).build();
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(wrong)).kind());
    }

    @Test
    void checksRecordsInsideDynamicLocalsBeforeDispatchingAfterRestore() throws IOException {
        var bytes = StepProgram.compile("""
                type Packet { items: [Int] }
                let data = await dispatch("read", 1);
                await dispatch("gate", 2);
                dispatch("effect", 3);
                unit
                """);
        var first = StepProgram.load(bytes).step(START);
        var program = StepProgram.load(bytes);
        var good = StateValueCodec.fromProto(packet(42L), null);
        var wrong = StateValueCodec.fromProto(packet(42.0), null);
        var gate = first.getCommands(0).getOperationId();
        for (var wrap : List.<java.util.function.UnaryOperator<Object>>of(
                value -> value,
                value -> new ReLangList(List.of(value)),
                value -> new ReLangMap(ReLangMap.KeyKind.STRING, Map.of("packet", value)),
                value -> new ReLangProduct(new Object[]{1L, new ReLangList(List.of(value))}))) {
            var waiting = program.step(reply(first.getState(), gate, StateValueCodec.toProto(wrap.apply(good))));
            var saved = StepState.parseFrom(waiting.getState().toByteArray());
            var forged = saved.toBuilder();
            forged.getCheckpointBuilder().getFramesBuilder(0).putLocals("data", StateValueCodec.toProto(wrap.apply(wrong)));
            var id = waiting.getCommands(0).getOperationId();
            assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(forged.build())).kind());
            assertRejected(INVALID_REQUEST, program, reply(forged.build(), id, number(2)));
            var resumed = program.step(reply(saved, id, number(2)));
            assertEquals("effect", resumed.getCommands(0).getAction());
        }
    }

    @Test
    void dynamicLocalCanHoldARecordOfOwnedHandleAliases() throws IOException {
        var program = program("""
                type Local { aliases: *Int & *Int }
                var data = await dispatch("input", 1);
                data = dispatch("read", 2);
                let h: *Int = data;
                data = Local((h & h));
                await dispatch("gate", 3);
                let saved: Local = data;
                let (a & b) = saved.aliases;
                ((await a) & (await b))
                """);
        var first = program.step(START);
        var waiting = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), number(1)));
        var state = StepState.parseFrom(waiting.getState().toByteArray());
        program.validate(state);
        var early = program.step(reply(state, waiting.getCommands(0).getOperationId(), number(7)));
        var done = program.step(reply(early.getState(), waiting.getCommands(1).getOperationId(), number(3)));
        assertEquals(List.of(number(7), number(7)), done.getState().getResult().getProductValue().getComponentsList());
    }

    @Test
    void dynamicFailureMetadataRemainsReadableAcrossWaits() throws IOException {
        var program = program("""
                let outcome: Int | Failure = await dispatch("read", 1);
                match outcome {
                    f: Failure -> {
                        let meta = f.meta;
                        let execution = meta.execution;
                        await dispatch("gate", 1);
                        meta.id == f.meta.id and execution.executionId == f.meta.execution.executionId
                    },
                    _ -> false
                }
                """);
        var first = failFirstAction(program);
        var saved = StepState.parseFrom(first.getState().toByteArray());
        var frame = saved.getCheckpoint().getFrames(0);
        var meta = (ReLangRecord) StateValueCodec.fromProto(frame.getLocalsOrThrow("meta"), null);
        for (var bad : List.of(withField(meta, "id", " "), withField(meta, "sourceId", ""),
                new ReLangRecord("CancellationReason", Map.of("code", "unknown")))) {
            var forged = saved.toBuilder();
            forged.getCheckpointBuilder().getFramesBuilder(0).putLocals("meta", StateValueCodec.toProto(bad));
            assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(forged.build())).kind());
        }
        var result = program.step(reply(saved, first.getCommands(0).getOperationId(), number(1)));
        assertTrue(result.getState().getResult().getBoolValue());
    }

    @Test
    void failureMetadataCanCrossADynamicBoundaryWithoutGuestDeclarations() throws IOException {
        var program = program("""
                let outcome: Int | Failure = await dispatch("read", 1);
                match outcome {
                    f: Failure -> { await dispatch("gate", f.meta); true },
                    _ -> false
                }
                """);
        var first = failFirstAction(program);
        var command = first.getCommands(0);
        var meta = assertInstanceOf(ReLangRecord.class, StateValueCodec.fromProto(command.getArgument(), null));
        assertEquals("FailureMeta", meta.getTypeName());
        var saved = StepState.parseFrom(first.getState().toByteArray());
        var done = program.step(reply(saved, command.getOperationId(), command.getArgument()));
        assertTrue(done.getState().getResult().getBoolValue());

        var ref = (ReLangRecord) meta.getField("execution");
        for (var bad : List.of(withField(meta, "id", " "), withField(meta, "sourceId", ""),
                withField(meta, "untrusted", "extra"), withField(meta, "execution", withField(ref, "executionId", "")),
                withField(ref, "parentExecutionId", " "), withField(ref, "functionName", ""),
                new ReLangRecord("CancellationReason", Map.of("code", "unknown")))) {
            var value = StateValueCodec.toProto(bad);
            assertRejected(INVALID_REQUEST, program, reply(saved, command.getOperationId(), value));
            var forged = saved.toBuilder();
            forged.getOperationsBuilder(1).getCommandBuilder().setArgument(value);
            assertThrows(StepException.class, () -> program.validate(forged.build()));
        }
    }

    private static ReLangRecord withField(ReLangRecord record, String field, Object value) {
        var fields = new java.util.LinkedHashMap<>(record.getFields());
        fields.put(field, value);
        return new ReLangRecord(record.getTypeName(), fields);
    }

    @Test
    void rejectsGuestDeclarationsShadowingRuntimeMetadata() {
        for (var type : List.of("FailureMeta", "ExecutionRef", "ActionFailed")) {
            assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile("type " + type + " { value: Int } unit"));
        }
    }

    @Test
    void checksDeclaredRecordsInsideAnUntypedReplyBeforeForwarding() throws IOException {
        var bytes = StepProgram.compile("""
                type Packet { items: [Int] }
                let input = await dispatch("input", 1);
                dispatch("send", [input]); unit
                """);
        var first = StepProgram.load(bytes).step(START);
        var id = first.getCommands(0).getOperationId();
        var program = StepProgram.load(bytes);
        var wrong = reply(first.getState(), id, packet(42.0));
        assertRejected(INVALID_REQUEST, program, wrong);
        var probe = wrong.toBuilder().setValidateOnly(true).build();
        assertEquals("INVALID_VALUE", StepWire.response(program.step(StepWire.request(probe))).getInvalidReply());
        var accepted = program.step(reply(first.getState(), id, packet(42L)));
        assertEquals(1, accepted.getCommandsCount());
        assertEquals(packet(42L), accepted.getCommands(0).getArgument().getListValue().getElements(0));
    }

    @Test
    void rejectsForgedPendingRecordPayloadBeforeResuming() throws IOException {
        var program = program("""
                type Packet { items: [Int] }
                await dispatch("input", Packet([42]));
                dispatch("send", 1); unit
                """);
        var original = program.step(START);
        var state = original.getState().toBuilder();
        state.getOperationsBuilder(0).getCommandBuilder().setArgument(packet(42.0));
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(state.build())).kind());
        program.validate(original.getState());
    }

    @Test
    void rejectsUnknownRecordsAndInactiveHandleFieldsEvenOnEarlyAndLateReplies() throws IOException {
        var bytes = StepProgram.compile("""
                type Packet { items: [*Int] }
                let gate = dispatch("gate", 1);
                dispatch("read", 2);
                await gate; unit
                """);
        var program = StepProgram.load(bytes);
        var first = program.step(START);
        var id = first.getCommands(1).getOperationId();
        var closed = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), number(1)));
        for (var value : List.of(new ReLangRecord("UnknownRecord", Map.of()),
                new ReLangRecord("Packet", Map.of("items", new ReLangList(List.of()))))) {
            var nested = StateValueCodec.toProto(new ReLangList(List.of(value)));
            var receipt = reply(closed.getState(), id, nested).getCompletion();
            var archive = StepResponse.newBuilder().setState(closed.getState()).addSettledActions(receipt).build();
            assertEquals(INVALID_REQUEST, assertThrows(StepException.class,
                    () -> program.settleClosed(closed.getState(), archive)).kind());
            for (var state : List.of(first.getState(), closed.getState())) {
                assertRejected(INVALID_REQUEST, program, reply(state, id, nested));
                program.validate(state);
            }
        }
    }

    @Test
    void checksEarlyRepliesAgainstDeclaredFieldsEvenWhenTheDigestMatches() throws IOException {
        var program = program("""
                type Packet { items: [Int] }
                let gate = dispatch("gate", 1);
                let read = dispatch("read", 2);
                await gate; await read
                """);
        var first = program.step(START);
        var id = first.getCommands(1).getOperationId();
        var state = program.step(reply(first.getState(), id, packet(42L))).getState();
        program.validate(state);
        var bad = state.toBuilder();
        var handle = state.getCheckpoint().getAwaitablesOrThrow(id).toBuilder().setResult(packet(42.0));
        bad.getCheckpointBuilder().putAwaitables(id, handle.build());
        bad.getOperationsBuilder(1).setReplyDigest(StepProgram.replyDigest(packet(42.0)));
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(bad.build())).kind());
    }

    @Test
    void localProductKeepsTwoAliasesOfOneOperationAcrossRestart() throws IOException {
        var bytes = StepProgram.compile("""
                let h = dispatch("load", 42);
                let aliases = (h & h);
                await dispatch("gate", 1);
                let (left & right) = aliases;
                ((await left) & (await right))
                """);
        var program = StepProgram.load(bytes);
        var first = program.step(START);
        var id = first.getCommands(0).getOperationId();
        var state = StepState.parseFrom(first.getState().toByteArray());
        var frame = state.getCheckpoint().getFrames(0);
        var pair = frame.getLocalsOrThrow("aliases").getProductValue();
        assertEquals(id, pair.getComponents(0).getAwaitableRef());
        assertEquals(id, pair.getComponents(1).getAwaitableRef());
        var foreign = state.toBuilder();
        var wrong = pair.toBuilder().setComponents(1, LocalValue.newBuilder().setAwaitableRef("foreign"));
        foreign.getCheckpointBuilder().getFramesBuilder(0).putLocals("aliases",
                LocalValue.newBuilder().setProductValue(wrong).build());
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(foreign.build())).kind());
        var early = program.step(reply(state, id, number(42)));
        var done = StepProgram.load(bytes).step(reply(early.getState(), first.getCommands(1).getOperationId(), number(1)));
        assertEquals(0, done.getCommandsCount());
        assertEquals(List.of(number(42), number(42)), done.getState().getResult().getProductValue().getComponentsList());
    }

    @Test
    void framedAdmissionChecksEvenSkippedLiteralsAndRejectsLegacyFields() throws IOException {
        var profile = com.relang.nodes.IntegerLimits.defaults().toBuilder().setMagnitudeBits(64);
        var start = START.toBuilder().setIntegerProfile(profile).setValidateOnly(true).build();
        var program = program("if false { let n = 18446744073709551616; }; 0;");
        var frame = StepWire.request(start);
        var refused = StepWire.response(StepWire.step(program, frame));
        assertEquals("reject", refused.getResourceLimit().getDisposition());
        assertEquals("bits", refused.getResourceLimit().getKind());
        var valid = program("18446744073709551615;");
        assertTrue(StepWire.response(StepWire.step(valid, frame)).getValidated());
        var limited = start.toBuilder().setIntegerProfile(profile.setNumericInputBytes(3)).build();
        assertEquals("input", program("0_01;").step(limited).getResourceLimit().getKind());
        assertThrows(StepException.class, () -> StepWire.step(valid, start.toByteArray()));
        assertThrows(StepException.class, () -> StepWire.step(valid, StepWire.frame(start)));
        assertThrows(StepException.class, () -> StepWire.step(valid, StepWire.request(
                start.toBuilder().addBlockers("ResourceLimit").build())));
        frame[7]++;
        assertThrows(StepException.class, () -> StepWire.step(valid, frame));
    }

    @Test
    void panicDiscardsSpeculativeWorkAndClosesEvenWhenTheSnapshotCannotFit() throws IOException {
        var program = program("let work = dispatch(\"echo\", 7); 1 / 0;");
        var full = program.step(START);
        assertTrue(full.getState().hasPanic());
        assertEquals(0, full.getCommandsCount());
        assertEquals(0, full.getState().getOperationsCount());
        var profile = com.relang.nodes.IntegerLimits.defaults().toBuilder().setSnapshotBytes(1);
        var small = program.step(START.toBuilder().setIntegerProfile(profile).build());
        assertFalse(small.hasState());
        assertEquals(full.getState().getPanic(), small.getTerminalPanic());
        assertEquals(0, small.getCommandsCount());
    }

    @Test
    void integerBudgetAppliesToEveryReachedIntermediate() throws IOException {
        var profile = com.relang.nodes.IntegerLimits.defaults().toBuilder().setMagnitudeBits(64);
        var start = START.toBuilder().setIntegerProfile(profile).build();
        var result = program("18446744073709551615 + 1 - 1;").step(start);
        assertTrue(result.hasResourceLimit());
        assertEquals("bits", result.getResourceLimit().getKind());
        assertEquals(64, result.getResourceLimit().getBound());
        assertFalse(result.hasState());
        assertEquals(0, result.getCommandsCount());
        assertEquals(number(7), program("if false { let n = 18446744073709551615 + 1; }; 7;")
                .step(start).getState().getResult());
    }

    @Test
    void checksCompilerIdentityBeforeLoadingInstructions() throws IOException {
        var bytes = StepProgram.compile("42");
        try (var header = new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes))) {
            assertEquals("ReLang-step/20/truffle-25.6.5.1", header.readUTF());
            for (var tag : List.of("ReLang-step/19", "ReLang-step/21")) {
                var altered = bytes.clone();
                var version = tag.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                System.arraycopy(version, 0, altered, Short.BYTES, version.length);
                assertEquals("Incompatible module format",
                        assertThrows(IOException.class, () -> StepProgram.load(altered)).getMessage());
            }
            var offset = bytes.length - header.available() + Short.BYTES;
            assertEquals(com.relang.RuntimeIdentity.VERSION, header.readUTF());
            assertEquals(42, StepProgram.load(bytes).step(START).getState().getResult().getLongValue());
            bytes[offset] = (byte) (bytes[offset] == '0' ? '1' : '0');
            var mismatch = assertThrows(IOException.class, () -> StepProgram.load(bytes));
            assertEquals("IncompatibleCode: compiled build changed", mismatch.getMessage());
        }
    }

    @Test
    void rejectsReservedManualSuspensionConstant() {
        var input = new java.io.DataInputStream(new java.io.ByteArrayInputStream(new byte[]{2}));
        var error = assertThrows(IOException.class, () -> ModuleFile.readConstant(input, java.util.Map.of()));
        assertEquals("Manual suspension constant is reserved", error.getMessage());
    }

    @Test
    void rejectsForgedManualResumePointsBeforeDispatch() throws IOException {
        var bytes = StepProgram.compile("await dispatch(\"load\", 1); dispatch(\"save\", 2); 3");
        try (var in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes))) {
            in.readUTF(); // Format
            in.readUTF(); // Build
            assertFalse(in.readBoolean()); // No named entry
            for (int section = 0; section < 2; section++) { // Sources, then roots
                for (int n = in.readInt(); n > 0; n--) {
                    in.readUTF();
                    in.skipNBytes(in.readInt());
                }
            }
            assertEquals(1, in.readInt());
            in.readInt(); // Site ID
            in.readUTF(); // Function
            assertEquals("", in.readUTF()); // Await, no callee
            int flag = bytes.length - in.available();
            assertFalse(in.readBoolean());
            bytes[flag] = 1;
            var error = assertThrows(IOException.class, () -> StepProgram.load(bytes));
            assertEquals("Manual resume point is reserved", error.getMessage());
        }

        var program = program("await dispatch(\"load\", 1); dispatch(\"save\", 2); 3");
        var saved = program.step(START).getState().toBuilder();
        saved.getCheckpointBuilder().clearAwaitedHandleId();
        assertRejected(INVALID_REQUEST, program, resume(saved.build()));
    }

    private static StepRequest reply(StepState state, String id, LocalValue value) {
        return StepRequest.newBuilder().setState(state).setNowMillis(456)
                .setCompletion(Completion.newBuilder().setOperationId(id).setValue(value)).build();
    }

    private static LocalValue number(long n) {
        return LocalValue.newBuilder().setLongValue(n).build();
    }

    private static StepException assertRejected(StepException.Kind kind, StepProgram program, StepRequest request) {
        var error = assertThrows(StepException.class, () -> program.step(request));
        assertEquals(kind, error.kind());
        return error;
    }

    private static LocalValue bytes(int size) {
        return LocalValue.newBuilder().setBytesValue(ByteString.copyFrom(new byte[size])).build();
    }

    @Test
    void refusesInvalidPersistedStateBeforeReturningTerminalOrProcessingAReply() throws IOException {
        var program = program("await dispatch(\"load\", 1)");
        var waiting = program.step(START).getState();
        var id = waiting.getCheckpoint().getAwaitedHandleId();
        var done = program.step(reply(waiting, id, number(42))).getState();
        var unknown = com.google.protobuf.UnknownFieldSet.newBuilder().mergeVarintField(50, 1).build();
        var missing = waiting.toBuilder();
        missing.getCheckpointBuilder().clearAwaitables();
        var foreign = waiting.toBuilder();
        foreign.getCheckpointBuilder().setAwaitedHandleId("foreign");
        for (var invalid : List.of(
                done.toBuilder().setResult(LocalValue.getDefaultInstance()).build(),
                done.toBuilder().setResult(number(1).toBuilder().setUnknownFields(unknown)).build(),
                waiting.toBuilder().setUnknownFields(unknown).build(),
                waiting.toBuilder().setNextOperation(0).build(),
                missing.build(), foreign.build())) {
            assertRejected(INVALID_REQUEST, program, reply(invalid, id, number(42)));
            assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(invalid)).kind());
            assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(invalid.toByteArray())).kind());
        }
        assertRejected(REJECTED_COMPLETION, program, reply(done, id, number(0)));
        assertRejected(REJECTED_COMPLETION, program, reply(done, "foreign", number(42)));
        assertEquals(done, program.step(reply(done, id, number(42))).getState());
    }

    private static StepRequest resume(StepState state) {
        return StepRequest.newBuilder().setState(state).setResume(Continue.getDefaultInstance()).setNowMillis(789).build();
    }

    private static StepRequest cancel(StepState state) {
        return StepRequest.newBuilder().setState(state).setCancel(Continue.getDefaultInstance()).build();
    }

    private static StepRequest blockers(StepState state, String... reasons) {
        return StepRequest.newBuilder().setState(state)
                .setSetBlockers(SetBlockers.newBuilder().addAllBlockers(List.of(reasons))).build();
    }

    @Test
    void blockedStartPreservesCheckedArgumentsAndRootCreationTimeBeforeAnyDispatch() throws IOException {
        var bytes = StepProgram.compileModule("shop", """
                fn load(x: Int): Int {
                    let h = dispatch("echo", x);
                    await h;
                    x
                }
                """, "shop.load");
        var program = StepProgram.load(bytes);
        var start = START.toBuilder().addArguments(number(42)).addBlockers("InvalidPolicy").build();
        var blocked = program.step(start);
        assertEquals(0, blocked.getCommandsCount());
        var state = blocked.getState();
        assertTrue(state.hasStart());
        assertEquals(List.of(number(42)), state.getStart().getArgumentsList());
        assertEquals(List.of("InvalidPolicy"), state.getBlockersList());
        assertEquals(123, state.getCreatedAt());
        assertEquals(blocked, StepProgram.load(bytes).step(resume(state)));
        assertTrue(program.step(cancel(state)).getState().hasCanceled());

        var running = StepProgram.load(bytes).step(blockers(state));
        assertEquals(program.step(start.toBuilder().clearBlockers().setDeferStart(true).build()), running);
        var waiting = StepProgram.load(bytes).step(resume(running.getState()));
        assertFalse(waiting.getState().hasStart());
        assertEquals(123, waiting.getState().getCreatedAt());
        assertEquals(789, waiting.getState().getOperations(0).getCreatedAt());
        assertEquals(number(42), waiting.getCommands(0).getArgument());
        var done = program.step(reply(waiting.getState(), waiting.getCommands(0).getOperationId(), number(1)));
        assertEquals(number(42), done.getState().getResult());
        assertEquals(123, done.getState().getCreatedAt());
    }

    @Test
    void rejectsMalformedOrHiddenEntryValuesBeforeAdmissionAndAgainOnRestore() throws IOException {
        assertThrows(IllegalArgumentException.class, () -> StepProgram.compileModule(
                "shop", "fn f(x: Int | *Int): Int = 1", "shop.f"));
        var program = StepProgram.load(StepProgram.compileModule("shop", "fn f(x: [Int]): Int = 1", "shop.f"));
        var start = START.toBuilder().addBlockers("InvalidPolicy");
        assertRejected(INVALID_REQUEST, program, start.build());
        var valid = LocalValue.newBuilder().setListValue(ListValue.newBuilder().addElements(number(7))).build();
        var state = program.step(start.addArguments(valid).build()).getState();
        var unknown = com.google.protobuf.UnknownFieldSet.newBuilder().mergeVarintField(50, 1).build();
        for (var bad : List.of(LocalValue.newBuilder().setAwaitableRef("hidden").build(),
                number(7).toBuilder().setUnknownFields(unknown).build(), LocalValue.getDefaultInstance(),
                LocalValue.newBuilder().setStringValue("wrong").build())) {
            var invalid = LocalValue.newBuilder().setListValue(ListValue.newBuilder().addElements(bad)).build();
            assertRejected(INVALID_REQUEST, program, start.setArguments(0, invalid).build());
            var corrupt = state.toBuilder();
            corrupt.getStartBuilder().setArguments(0, invalid);
            assertRejected(INVALID_REQUEST, program, resume(corrupt.build()));
        }
        assertRejected(INVALID_REQUEST, program, resume(state.toBuilder().clearCreatedAt().build()));
        assertRejected(INVALID_REQUEST, program, resume(state.toBuilder().setNextOperation(1).build()));
        assertRejected(INVALID_REQUEST, program, resume(state).toBuilder().setDeferStart(true).build());
    }

    @Test
    void hostBlockersSupplementTheWaitAndCannotBeBypassedByResume() throws IOException {
        var program = program("await dispatch(\"load\", 1);");
        var waiting = program.step(START);
        var state = waiting.getState();
        var id = state.getCheckpoint().getAwaitedHandleId();
        var blocked = program.step(blockers(state, "InvalidPolicy", "ResourceLimit"));
        assertEquals(List.of("InvalidPolicy", "ResourceLimit"), blocked.getState().getBlockersList());
        assertEquals(state.getCheckpoint(), blocked.getState().getCheckpoint());
        assertEquals(blocked, program.step(resume(blocked.getState())));
        assertRejected(INVALID_REQUEST, program, reply(blocked.getState(), id, number(42)));
        assertRejected(INVALID_REQUEST, program, blockers(blocked.getState(), "InvalidPolicy"));
        var limited = program.step(blockers(blocked.getState(), "ResourceLimit"));
        assertEquals(limited, program.step(resume(limited.getState())));
        assertTrue(program.step(cancel(limited.getState())).getState().hasCanceled());
        assertRejected(INVALID_REQUEST, program, blockers(state, "Wait"));
        assertRejected(INVALID_REQUEST, program, blockers(state, "InvalidPolicy", "InvalidPolicy"));
        var repaired = program.step(blockers(program.step(blockers(state, "InvalidPolicy")).getState()));
        assertEquals(state, repaired.getState());
        assertEquals(repaired, program.step(resume(repaired.getState())));
        assertEquals(number(42), program.step(reply(repaired.getState(), id, number(42))).getState().getResult());
    }

    @Test
    void withdrawsNewDispatchesInCancellationOrderBeforeAnyCommandEscapes() throws IOException {
        var program = program("""
                let a = dispatch("first", 1)
                let b = dispatch("second", 2)
                let targets = [b, a, b]
                targets.cancel()
                a.cancel()
                await a
                """);
        var done = program.step(START);
        assertEquals(0, done.getCommandsCount());
        var state = done.getState();
        assertEquals(2, state.getResolutionCount());
        assertEquals(2, state.getOperations(0).getResolutionOrder());
        assertEquals(1, state.getOperations(1).getResolutionOrder());
        for (var op : state.getOperationsList()) {
            assertTrue(op.getFailed() && op.getCancellationRequested());
            assertEquals("requested", op.getCancellationReason());
            assertFalse(op.getCommand().hasArgument());
        }
        var failure = (ReLangFailure) StateValueCodec.fromProto(state.getResult(), null);
        assertEquals("ActionCanceled", failure.getMessage());
        assertEquals(state.getOperations(0).getCommand().getOperationId(), failure.sourceId());
        assertEquals("requested", ((ReLangRecord) failure.member("reason")).getField("code"));
        program.validate(state.toByteArray());
    }

    @Test
    void withdrawsOnlyProvenUnsentWorkAndKeepsDispatchedIdentityAcrossRestart() throws IOException {
        var bytes = StepProgram.compile("""
                let a = dispatch("gate", 1)
                let b = dispatch("work", 2)
                await a
                b.cancel()
                b.cancel()
                await b
                """);
        var program = StepProgram.load(bytes);
        var started = program.step(START);
        var a = started.getCommands(0).getOperationId();
        var b = started.getCommands(1).getOperationId();
        var release = reply(started.getState(), a, number(1));
        var control = Control.newBuilder().setGeneration(1).setRevision(2).setLifecycle("Running");
        for (var ids : List.of(List.of(a), List.of("unknown"), List.of(b, b))) {
            var bad = release.toBuilder().setControl(control.clone().addAllWithdrawableOperationIds(ids)).build();
            assertThrows(StepException.class, () -> program.step(StepWire.request(bad)));
        }
        var unsent = release.toBuilder().setControl(control.addWithdrawableOperationIds(b)).build();
        var withdrawn = StepWire.response(program.step(StepWire.request(unsent)));
        assertEquals(0, withdrawn.getCommandsCount());
        assertEquals("ActionCanceled", withdrawn.getState().getResult().getFailure().getTypeName());
        assertEquals(2, withdrawn.getState().getOperations(1).getResolutionOrder());
        StepProgram.load(bytes).validate(withdrawn.getState());
        assertRejected(REJECTED_COMPLETION, program, reply(withdrawn.getState(), b, number(2)));

        var waiting = StepWire.response(program.step(StepWire.request(release))).getState();
        assertEquals(b, waiting.getCheckpoint().getAwaitedHandleId());
        assertEquals(started.getCommands(1), waiting.getOperations(1).getCommand());
        assertEquals("requested", waiting.getOperations(1).getCancellationReason());
        assertEquals("requested", waiting.getCheckpoint().getAwaitablesOrThrow(b).getCancellationReason());
        for (var reason : List.of("", "owner", "sibling", "other")) {
            var corrupt = waiting.toBuilder();
            corrupt.getOperationsBuilder(1).setCancellationReason(reason);
            assertRejected(INVALID_REQUEST, program, resume(corrupt.build()));
        }
        var inconsistent = waiting.toBuilder();
        inconsistent.getOperationsBuilder(1).clearCancellationRequested().clearCancellationReason();
        assertRejected(INVALID_REQUEST, program, resume(inconsistent.build()));
        var restarted = StepProgram.load(bytes);
        var saved = StepState.parseFrom(waiting.toByteArray());
        var done = restarted.step(reply(saved, b, number(2))).getState();
        assertEquals(number(2), done.getResult());
        assertEquals("requested", done.getOperations(1).getCancellationReason());
        assertEquals(done, restarted.step(reply(done, b, number(2))).getState());
        var closed = restarted.step(cancel(saved)).getState();
        var late = restarted.step(reply(closed, b, number(2))).getState();
        assertTrue(late.hasCanceled());
        assertEquals("requested", late.getOperations(1).getCancellationReason());
        assertEquals(2, late.getOperations(1).getResolutionOrder());
    }

    @Test
    void rootFailureCancelsOnlyPendingWorkAndKeepsEvidenceOfLateSuccess() throws IOException {
        var program = program("let a = dispatch(\"load\", 1); dispatch(\"notify\", 1); await a;");
        var waiting = program.step(START);
        var failure = failure(waiting, 0);
        var failed = program.step(reply(waiting.getState(), waiting.getCommands(0).getOperationId(), failure));
        var state = failed.getState();
        assertEquals(failure, state.getResult());
        assertFalse(state.getOperations(0).getCancellationRequested());
        assertTrue(state.getOperations(1).getCancellationRequested());
        assertEquals("owner", state.getOperations(1).getCancellationReason());
        var substituted = state.toBuilder().setResult(failure(waiting, 1)).build();
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(substituted)).kind());
        assertEquals(failed.toBuilder().clearSettledActions().build(), program.step(cancel(state)));
        var corrupt = state.toBuilder();
        corrupt.getOperationsBuilder(1).clearCancellationRequested();
        assertRejected(INVALID_REQUEST, program, resume(corrupt.build()));
        var late = program.step(reply(state, waiting.getCommands(1).getOperationId(), number(1)));
        assertEquals(failure, late.getState().getResult());
        assertTrue(late.getState().getOperations(1).getCancellationRequested());
        assertEquals(2, late.getState().getResolutionCount());
        assertEquals(late.toBuilder().clearSettledActions().build(), program.step(resume(late.getState())));
    }

    @Test
    void cancelAndReplyKeepTheFirstTerminalDecisionAcrossRestarts() throws IOException {
        var bytes = StepProgram.compile("await dispatch(\"load\", 1); dispatch(\"more\", 1); 7");
        var program = StepProgram.load(bytes);
        var waiting = program.step(START).getState();
        var id = waiting.getCheckpoint().getAwaitedHandleId();
        var canceled = program.step(cancel(waiting));
        assertTrue(canceled.getState().hasCanceled());
        assertFalse(canceled.getState().hasCheckpoint());
        assertTrue(canceled.getState().getOperations(0).getCancellationRequested());
        assertEquals(canceled, StepProgram.load(bytes).step(cancel(canceled.getState())));
        assertEquals(canceled, program.step(resume(canceled.getState())));
        var late = StepProgram.load(bytes).step(reply(canceled.getState(), id, number(1)));
        assertTrue(late.getState().hasCanceled());
        assertTrue(late.getState().getOperations(0).getCancellationRequested());
        assertEquals(0, late.getCommandsCount());
        assertEquals(1, late.getState().getResolutionCount());
        assertEquals(late.toBuilder().clearSettledActions().build(), program.step(reply(late.getState(), id, number(1))));
        assertRejected(REJECTED_COMPLETION, program, reply(late.getState(), id, number(2)));

        var done = program.step(reply(waiting, id, number(1)));
        assertEquals(number(7), done.getState().getResult());
        assertEquals(1, done.getCommandsCount());
        assertFalse(done.getState().getOperations(1).getCancellationRequested());
        assertEquals(done.getState(), StepProgram.load(bytes).step(cancel(done.getState())).getState());
        assertEquals(0, program.step(resume(done.getState())).getCommandsCount());
        var both = cancel(waiting).toByteString().concat(resume(waiting).toByteString());
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.step(both.toByteArray())).kind());
    }

    @Test
    void preflightDoesNotExecuteTheContinuationOrModifyTheState() throws IOException {
        var bytes = StepProgram.compile("await dispatch(\"gate\", 1); dispatch(\"echo\", 42); 7");
        var program = StepProgram.load(bytes);
        var first = program.step(START);
        assertEquals(1, first.getCommandsCount());
        assertEquals("gate", first.getCommands(0).getAction());
        var saved = first.getState();
        var original = saved.toByteArray();
        var reloaded = StepProgram.load(bytes);
        reloaded.validate(saved);
        reloaded.validate(original);
        assertArrayEquals(original, saved.toByteArray());
        var other = program("await dispatch(\"gate\", 1); 1");
        assertEquals(WRONG_MODULE, assertThrows(StepException.class, () -> other.validate(original)).kind());
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(new byte[]{1})).kind());
        assertEquals(TOO_LARGE, assertThrows(StepException.class,
                () -> program.validate(new byte[StepProgram.MAX_STATE_BYTES + 1])).kind());
        var next = reloaded.step(reply(saved, first.getCommands(0).getOperationId(), number(1)));
        assertEquals(1, next.getCommandsCount());
        assertEquals(number(7), next.getState().getResult());
        reloaded.validate(next.getState().toByteArray());
        assertArrayEquals(original, saved.toByteArray());
    }

    @Test
    void preflightRefusesAlteredHandlesAndWorkerHeaders() throws IOException {
        var program = program("await dispatch(\"load\", 1)");
        var saved = program.step(START).getState();
        var checkpoint = saved.getCheckpoint();
        var id = checkpoint.getAwaitedHandleId();
        var handle = checkpoint.getAwaitablesOrThrow(id);
        var unknown = com.google.protobuf.UnknownFieldSet.newBuilder().mergeVarintField(50, 1).build();
        for (var bad : List.of(handle.toBuilder().setId("foreign"), handle.toBuilder().setSequence(0),
                handle.toBuilder().setObservations(1), handle.toBuilder().setResult(number(1)),
                handle.toBuilder().setStatus("RESOLVED"), handle.toBuilder().setCancellationRequested(true),
                handle.toBuilder().clearOperation(), handle.toBuilder().setUnknownFields(unknown))) {
            var state = saved.toBuilder().setCheckpoint(checkpoint.toBuilder().putAwaitables(id, bad.build())).build();
            assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(state)).kind());
        }
        var invalid = saved.toBuilder();
        invalid.getCheckpointBuilder().getHeaderBuilder().setSnapshotVersion(99);
        assertThrows(StepException.class, () -> program.validate(invalid.build()));
        program.validate(saved);
    }

    @Test
    void preflightRejectsImpossibleResolutionOrders() throws IOException {
        var program = program("""
                let a = dispatch("a", 1)
                let b = dispatch("b", 2)
                let c = await dispatch("load", 3)
                (await a) + (await b)
                """);
        var started = program.step(START);
        var early = program.step(reply(started.getState(), started.getCommands(0).getOperationId(), number(1)));
        var saved = program.step(reply(early.getState(), started.getCommands(1).getOperationId(), number(2))).getState();
        var checkpoint = saved.getCheckpoint();
        var resolved = checkpoint.getAwaitablesMap().values().stream()
                .filter(handle -> handle.getResolutionOrder() > 0).toList();
        assertEquals(2, resolved.size());
        var first = resolved.getFirst();
        for (long order : new long[]{Long.MAX_VALUE, saved.getNextOperation(), resolved.getLast().getResolutionOrder()}) {
            var bad = first.toBuilder().setResolutionOrder(order).build();
            var state = saved.toBuilder()
                    .setNextOperation(order == Long.MAX_VALUE ? Long.MAX_VALUE : saved.getNextOperation())
                    .setCheckpoint(checkpoint.toBuilder().putAwaitables(first.getId(), bad)).build();
            assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(state)).kind());
            assertRejected(INVALID_REQUEST, program, reply(state, checkpoint.getAwaitedHandleId(), number(3)));
        }
        program.validate(saved);
    }

    @Test
    void preflightRequiresTheExactSlotNames() throws IOException {
        var program = program("let x = 42; await dispatch(\"gate\", 1); x");
        var saved = program.step(START).getState();
        var invalid = saved.toBuilder();
        var frame = invalid.getCheckpointBuilder().getFramesBuilder(0);
        var key = frame.getLocalsMap().keySet().iterator().next();
        var value = frame.getLocalsOrThrow(key);
        frame.removeLocals(key).putLocals("foreign", value);
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(invalid.build())).kind());
        program.validate(saved);
    }

    @Test
    void reportsGuestErrorsSeparatelyFromHostMistakes() throws IOException {
        var program = program("let n = await dispatch(\"load\", 1); 10 / n;");
        var start = program.step(START);
        var id = start.getCommands(0).getOperationId();
        var closed = program.step(reply(start.getState(), id, number(0))).getState();
        assertTrue(closed.hasPanic());
        assertEquals("INTEGER_ZERO_DIVISOR", closed.getPanic().getCode());
        assertEquals(38, closed.getPanic().getStartUtf16());
        assertEquals(39, closed.getPanic().getEndUtf16());
        assertEquals(1, closed.getResolutionCount());
        assertEquals(closed, program.step(reply(closed, id, number(0))).getState());
        assertRejected(REJECTED_COMPLETION, program, reply(closed, id, number(2)));
        program.validate(closed);
        var wrong = closed.toBuilder().setPanic(closed.getPanic().toBuilder().setPanicId("other")).build();
        assertThrows(StepException.class, () -> program.validate(wrong));
        var forged = closed.toBuilder().setPanic(closed.getPanic().toBuilder().setStartUtf16(0)).build();
        assertThrows(StepException.class, () -> program.validate(forged));
        assertRejected(PROGRAM_FAILED, program("dispatch(\"\", 1); 2;"), START);
    }

    @Test
    void liveStateReservesSpaceForEveryHostBlockerAndCancellation() throws IOException {
        var program = program("""
                let page = await dispatch("page", 1);
                let a = dispatch("a", 2);
                let b = dispatch("b", 3);
                await a;
                await b;
                bodySize(page);
                """);
        var first = program.step(START);
        var id = first.getCommands(0).getOperationId();
        // Measure with the same protobuf length-prefix widths as the near-limit page.
        int sample = 3 * 1024 * 1024;
        var probe = program.step(reply(first.getState(), id, bytes(sample)));
        // Field 7 belongs to the external ledger and is excluded from S.
        int limit = sample + StepProgram.MAX_STATE_BYTES - probe.toBuilder().clearSettledActions().build().getSerializedSize() - 8;
        var refusal = program.step(reply(first.getState(), id, bytes(limit + 1)));
        assertEquals("snapshot", refusal.getResourceLimit().getKind());
        assertFalse(refusal.hasState());
        assertEquals(0, refusal.getCommandsCount());
        var full = program.step(reply(first.getState(), id, bytes(limit)));
        assertEquals(StepProgram.MAX_STATE_BYTES, StepWire.frame(full.toBuilder().clearSettledActions().build()).length);
        assertEquals(id, full.getSettledActions(0).getOperationId());
        assertTrue(full.getSerializedSize() > StepProgram.MAX_STATE_BYTES);
        var suspended = program.step(blockers(full.getState(), "InvalidPolicy", "ResourceLimit")).getState();
        assertEquals(2, suspended.getBlockersCount());
        var canceled = program.step(cancel(suspended)).getState();
        assertTrue(canceled.hasCanceled());
        assertTrue(canceled.getOperations(1).getCancellationRequested());
        assertTrue(canceled.getOperations(2).getCancellationRequested());
    }

    @Test
    void acceptedStatesAlwaysHaveRoomForAnotherReply() throws IOException {
        var program = program("""
                let a = await dispatch("load", 1);
                let b = await dispatch("load", 2);
                bodySize(a) + bodySize(b);
                """);
        int size = 9 * 1024 * 1024;
        var start = program.step(START);
        var first = program.step(reply(start.getState(), start.getCommands(0).getOperationId(), bytes(size)));
        var second = reply(first.getState(), first.getCommands(0).getOperationId(), bytes(size));
        assertTrue(second.getSerializedSize() > StepProgram.MAX_STATE_BYTES);
        assertEquals(number(2L * size), program.step(second).getState().getResult());

        var retaining = program("""
                let a = await dispatch("load", 1);
                let b = await dispatch("load", 2);
                await dispatch("wait", 3);
                bodySize(a) + bodySize(b);
                """);
        start = retaining.step(START);
        first = retaining.step(reply(start.getState(), start.getCommands(0).getOperationId(), bytes(size)));
        var id = first.getCommands(0).getOperationId();
        var exhausted = retaining.step(reply(first.getState(), id, bytes(size)));
        assertEquals("snapshot", exhausted.getResourceLimit().getKind());
        assertFalse(exhausted.hasState());
        assertEquals(0, exhausted.getCommandsCount());
        // A smaller reply still advances the last accepted state.
        assertTrue(retaining.step(reply(first.getState(), id, bytes(1))).getState().hasCheckpoint());
        assertRejected(TOO_LARGE, program, reply(first.getState(), id, bytes(StepProgram.MAX_REQUEST_BYTES)));
    }

    @Test
    void rejectsAwaitablesInResultsAndActionArguments() {
        for (var source : List.of(
                "dispatch(\"log\", 1);",
                "let h = dispatch(\"log\", 1); h;",
                "(1 & dispatch(\"log\", 1));",
                "[dispatch(\"log\", 1)];",
                "if (true) { dispatch(\"log\", 1); } else { 2; }",
                "while (true) { return dispatch(\"log\", 1); }; 3;",
                "fn send() { return dispatch(\"log\", 1); } send();",
                "type Job { reply: *Int } Job(reply: await dispatch(\"log\", 1));",
                "let a = dispatch(\"a\", 1); dispatch(\"b\", a); 2;",
                "let a = dispatch(\"a\", 1); for i in 0..2 { dispatch(\"b\", (1 & a)); }; 2;")) {
            var error = assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(source), source);
            assertTrue(error.getMessage().contains(source.contains("dispatch(\"b\"") ? "RL2030"
                    : "cannot contain an awaitable"), error::getMessage);
        }
        var error = assertThrows(ReLangTypeCheckException.class,
                () -> StepProgram.compile("let a = 1;\n  dispatch(\"log\", a);")).getErrors().getFirst();
        assertEquals(2, error.line());
        assertEquals(2, error.column());
    }

    @Test
    void finalBindingKeepsItsCommandAndReturnsUnit() throws IOException {
        var done = program("let h = dispatch(\"log\", 1);").step(START);
        assertTrue(done.getState().getResult().getUnitValue());
        assertEquals(1, done.getCommandsCount());
        assertEquals(number(1), done.getCommands(0).getArgument());
    }

    @Test
    void acceptsUnawaitedHandlesOutsideTheResult() throws IOException {
        for (var source : List.of(
                "dispatch(\"log\", 1); unit;",
                "if (true) { dispatch(\"log\", 1); }; unit;",
                "for i in 0..1 { dispatch(\"log\", 1); }",
                "fn send() { return dispatch(\"log\", 1); } send(); 2;")) {
            var done = program(source).step(START);
            assertTrue(done.getState().hasResult(), source);
            assertEquals(1, done.getCommandsCount(), source);
        }
    }

    @Test
    void racesHandlesHiddenBehindUnknownTypes() throws IOException {
        var program = program("""
                var a = await dispatch("input", 1)
                var b = a
                a = dispatch("a", 1)
                b = dispatch("b", 2)
                await (a or b or a)
                """);
        var first = program.step(START);
        var waiting = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), number(1)));
        var a = waiting.getCommands(0).getOperationId();
        var b = waiting.getCommands(1).getOperationId();
        assertEquals(1, waiting.getState().getJoinsCount());
        assertEquals(List.of(a, b, a), waiting.getState().getJoins(0).getChildrenList());
        var done = program.step(reply(waiting.getState(), b, number(2)));
        assertEquals(number(2), done.getState().getResult());
        assertEquals(b, done.getState().getJoins(0).getWinner());
        assertFalse(done.getState().getOperations(0).getCancellationRequested());
    }

    @Test
    void acceptsBooleanFieldsFromAnOpaqueReply() throws IOException {
        var program = program("""
                type Decision { approved: Bool, waived: Bool }
                let a = await dispatch("a", 1)
                if a.approved or a.waived { 1 } else { 0 }
                """);
        var first = program.step(START);
        var decision = new ReLangRecord("Decision", Map.of("approved", false, "waived", true));
        var done = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), StateValueCodec.toProto(decision)));
        assertEquals(number(1), done.getState().getResult());
    }

    @Test
    void preflightsListDepthBeforePublishingAnEarlierWait() throws IOException {
        var prefix = "let a = dispatch(\"echo\", 1)\nlet g = ";
        var suffix = "\nawait dispatch(\"start\", 0)\nlet r = await [g]\nawait dispatch(\"gate\", 0)\nr";
        var source = prefix + "a and ".repeat(46) + "a" + suffix;
        var program = program(source);
        var first = program.step(START);
        var collecting = program.step(reply(first.getState(), first.getCommands(1).getOperationId(), number(0)));
        var gate = program.step(reply(collecting.getState(), first.getCommands(0).getOperationId(), number(1)));
        program.validate(StepState.parseFrom(gate.getState().toByteArray()));
        var failure = assertThrows(ReLangTypeCheckException.class,
                () -> StepProgram.compile(prefix + "a and ".repeat(47) + "a" + suffix)).getErrors().getFirst();
        assertEquals(4, failure.line());
        assertTrue(failure.help().contains("47"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"wait", "await"})
    void checksJoinDepthBeforeDispatchAndAllowsTheLastFittingPair(String prefix) throws IOException {
        var declarations = new StringBuilder();
        var operands = new java.util.StringJoiner(" and ");
        for (int i = 0; i < 48; i++) {
            declarations.append("let a").append(i).append(" = dispatch(\"echo\", ").append(i).append(")\n");
            operands.add("a" + i);
        }
        var source = declarations + "let g = " + operands + "\nlet r = " + prefix
                + " g catch return\nawait dispatch(\"gate\", 0) catch return\n42";
        var program = program(source);
        var first = program.step(START);
        assertEquals(48, first.getCommandsCount());
        var next = first;
        for (var command : first.getCommandsList()) {
            next = program.step(reply(next.getState(), command.getOperationId(), command.getArgument()));
        }
        var saved = StepState.parseFrom(next.getState().toByteArray());
        program.validate(saved);
        var done = program.step(reply(saved, next.getCommands(0).getOperationId(), number(0)));
        assertEquals(number(42), done.getState().getResult());
        for (var invalid : List.of(source.replace("let g = a0", "let g = a0 and a0"),
                source.replace("let g = a0", "let pair = a0 and a0; let g = pair"))) {
            var error = assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(invalid)).getErrors().getFirst();
            assertEquals(49, error.line());
            assertTrue(error.help().contains("48"));
        }
    }

    @Test
    void rejectsConflictingRemoteIdentityAcrossSuccessiveReplies() throws IOException {
        var program = program("""
                let a: [Failure] = await dispatch("a", 1);
                let b: [Failure] = await dispatch("b", 2);
                await dispatch("gate", 3);
                [a[0], b[0]]
                """);
        var first = program.step(START);
        var original = StateValueCodec.toProto(new ReLangList(List.of(
                ReLangFailure.host("remote", "same", 1, "pay", "offline"))));
        var conflict = StateValueCodec.toProto(new ReLangList(List.of(
                ReLangFailure.host("remote", "same", 1, "pay", "changed"))));
        var next = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), original));
        var saved = StepState.parseFrom(next.getState().toByteArray());
        var id = next.getCommands(0).getOperationId();
        var invalid = reply(saved, id, conflict);
        assertRejected(INVALID_REQUEST, program, invalid);
        var probe = invalid.toBuilder().setValidateOnly(true).build();
        assertEquals("INVALID_VALUE", StepWire.response(program.step(StepWire.request(probe))).getInvalidReply());
        var gate = program.step(reply(saved, id, original));
        var forged = gate.getState().toBuilder();
        forged.getCheckpointBuilder().getFramesBuilder(0).putLocals("b", conflict);
        assertThrows(StepException.class, () -> program.validate(forged.build()));
        var done = program.step(reply(gate.getState(), gate.getCommands(0).getOperationId(), original)).getState();
        assertEquals(List.of(original.getListValue().getElements(0), original.getListValue().getElements(0)),
                done.getResult().getListValue().getElementsList());
    }

    @Test
    void rejectsUnconfirmedNestedFailureAtAdmissionAndAfterCompaction() throws IOException {
        var program = program("""
                let a = dispatch("read", 1);
                let b = dispatch("read", 2);
                let first: Int | Failure = await a;
                let batch: [Failure] = await b;
                batch
                """);
        var start = program.step(START);
        var a = start.getCommands(0).getOperationId();
        var b = start.getCommands(1).getOperationId();
        var one = failure(start, 0);
        var two = failure(start, 1);
        var batch = LocalValue.newBuilder().setListValue(ListValue.newBuilder().addElements(one)).build();
        var forged = reply(start.getState(), b, batch);
        assertRejected(INVALID_REQUEST, program, forged);
        var probe = forged.toBuilder().setValidateOnly(true).build();
        assertEquals("INVALID_VALUE", StepWire.response(program.step(StepWire.request(probe))).getInvalidReply());

        var saved = program.step(reply(start.getState(), a, one)).getState();
        var tampered = saved.toBuilder();
        tampered.getCheckpointBuilder().getFramesBuilder(0).putLocals("first", two);
        assertThrows(StepException.class, () -> program.validate(tampered.build()));
        var done = program.step(reply(saved, b, batch)).getState();
        assertEquals(batch, done.getResult());
        program.validate(done);
        var corrupt = done.toBuilder().setResult(LocalValue.newBuilder()
                .setListValue(ListValue.newBuilder().addElements(two))).build();
        assertThrows(StepException.class, () -> program.validate(corrupt));
    }

    @Test
    void rejectsRestoringAnAlreadyHandledFailureInAnOpaqueSuccessSlot() throws IOException {
        var bytes = StepProgram.compile("""
                let data = await dispatch("read", 1) catch 42;
                await dispatch("gate", 2);
                data
                """);
        var first = StepProgram.load(bytes).step(START);
        var original = failure(first, 0);
        var read = first.getCommands(0).getOperationId();
        var waiting = StepProgram.load(bytes).step(reply(first.getState(), read, original));
        var gate = waiting.getCommands(0).getOperationId();
        var saved = StepState.parseFrom(waiting.getState().toByteArray());
        var restored = StepProgram.load(bytes);
        restored.validate(saved);
        assertEquals(number(42), restored.step(reply(saved, gate, number(2))).getState().getResult());

        // The failure is authentic and already on the ledger. Only the slot type can reject it.
        var forged = saved.toBuilder();
        var frame = forged.getCheckpointBuilder().getFramesBuilder(0);
        assertEquals(number(42), frame.getLocalsOrThrow("data"));
        frame.putLocals("data", original);
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> restored.validate(forged.build())).kind());
        assertRejected(INVALID_REQUEST, restored, reply(forged.build(), gate, number(2)));

        var none = LocalValue.newBuilder().setNoneValue(true).build();
        var nested = StateValueCodec.toProto(new ReLangList(List.of(
                ReLangFailure.host("remote", "other", 1, "read", "offline"))));
        for (var value : List.of(none, nested)) {
            var success = restored.step(reply(first.getState(), read, value));
            var checkpoint = StepState.parseFrom(success.getState().toByteArray());
            var resume = reply(checkpoint, success.getCommands(0).getOperationId(), number(2));
            assertEquals(value, StepProgram.load(bytes).step(resume).getState().getResult());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"return", "{ failure -> return failure }"})
    void catchReturnsOnlyFromTheCalleeAndSkipsLaterOperands(String handler) throws IOException {
        var bytes = StepProgram.compile("""
                fn read(): !Int = await dispatch("read", 1)
                fn compute(): !Int {
                    let value = read() catch %s
                    await dispatch("later", value)
                    value + 1
                }
                [compute()]
                """.formatted(handler));
        var first = StepProgram.load(bytes).step(START);
        assertEquals(1, first.getCommandsCount());
        var read = first.getCommands(0);
        assertEquals("read", read.getAction());
        var original = failure(first, 0);
        var saved = StepState.parseFrom(first.getState().toByteArray());
        var failed = StepProgram.load(bytes).step(reply(saved, read.getOperationId(), original));
        assertEquals(0, failed.getCommandsCount());
        assertEquals(List.of(original), failed.getState().getResult().getListValue().getElementsList());
        var continued = StepProgram.load(bytes).step(reply(saved, read.getOperationId(), number(41)));
        assertEquals(1, continued.getCommandsCount());
        var later = continued.getCommands(0);
        assertEquals("later", later.getAction());
        var done = StepProgram.load(bytes).step(reply(continued.getState(), later.getOperationId(), number(0)));
        assertEquals(List.of(number(42)), done.getState().getResult().getListValue().getElementsList());
    }

    @Test
    void chainedHandlersSaveOnlyTheirOwnBindingAcrossRestarts() throws IOException {
        var bytes = StepProgram.compile("""
                fn read(): !Int = await dispatch("read", 1)
                40 + (read() catch { first ->
                    await dispatch("backup", 1)
                    first
                } catch { second ->
                    await dispatch("recover", 2)
                    2
                })
                """);
        var start = StepProgram.load(bytes).step(START);
        var original = failure(start, 0);
        var pending = StepProgram.load(bytes).step(reply(start.getState(), start.getCommands(0).getOperationId(), original));
        for (var name : List.of("first", "second")) {
            assertEquals(1, pending.getCommandsCount());
            var command = pending.getCommands(0);
            assertEquals(name.equals("first") ? "backup" : "recover", command.getAction());
            var saved = StepState.parseFrom(pending.getState().toByteArray());
            var frame = saved.getCheckpoint().getFrames(0);
            assertEquals(original, frame.getLocalsOrThrow(name));
            assertFalse(frame.containsLocals(name.equals("first") ? "second" : "first"));
            var forged = saved.toBuilder();
            forged.getCheckpointBuilder().getFramesBuilder(0).putLocals(name, number(3));
            var restored = StepProgram.load(bytes);
            assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> restored.validate(forged.build())).kind());
            pending = restored.step(reply(saved, command.getOperationId(), number(0)));
        }
        assertEquals(0, pending.getCommandsCount());
        assertEquals(number(42), pending.getState().getResult());
    }

    @Test
    void selectsOneFallbackAcrossStepRestarts() throws IOException {
        var bytes = StepProgram.compile("""
                fn read(): !Int = await dispatch("primary", 40)
                fn backup(): !Int = await dispatch("backup", 40)
                2 + (read() catch backup() catch 0)
                """);
        var first = StepProgram.load(bytes).step(START);
        assertEquals(1, first.getCommandsCount());
        var primary = first.getCommands(0);
        assertEquals("primary", primary.getAction());
        var success = StepProgram.load(bytes).step(reply(first.getState(), primary.getOperationId(), number(40)));
        assertEquals(0, success.getCommandsCount());
        assertEquals(number(42), success.getState().getResult());

        var failed = reply(first.getState(), primary.getOperationId(), failure(first, 0));
        var pending = StepProgram.load(bytes).step(failed);
        assertEquals(1, pending.getSettledActionsCount());
        assertEquals(1, pending.getCommandsCount());
        var backup = pending.getCommands(0);
        assertEquals("backup", backup.getAction());
        assertNotEquals(primary.getOperationId(), backup.getOperationId());
        var saved = StepState.parseFrom(pending.getState().toByteArray());
        var duplicate = StepProgram.load(bytes).step(failed.toBuilder().setState(saved).build());
        assertEquals(saved, duplicate.getState());
        assertEquals(0, duplicate.getCommandsCount());
        var done = StepProgram.load(bytes).step(reply(saved, backup.getOperationId(), number(40)));
        assertEquals(1, done.getSettledActionsCount());
        assertEquals(number(42), done.getState().getResult());
        var both = StepProgram.load(bytes).step(reply(saved, backup.getOperationId(), failure(pending, 0)));
        assertEquals(number(2), both.getState().getResult());
        assertEquals(0, both.getCommandsCount());
    }

    @Test
    void generatedFailuresReplayAcrossReloadsAndStayDistinct() throws IOException {
        var bytes = StepProgram.compile("""
                let a = dispatch("read", 1);
                let b = dispatch("read", 2);
                let x: Int | Failure = await a;
                let y: Int | Failure = await b;
                [x, y]
                """);
        var first = StepProgram.load(bytes).step(START);
        assertEquals(first, StepProgram.load(bytes).step(START));
        var a = first.getCommands(0).getOperationId();
        var b = first.getCommands(1).getOperationId();
        var one = failure(first, 0);
        var two = failure(first, 1);
        assertNotEquals(((ReLangFailure) StateValueCodec.fromProto(one, null)).id(),
                ((ReLangFailure) StateValueCodec.fromProto(two, null)).id());
        var wrong = reply(first.getState(), a, two);
        assertRejected(INVALID_REQUEST, StepProgram.load(bytes), wrong);
        var probe = wrong.toBuilder().setValidateOnly(true).build();
        var rejected = StepWire.response(StepProgram.load(bytes).step(StepWire.request(probe)));
        assertEquals("INVALID_VALUE", rejected.getInvalidReply());
        assertRejected(INVALID_REQUEST, StepProgram.load(bytes), reply(first.getState(), a,
                LocalValue.newBuilder().setFailureMessage("unavailable").build()));
        var request = reply(first.getState(), a, one);
        var second = StepProgram.load(bytes).step(request);
        assertEquals(second, StepProgram.load(bytes).step(request));
        var saved = StepState.parseFrom(second.getState().toByteArray());
        var secondFailure = ((ReLangFailure) StateValueCodec.fromProto(two, null)).detail();
        var copied = ((ReLangFailure) StateValueCodec.fromProto(one, null)).id();
        var forgedMeta = withField((ReLangRecord) secondFailure.getField("meta"), "id", copied);
        var forged = StateValueCodec.toProto(new ReLangFailure(withField(secondFailure, "meta", forgedMeta)));
        var collision = reply(saved, b, forged);
        assertRejected(INVALID_REQUEST, StepProgram.load(bytes), collision);
        var check = collision.toBuilder().setValidateOnly(true).build();
        assertEquals("INVALID_VALUE", StepWire.response(StepProgram.load(bytes).step(StepWire.request(check))).getInvalidReply());
        var result = StepProgram.load(bytes).step(reply(saved, b, two));
        assertEquals(List.of(one, two), result.getState().getResult().getListValue().getElementsList());
    }

    @Test
    void dispatchesAtCreationAndJoinsOutOfOrderAfterReload() throws IOException {
        var bytes = StepProgram.compile("""
                let a = dispatch("load", 1);
                let b = dispatch("load", 2);
                let first = await a;
                let second = await b;
                first + second;
                """);
        var program = StepProgram.load(bytes);
        var start = program.step(START);
        assertEquals(start, StepWire.response(program.step(StepWire.request(START))));
        assertEquals(2, start.getCommandsCount());
        var a = start.getCommands(0);
        var b = start.getCommands(1);
        assertEquals("load", a.getAction());
        assertEquals(number(1), a.getArgument());
        assertEquals(number(2), b.getArgument());
        assertNotEquals(a.getOperationId(), b.getOperationId());
        var other = program.step(START.toBuilder().setStart("job-2").build());
        assertNotEquals(a.getOperationId(), other.getCommands(0).getOperationId());

        var early = program.step(reply(start.getState(), b.getOperationId(), number(20)));
        assertEquals(0, early.getCommandsCount());
        assertEquals(a.getOperationId(), early.getState().getCheckpoint().getAwaitedHandleId());
        assertEquals(early.toBuilder().clearSettledActions().build(), program.step(reply(early.getState(), b.getOperationId(), number(20))));
        assertRejected(REJECTED_COMPLETION, program, reply(early.getState(), b.getOperationId(), number(21)));

        var reloaded = StepProgram.load(bytes);
        var done = reloaded.step(reply(early.getState(), a.getOperationId(), number(10)));
        assertEquals(number(30), done.getState().getResult());
        assertEquals(0, done.getCommandsCount());
        assertFalse(done.getState().hasCheckpoint());
        assertEquals(done.toBuilder().clearSettledActions().build(), reloaded.step(reply(done.getState(), a.getOperationId(), number(10))));
        // The same two events in the opposite order require no additional dispatch.
        var first = program.step(reply(start.getState(), a.getOperationId(), number(10)));
        assertEquals(0, first.getCommandsCount());
        assertEquals(b.getOperationId(), first.getState().getCheckpoint().getAwaitedHandleId());
        var ordered = program.step(reply(first.getState(), b.getOperationId(), number(20)));
        assertEquals(done.getState().getResult(), ordered.getState().getResult());
        assertEquals(2, done.getState().getOperations(0).getResolutionOrder());
        assertEquals(1, ordered.getState().getOperations(0).getResolutionOrder());
    }

    @Test
    void replayWakesAAndCommitsCBeforeApplyingQueuedB() throws IOException {
        var bytes = StepProgram.compile(Files.readString(Path.of("../conformance/events/queued/program.re")));
        var start = StepProgram.load(bytes).step(START);
        var a = start.getCommands(0);
        var b = start.getCommands(1);
        var event = StepWire.request(reply(start.getState(), a.getOperationId(), a.getArgument()));
        // Crash before commit. The input state and first event reproduce the exact batch.
        var attempted = StepProgram.load(bytes).step(event);
        var retried = StepProgram.load(bytes).step(event);
        assertArrayEquals(attempted, retried);
        var committed = StepWire.response(retried);
        assertEquals(1, committed.getCommandsCount());
        var c = committed.getCommands(0);
        assertEquals(number(700), c.getArgument());
        var state = committed.getState();
        assertEquals(b.getOperationId(), state.getCheckpoint().getAwaitedHandleId());
        assertEquals(3, state.getOperationsCount());
        for (int i = 0; i < 3; i++) {
            var operation = state.getOperations(i);
            assertTrue(StepProgram.matchesCommand(operation, List.of(a, b, c).get(i)));
            assertEquals(i != 0, operation.getCommand().hasArgument());
            assertEquals(i, operation.getOrdinal());
            assertEquals(i == 2 ? 456 : 123, operation.getCreatedAt());
        }
        // Crash after commit. Even if A's handle has left the stack, its replay cannot issue C again.
        var restored = StepProgram.load(bytes);
        var duplicate = restored.step(reply(state, a.getOperationId(), a.getArgument()));
        assertEquals(state, duplicate.getState());
        assertEquals(0, duplicate.getCommandsCount());
        assertRejected(REJECTED_COMPLETION, restored, reply(state, a.getOperationId(), number(8)));
        var next = restored.step(reply(state, b.getOperationId(), b.getArgument()));
        assertEquals(c.getOperationId(), next.getState().getCheckpoint().getAwaitedHandleId());
        assertEquals(0, next.getCommandsCount());
        var result = StepProgram.load(bytes).step(reply(next.getState(), c.getOperationId(), c.getArgument()));
        assertEquals(number(705), result.getState().getResult());
        assertEquals(3, result.getState().getResolutionCount());
        for (int i = 0; i < 3; i++) assertEquals(i + 1, result.getState().getOperations(i).getResolutionOrder());
    }

    @Test
    void refusesTwoEventsOnTheWireBeforeEitherCanBeConsumed() throws IOException {
        var program = program("let a = dispatch(\"load\", 1); let b = dispatch(\"b\", 2); (await a) + (await b);");
        var first = program.step(START);
        var a = first.getCommands(0).getOperationId();
        var b = first.getCommands(1).getOperationId();
        var event = reply(first.getState(), a, number(3));
        var another = reply(first.getState(), b, number(5)).toBuilder().clearState().build();
        var firstFrame = StepWire.request(event);
        var batch = java.nio.ByteBuffer.allocate(firstFrame.length + another.getSerializedSize())
                .put(firstFrame).put(another.toByteArray());
        batch.putInt(4, batch.capacity() - 8);
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.step(batch.array())).kind());
        assertEquals(b, program.step(event).getState().getCheckpoint().getAwaitedHandleId());
    }

    @Test
    void earlyNaNReplySurvivesCheckpointAndCanonicalRetry() throws IOException {
        var program = program("let a = dispatch(\"load\", 1); let b = dispatch(\"b\", 2); await a; await b;");
        var first = program.step(START);
        var b = first.getCommands(1).getOperationId();
        var nan = LocalValue.newBuilder().setDoubleValue(Double.longBitsToDouble(0x7ff8000000000001L)).build();
        var early = program.step(reply(first.getState(), b, nan));
        program.validate(early.getState());
        var canonical = LocalValue.newBuilder().setDoubleValue(Double.NaN).build();
        assertEquals(early.toBuilder().clearSettledActions().build(), program.step(reply(early.getState(), b, canonical)));
    }

    @Test
    void malformedEarlyReplyCannotPoisonTheNextCheckpoint() throws IOException {
        var program = program("let a = dispatch(\"load\", 1); let b = dispatch(\"b\", 2); await a; await b;");
        var first = program.step(START);
        var b = first.getCommands(1).getOperationId();
        var unknown = com.google.protobuf.UnknownFieldSet.newBuilder().mergeVarintField(50, 1).build();
        for (var value : List.of(LocalValue.newBuilder().setNoneValue(false).build(),
                LocalValue.newBuilder().setFailure(com.relang.proto.ResumableStateProtos.RecordValue.getDefaultInstance()).build(),
                number(3).toBuilder().setUnknownFields(unknown).build())) {
            var invalid = reply(first.getState(), b, value);
            assertEquals(INVALID_REQUEST, assertThrows(StepException.class,
                    () -> StepProgram.validateCompletion(invalid.getCompletion())).kind());
            assertRejected(INVALID_REQUEST, program, invalid);
        }
        var early = program.step(reply(first.getState(), b, number(7)));
        program.validate(early.getState());
    }

    @Test
    void rejectsOperationTableCorruptionBeforeResumingOrPublishing() throws IOException {
        var program = program("let a = dispatch(\"echo\", 1); let b = dispatch(\"echo\", 2); await a;");
        var pending = program.step(START);
        var a = pending.getCommands(0);
        var done = program.step(reply(pending.getState(), a.getOperationId(), number(1))).getState();
        for (var state : List.of(pending.getState(), done)) {
            var op = state.getOperations(0);
            for (var bad : List.of(op.toBuilder().setOrdinal(1),
                    op.toBuilder().setCommand(a.toBuilder().setOperationId("foreign")),
                    op.toBuilder().setCommand(state.hasResult() ? a : a.toBuilder().clearArgument().build()),
                    op.toBuilder().setArgumentDigest(state.hasResult() ? ByteString.EMPTY : StepProgram.replyDigest(number(1))),
                    op.toBuilder().setReplyDigest(ByteString.copyFromUtf8("bad")),
                    op.toBuilder().setResolutionOrder(42))) {
                var invalid = state.toBuilder().setOperations(0, bad).build();
                assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(invalid)).kind());
                assertRejected(INVALID_REQUEST, program, reply(invalid, a.getOperationId(), number(1)));
            }
        }
        var missing = pending.getState().toBuilder().removeOperations(0).build();
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(missing)).kind());
    }

    @Test
    void resumesNestedExpressionsWithoutRecreatingActions() throws IOException {
        var program = program("""
                fn load(x: Int) { return 2 + (await dispatch("load", x)); }
                await dispatch("store", load(3));
                """);
        var start = program.step(START);
        assertEquals(1, start.getCommandsCount());
        assertEquals(number(3), start.getCommands(0).getArgument());
        var second = program.step(reply(start.getState(), start.getCommands(0).getOperationId(), number(40)));
        assertEquals(1, second.getCommandsCount());
        assertEquals("store", second.getCommands(0).getAction());
        assertEquals(number(42), second.getCommands(0).getArgument());
        assertEquals(1, second.getState().getCheckpoint().getAwaitablesCount());
        var failure = failure(second, 0);
        assertEquals(failure, program.step(reply(second.getState(), second.getCommands(0).getOperationId(), failure))
                .getState().getResult());
    }

    private static String durabilitySource(String fixture) throws IOException {
        // Compiled steps receive completions, while the managed worker fires timers.
        return Files.readString(Path.of("../conformance/durability", fixture, "program.re"))
                .replace("await timer(0ms)", "await dispatch(\"gate\", 1)");
    }

    @ParameterizedTest
    @CsvSource({"mutable-slots, 2, 12", "list-loop, 4, 113"})
    void restoresLocalsAndLoopStateWithOneCommandPerWait(String fixture, int checkpoints, long expected) throws IOException {
        var source = durabilitySource(fixture);
        var bytes = StepProgram.compile(source);
        var response = StepProgram.load(bytes).step(START);
        for (int i = 0; i < checkpoints; i++) {
            assertTrue(response.getState().hasCheckpoint());
            assertEquals(1, response.getCommandsCount());
            var gate = response.getCommands(0);
            assertEquals("gate", gate.getAction());
            var resume = reply(response.getState(), gate.getOperationId(), gate.getArgument());
            response = StepWire.response(StepProgram.load(bytes).step(StepWire.request(resume)));
        }
        assertEquals(0, response.getCommandsCount());
        assertEquals(number(expected), response.getState().getResult());
    }

    @Test
    void duplicateItemsProduceIndependentCommandsAcrossRestarts() throws IOException {
        var bytes = StepProgram.compile("""
                var total = 0;
                for x in [7, 7] {
                    total = total + (await dispatch("load", x));
                }
                total
                """);
        var first = StepProgram.load(bytes).step(START);
        assertEquals(1, first.getCommandsCount());
        var a = first.getCommands(0);
        assertEquals(number(7), a.getArgument());
        var next = StepProgram.load(bytes).step(reply(first.getState(), a.getOperationId(), number(40)));
        assertEquals(1, next.getCommandsCount());
        var b = next.getCommands(0);
        assertEquals(number(7), b.getArgument());
        assertNotEquals(a.getOperationId(), b.getOperationId());
        var done = StepProgram.load(bytes).step(reply(next.getState(), b.getOperationId(), number(2)));
        assertEquals(0, done.getCommandsCount());
        assertEquals(number(42), done.getState().getResult());
    }

    @Test
    void suspendedAssignmentKeepsTheOldValueUntilItsReply() throws IOException {
        var bytes = StepProgram.compile("""
                var total: Int = 2;
                total = total + (await dispatch("load", total));
                total;
                """);
        var first = StepProgram.load(bytes).step(START);
        assertEquals(1, first.getCommandsCount());
        var command = first.getCommands(0);
        assertEquals(number(2), command.getArgument());
        var request = reply(first.getState(), command.getOperationId(), number(40));
        var done = StepWire.response(StepProgram.load(bytes).step(StepWire.request(request)));
        assertEquals(0, done.getCommandsCount());
        assertEquals(number(42), done.getState().getResult());
    }

    @Test
    void resumesASuspendedFloatArgumentWithBothWireTagsIntact() throws IOException {
        var source = durabilitySource("function-float");
        var bytes = StepProgram.compile(source);
        var first = StepProgram.load(bytes).step(START);
        assertTrue(first.getState().hasCheckpoint());
        assertEquals(1, first.getCommandsCount());
        var gate = first.getCommands(0);
        var resume = reply(first.getState(), gate.getOperationId(), gate.getArgument());
        var done = StepWire.response(StepProgram.load(bytes).step(StepWire.request(resume)));
        assertEquals(0, done.getCommandsCount());
        var values = done.getState().getResult().getProductValue();
        var pair = values.getComponents(0).getProductValue();
        assertEquals(7.0, pair.getComponents(0).getDoubleValue());
        assertEquals(2.0, pair.getComponents(1).getDoubleValue());
        assertEquals(3.5, values.getComponents(1).getDoubleValue());
    }

    @Test
    void rejectsWrongEchoArgumentBeforeCompilingAModule() throws IOException {
        var source = Files.readString(Path.of("../conformance/events/queued/program.re"));
        var echo = assertThrows(ReLangTypeCheckException.class,
                () -> StepProgram.compile(source.replace("echo(7)", "echo(7.0)"))).getErrors().getFirst();
        assertEquals("RL2001", echo.code());
        assertEquals("7.0", echo.sourceSnippet());
    }

    @Test
    void rejectsWrongEchoReplyBeforeIssuingTheNextCommand() throws IOException {
        var source = Files.readString(Path.of("../conformance/events/queued/program.re"));
        var bytes = StepProgram.compile(source);
        var program = StepProgram.load(bytes);
        var first = program.step(START);
        var a = first.getCommands(0);
        var wrong = LocalValue.newBuilder().setDoubleValue(7.5).build();
        var error = assertRejected(PROGRAM_FAILED, program, reply(first.getState(), a.getOperationId(), wrong));
        assertTrue(error.getMessage().contains("requires Int, got Float"), error::getMessage);
        assertTrue(error.getMessage().contains("module.re:5:22"), error::getMessage);

        var none = LocalValue.newBuilder().setNoneValue(true).build();
        var missing = assertRejected(PROGRAM_FAILED, program, reply(first.getState(), a.getOperationId(), none));
        assertTrue(missing.getMessage().contains("requires Int, got None"), missing::getMessage);
        assertTrue(missing.getMessage().contains("module.re:5:22"), missing::getMessage);

        var recovered = StepProgram.load(bytes).step(reply(first.getState(), a.getOperationId(), a.getArgument()));
        assertEquals(1, recovered.getCommandsCount());
        assertEquals(number(700), recovered.getCommands(0).getArgument());
        assertEquals(first.getCommands(1).getOperationId(), recovered.getState().getCheckpoint().getAwaitedHandleId());
    }

    @Test
    void checksADynamicArgumentBeforeCallingAFunctionWithAFloatParameter() throws IOException {
        var program = program("fn f(value: Float): Float = value; f(await dispatch(\"load\", 1));");
        var first = program.step(START);
        var id = first.getCommands(0).getOperationId();
        var wrong = assertRejected(PROGRAM_FAILED, program, reply(first.getState(), id, number(7)));
        assertTrue(wrong.getMessage().contains("Float, got Int"), wrong::getMessage);

        var right = LocalValue.newBuilder().setDoubleValue(7.5).build();
        var done = program.step(reply(first.getState(), id, right));
        assertEquals(0, done.getCommandsCount());
        assertEquals(right, done.getState().getResult());
    }

    @Test
    void acceptsNoneWithoutAcceptingIntInAnOptionalFloatBinding() throws IOException {
        var program = program("let amount: Float? = await dispatch(\"load\", 1); amount;");
        var first = program.step(START);
        var id = first.getCommands(0).getOperationId();
        assertRejected(PROGRAM_FAILED, program, reply(first.getState(), id, number(7)));

        var none = LocalValue.newBuilder().setNoneValue(true).build();
        assertEquals(none, program.step(reply(first.getState(), id, none)).getState().getResult());
    }

    private static StepResponse typedHandle(StepProgram program) {
        var start = program.step(START);
        return program.step(reply(start.getState(), start.getCommands(0).getOperationId(), number(1)));
    }

    // Route the handle through a dynamic slot before assigning the annotated binding.
    private static final String TYPED_HANDLE = """
            var slot = await dispatch("input", 1);
            slot = dispatch("echo", 1);
            let h: *Float = slot;
            """;

    @Test
    void acceptsATypedHandleFromTheStepHostAndChecksItsAwaitedValue() throws IOException {
        var program = program(TYPED_HANDLE + "await h;");
        var first = typedHandle(program);
        var id = first.getCommands(0).getOperationId();
        var wrong = assertRejected(PROGRAM_FAILED, program, reply(first.getState(), id, number(7)));
        assertTrue(wrong.getMessage().contains("Failure | Float, got Int"), wrong::getMessage);

        var value = LocalValue.newBuilder().setDoubleValue(7.5).build();
        assertEquals(value, program.step(reply(first.getState(), id, value)).getState().getResult());
    }

    @Test
    void validatesAnAnnotatedRecordBeforeExtractingFieldsOnResume() throws IOException {
        var bytes = StepProgram.compile("""
                type Point { x: Int }
                type Other { x: Int }
                let { x }: Point = await dispatch("read", 1);
                x
                """);
        var first = StepProgram.load(bytes).step(START);
        var id = first.getCommands(0).getOperationId();
        var state = StepState.parseFrom(first.getState().toByteArray());
        var other = StateValueCodec.toProto(new ReLangRecord("Other", Map.of("x", 42L)));
        assertRejected(PROGRAM_FAILED, StepProgram.load(bytes), reply(state, id, other));
        var point = StateValueCodec.toProto(new ReLangRecord("Point", Map.of("x", 42L)));
        assertEquals(number(42), StepProgram.load(bytes).step(reply(state, id, point)).getState().getResult());
    }

    @Test
    void checksValueFromATypedHandleAfterRestoringItsEarlyReply() throws IOException {
        var bytes = StepProgram.compile(TYPED_HANDLE + "await dispatch(\"gate\", 2); h.value();");
        var program = StepProgram.load(bytes);
        var first = typedHandle(program);
        var id = first.getCommands(0).getOperationId();
        var gate = first.getCommands(1).getOperationId();
        var pending = program.step(reply(first.getState(), gate, number(2)));
        assertTrue(pending.getState().getResult().getNoneValue());

        var malformed = program.step(reply(first.getState(), id, number(7))).getState();
        var error = assertRejected(PROGRAM_FAILED, StepProgram.load(bytes), reply(malformed, gate, number(2)));
        assertTrue(error.getMessage().contains("Float?, got Int"), error::getMessage);

        var value = LocalValue.newBuilder().setDoubleValue(7.5).build();
        var accepted = program.step(reply(first.getState(), id, value)).getState();
        assertEquals(value, StepProgram.load(bytes).step(reply(accepted, gate, number(2))).getState().getResult());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "fn read(): Int = await dispatch(\"echo\", 7); let value = read();",
            "fn read(): Int { return await dispatch(\"echo\", 7); } let value = read();",
            "fn read(): Int { await dispatch(\"echo\", 7); } let value = read();",
            "fn read(): Int { let n: Int = await dispatch(\"echo\", 7); n } let value = read();",
            "type Box { data: Int } let value = Box(data: await dispatch(\"echo\", 7));",
            "let value: [Int] = [await dispatch(\"echo\", 7)];",
            "let value: Int & Bool = ((await dispatch(\"echo\", 7)) & true);",
            "let value: Int | String = await dispatch(\"echo\", 7);",
            "let value: Float | Bool = await dispatch(\"echo\", 7);"
    })
    void checksDynamicReturnsRecordFieldsAndCompoundSlots(String binding) throws IOException {
        var program = program(binding + " dispatch(\"next\", value); unit;");
        var before = program.step(START);
        var id = before.getCommands(0).getOperationId();
        var wrong = LocalValue.newBuilder().setStringValue("wrong").build();
        if (binding.contains("Int | String")) wrong = LocalValue.newBuilder().setDoubleValue(7.5).build();
        if (binding.contains("Float | Bool")) wrong = number(7);
        var rejected = assertRejected(PROGRAM_FAILED, program, reply(before.getState(), id, wrong));
        assertTrue(rejected.getMessage().contains("A typed binding requires"), rejected::getMessage);

        var valid = binding.contains("Float | Bool") ? LocalValue.newBuilder().setDoubleValue(7.5).build() : number(7);
        var after = program.step(reply(before.getState(), id, valid));
        assertEquals(1, after.getCommandsCount());
        assertEquals("next", after.getCommands(0).getAction());
    }

    @Test
    void onlyFallibleFunctionsCanPropagateADynamicFailure() throws IOException {
        var source = "fn read(): %s { await dispatch(\"echo\", 7) catch return; 42; } read();";
        assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile(source.formatted("Int")));
        var fallible = program(source.formatted("Int | Failure"));
        var initial = fallible.step(START);
        var failure = failure(initial, 0);
        var id = initial.getCommands(0).getOperationId();
        var allowed = fallible.step(reply(initial.getState(), id, failure));
        assertEquals(failure, allowed.getState().getResult());
        assertEquals(number(42), fallible.step(reply(initial.getState(), id, number(7))).getState().getResult());
    }

    @Test
    void propagatedReplyCannotWidenTheResultToItsSuccessType() throws IOException {
        var program = program("""
                let reply: !String = await dispatch("lookup", 1)
                reply catch return
                42
                """);
        var first = program.step(START);
        var text = StateValueCodec.toProto("found");
        var done = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), text)).getState();
        assertEquals(number(42), done.getResult());
        var forged = done.toBuilder().setResult(text).build();
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.validate(forged)).kind());
    }

    @Test
    void restoresRecursiveCallersAroundAFailedDefaultAndItsFallback() throws IOException {
        var source = Files.readString(Path.of("../conformance/events/transitive-calls/program.re"));
        var bytes = StepProgram.compile(source);
        var program = StepProgram.load(bytes);
        var start = program.step(START);
        var state = StepState.parseFrom(start.getState().toByteArray());
        var id = start.getCommands(0).getOperationId();
        assertEquals(1, start.getCommandsCount());
        assertEquals(number(4), start.getCommands(0).getArgument());
        assertEquals(id, state.getCheckpoint().getAwaitedHandleId());
        var missing = state.toBuilder();
        missing.getCheckpointBuilder().removeFrames(2);
        assertRejected(INVALID_REQUEST, program, reply(missing.build(), id, number(4)));

        var fallback = StepProgram.load(bytes).step(reply(state, id, failure(start, 0)));
        assertEquals(1, fallback.getCommandsCount());
        var backup = fallback.getCommands(0);
        assertNotEquals(id, backup.getOperationId());
        assertEquals(number(14), backup.getArgument());
        var saved = StepState.parseFrom(fallback.getState().toByteArray());
        assertEquals(backup.getOperationId(), saved.getCheckpoint().getAwaitedHandleId());
        // The script, left(2), right(1) and left(0) are still waiting for load().
        var frames = saved.getCheckpoint().getFramesList();
        assertEquals(6, frames.size());
        assertEquals(state.getCheckpoint().getFramesList().subList(0, 4), frames.subList(0, 4));
        assertEquals(List.of(number(2), number(1), number(0)),
                frames.subList(1, 4).stream().map(f -> f.getLocalsOrThrow("depth")).toList());
        var next = StepProgram.load(bytes).step(reply(saved, backup.getOperationId(), backup.getArgument()));
        assertEquals(1, next.getCommandsCount());
        var last = next.getCommands(0);
        assertEquals(number(16), last.getArgument());
        assertEquals(4, next.getState().getCheckpoint().getFramesCount());
        var done = StepProgram.load(bytes).step(reply(next.getState(), last.getOperationId(), last.getArgument()));
        assertEquals(0, done.getCommandsCount());
        assertEquals(number(52), done.getState().getResult());
    }

    @Test
    void unwrapRetainsFailureAsDataAcrossAnotherSuspension() throws IOException {
        var bytes = StepProgram.compile("""
                let outcome: Int? | Failure = await dispatch("read", 1)
                let present = outcome!
                await dispatch("later", 2)
                present
                """);
        var first = StepProgram.load(bytes).step(START);
        var original = failure(first, 0);
        var pending = StepProgram.load(bytes).step(reply(first.getState(), first.getCommands(0).getOperationId(), original));
        assertEquals(1, pending.getCommandsCount());
        assertEquals("later", pending.getCommands(0).getAction());
        var saved = StepState.parseFrom(pending.getState().toByteArray());
        var done = StepProgram.load(bytes).step(reply(saved, pending.getCommands(0).getOperationId(), number(2)));
        assertEquals(original, done.getState().getResult());
        var absent = LocalValue.newBuilder().setNoneValue(true).build();
        var panic = StepProgram.load(bytes).step(reply(first.getState(), first.getCommands(0).getOperationId(), absent));
        assertEquals("ABSENT_OPTIONAL", panic.getState().getPanic().getCode());
        assertEquals(0, panic.getCommandsCount());
        StepProgram.load(bytes).validate(StepState.parseFrom(panic.getState().toByteArray()));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void exitsOnEachFailedEchoWithoutIssuingMoreCommands(int index) throws IOException {
        var source = Files.readString(Path.of("../conformance/events/queued/program.re"));
        var bytes = StepProgram.compile(source);
        var program = StepProgram.load(bytes);
        var first = program.step(START);
        assertEquals(2, first.getCommandsCount());
        var a = first.getCommands(0);
        var b = first.getCommands(1);
        var state = first.getState();
        var command = a;
        var failure = failure(first, 0);
        if (index > 0) {
            var second = program.step(reply(state, a.getOperationId(), a.getArgument()));
            assertEquals(1, second.getCommandsCount());
            assertEquals(number(700), second.getCommands(0).getArgument());
            state = second.getState();
            assertEquals(b.getOperationId(), state.getCheckpoint().getAwaitedHandleId());
            command = b;
            failure = failure(first, 1);
            if (index == 2) {
                state = StepProgram.load(bytes).step(reply(state, b.getOperationId(), b.getArgument())).getState();
                command = second.getCommands(0);
                failure = failure(second, 0);
            }
        }
        var done = StepProgram.load(bytes).step(reply(state, command.getOperationId(), failure));
        assertEquals(failure, done.getState().getResult());
        assertEquals(0, done.getCommandsCount());
    }

    @Test
    void earlyCompletionDoesNotConsumeAnotherWait() throws IOException {
        var program = program("""
                type Item { label: String, n: Int }
                let item = Item(label: "abc", n: -2);
                let h = dispatch("item", item);
                let saved = now();
                await dispatch("gate", 1);
                (item.n & saved & now() & (await h));
                """);
        var start = program.step(START);
        var gate = start.getCommands(1).getOperationId();
        assertEquals(gate, start.getState().getCheckpoint().getAwaitedHandleId());
        assertEquals("Item", start.getCommands(0).getArgument().getRecordValue().getTypeName());
        var early = program.step(reply(start.getState(), start.getCommands(0).getOperationId(), number(7)));
        assertTrue(early.getState().hasCheckpoint());
        assertEquals(gate, early.getState().getCheckpoint().getAwaitedHandleId());
        var done = program.step(reply(early.getState(), gate, number(1)).toBuilder().setNowMillis(789).build());
        var values = done.getState().getResult().getProductValue();
        var triple = values.getComponents(0).getProductValue();
        var first = triple.getComponents(0).getProductValue();
        assertEquals(number(-2), first.getComponents(0));
        assertEquals(123, first.getComponents(1).getTimestampMillis());
        assertEquals(789, triple.getComponents(1).getTimestampMillis());
        assertEquals(number(7), values.getComponents(1));
    }

    @Test
    void deliversUnawaitedWorkOnceEvenOnCompletion() throws IOException {
        var program = program("dispatch(\"notify\", 8); 7;");
        var done = program.step(START);
        assertEquals(number(7), done.getState().getResult());
        assertEquals(1, done.getCommandsCount());
        var late = program.step(reply(done.getState(), done.getCommands(0).getOperationId(), number(42)));
        assertEquals(done.getState().getResult(), late.getState().getResult());
        assertEquals(0, late.getCommandsCount());
        assertEquals(1, late.getState().getOperationsCount());
        var operation = late.getState().getOperations(0);
        assertTrue(StepProgram.matchesCommand(operation, done.getCommands(0)));
        assertFalse(operation.getCommand().hasArgument());
        assertEquals(1, operation.getResolutionOrder());
        assertFalse(operation.getFailed());
        assertEquals(32, operation.getReplyDigest().size());
        var reloaded = StepState.parseFrom(late.getState().toByteArray());
        program.validate(reloaded);
        var id = operation.getCommand().getOperationId();
        assertEquals(late.toBuilder().clearSettledActions().build(), program.step(reply(reloaded, id, number(42))));
        assertRejected(REJECTED_COMPLETION, program, reply(reloaded, id, number(0)));
    }

    @Test
    void rejectsWrongModuleInvalidEventsAndNonPortableValues() throws IOException {
        var bytes = StepProgram.compile("await dispatch(\"load\", 1);");
        var program = StepProgram.load(bytes);
        var state = program.step(START).getState();
        var id = state.getCheckpoint().getAwaitedHandleId();
        var other = program("(await dispatch(\"load\", 1)) + 1;");
        assertRejected(WRONG_MODULE, other, reply(state, id, number(3)));
        assertRejected(INVALID_REQUEST, program, StepRequest.getDefaultInstance());
        assertRejected(INVALID_REQUEST, program, START.toBuilder().setState(state).build());
        assertRejected(REJECTED_COMPLETION, program, reply(state, "unknown", number(1)));
        assertRejected(INVALID_REQUEST, program, reply(state, id, LocalValue.getDefaultInstance()));
        assertRejected(INVALID_REQUEST, program, reply(state, id, LocalValue.newBuilder().setAwaitableRef(id).build()));
        var resumed = program.step(StepRequest.newBuilder()
                .setState(state).setResume(Continue.getDefaultInstance()).build());
        assertEquals(state, resumed.getState());
        assertEquals(0, resumed.getCommandsCount());
        var corrupt = state.toBuilder();
        corrupt.getCheckpointBuilder().clearFrames();
        assertRejected(INVALID_REQUEST, program, reply(corrupt.build(), id, number(1)));
        assertEquals(INVALID_REQUEST, assertThrows(StepException.class, () -> program.step(new byte[]{1})).kind());
        assertEquals(TOO_LARGE, assertThrows(StepException.class,
                () -> program.step(new byte[StepProgram.MAX_REQUEST_BYTES + 1])).kind());
        assertThrows(IOException.class, () -> StepProgram.load(Arrays.copyOf(bytes, bytes.length - 1)));
        assertThrows(ReLangTypeCheckException.class, () -> StepProgram.compile("dispatch(1, 2);"));
    }

    @Test
    void keepsTheHostClockAndListBindingsAcrossSteps() throws IOException {
        var program = program("""
                let xs = [1, 2];
                let first = dispatch("first", xs);
                await first;
                await dispatch("second", xs);
                first.resolvedAt();
                """);
        var first = program.step(START);
        var next = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), number(1)));
        assertEquals(first.getCommands(0).getArgument(), next.getCommands(0).getArgument());
        var done = program.step(reply(next.getState(), next.getCommands(0).getOperationId(), number(2)));
        assertEquals(456, done.getState().getResult().getTimestampMillis());
    }

    @Test
    void rejectsManagedOperationsWithoutAStepEvent() {
        assertThrows(IllegalArgumentException.class, () -> StepProgram.compile("await request(\"a\", 1, 1, 1s);"));
    }

    @Test
    void rejectsManagedOperationsInsideLoops() {
        for (var operation : List.of("request(\"a\", 1, 1, 1s)")) {
            for (var loop : List.of("for i in 0..3 { %s }", "while (true) { %s }",
                    "for i in 0..3 { for j in 0..3 { if (j == 1) { %s } } }")) {
                var source = loop.formatted("let x = await " + operation + ";") + "; 1;";
                assertThrows(IllegalArgumentException.class, () -> StepProgram.compile(source), source);
            }
        }
    }

    @Test
    void failedActionsStayReadableInAnnotatedBindings() throws IOException {
        var program = program("""
                let n: Int | Failure = await dispatch("A", 1);
                let m = await dispatch("B", 2);
                3;
                """);
        var first = program.step(START);
        var failure = failure(first, 0);
        var second = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), failure));
        var done = program.step(reply(second.getState(), second.getCommands(0).getOperationId(), number(1)));
        assertEquals(number(3), done.getState().getResult());
    }

    @Test
    void combinesBooleanRepliesOfUnknownType() throws IOException {
        var program = program("(await dispatch(\"a\", 1)) and (await dispatch(\"b\", 2));");
        var yes = LocalValue.newBuilder().setBoolValue(true).build();
        var first = program.step(START);
        var second = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), yes));
        var done = program.step(reply(second.getState(), second.getCommands(0).getOperationId(), yes));
        assertEquals(yes, done.getState().getResult());
    }

    @Test
    void combinesOpaqueHandleChainsOnceAndPreservesGroupedBooleans() throws IOException {
        var program = program("""
                var a = await dispatch("input", 1)
                var b = a
                a = dispatch("a", 1)
                b = dispatch("b", 2)
                await (a and b and b)
                """);
        var first = program.step(START);
        var waiting = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), number(1)));
        assertEquals(1, waiting.getState().getJoinsCount());
        var a = waiting.getCommands(0).getOperationId();
        var b = waiting.getCommands(1).getOperationId();
        assertEquals(List.of(a, b, b), waiting.getState().getJoins(0).getChildrenList());
        var early = program.step(reply(waiting.getState(), b, number(2)));
        var done = program.step(reply(early.getState(), a, number(1)));
        assertEquals("((1 & 2) & 2)", StateValueCodec.fromProto(done.getState().getResult(), null).toString());

        var bool = program("""
                let a = await dispatch("a", 1)
                let b = await dispatch("b", 2)
                ((a or b) or (a or b)) and a and (await dispatch("skipped", 3))
                """);
        var left = bool.step(START);
        var right = bool.step(reply(left.getState(), left.getCommands(0).getOperationId(),
                LocalValue.newBuilder().setBoolValue(false).build()));
        var closed = bool.step(reply(right.getState(), right.getCommands(0).getOperationId(),
                LocalValue.newBuilder().setBoolValue(true).build()));
        assertEquals(0, closed.getCommandsCount());
        assertEquals(LocalValue.newBuilder().setBoolValue(false).build(), closed.getState().getResult());
    }

    @Test
    void shortCircuitsBooleanReplyWithoutStartingARace() throws IOException {
        var program = program("let a = await dispatch(\"a\", 1); a or (await dispatch(\"b\", 2));");
        var first = program.step(START);
        var yes = LocalValue.newBuilder().setBoolValue(true).build();
        var done = program.step(reply(first.getState(), first.getCommands(0).getOperationId(), yes));
        assertEquals(yes, done.getState().getResult());
        assertEquals(0, done.getCommandsCount());
    }

    @Test
    void resolvedPagesLeaveOnlyDigestEvidenceAcrossLargeDispatches() throws IOException {
        var program = program("""
                var n = 0;
                let page = await dispatch("load", 0);
                while (n < 256) { let r = await dispatch("put", page); n = n + 1; }
                n;
                """);
        var load = program.step(START);
        var page = bytes(64 * 1024);
        var response = program.step(reply(load.getState(), load.getCommands(0).getOperationId(), page));
        var firstPut = response.getCommands(0);
        int largest = 0;
        for (int i = 0; i < 256; i++) {
            var command = response.getCommands(0);
            assertEquals(page, command.getArgument());
            largest = Math.max(largest, response.getState().getSerializedSize());
            response = program.step(reply(response.getState(), command.getOperationId(), number(i)));
        }
        // One live page, one pending argument, and compact evidence for 256 operations.
        assertTrue(largest < 3 * 64 * 1024);
        var done = response.getState();
        assertEquals(number(256), done.getResult());
        assertEquals(257, done.getOperationsCount());
        var compacted = done.getOperations(1);
        assertFalse(compacted.getCommand().hasArgument());
        assertEquals(StepProgram.replyDigest(page), compacted.getArgumentDigest());
        assertTrue(StepProgram.matchesCommand(compacted, firstPut));
        assertFalse(StepProgram.matchesCommand(compacted, firstPut.toBuilder().setArgument(number(0)).build()));
        assertFalse(StepProgram.matchesCommand(compacted, firstPut.toBuilder().setAction("other").build()));
        assertFalse(StepProgram.matchesCommand(compacted, compacted.getCommand()));
        assertEquals(response.toBuilder().clearSettledActions().build(), program.step(reply(done, firstPut.getOperationId(), number(0))));
        assertRejected(REJECTED_COMPLETION, program, reply(done, firstPut.getOperationId(), number(1)));
    }

    @Test
    void repeatedEventsRetainOnlyTheLiveHandleAndKeepOperationEvidence() throws IOException {
        var program = program("""
                var n = 0;
                while (n < 1001) { n = n + (await dispatch("next", n)); }
                n;
                """);
        var response = program.step(START);
        int startSize = response.getState().getCheckpoint().getSerializedSize();
        for (int i = 0; i < 1001; i++) {
            var state = response.getState();
            assertEquals(1, response.getCommandsCount());
            assertEquals(1, state.getCheckpoint().getAwaitablesCount());
            assertEquals(number(i), response.getCommands(0).getArgument());
            // The continuation stays bounded. Durable intent and reply evidence grow separately.
            assertTrue(state.getCheckpoint().getSerializedSize() <= startSize + 4);
            assertEquals(i + 1, state.getOperationsCount());
            assertEquals(i, state.getOperations(i).getOrdinal());
            assertEquals(i, state.getResolutionCount());
            if (i != 0) assertEquals(i, state.getOperations(i - 1).getResolutionOrder());
            response = program.step(reply(state, response.getCommands(0).getOperationId(), number(1)));
        }
        assertEquals(number(1001), response.getState().getResult());
    }
}
