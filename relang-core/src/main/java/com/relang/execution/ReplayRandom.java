package com.relang.execution;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** RFC 027. A reproducible sample in [0, 1) indexed by execution and logical draw position. */
public final class ReplayRandom {
    private ReplayRandom() {}

    public static double draw(String executionId, long position) {
        if (position < 0) throw new IllegalArgumentException("Negative random position");
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            hash.update(executionId.getBytes(StandardCharsets.UTF_8));
            var digest = hash.digest(ByteBuffer.allocate(Long.BYTES).putLong(position).array());
            return (ByteBuffer.wrap(digest).getLong() >>> 11) * 0x1.0p-53;
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
