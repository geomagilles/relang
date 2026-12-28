package com.relang.module;

import com.relang.parser.ModuleLinker;
import com.relang.parser.ModuleSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** One source-root-relative closure. Never consult the filesystem while executing a bundle. */
public record ModuleBundle(String module, Map<String, String> sources) {
    public ModuleBundle {
        sources = Map.copyOf(sources);
        if (!sources.containsKey(module)) throw new IllegalArgumentException("Missing root module " + module);
        sources.keySet().forEach(ModuleSource::validateName);
    }

    public static String path(String name) {
        return name.replace('.', '/') + ".relang";
    }

    public static ModuleBundle load(Path root, Path file, Map<Path, String> overlays) throws IOException {
        var base = root.toAbsolutePath().normalize();
        var module = ModuleLaunch.name(root, file);
        var pending = new ArrayDeque<String>();
        var seen = new HashSet<String>();
        var identities = new HashMap<Object, String>();
        var entries = new HashMap<Path, Set<String>>();
        var sources = new HashMap<String, String>();
        pending.add(module);
        while (!pending.isEmpty()) {
            var name = pending.remove();
            if (!seen.add(name)) continue;
            ModuleSource.validateName(name);
            var path = base.resolve(path(name));
            var text = overlays.get(path);
            if (Files.exists(path)) {
                ModuleLaunch.name(base, path);
                if (!exactPath(base, path, entries)) {
                    if (name.equals(module)) throw new IllegalArgumentException("Module path case mismatch: " + name);
                    continue;
                }
                var key = Files.readAttributes(path, BasicFileAttributes.class).fileKey();
                var previous = identities.putIfAbsent(key == null ? path.toRealPath() : key, name);
                if (previous != null) {
                    throw new IllegalArgumentException("Duplicate module file for " + previous + " and " + name);
                }
            } else if (text == null && !name.equals(module)) {
                // The linker reports missing imports at the importing token.
                continue;
            }
            if (text == null) text = Files.readString(path);
            sources.put(name, text);
            pending.addAll(ModuleLinker.dependencies(name, text));
        }
        return new ModuleBundle(module, sources);
    }

    // Check directory entries after validating containment. Host filesystems can ignore case.
    private static boolean exactPath(Path root, Path file, Map<Path, Set<String>> entries) throws IOException {
        var parent = root;
        var canonicalRoot = root.toRealPath();
        for (var segment : root.relativize(file)) {
            var names = entries.get(parent);
            if (names == null) {
                if (!parent.toRealPath().startsWith(canonicalRoot)) {
                    throw new IllegalArgumentException("Module directory is outside the source root");
                }
                try (var children = Files.list(parent)) {
                    names = children.map(path -> path.getFileName().toString()).collect(Collectors.toSet());
                }
                entries.put(parent, names);
            }
            if (!names.contains(segment.toString())) return false;
            parent = parent.resolve(segment);
        }
        return true;
    }

    // Module identifiers cannot contain a colon or newline. Base64 preserves source line endings.
    public String encode() {
        var result = new StringBuilder(module);
        new TreeMap<>(sources).forEach((name, text) -> result.append('\n').append(name).append(':')
                .append(Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8))));
        return result.toString();
    }

    public static ModuleBundle decode(String encoded) {
        var lines = encoded.split("\n", -1);
        var sources = new HashMap<String, String>();
        for (int i = 1; i < lines.length; i++) {
            var separator = lines[i].indexOf(':');
            if (separator <= 0) throw new IllegalArgumentException("Invalid module bundle");
            var name = lines[i].substring(0, separator);
            var text = new String(Base64.getDecoder().decode(lines[i].substring(separator + 1)), StandardCharsets.UTF_8);
            if (sources.putIfAbsent(name, text) != null) throw new IllegalArgumentException("Duplicate module " + name);
        }
        var result = new ModuleBundle(lines[0], sources);
        if (!result.encode().equals(encoded)) throw new IllegalArgumentException("Noncanonical module bundle");
        return result;
    }
}
