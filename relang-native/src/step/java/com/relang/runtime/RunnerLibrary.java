package com.relang.runtime;

import com.relang.nodes.RunnerSession;
import org.graalvm.nativeimage.IsolateThread;
import org.graalvm.nativeimage.c.function.CEntryPoint;
import org.graalvm.nativeimage.c.type.CCharPointer;

import java.nio.charset.StandardCharsets;

/** Managed ABI 3. Caller memory is only accessed for the duration of a call. */
public final class RunnerLibrary {
    private static final int MAX_INPUT = 16 * 1024 * 1024;
    private static final byte[] EMPTY = new byte[0];
    private static final ThreadLocal<byte[]> errors = ThreadLocal.withInitial(() -> EMPTY);
    private static final NativeHandles<RunnerLibrary> sessions = new NativeHandles<>(true);

    private final RunnerSession session;
    private byte[] result = EMPTY;

    private RunnerLibrary(RunnerSession session) {
        this.session = session;
    }

    private static int fail(int code, String message) {
        errors.set(message.getBytes(StandardCharsets.UTF_8));
        return code;
    }

    private static int fail(Throwable problem) {
        if (problem instanceof RunnerSession.Fault fault) {
            var message = fault.getMessage();
            return fail(fault.code(), message == null ? "Runner operation failed" : message);
        }
        // The operation may have committed before a storage or serialization failure.
        return fail(-5, "Indeterminate runner operation. Check status and recover before retrying.");
    }

    private static boolean invalid(CCharPointer input, int length) {
        return input.isNull() || length <= 0 || length > MAX_INPUT;
    }

    @CEntryPoint(name = "relang_runner_abi_version")
    public static int abiVersion(IsolateThread thread) {
        return NativeHandles.ownsThread() ? 3 : fail(-1, "Wrong isolate owner thread");
    }

    @CEntryPoint(name = "relang_runner_open")
    public static long open(IsolateThread thread, CCharPointer bytes, int length) {
        try {
            if (!NativeHandles.ownsThread()) return fail(-1, "Wrong isolate owner thread");
            if (invalid(bytes, length)) return fail(-2, "Expected 1 to 16777216 input bytes");
            var input = StepLibrary.copy(bytes, length);
            var session = RunnerSession.open(input);
            long id = sessions.add(new RunnerLibrary(session));
            errors.set(EMPTY);
            return id;
        } catch (Throwable problem) {
            return fail(problem);
        }
    }

    @CEntryPoint(name = "relang_runner_call")
    public static int call(IsolateThread thread, long handle, CCharPointer bytes, int length) {
        try {
            var runner = sessions.get(handle);
            if (runner == null) return fail(-1, "Unknown runner handle or wrong owner thread");
            runner.result = EMPTY;
            if (invalid(bytes, length)) return fail(-2, "Expected 1 to 16777216 input bytes");
            runner.result = runner.session.call(StepLibrary.copy(bytes, length));
            errors.set(EMPTY);
            return 0;
        } catch (Throwable problem) {
            return fail(problem);
        }
    }

    @CEntryPoint(name = "relang_runner_result")
    public static int result(IsolateThread thread, long handle, CCharPointer output, int capacity) {
        try {
            var runner = sessions.get(handle);
            if (runner == null) return fail(-1, "Unknown runner handle or wrong owner thread");
            return StepLibrary.write(runner.result, output, capacity);
        } catch (Throwable problem) {
            return fail(problem);
        }
    }

    @CEntryPoint(name = "relang_runner_close")
    public static int close(IsolateThread thread, long handle) {
        try {
            if (!sessions.remove(handle)) return fail(-1, "Unknown runner handle or wrong owner thread");
            errors.set(EMPTY);
            return 0;
        } catch (Throwable problem) {
            return fail(problem);
        }
    }

    @CEntryPoint(name = "relang_runner_last_error")
    public static int lastError(IsolateThread thread, CCharPointer output, int capacity) {
        try {
            return StepLibrary.write(errors.get(), output, capacity);
        } catch (Throwable problem) {
            return -5;
        }
    }
}
