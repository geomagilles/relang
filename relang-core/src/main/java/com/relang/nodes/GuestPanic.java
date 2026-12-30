package com.relang.nodes;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.proto.ResumableStateProtos.PanicRecord;

/** Non-catchable guest termination. Only the code and checked source span cross the host boundary. */
public final class GuestPanic extends ReLangTypeError {
    public enum Code { INTEGER_ZERO_DIVISOR, TIME_ZERO_DIVISOR, TIME_OVERFLOW, INVALID_REQUEST, NONFINITE_JSON, INVALID_NUMERIC_CAST, LIST_BOUNDS }

    private final Code code;
    private final SourceSection section;
    private final String module;

    private GuestPanic(Code code, SourceSection section, String module, RuntimeDiagnostics.Spec spec) {
        super(new Node() {
            @Override public SourceSection getSourceSection() { return section; }
        }, spec);
        this.code = code;
        this.section = section;
        this.module = module;
    }

    @TruffleBoundary
    public static GuestPanic integerZero(SourceSection section, String operator) {
        return new GuestPanic(Code.INTEGER_ZERO_DIVISOR, section, section.getSource().getName(),
                RuntimeDiagnostics.zeroDivisor(operator));
    }

    @TruffleBoundary
    public static GuestPanic at(SourceSection section, Code code) {
        String message = switch (code) {
            case TIME_ZERO_DIVISOR -> "Duration division requires a nonzero divisor.";
            case TIME_OVERFLOW -> "Time result is outside the signed 64-bit millisecond range.";
            case INVALID_REQUEST -> "Invalid request policy. Use a nonblank name, 1 to 2147483647 attempts and a positive timeout.";
            case INVALID_NUMERIC_CAST -> "Cannot convert Float to Int. The Float must be finite and integral.";
            case LIST_BOUNDS -> "List index or slice is outside the list bounds.";
            case NONFINITE_JSON -> "Cannot insert a nonfinite Float into Json.";
            case INTEGER_ZERO_DIVISOR -> throw new IllegalArgumentException("Expected an integer operator");
        };
        return new GuestPanic(code, section, section.getSource().getName(),
                new RuntimeDiagnostics.Spec(DiagnosticCodes.RUNTIME_INVALID_OPERATION, message, null));
    }

    /** Standalone script names come from the embedding host and may contain local paths. */
    public GuestPanic forScript() {
        if (module.equals("module.re")) return this;
        var diagnostic = getDiagnostic();
        return new GuestPanic(code, section, "module.re",
                new RuntimeDiagnostics.Spec(diagnostic.code(), diagnostic.message(), diagnostic.help()));
    }

    public PanicRecord panic(String executionId) {
        return PanicRecord.newBuilder().setPanicId(PanicRecords.id(executionId)).setCode(code.name())
                .setModule(module).setStartUtf16(section.getCharIndex()).setEndUtf16(section.getCharEndIndex()).build();
    }
}
