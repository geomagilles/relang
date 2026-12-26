package com.relang;

import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.Option;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.instrumentation.ProvidedTags;
import com.oracle.truffle.api.instrumentation.StandardTags;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.bytecode.BytecodeProgram;
import com.relang.diagnostics.InlineDiagnosticRenderer;
import com.relang.nodes.AwaitableTable;
import com.relang.nodes.ReLangMetaType;
import com.relang.nodes.ReLangSuspendException;
import com.relang.nodes.ResumableState;
import com.relang.nodes.SuspendedResult;
import com.relang.parser.ReLangDiagnosticTruffleException;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;
import org.graalvm.options.OptionCategory;
import org.graalvm.options.OptionDescriptors;
import org.graalvm.options.OptionKey;
import org.graalvm.options.OptionStability;
import org.graalvm.options.OptionType;

@TruffleLanguage.Registration(id = ReLang.ID, name = "ReLang", defaultMimeType = "application/x-relang", characterMimeTypes = "application/x-relang")
@ProvidedTags({StandardTags.ExpressionTag.class, StandardTags.StatementTag.class,
               StandardTags.RootBodyTag.class, StandardTags.RootTag.class,
               StandardTags.CallTag.class})
public final class ReLang extends TruffleLanguage<ReLangContext> {
    static final String ID = "relang";

    enum Backend { AST, BYTECODE }

    @Option(name = "Backend", category = OptionCategory.USER, stability = OptionStability.STABLE,
            help = "Select the interpreter backend (ast or experimental bytecode).")
    static final OptionKey<Backend> BACKEND = new OptionKey<>(Backend.AST, new OptionType<>("Backend", value ->
            switch (value) {
                case "ast" -> Backend.AST;
                case "bytecode" -> Backend.BYTECODE;
                default -> throw new IllegalArgumentException("Expected ast or bytecode for relang.Backend");
            }));

    @Override
    protected OptionDescriptors getOptionDescriptors() {
        return new ReLangOptionDescriptors();
    }

    @Override
    protected ReLangContext createContext(Env env) {
        return new ReLangContext(this, env);
    }

    @Override
    protected Object getLanguageView(ReLangContext context, Object value) {
        if (value instanceof Long) return new ReLangLanguageView(value, ReLangMetaType.INT);
        if (value instanceof Double) return new ReLangLanguageView(value, ReLangMetaType.FLOAT);
        if (value instanceof Boolean) return new ReLangLanguageView(value, ReLangMetaType.BOOL);
        if (value instanceof String) return new ReLangLanguageView(value, ReLangMetaType.STRING);
        return value;
    }

    @Override
    protected CallTarget parse(ParsingRequest request) {
        var source = request.getSource();
        var context = ReLangContext.get(null);
        try {
            var checked = ReLangTypeChecker.parseAndCheck(source);
            if (context.getEnv().getOptions().get(BACKEND) == Backend.BYTECODE) {
                return BytecodeProgram.compile(this, checked);
            }

            var functions = ReLangTruffleParser.buildTruffleNodes(this, checked.tree(), source);
            context.getFunctionRegistry().putAll(functions);
            var entry = functions.get("");
            return new TopLevelRootNode(this, entry.callTarget(), source.getCharacters().toString()).getCallTarget();
        } catch (ReLangSyntaxException e) {
            if (LspDiagnosticsHelper.isLspRequest()) throw toTruffleSyntaxError(request, e);
            throw e;
        } catch (ReLangTypeCheckException e) {
            if (LspDiagnosticsHelper.isLspRequest()) throw toTruffleTypeError(request, e.getErrors());
            throw e;
        }
    }

    private static RuntimeException toTruffleSyntaxError(ParsingRequest request, ReLangSyntaxException syntaxException) {
        var firstError = syntaxException.getErrors().getFirst();
        var message = InlineDiagnosticRenderer.render(firstError.toDiagnostic());
        return toTruffleDiagnostic(request, firstError.line(), firstError.column(), firstError.sourceSnippet(), message);
    }

    private static RuntimeException toTruffleTypeError(ParsingRequest request, java.util.List<TypeError> typeErrors) {
        var firstError = typeErrors.getFirst();
        var message = InlineDiagnosticRenderer.render(firstError.toDiagnostic());
        return toTruffleDiagnostic(request, firstError.line(), firstError.column(), firstError.sourceSnippet(), message);
    }

    private static RuntimeException toTruffleDiagnostic(
            ParsingRequest request,
            int line,
            int column,
            String sourceSnippet,
            String message
    ) {
        var section = sourceSectionFor(request, line, column, sourceSnippet);
        return new ReLangDiagnosticTruffleException(message, new ErrorLocationNode(section));
    }

    private static SourceSection sourceSectionFor(ParsingRequest request, int line, int column, String sourceSnippet) {
        var source = request.getSource();
        var lineCount = source.getLineCount();
        if (lineCount <= 0) {
            return null;
        }

        var oneBasedLine = Math.max(1, Math.min(line, lineCount));
        var lineStart = source.getLineStartOffset(oneBasedLine);
        var lineLength = source.getLineLength(oneBasedLine);

        var zeroBasedColumn = Math.max(0, column);
        var startIndex = lineStart + Math.min(zeroBasedColumn, lineLength);
        var length = Math.max(1, sourceSnippet != null ? sourceSnippet.length() : 1);
        var maxLength = source.getLength() - startIndex;
        if (maxLength <= 0) {
            return null;
        }
        return source.createSection(startIndex, Math.min(length, maxLength));
    }

    private static final class ErrorLocationNode extends Node {
        private final SourceSection sourceSection;

        private ErrorLocationNode(SourceSection sourceSection) {
            this.sourceSection = sourceSection;
        }

        @Override
        public SourceSection getSourceSection() {
            return sourceSection;
        }
    }

    /**
     * Top-level wrapper that catches ReLangSuspendException and converts it to SuspendedResult.
     */
    private static class TopLevelRootNode extends RootNode {
        private final RootCallTarget entryPoint;
        private final String source;
        private final String sourceHash;

        TopLevelRootNode(ReLang language, RootCallTarget entryPoint, String source) {
            super(language, FrameDescriptor.newBuilder().build());
            this.entryPoint = entryPoint;
            this.source = source;
            this.sourceHash = ResumableState.computeSourceHash(source);
        }

        @Override
        public Object execute(VirtualFrame frame) {
            ReLangContext context = ReLangContext.get(this);

            // On resume, restore the awaitable table from the saved state
            ResumableState resumeState = context.getResumptionState();
            context.setCurrentSourceHash(sourceHash);
            if (resumeState != null) {
                resumeState.verifySourceHash(source);
                // AST paths contain only non-negative statement indices.
                for (var saved : resumeState.framesInnermostFirst()) {
                    if (saved.getExecutionPath().stream().anyMatch(index -> index < 0)) {
                        throw new IllegalArgumentException("Incompatible checkpoint layout for the AST backend");
                    }
                }
                if (resumeState.getAwaitableTable() != null) {
                    context.restoreAwaitableTable(resumeState.getAwaitableTable());
                }
            }

            try {
                return entryPoint.call();
            } catch (ReLangSuspendException e) {
                // Set the source hash on the state for validation on resume
                e.getState().setSourceHash(context.getCurrentSourceHash());

                // Persist the awaitable table in the state
                AwaitableTable table = context.getAwaitableTable();
                if (!table.isEmpty()) {
                    e.getState().setAwaitableTable(table);
                }

                // Record which awaitable caused the suspension (if any)
                if (e.getAwaitedHandleId() != null) {
                    e.getState().setAwaitedHandleId(e.getAwaitedHandleId());
                }

                // Convert exception to SuspendedResult for the host
                return context.getEnv().asGuestValue(new SuspendedResult(e.getState()));
            }
        }
    }
}
