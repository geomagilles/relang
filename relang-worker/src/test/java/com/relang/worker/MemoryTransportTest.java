package com.relang.worker;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class MemoryTransportTest extends TransportContract {
    @Override
    MemoryTransport open() {
        return new MemoryTransport(1);
    }

    @Test
    void retryReordersAttemptsAndExpiredConsumerCannotSettleReclaimedWork() throws IOException {
        try (var transport = open()) {
            var a = event("job", "A");
            var b = event("job", "B");
            transport.publish("job", a);
            transport.publish("job", b);
            var original = receive(transport);
            assertEquals(a, original.frame());
            assertTrue(transport.poll(Duration.ZERO).isEmpty(), "In-flight limit must hold");
            original.retry();
            var next = receive(transport);
            assertEquals(b, next.frame());
            next.ack();

            var unacknowledged = receive(transport);
            assertEquals(a, unacknowledged.frame());
            transport.expire();
            var reclaimed = receive(transport);
            assertEquals(a, reclaimed.frame());
            assertThrows(IOException.class, unacknowledged::ack);
            assertThrows(IOException.class, unacknowledged::retry);
            assertTrue(transport.poll(Duration.ZERO).isEmpty());
            reclaimed.ack();
            var sent = event("other", "C");
            transport.publish("other", sent);
            var last = receive(transport);
            assertEquals(sent, last.frame());
            last.ack();
            assertTrue(transport.poll(Duration.ZERO).isEmpty());
        }
    }

    @Test
    void rejectsInvalidCapacityAndWorkAfterClose() throws IOException {
        assertThrows(IllegalArgumentException.class, () -> new MemoryTransport(0));
        var transport = open();
        transport.close();
        assertThrows(IOException.class, () -> transport.publish("job", event("job", "A")));
        assertThrows(IOException.class, () -> transport.poll(Duration.ZERO));
    }
}
