package com.relang;

import com.relang.module.ModuleLaunch;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.Option;
import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.debug.DebuggerTags;
import com.oracle.truffle.api.instrumentation.ProvidedTags;
import com.oracle.truffle.api.instrumentation.StandardTags;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.source.SourceSection;
import com.relang.bytecode.BytecodeProgram;
import com.relang.diagnostics.CliDiagnosticRenderer;
import com.relang.diagnostics.InlineDiagnosticRenderer;
import com.relang.nodes.IntegerLimits;
import com.relang.nodes.NumericRequirements;
import com.relang.nodes.ReLangMetaType;
import com.relang.parser.ReLangDiagnosticTruffleException;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;
import org.graalvm.options.OptionCategory;
import org.graalvm.options.OptionDescriptors;
import org.graalvm.options.OptionKey;
import org.graalvm.options.OptionStability;

@TruffleLanguage.Registration(id = ReLang.ID, name = "ReLang", defaultMimeType = "application/x-relang", characterMimeTypes = "application/x-relang")
@ProvidedTags({StandardTags.ExpressionTag.class, StandardTags.StatementTag.class,
               StandardTags.RootBodyTag.class, StandardTags.RootTag.class,
               StandardTags.CallTag.class, DebuggerTags.AlwaysHalt.class})
public final class ReLang extends TruffleLanguage<ReLangContext> {
    static final String ID = "relang";

    @Option(name = "MaxContinuationDepth", category = OptionCategory.USER, stability = OptionStability.STABLE,
            help = "Maximum number of resumable callers per execution.")
    public static final OptionKey<Integer> MAX_CONTINUATION_DEPTH = new OptionKey<>(100_000);

    @Override
    protected OptionDescriptors getOptionDescriptors() {
        return new ReLangOptionDescriptors();
    }

    @Override
    protected ReLangContext createContext(Env env) {
        return new ReLangContext(env);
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
        try {
            var launch = "relang-entry".equals(source.getURI().getScheme())
                    ? ModuleLaunch.decode(source.getCharacters().toString()) : null;
            var checked = launch == null ? ReLangTypeChecker.parseAndCheck(source) : launch.checked();
            var requirements = NumericRequirements.check(checked,
                    launch == null ? null : launch.bundle(), IntegerLimits.current());
            if (launch != null && !checked.warnings().isEmpty()) {
                ModuleLaunch.printWarnings(launch.bundle(), checked, ReLangContext.get(null).getEnv().err());
            } else if (!checked.warnings().isEmpty()) {
                CliDiagnosticRenderer.printWarnings(checked, ReLangContext.get(null).getEnv().err());
            }
            return launch == null ? BytecodeProgram.compile(this, checked, requirements)
                    : BytecodeProgram.compile(this, launch, source.getCharacters().toString(), requirements);
        } catch (IntegerLimits.Breach breach) {
            throw new ReLangDiagnosticTruffleException(breach.getMessage(), null);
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

        var text = source.getCharacters(oneBasedLine);
        var count = Character.codePointCount(text, 0, lineLength);
        var startIndex = lineStart + Character.offsetByCodePoints(text, 0, Math.clamp(column, 0, count));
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
}
