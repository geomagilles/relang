package com.relang.worker;

import com.google.protobuf.ByteString;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;

/** A single destination in one deployment. Each poll transfers one delivery attempt. */
public interface Transport extends AutoCloseable {
    /** Return after confirmation. A failure may mean the confirmation was lost. */
    void publish(String executionId, ByteString frame) throws IOException;

    /** Return empty on timeout, contention or when all in-flight slots are occupied. */
    Optional<Delivery> poll(Duration timeout) throws IOException;

    /** Stop polling and release unsettled deliveries for redelivery, possibly at lease expiry. */
    @Override
    void close() throws IOException;

    /** An attempt is single-use, even if a settlement fails with uncertain outcome. */
    interface Delivery {
        ByteString frame();

        /** Only after the application has durably retained this input. */
        void ack() throws IOException;

        void retry() throws IOException;
    }
}
