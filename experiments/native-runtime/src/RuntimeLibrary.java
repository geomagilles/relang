package com.relang.runtime;

import com.google.protobuf.ByteString;
import com.relang.proto.ResumableStateProtos.LocalValue;
import com.relang.proto.StepProtos.Completion;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.StepState;
import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.type.CCharPointer;
import org.graalvm.nativeimage.c.type.CTypeConversion;
import org.graalvm.word.WordFactory;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Benchmark adapters for the original single-wait examples. */
public final class RuntimeLibrary {
    private static final String VARIANT = System.getProperty("relang.benchmark.variant", "reference");
    private static final boolean PROFILE = VARIANT.equals("profile");
    private static final boolean BULK = VARIANT.equals("bulk");
    private static long copyStart, decodeStart, decodeEnd, replyReady, encodeStart, encodeEnd, outputEnd;

    @CEntryPoint(name = "relang_phase")
    public static long phase(IsolateThread thread, int n) {
        if (!PROFILE) return -1;
        return switch (n) {
            case 0 -> decodeStart - copyStart;
            case 1 -> decodeEnd - decodeStart;
            case 2 -> encodeStart - replyReady;
            case 3 -> encodeEnd - encodeStart;
            case 4 -> outputEnd - encodeEnd;
            case 5 -> replyReady - decodeEnd;
            default -> -1;
        };
    }

    @CEntryPoint(name = "relang_variant")
    public static int variant(IsolateThread thread) {
        return PROFILE ? 2 : BULK ? 1 : 0;
    }

    private static byte[] copy(CCharPointer data, int length) {
        if (length <= 0 || length > 16 * 1024 * 1024 || data.isNull()) {
            throw new IllegalArgumentException("Invalid input length");
        }
        var bytes = new byte[length];
        if (BULK) {
            CTypeConversion.asByteBuffer(data, length).get(bytes);
        } else {
            for (int i = 0; i < length; i++) bytes[i] = data.read(i);
        }
        return bytes;
    }

    // Reply tag 0 = final signed int64. Tag 1 = 36 ASCII UUID bytes followed by a Protobuf snapshot.
    @CEntryPoint(name = "relang_step_long")
    public static int stepLong(IsolateThread thread, long handle, CCharPointer input, int length,
                           CCharPointer opId, long answer, CCharPointer output, int capacity) {
        return run(handle, input, length, opId, answer, WordFactory.nullPointer(), -1, output, capacity);
    }

    /** Resume with a raw HTTP entity. The original integer API is unchanged. */
    @CEntryPoint(name = "relang_step_bytes")
    public static int stepBytes(IsolateThread thread, long handle, CCharPointer input, int length,
                                CCharPointer opId, CCharPointer body, int bodyLength,
                                CCharPointer output, int capacity) {
        if (length <= 0 || bodyLength < 0 || bodyLength > 16 * 1024 * 1024 ||
                (bodyLength > 0 && body.isNull())) return -4;
        return run(handle, input, length, opId, 0, body, bodyLength, output, capacity);
    }

    private static int run(long handle, CCharPointer input, int length, CCharPointer opId,
                           long answer, CCharPointer body, int bodyLength,
                           CCharPointer output, int capacity) {
        try {
            var module = StepLibrary.lookup(handle);
            if (module == null) return -1;
            var request = StepRequest.newBuilder();
            if (length == 0 && input.isNull() && opId.isNull()) {
                request.setStart(UUID.randomUUID().toString());
            } else {
                if (PROFILE) copyStart = System.nanoTime();
                var inputBytes = copy(input, length);
                if (PROFILE) decodeStart = System.nanoTime();
                var state = StepState.parseFrom(inputBytes);
                if (PROFILE) decodeEnd = System.nanoTime();
                if (!module.id().equals(state.getModuleId())) return -2;
                if (opId.isNull() || !CTypeConversion.utf8ToJavaString(opId)
                        .equals(state.getCheckpoint().getAwaitedHandleId())) return -3;
                var reply = LocalValue.newBuilder();
                if (bodyLength < 0) reply.setLongValue(answer);
                else reply.setBytesValue(bodyLength == 0 ? ByteString.EMPTY : ByteString.copyFrom(copy(body, bodyLength)));
                request.setState(state).setCompletion(Completion.newBuilder()
                        .setOperationId(state.getCheckpoint().getAwaitedHandleId()).setValue(reply));
                if (PROFILE) replyReady = System.nanoTime();
            }
            var response = module.step(request.build());
            var nextState = response.getState();
            byte[] data;
            if (nextState.hasCheckpoint()) {
                var awaited = nextState.getCheckpoint().getAwaitedHandleId();
                if (response.getCommandsCount() != 1) return -4;
                var command = response.getCommands(0);
                if (!command.getOperationId().equals(awaited) || !command.getArgument().hasLongValue()) return -4;
                var argument = command.getArgument().getLongValue();
                var ordinal = nextState.getNextOperation() - 1;
                boolean valid = switch (command.getAction()) {
                    case "quote" -> ordinal == 0 && (argument == 3 || argument == 4);
                    case "tax" -> ordinal == 1;
                    case "body" -> ordinal == 0 && argument == 0;
                    case "advance" -> ordinal > 0 && argument == ordinal;
                    default -> false;
                };
                if (!valid) return -4;
                var id = awaited.getBytes(StandardCharsets.US_ASCII);
                if (id.length != 36) return -4;
                if (PROFILE) encodeStart = System.nanoTime();
                var snapshot = nextState.toByteArray();
                if (PROFILE) encodeEnd = System.nanoTime();
                data = ByteBuffer.allocate(37 + snapshot.length).put((byte) 1).put(id).put(snapshot).array();
            } else {
                if (response.getCommandsCount() != 0 || !nextState.getResult().hasLongValue()) return -4;
                data = ByteBuffer.allocate(9).put((byte) 0).putLong(nextState.getResult().getLongValue()).array();
            }
            if (capacity < data.length || output.isNull()) return -5;
            if (BULK) {
                CTypeConversion.asByteBuffer(output, data.length).put(data);
            } else {
                for (int i = 0; i < data.length; i++) output.write(i, data[i]);
            }
            if (PROFILE) outputEnd = System.nanoTime();
            return data.length;
        } catch (Throwable problem) {
            problem.printStackTrace();
            return -4;
        }
    }
}
