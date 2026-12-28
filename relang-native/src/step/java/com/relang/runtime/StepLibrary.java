package com.relang.runtime;

import com.relang.RuntimeIdentity;
import com.relang.bytecode.StepException;
import com.relang.bytecode.StepProgram;
import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.type.CCharPointer;
import org.graalvm.nativeimage.c.type.CTypeConversion;
import org.graalvm.word.WordFactory;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** One runner thread per isolate. Module handles live only within the isolate. */
public final class StepLibrary {
    // Frozen by --initialize-at-build-time. The version labels a build, the runner pins its digest.
    private static final byte[] VERSION = System.getProperty("relang.runtime.version")
            .getBytes(StandardCharsets.UTF_8);
    private static final byte[] SEMANTICS = RuntimeIdentity.VERSION.getBytes(StandardCharsets.UTF_8);
    private static final Map<Long, StepProgram> loaded = new HashMap<>();
    private static long next = 1;
    private static final byte[] NO_ERROR = new byte[0];
    private static byte[] lastError = NO_ERROR;

    private static final int MAX_MODULE_BYTES = 16 * 1024 * 1024;

    private StepLibrary() {}

    @CEntryPoint(name = "relang_abi_version")
    public static int abiVersion(IsolateThread thread) {
        return 1;
    }

    /** UTF-8 bytes without a terminating NUL. The caller owns the buffer. */
    @CEntryPoint(name = "relang_runtime_version")
    public static int runtimeVersion(IsolateThread thread, CCharPointer output, int capacity) {
        return write(VERSION, output, capacity);
    }

    /** The build identity belongs to this library, independent of any host-side compiler. */
    @CEntryPoint(name = "relang_runtime_semantics")
    public static int runtimeSemantics(IsolateThread thread, CCharPointer output, int capacity) {
        return write(SEMANTICS, output, capacity);
    }

    /** UTF-8 message of the last load, validation or step, empty after a success. */
    @CEntryPoint(name = "relang_last_error")
    public static int lastError(IsolateThread thread, CCharPointer output, int capacity) {
        return write(lastError, output, capacity);
    }

    private static int write(byte[] bytes, CCharPointer output, int capacity) {
        if (output.isNonNull() && capacity >= bytes.length) {
            CTypeConversion.asByteBuffer(output, bytes.length).put(bytes);
        }
        return bytes.length;
    }

    private static void failed(Throwable problem) {
        var message = problem.getMessage() == null ? problem.toString() : problem.getMessage();
        lastError = message.getBytes(StandardCharsets.UTF_8);
    }

    private static int code(StepException.Kind kind) {
        return switch (kind) {
            case INVALID_REQUEST -> -2;
            case WRONG_MODULE -> -3;
            case PROGRAM_FAILED -> -4;
            case REJECTED_COMPLETION -> -5;
            case TOO_LARGE -> -6;
        };
    }

    static StepProgram lookup(long handle) {
        return loaded.get(handle);
    }

    private static byte[] copy(CCharPointer data, int length) {
        var bytes = new byte[length];
        CTypeConversion.asByteBuffer(data, length).get(bytes);
        return bytes;
    }

    @CEntryPoint(name = "relang_load")
    public static long load(IsolateThread thread, CCharPointer bytes, int length) {
        lastError = NO_ERROR;
        try {
            if (length <= 0 || length > MAX_MODULE_BYTES || bytes.isNull()) {
                throw new IllegalArgumentException("Expected a module of 1 to " + MAX_MODULE_BYTES + " bytes");
            }
            var module = StepProgram.load(copy(bytes, length));
            var handle = next++;
            loaded.put(handle, module);
            return handle;
        } catch (Throwable problem) {
            failed(problem);
            return -1;
        }
    }

    @CEntryPoint(name = "relang_unload")
    public static int unload(IsolateThread thread, long handle) {
        return loaded.remove(handle) == null ? -1 : 0;
    }

    /**
     * StepRequest -> StepResponse, or a negative code from the README.
     * A short buffer returns the required length without writing.
     */
    @CEntryPoint(name = "relang_step")
    public static int step(IsolateThread thread, long handle, CCharPointer input, int length,
                           CCharPointer output, int capacity) {
        return process(handle, input, length, output, capacity, false);
    }

    /** Validate a saved StepState without requiring an event or executing guest code. */
    @CEntryPoint(name = "relang_validate")
    public static int validate(IsolateThread thread, long handle, CCharPointer input, int length) {
        return process(handle, input, length, WordFactory.nullPointer(), 0, true);
    }

    private static int process(long handle, CCharPointer input, int length, CCharPointer output, int capacity,
                               boolean validateOnly) {
        lastError = NO_ERROR;
        try {
            var module = lookup(handle);
            if (module == null) {
                failed(new IllegalArgumentException("Unknown module handle"));
                return -1;
            }
            int limit = validateOnly ? StepProgram.MAX_STATE_BYTES : StepProgram.MAX_REQUEST_BYTES;
            var kind = validateOnly ? "step state" : "step request";
            if (length > limit) {
                failed(new IllegalArgumentException("Oversized " + kind + ", limit " + limit + " bytes"));
                return code(StepException.Kind.TOO_LARGE);
            }
            if (length <= 0 || input.isNull()) {
                failed(new IllegalArgumentException("Missing " + kind));
                return code(StepException.Kind.INVALID_REQUEST);
            }
            var bytes = copy(input, length);
            if (validateOnly) {
                module.validate(bytes);
                return 0;
            }
            return write(module.step(bytes), output, capacity);
        } catch (StepException problem) {
            failed(problem);
            return code(problem.kind());
        } catch (Throwable problem) {
            // No Java exception may escape a C entry point.
            failed(problem);
            return -7;
        }
    }
}
