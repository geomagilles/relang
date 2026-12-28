package com.relang.launcher;

import com.relang.module.ModuleBundle;
import com.relang.module.ModuleLaunch;
import org.graalvm.polyglot.Source;

import java.io.IOException;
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

    public Source prepareModule(String arguments) {
        return ModuleLaunch.prepare(bundle, entry, arguments == null ? "[]" : arguments);
    }

    public static Source prepareScript(Source source, String arguments) {
        if (arguments != null) throw new IllegalArgumentException("--args requires a .relang module");
        return source;
    }
}
