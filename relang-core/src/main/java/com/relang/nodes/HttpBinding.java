package com.relang.nodes;

import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/** The linked GET contract and deterministic provider used by the local host. */
public final class HttpBinding {
    public static final String VERSION = "http-v1";
    private static final String GET = "http.get";

    private HttpBinding() {}

    public static boolean supports(String action) { return GET.equals(action); }

    static boolean validUrl(String url) {
        try {
            var uri = URI.create(url);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getPort() <= 65535 && uri.getPort() != 0;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static boolean headers(Object value) {
        if (!(value instanceof ReLangJson json)) return false;
        try (var reader = JsonNumbers.valueReader(json.getJsonText())) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return false;
            reader.beginObject();
            while (reader.hasNext()) {
                reader.nextName();
                if (reader.peek() == JsonToken.STRING) {
                    reader.nextString();
                    continue;
                }
                if (reader.peek() != JsonToken.BEGIN_ARRAY) return false;
                reader.beginArray();
                while (reader.hasNext()) {
                    if (reader.peek() != JsonToken.STRING) return false;
                    reader.nextString();
                }
                reader.endArray();
            }
            reader.endObject();
            return reader.peek() == JsonToken.END_DOCUMENT;
        } catch (IOException | IllegalArgumentException malformed) {
            return false;
        }
    }

    private static boolean response(Map<String, Object> fields, boolean success) {
        if (!(fields.get("status") instanceof Long status) || status < 100 || status > 599
                || success != (status >= 200 && status < 300)) return false;
        return fields.size() == 4 && fields.get("statusText") instanceof String && headers(fields.get("headers"))
                && (fields.get("body") instanceof ReLangBytes || !success && fields.get("body") instanceof ReLangNone);
    }

    static boolean validError(ReLangRecord error) {
        var fields = error.getFields();
        return switch (error.getTypeName()) {
            case "HttpStatus" -> response(fields, false);
            case "InvalidResponse" -> fields.size() == 2 && fields.get("message") instanceof String
                    && (fields.get("partialData") instanceof ReLangBytes || fields.get("partialData") instanceof ReLangNone);
            default -> false;
        };
    }

    static void checkReply(Object value) {
        if (value instanceof ReLangFailure failure && failure.getMessage().startsWith("Action")
                && "http".equals(failure.member("actionType")) && GET.equals(failure.member("actionName"))) return;
        if (value instanceof ReLangRecord record && "http.HttpResponse".equals(record.getTypeName())
                && response(record.getFields(), true)) return;
        throw new IllegalArgumentException("Invalid HTTP reply");
    }

    private static ReLangFailure error(String execution, String id, long time, String variant, Map<String, Object> fields) {
        return ReLangFailure.create("ActionFailed", execution, id, time, Map.of(
                "actionType", "http", "actionName", GET, "actionError", new ReLangRecord(variant, new TreeMap<>(fields))));
    }

    static ReLangFailure invalid(String execution, String id, long time, String reason) {
        return error(execution, id, time, "InvalidRequest", Map.of("reason", reason));
    }

    public static ReLangFailure failure(String execution, String id, long time, String reason) {
        return error(execution, id, time, "InvalidResponse", Map.of("message", reason, "partialData", ReLangNone.SINGLETON));
    }

    public static Object fixture(String execution, String id, long time, String url) {
        var missing = "https://example.test/missing".equals(url);
        if (!missing && !"https://example.test/ok".equals(url)) {
            return failure(execution, id, time, "Invalid response");
        }
        var fields = Map.<String, Object>of("status", missing ? 404L : 200L, "statusText", missing ? "Not Found" : "OK",
                "headers", new ReLangJson("{\"content-type\":\"text/plain\"}"),
                "body", new ReLangBytes((missing ? "missing" : "hello").getBytes(StandardCharsets.UTF_8)));
        return missing ? error(execution, id, time, "HttpStatus", fields) : new ReLangRecord("http.HttpResponse", new TreeMap<>(fields));
    }
}
