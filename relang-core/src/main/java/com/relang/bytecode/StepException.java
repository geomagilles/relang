package com.relang.bytecode;

/** A rejected step. The host keeps its previous state, and the kind says whether another request can succeed. */
public final class StepException extends RuntimeException {
    public enum Kind {
        /** The request is malformed or does not fit the supplied state. */
        INVALID_REQUEST,
        /** The state was created by another module. */
        WRONG_MODULE,
        /** The operation is unknown or already has a different result. */
        REJECTED_COMPLETION,
        /** The request or the next state exceeds its size limit. */
        TOO_LARGE,
        /** The program raised an error. The same request fails again. */
        PROGRAM_FAILED,
        /** The framed response exceeds the ABI's positive signed length domain. */
        TRANSPORT_LIMIT
    }

    private final Kind kind;

    StepException(Kind kind, String message) {
        this(kind, message, null);
    }

    StepException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
