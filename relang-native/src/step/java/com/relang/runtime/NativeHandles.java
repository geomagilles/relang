package com.relang.runtime;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Isolate-local handle tables, confined to the same attached platform thread. */
final class NativeHandles<T> {
    private static final long RUNNER_BIT = 1L << 62;
    private static final long MASK = RUNNER_BIT - 1;
    private static Thread owner;

    private final Map<Long, T> entries = new HashMap<>();
    private final long kind;
    private long seed;
    private long issued;

    NativeHandles(boolean runner) {
        kind = runner ? RUNNER_BIT : 0;
    }

    static synchronized boolean ownsThread() {
        var current = Thread.currentThread();
        if (owner == null) owner = current;
        return owner == current;
    }

    long add(T entry) {
        // Choose the starting point at run time, independently in every isolate.
        // Never wrap to a previously issued handle, even after it has been closed.
        if (issued == 0) seed = UUID.randomUUID().getLeastSignificantBits() & MASK;
        if (issued == MASK) throw new IllegalStateException("Handle space exhausted");
        long id = kind | (1 + (seed + issued++) % MASK);
        entries.put(id, entry);
        return id;
    }

    T get(long id) {
        return ownsThread() ? entries.get(id) : null;
    }

    boolean remove(long id) {
        return ownsThread() && entries.remove(id) != null;
    }
}
