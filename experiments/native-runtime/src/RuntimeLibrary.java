package com.relang.bytecode;

import com.oracle.truffle.api.bytecode.ContinuationResult;
import com.relang.nodes.ResumableState;
import com.relang.nodes.ReLangBytes;
import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.type.CCharPointer;
import org.graalvm.nativeimage.c.type.CTypeConversion;
import org.graalvm.word.WordFactory;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Trusted modules, one attached runner thread. Module handles live only within the isolate. */
public final class RuntimeLibrary {
    private static final Map<Long, ModuleFile> loaded = new HashMap<>();
    private static long next = 1;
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

    @CEntryPoint(name = "relang_load")
    public static long load(IsolateThread thread, CCharPointer bytes, int length) {
        try {
            var module = ModuleFile.decode(copy(bytes, length));
            var handle = next++;
            loaded.put(handle, module);
            return handle;
        } catch (Throwable problem) {
            System.err.println("Module rejected: " + problem);
            return -1;
        }
    }

    @CEntryPoint(name = "relang_unload")
    public static int unload(IsolateThread thread, long handle) {
        return loaded.remove(handle) == null ? -1 : 0;
    }

    // Reply tag 0 = final signed int64. Tag 1 = 36 ASCII UUID bytes followed by a Protobuf snapshot.
    @CEntryPoint(name = "relang_step")
    public static int step(IsolateThread thread, long handle, CCharPointer input, int length,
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
            var module = loaded.get(handle);
            if (module == null) return -1;
            var execution = new BytecodeProgram(module);
            ResumableState state;
            Object result;
            if (length == 0 && input.isNull() && opId.isNull()) {
                state = new ResumableState();
                result = execution.start();
            } else {
                if (PROFILE) copyStart = System.nanoTime();
                var inputBytes = copy(input, length);
                if (PROFILE) decodeStart = System.nanoTime();
                state = ResumableState.fromProtoBytes(inputBytes);
                if (PROFILE) decodeEnd = System.nanoTime();
                if (!module.id().equals(state.getSourceHash())) return -2;
                if (opId.isNull() || !CTypeConversion.utf8ToJavaString(opId).equals(state.getAwaitedHandleId())) return -3;
                Object reply = bodyLength < 0 ? Long.valueOf(answer)
                        : new ReLangBytes(bodyLength == 0 ? new byte[0] : copy(body, bodyLength));
                if (PROFILE) replyReady = System.nanoTime();
                result = execution.resume(state, reply);
            }
            byte[] data;
            if (result instanceof ContinuationResult pending) {
                var suspended = execution.capture(pending, state);
                var id = suspended.getAwaitedHandleId().getBytes(StandardCharsets.US_ASCII);
                if (id.length != 36) return -4;
                if (PROFILE) encodeStart = System.nanoTime();
                var snapshot = suspended.toProtoBytes();
                if (PROFILE) encodeEnd = System.nanoTime();
                data = ByteBuffer.allocate(37 + snapshot.length).put((byte) 1).put(id).put(snapshot).array();
            } else {
                data = ByteBuffer.allocate(9).put((byte) 0).putLong((Long) result).array();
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
