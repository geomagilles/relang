package com.relang.worker;

import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Run each case on an isolated destination, with a publisher and consumer ready before the first send. */
abstract class TransportContract {
    abstract Transport open() throws Exception;

    static ByteString event(String execution, String id) {
        return new Envelope(Envelope.Kind.EVENT, execution, id, "op",
                ByteString.copyFrom(new byte[]{0, -1, 42})).encode();
    }

    static Transport.Delivery receive(Transport transport) throws IOException {
        var deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        do {
            var delivery = transport.poll(Duration.ofMillis(500));
            if (delivery.isPresent()) return delivery.get();
        } while (System.nanoTime() < deadline);
        return fail("Timed out waiting for a delivery");
    }

    @Test
    void preservesDistinctEventsAndDuplicatePublicationsAcrossExecutions() throws Exception {
        try (var transport = open()) {
            var a = event("job", "A");
            var b = event("job", "B");
            var other = event("other", "A");
            transport.publish("job", a);
            transport.publish("job", a);
            transport.publish("job", b);
            transport.publish("other", other);
            var expected = new ArrayList<>(List.of(a, a, b, other));
            while (!expected.isEmpty()) {
                var delivery = receive(transport);
                assertTrue(expected.remove(delivery.frame()), "Unexpected frame or changed identity");
                delivery.ack();
            }
        }
    }

    @Test
    void retryKeepsBytesAndFencesThePreviousAttempt() throws Exception {
        try (var transport = open()) {
            var command = new Envelope(Envelope.Kind.COMMAND, "job", "cmd", "operation",
                    ByteString.copyFromUtf8("payload")).encode();
            transport.publish("job", command);
            var first = receive(transport);
            assertEquals(command, first.frame());
            first.retry();
            var second = receive(transport);
            assertEquals(command, second.frame());
            assertThrows(IOException.class, first::ack);
            assertThrows(IOException.class, first::retry);
            second.retry();
            assertThrows(IOException.class, second::retry);
            var third = receive(transport);
            assertEquals(command, third.frame());
            third.ack();
        }
    }

    @Test
    void preservesMalformedBytesForHostQuarantine() throws Exception {
        try (var transport = open()) {
            var poison = ByteString.copyFrom(new byte[]{0, -1});
            transport.publish("job", poison);
            var delivery = receive(transport);
            assertEquals(poison, delivery.frame());
            delivery.retry();
            var repeated = receive(transport);
            assertEquals(poison, repeated.frame());
            repeated.ack();
        }
    }

    @Test
    void shutdownFencesAnOutstandingDelivery() throws Exception {
        Transport.Delivery outstanding;
        try (var transport = open()) {
            transport.publish("job", event("job", "A"));
            outstanding = receive(transport);
        }
        assertThrows(IOException.class, outstanding::ack);
        assertThrows(IOException.class, outstanding::retry);
    }
}
