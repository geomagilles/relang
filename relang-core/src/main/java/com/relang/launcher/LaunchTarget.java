package com.relang.launcher;

import com.relang.module.ModuleLaunch;
import org.graalvm.polyglot.Source;

import java.nio.file.Path;

/** Resolve once at the file boundary so a standalone program needs no source tree. */
public record LaunchTarget(String module, String entry) {
    public static LaunchTarget resolve(Path file, String root, String entry) {
        if (file.toString().endsWith(".relang")) {
            var directory = root == null ? file.toAbsolutePath().getParent() : Path.of(root);
            var module = ModuleLaunch.name(directory, file);
            return new LaunchTarget(module, entry == null ? module + ".main" : entry);
        }
        if (!file.toString().endsWith(".re")) {
            throw new IllegalArgumentException("Expected a .re script or a .relang module");
        }
        if (root != null || entry != null) {
            throw new IllegalArgumentException("--root and --entry require a .relang module");
        }
        return new LaunchTarget(null, null);
    }

    public Source prepare(String source, String arguments) {
        if (module != null) {
            return ModuleLaunch.prepare(module, source, entry, arguments == null ? "[]" : arguments);
        }
        if (arguments != null) throw new IllegalArgumentException("--args requires a .relang module");
        return Source.newBuilder("relang", source, "embedded.re").buildLiteral();
    }
}
