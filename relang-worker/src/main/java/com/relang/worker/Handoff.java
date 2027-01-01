package com.relang.worker;

import com.google.protobuf.ByteString;

import java.io.IOException;
import java.util.Objects;

/** Acknowledge only after the original bytes have reached durable storage. */
public final class Handoff {
    private Handoff() {}

    public interface Sink {
        /** Return on durable acceptance or identical replay. Throw Conflict on changed identity bytes. */
        void accept(Envelope input) throws IOException;
        void quarantine(ByteString frame, String reason) throws IOException;
    }

    public static final class Conflict extends IOException {
        public Conflict(String message) { super(message); }
    }

    /** Durable acceptance for ordinary events. Trusted controls use a separate admission path. */
    public static boolean admitEvent(WorkerStore store, Envelope input, long receivedAt) throws IOException {
        if (input.kind() != Envelope.Kind.EVENT) throw new IllegalArgumentException("Expected an event");
        try {
            var entry = new WorkerStore.Entry(input.messageId(), input.encode());
            return store.admit(input.executionId(), entry, receivedAt);
        } catch (WorkerStore.InputConflict conflict) {
            throw new Conflict(conflict.getMessage());
        } catch (java.sql.SQLException failure) {
            throw new IOException("Unable to retain event", failure);
        }
    }

    public static void receive(Transport.Delivery delivery, Envelope.Kind expected, Sink sink) throws IOException {
        Objects.requireNonNull(expected);
        Objects.requireNonNull(sink);
        try {
            retain(delivery.frame(), expected, sink);
        } catch (IOException | RuntimeException failure) {
            try {
                delivery.retry();
            } catch (IOException retry) {
                failure.addSuppressed(retry);
            }
            throw failure;
        }
        // A lost acknowledgment is ambiguous. Never settle the same attempt twice.
        delivery.ack();
    }

    private static void retain(ByteString frame, Envelope.Kind expected, Sink sink) throws IOException {
        Envelope input;
        try {
            input = Envelope.decode(frame);
        } catch (IllegalArgumentException malformed) {
            sink.quarantine(frame, malformed.getMessage());
            return;
        }
        if (input.kind() != expected) {
            sink.quarantine(frame, "Unexpected message kind");
            return;
        }
        try {
            sink.accept(input);
        } catch (Conflict conflict) {
            sink.quarantine(frame, "Conflicting message ID");
        }
    }
}
