package com.relang.module;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.relang.nodes.*;
import com.relang.parser.CheckedSource;
import com.relang.parser.ModuleSource;
import org.graalvm.polyglot.Source;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;

/** A named launch is data. Never splice external arguments into executable expressions. */
public final class ModuleLaunch {
    private ModuleLaunch() {}

    public record Prepared(CheckedSource checked, String function, List<Object> arguments) {}

    public static String name(Path root, Path file) {
        var base = root.toAbsolutePath().normalize();
        var path = file.toAbsolutePath().normalize();
        if (!path.startsWith(base) || path.equals(base) || !path.toString().endsWith(".relang")) {
            throw new IllegalArgumentException("Expected a .relang file under the source root");
        }
        try {
            if (Files.exists(file) && (!file.toRealPath().startsWith(root.toRealPath())
                    || !Files.isSameFile(file, path) || !Files.isSameFile(root, base))) {
                throw new IllegalArgumentException("Module is outside the source root");
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot resolve module path", e);
        }
        var relative = base.relativize(path);
        var parts = new ArrayList<String>();
        for (var segment : relative) parts.add(segment.toString());
        var leaf = parts.removeLast();
        parts.add(leaf.substring(0, leaf.length() - ".relang".length()));
        if (parts.stream().anyMatch(part -> part.contains("."))) {
            throw new IllegalArgumentException("Invalid module name '" + relative + "'");
        }
        var module = String.join(".", parts);
        ModuleSource.validateName(module);
        return module;
    }

    public static CheckedSource validate(String module, String source, String entry) {
        var checked = ModuleSource.check(module, source, List.of());
        EntryContract.select(checked, module, entry);
        return checked;
    }

    // Include the launch identity in the exact characters hashed by FileRunner and DurableWorker.
    // The final comment keeps user offsets intact. Only the dedicated URI activates named entry.
    public static Source prepare(String module, String source, String entry, String argsJson) {
        var checked = ModuleSource.check(module, source, List.of());
        var contract = EntryContract.select(checked, module, entry);
        contract.bind(arguments(argsJson));
        var name = module.replace('.', '/') + ".relang";
        var data = Base64.getUrlEncoder().encodeToString(argsJson.getBytes(StandardCharsets.UTF_8));
        var text = source + "\n// " + entry + " " + data;
        return Source.newBuilder("relang", text, name).uri(URI.create("relang-entry:/" + name)).buildLiteral();
    }

    public static Prepared decode(String text) {
        var marker = text.lastIndexOf("\n// ");
        if (marker < 0) throw new IllegalArgumentException("Missing module entry");
        var fields = text.substring(marker + 4).split(" ", 2);
        if (fields.length != 2 || fields[0].lastIndexOf('.') < 1) throw new IllegalArgumentException("Invalid module entry");
        var module = fields[0].substring(0, fields[0].lastIndexOf('.'));
        var checked = ModuleSource.check(module, text, List.of());
        var contract = EntryContract.select(checked, module, fields[0]);
        var json = new String(Base64.getUrlDecoder().decode(fields[1]), StandardCharsets.UTF_8);
        return new Prepared(checked, contract.function(), contract.bind(arguments(json)));
    }

    public static List<Object> arguments(String json) {
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setStrictness(Strictness.STRICT);
            if (reader.peek() != JsonToken.BEGIN_ARRAY) throw new IllegalArgumentException("Expected a JSON array of arguments");
            var list = array(reader, 0);
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException("Trailing argument data");
            return List.copyOf(list);
        } catch (IOException | NumberFormatException e) {
            throw new IllegalArgumentException("Invalid JSON entry arguments", e);
        }
    }

    private static List<Object> array(JsonReader reader, int depth) throws IOException {
        var values = new ArrayList<>();
        reader.beginArray();
        while (reader.hasNext()) values.add(value(reader, depth + 1));
        reader.endArray();
        return values;
    }

    private static Object value(JsonReader reader, int depth) throws IOException {
        if (depth > 64) throw new IllegalArgumentException("Entry argument nesting exceeds 64 levels");
        return switch (reader.peek()) {
            case NULL -> { reader.nextNull(); yield ReLangNone.SINGLETON; }
            case BOOLEAN -> reader.nextBoolean();
            case STRING -> reader.nextString();
            case NUMBER -> {
                var token = reader.nextString();
                if (token.indexOf('.') < 0 && token.indexOf('E') < 0 && token.indexOf('e') < 0) yield Long.valueOf(token);
                var number = Double.parseDouble(token);
                if (!Double.isFinite(number)) throw new IllegalArgumentException("Float argument out of range");
                yield number;
            }
            case BEGIN_ARRAY -> new ReLangList(array(reader, depth));
            case BEGIN_OBJECT -> {
                reader.beginObject();
                var fields = new LinkedHashMap<String, Object>();
                while (reader.hasNext()) {
                    var key = reader.nextName();
                    if (fields.put(key, value(reader, depth + 1)) != null) {
                        throw new IllegalArgumentException("Duplicate entry field " + key);
                    }
                }
                reader.endObject();
                if (!(fields.remove("$type") instanceof String type)) {
                    throw new IllegalArgumentException("Expected a $type tag on an entry object");
                }
                yield tagged(type, fields);
            }
            default -> throw new IllegalArgumentException("Invalid entry value");
        };
    }

    private static Object tagged(String type, LinkedHashMap<String, Object> fields) {
        if (type.equals("$unit") && fields.isEmpty()) return ReLangUnit.SINGLETON;
        if (fields.size() == 1) {
            var value = fields.get("value");
            if (value instanceof ReLangList list && type.equals("$product")) return new ReLangProduct(list.elements().toArray());
            if (value instanceof Long n && type.equals("$duration")) return new ReLangDuration(n);
            if (value instanceof Long n && type.equals("$timestamp")) return new ReLangTimestamp(n);
            if (value instanceof String text) {
                if (type.equals("$failure")) return new ReLangFailure(text);
                if (type.equals("$bytes")) return new ReLangBytes(Base64.getDecoder().decode(text));
                if (type.equals("$json")) return new ReLangJson(text);
            }
        }
        return new ReLangRecord(type, fields);
    }
}
