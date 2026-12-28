package com.relang.launcher;

import com.relang.bytecode.StepProgram;
import com.relang.diagnostics.CliDiagnosticRenderer;
import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import org.graalvm.polyglot.Source;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Resolve once at the file boundary so a standalone program needs no source tree. */
public record LaunchTarget(ModuleBundle bundle, String entry) {
    public static LaunchTarget resolve(Path file, String root, String entry) throws IOException {
        if (file.toString().endsWith(".relang")) {
            var directory = root == null ? file.toAbsolutePath().getParent() : Path.of(root);
            var bundle = ModuleBundle.load(directory, file, Map.of());
            return new LaunchTarget(bundle, entry == null ? bundle.module() + ".main" : entry);
        }
        if (!file.toString().endsWith(".re")) {
            throw new IllegalArgumentException("Expected a .re script or a .relang module");
        }
        if (root != null || entry != null) {
            throw new IllegalArgumentException("--root and --entry require a .relang module");
        }
        return new LaunchTarget(null, null);
    }

    /** Keep the script's external path in diagnostics and out of the portable module digest. */
    public byte[] compileStep(Path file) throws IOException {
        if (bundle != null) {
            var locations = ModuleLinker.locations(bundle.module(), bundle.sources());
            return StepProgram.compileModule(bundle, entry, warning -> System.err.println(locations.render(warning)));
        }
        var text = Files.readString(file);
        var name = file.toString();
        try {
            return StepProgram.compile(text, warning ->
                    System.err.println(CliDiagnosticRenderer.renderSingle(warning, name, text)));
        } catch (ReLangTypeCheckException failure) {
            throw new ReLangTypeCheckException(failure.getErrors(), name, text);
        } catch (ReLangSyntaxException failure) {
            throw new ReLangSyntaxException(failure.getErrors(), name, text);
        }
    }

    public Source prepareModule(FileRunner.Config config) {
        var arguments = config.arguments() == null ? "[]" : config.arguments();
        return config.stateIn() == null ? ModuleLaunch.prepare(bundle, entry, arguments)
                : ModuleLaunch.resumeSource(bundle, entry, arguments);
    }

    public static Source prepareScript(Source source, String arguments) {
        if (arguments != null) throw new IllegalArgumentException("--args requires a .relang module");
        return source;
    }
}
