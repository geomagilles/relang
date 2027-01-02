package com.relang.nodes;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.diagnostics.DiagnosticCodes;
import com.relang.proto.ResumableStateProtos.PanicRecord;

/** Non-catchable guest termination. Record casts carry only the failing schema path, expected type and observed kind. */
public final class GuestPanic extends ReLangTypeError {
    public enum Code { INTEGER_ZERO_DIVISOR, TIME_ZERO_DIVISOR, TIME_OVERFLOW, INVALID_REQUEST, NONFINITE_JSON, INVALID_NUMERIC_CAST, INVALID_RECORD_CAST, LIST_BOUNDS, ABSENT_OPTIONAL, INVALID_CONCURRENCY, OVERLAPPING_LIMITS }

    private final Code code;
    private final SourceSection section;
    private final String module;
    private final String recordError;

    private GuestPanic(Code code, SourceSection section, String module, RuntimeDiagnostics.Spec spec) {
        this(code, section, module, spec, null);
    }

    private GuestPanic(Code code, SourceSection section, String module, RuntimeDiagnostics.Spec spec, String recordError) {
        super(new Node() {
            @Override public SourceSection getSourceSection() { return section; }
        }, spec);
        this.code = code;
        this.section = section;
        this.module = module;
        this.recordError = recordError;
    }

    @TruffleBoundary
    public static GuestPanic invalidRecord(SourceSection location, String path, String expected, String observed) {
        String detail = PanicRecords.recordError(path, expected, observed);
        return new GuestPanic(Code.INVALID_RECORD_CAST, location, location.getSource().getName(),
                new RuntimeDiagnostics.Spec(DiagnosticCodes.RUNTIME_INVALID_OPERATION, detail, null), detail);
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
            case INVALID_CONCURRENCY -> "The action concurrency limit must be a positive Int.";
            case OVERLAPPING_LIMITS -> "An action belongs to more than one dispatch limit.";
            case INVALID_REQUEST -> "Invalid request policy. Use a nonblank name, 1 to 2147483647 attempts and a positive timeout.";
            case INVALID_NUMERIC_CAST -> "Cannot convert Float to Int. The Float must be finite and integral.";
            case INVALID_RECORD_CAST -> throw new IllegalArgumentException("Expected a record decoding error");
            case ABSENT_OPTIONAL -> "Cannot unwrap an absent optional.";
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
                new RuntimeDiagnostics.Spec(diagnostic.code(), diagnostic.message(), diagnostic.help()), recordError);
    }

    public PanicRecord panic(String executionId) {
        var record = PanicRecord.newBuilder().setPanicId(PanicRecords.id(executionId)).setCode(code.name())
                .setModule(module).setStartUtf16(section.getCharIndex()).setEndUtf16(section.getCharEndIndex());
        if (recordError != null) record.setRecordError(recordError);
        return record.build();
    }
}
