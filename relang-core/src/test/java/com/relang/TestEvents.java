package com.relang;

import com.relang.nodes.SuspendedResult;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Value;

import static org.junit.jupiter.api.Assertions.*;

/** Drive one external event at a time in interpreter fixtures. */
public final class TestEvents {
    private TestEvents() {}

    public static SuspendedResult fireTimer(SuspendedResult wait) {
        assertTrue(wait.state().getAwaitableTable().fireDue(), "Expected an overdue timer");
        return wait;
    }

    public static Value echo(Context context, String source, int replies) {
        var result = context.eval("relang", source);
        for (int i = 0; i < replies; i++) {
            assertTrue(result.isHostObject(), "Expected an echo request");
            var wait = assertInstanceOf(SuspendedResult.class, result.asHostObject());
            var request = wait.state().getAwaitableTable().getAll().values().stream()
                    .filter(h -> h.isPending() && "echo".equals(h.operation().name()))
                    .findFirst().orElseThrow();
            request.resolve(request.operation().argument());
            context.getPolyglotBindings().putMember("resumeState", wait);
            try {
                result = context.eval("relang", source);
            } finally {
                context.getPolyglotBindings().removeMember("resumeState");
            }
        }
        assertFalse(result.isHostObject() && result.asHostObject() instanceof SuspendedResult,
                "Unexpected suspension after the last reply");
        return result;
    }
}
