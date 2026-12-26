package com.relang.runtime;

import com.relang.bytecode.StepProgram;
import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.type.CCharPointer;
import org.graalvm.nativeimage.c.type.CTypeConversion;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** One runner thread per isolate. Module handles live only within the isolate. */
public final class StepLibrary {
    // Frozen by --initialize-at-build-time. The version labels a build, the runner pins its digest.
    private static final byte[] VERSION = System.getProperty("relang.runtime.version")
            .getBytes(StandardCharsets.UTF_8);
    private static final Map<Long, StepProgram> loaded = new HashMap<>();
    private static long next = 1;

    private StepLibrary() {}

    @CEntryPoint(name = "relang_abi_version")
    public static int abiVersion(IsolateThread thread) {
        return 1;
    }

    /** UTF-8 bytes without a terminating NUL. The caller owns the buffer. */
    @CEntryPoint(name = "relang_runtime_version")
    public static int runtimeVersion(IsolateThread thread, CCharPointer output, int capacity) {
        if (output.isNonNull() && capacity >= VERSION.length) {
            CTypeConversion.asByteBuffer(output, VERSION.length).put(VERSION);
        }
        return VERSION.length;
    }

    static StepProgram lookup(long handle) {
        return loaded.get(handle);
    }

    private static byte[] copy(CCharPointer data, int length) {
        if (length <= 0 || length > 16 * 1024 * 1024 || data.isNull()) {
            throw new IllegalArgumentException("Invalid input length");
        }
        var bytes = new byte[length];
        CTypeConversion.asByteBuffer(data, length).get(bytes);
        return bytes;
    }

    @CEntryPoint(name = "relang_load")
    public static long load(IsolateThread thread, CCharPointer bytes, int length) {
        try {
            var module = StepProgram.load(copy(bytes, length));
            var handle = next++;
            loaded.put(handle, module);
            return handle;
        } catch (Throwable problem) {
            return -1;
        }
    }

    @CEntryPoint(name = "relang_unload")
    public static int unload(IsolateThread thread, long handle) {
        return loaded.remove(handle) == null ? -1 : 0;
    }

    /** StepRequest -> StepResponse. A short buffer returns the required length without writing. */
    @CEntryPoint(name = "relang_step")
    public static int step(IsolateThread thread, long handle, CCharPointer input, int length,
                           CCharPointer output, int capacity) {
        try {
            var module = lookup(handle);
            if (module == null) return -1;
            var response = module.step(copy(input, length));
            if (response.length > capacity || output.isNull()) return response.length;
            CTypeConversion.asByteBuffer(output, response.length).put(response);
            return response.length;
        } catch (Throwable problem) {
            // No Java exception may escape a C entry point.
            return -4;
        }
    }
}
