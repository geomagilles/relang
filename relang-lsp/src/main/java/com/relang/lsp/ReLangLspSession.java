package com.relang.lsp;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.relang.lsp.LspCodeActionMapper.Document;
import com.relang.lsp.ReLangDiagnosticsEngine.Buffer;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Minimal LSP session implementation focused on diagnostics publication.
 */
final class ReLangLspSession implements Closeable {

    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    private static final String JSON_RPC = "2.0";

    private Path root;
    private FunctionInsights.Settings hints = FunctionInsights.Settings.read(null);
    private boolean refreshSupported;
    private long refreshId;
    private final Socket socket;
    private final BufferedInputStream in;
    private final BufferedOutputStream out;
    private final Map<String, Document> documents = new LinkedHashMap<>();
    private final Map<Path, Buffer> buffers = new HashMap<>();
    private Map<String, JsonArray> diskDiagnostics = Map.of();

    ReLangLspSession(Socket socket) throws IOException {
        this.socket = socket;
        this.in = new BufferedInputStream(socket.getInputStream());
        this.out = new BufferedOutputStream(socket.getOutputStream());
    }

    void run() throws IOException {
        while (!socket.isClosed()) {
            var body = readMessageBody();
            if (body == null) {
                return;
            }
            handleIncomingMessage(body);
        }
    }

    @Override
    public void close() throws IOException {
        out.flush();
        socket.close();
    }

    private void handleIncomingMessage(String body) throws IOException {
        final JsonObject message;
        try {
            var parsed = JsonParser.parseString(body);
            if (!parsed.isJsonObject()) {
                return;
            }
            message = parsed.getAsJsonObject();
        } catch (JsonParseException ignored) {
            return;
        }

        var method = readString(message.get("method"));
        var id = message.get("id");
        if (method == null) {
            return;
        }

        switch (method) {
            case "initialize" -> handleInitialize(id, message.getAsJsonObject("params"));
            case "initialized" -> {
                // No-op
            }
            case "textDocument/didOpen" -> handleDidOpen(message.getAsJsonObject("params"));
            case "textDocument/didChange" -> handleDidChange(message.getAsJsonObject("params"));
            case "textDocument/didClose" -> handleDidClose(message.getAsJsonObject("params"));
            case "textDocument/hover", "textDocument/definition", "textDocument/completion" ->
                    handlePosition(id, message.getAsJsonObject("params"), method);
            case "textDocument/inlayHint" -> handleHints(id, message.getAsJsonObject("params"));
            case "workspace/didChangeConfiguration" -> handleConfiguration(message.getAsJsonObject("params"));
            case "textDocument/codeAction" -> handleCodeAction(id, message.getAsJsonObject("params"));
            case "shutdown" -> sendResponse(id, null);
            case "exit" -> close();
            default -> {
                if (id != null) {
                    sendError(id, -32601, "Method not supported: " + method);
                }
            }
        }
    }

    private void handleInitialize(JsonElement id, JsonObject params) throws IOException {
        var rootUri = params == null ? null : readString(params.get("rootUri"));
        if (rootUri != null && rootUri.startsWith("file:")) {
            try {
                root = Path.of(URI.create(rootUri)).normalize();
            } catch (IllegalArgumentException ignored) {
                // Use the document directory for clients without a usable local root.
            }
        }
        if (params != null && params.get("initializationOptions") instanceof JsonObject options) {
            hints = FunctionInsights.Settings.read(options);
        }
        refreshSupported = params != null && params.get("capabilities") instanceof JsonObject client
                && client.get("workspace") instanceof JsonObject workspace
                && workspace.get("inlayHint") instanceof JsonObject inlay
                && new JsonPrimitive(true).equals(inlay.get("refreshSupport"));
        var capabilities = new JsonObject();
        var textDocumentSync = new JsonObject();
        textDocumentSync.addProperty("openClose", true);
        textDocumentSync.addProperty("change", 1); // Full sync
        capabilities.add("textDocumentSync", textDocumentSync);
        capabilities.addProperty("codeActionProvider", true);
        capabilities.addProperty("hoverProvider", true);
        capabilities.addProperty("inlayHintProvider", true);
        capabilities.addProperty("definitionProvider", true);
        capabilities.add("completionProvider", GSON.toJsonTree(Map.of("triggerCharacters", java.util.List.of("."))));
        capabilities.addProperty("positionEncoding", "utf-16");

        var result = new JsonObject();
        result.add("capabilities", capabilities);
        var serverInfo = new JsonObject();
        serverInfo.addProperty("name", "relang-lsp");
        serverInfo.addProperty("version", "0.1.0");
        result.add("serverInfo", serverInfo);

        sendResponse(id, result);
    }

    private void handleDidOpen(JsonObject params) throws IOException {
        if (params == null) return;
        var textDocument = params.getAsJsonObject("textDocument");
        if (textDocument == null) return;
        var uri = readString(textDocument.get("uri"));
        var text = readString(textDocument.get("text"));
        if (uri == null || text == null) return;

        publishDiagnostics(uri, text, textDocument.get("version"));
    }

    private void handleDidChange(JsonObject params) throws IOException {
        if (params == null) return;
        var textDocument = params.getAsJsonObject("textDocument");
        if (textDocument == null) return;
        var uri = readString(textDocument.get("uri"));
        if (uri == null) return;

        var previous = documents.get(uri);
        if (previous == null || !previous.accepts(textDocument.get("version"))) return;
        var changes = params.getAsJsonArray("contentChanges");
        if (changes == null || changes.isEmpty()) {
            return;
        }
        var lastChange = changes.get(changes.size() - 1).getAsJsonObject();
        var text = readString(lastChange.get("text"));
        if (text == null || lastChange.has("range")) {
            return;
        }

        publishDiagnostics(uri, text, textDocument.get("version"));
    }

    private void handleDidClose(JsonObject params) throws IOException {
        if (params == null) return;
        var textDocument = params.getAsJsonObject("textDocument");
        if (textDocument == null) return;
        var uri = readString(textDocument.get("uri"));
        if (uri == null) return;

        var closed = documents.remove(uri);
        if (closed == null) return;
        sendDiagnostics(uri, null, new JsonArray());
        var path = closed.analysis().source().modulePath();
        if (path != null) {
            buffers.remove(path);
            refreshImporters(closed.analysis().source());
        }
    }

    private void handlePosition(JsonElement id, JsonObject params, String method) throws IOException {
        if (id == null) return;
        var document = params != null && params.get("textDocument") instanceof JsonObject target
                ? documents.get(readString(target.get("uri"))) : null;
        if (document == null || !(params.get("position") instanceof JsonObject position)) {
            sendResponse(id, null);
            return;
        }
        var line = Document.readInteger(position.get("line"));
        var column = Document.readInteger(position.get("character"));
        var target = params.getAsJsonObject("textDocument");
        if (line == null || column == null || line < 0 || column < 0
                || target.has("version") && !java.util.Objects.equals(document.version(), Document.readInteger(target.get("version")))) {
            sendResponse(id, null);
        } else if (method.equals("textDocument/completion")) {
            sendResponse(id, GSON.toJsonTree(VariantCompletion.at(document.analysis(), line, column)));
        } else if (method.equals("textDocument/definition")) {
            var graph = document.analysis().graph();
            sendResponse(id, graph == null ? null : graph.definition(line, column));
        } else {
            sendResponse(id, document.analysis().hover(line, column));
        }
    }

    private void handleHints(JsonElement id, JsonObject params) throws IOException {
        if (id == null) return;
        if (params != null && params.get("textDocument") instanceof JsonObject target
                && params.get("range") instanceof JsonObject range) {
            var document = documents.get(readString(target.get("uri")));
            if (document != null && (!target.has("version")
                    || java.util.Objects.equals(document.version(), Document.readInteger(target.get("version"))))) {
                sendResponse(id, GSON.toJsonTree(document.analysis().hints(range, hints)));
                return;
            }
        }
        sendResponse(id, new JsonArray());
    }

    private void handleConfiguration(JsonObject params) throws IOException {
        if (params == null || !(params.get("settings") instanceof JsonObject settings)) return;
        var updated = FunctionInsights.Settings.read(settings);
        if (!updated.equals(hints)) {
            hints = updated;
            refreshHints();
        }
    }

    private void refreshHints() throws IOException {
        if (!refreshSupported || documents.isEmpty()) return;
        var request = new JsonObject();
        request.addProperty("jsonrpc", JSON_RPC);
        request.addProperty("id", "relang-hints-" + ++refreshId);
        request.addProperty("method", "workspace/inlayHint/refresh");
        writeMessage(request);
    }

    private void handleCodeAction(JsonElement id, JsonObject params) throws IOException {
        if (id == null) {
            return;
        }

        var uri = params != null && params.get("textDocument") != null
                ? readString(params.getAsJsonObject("textDocument").get("uri"))
                : null;
        var document = documents.get(uri);
        sendResponse(id, document == null ? new JsonArray() : LspCodeActionMapper.toCodeActions(document, params));
    }

    private void publishDiagnostics(String uri, String text, JsonElement version) throws IOException {
        var source = new Buffer(uri, text);
        var document = new Document(source, Document.readInteger(version), root, buffers);
        documents.put(uri, document);
        sendDiagnostics(uri, document.version(), document.diagnostics());
        var path = source.modulePath();
        if (path != null) {
            buffers.put(path, source);
            refreshImporters(source);
        }
    }

    private void refreshImporters(Buffer changed) throws IOException {
        var disk = new HashMap<String, JsonArray>();
        boolean refreshed = false;
        for (var entry : documents.entrySet()) {
            var document = entry.getValue();
            if (document.analysis().source().modulePath() == null) continue;
            var analysis = document.analysis();
            var graph = analysis.graph();
            // An invalid graph may be missing the dependency that has just been opened.
            if (!document.uri().equals(changed.uri()) && (graph == null || graph.checked() == null
                    || graph.files().values().stream().anyMatch(file -> file.path().equals(changed.path())))) {
                document = new Document(analysis.source(), document.version(), root, buffers);
                entry.setValue(document);
                refreshed = true;
                sendDiagnostics(document.uri(), document.version(), document.diagnostics());
                analysis = document.analysis();
                graph = analysis.graph();
            }
            if (graph == null) continue;
            for (var issue : analysis.diagnostics()) {
                if (graph.local(issue.primaryRange())) continue;
                var uri = graph.location(issue.primaryRange()).get("uri").getAsString();
                if (documents.containsKey(uri)) continue;
                var diagnostics = disk.computeIfAbsent(uri, ignored -> new JsonArray());
                var mapped = analysis.map(issue);
                if (!diagnostics.contains(mapped)) diagnostics.add(mapped);
            }
        }
        // An unopened dependency can be shared by multiple roots. Clear its errors only
        // after the last importer stops reporting them. Open buffers own their diagnostics.
        for (var previous : diskDiagnostics.keySet()) {
            if (!disk.containsKey(previous) && !documents.containsKey(previous) && !previous.equals(changed.uri())) {
                sendDiagnostics(previous, null, new JsonArray());
            }
        }
        for (var entry : disk.entrySet()) {
            if (!entry.getValue().equals(diskDiagnostics.get(entry.getKey()))) {
                sendDiagnostics(entry.getKey(), null, entry.getValue());
            }
        }
        diskDiagnostics = disk;
        if (refreshed) refreshHints();
    }

    private void sendDiagnostics(String uri, Integer version, JsonArray diagnostics) throws IOException {
        var payload = new JsonObject();
        payload.addProperty("uri", uri);
        if (version != null) payload.addProperty("version", version);
        payload.add("diagnostics", diagnostics);
        sendNotification("textDocument/publishDiagnostics", payload);
    }

    private void sendResponse(JsonElement id, JsonElement result) throws IOException {
        var message = new JsonObject();
        message.addProperty("jsonrpc", JSON_RPC);
        message.add("id", id);
        if (result == null) {
            message.add("result", null);
        } else {
            message.add("result", result);
        }
        writeMessage(message);
    }

    private void sendError(JsonElement id, int code, String text) throws IOException {
        var message = new JsonObject();
        message.addProperty("jsonrpc", JSON_RPC);
        message.add("id", id);

        var error = new JsonObject();
        error.addProperty("code", code);
        error.addProperty("message", text);
        message.add("error", error);
        writeMessage(message);
    }

    private void sendNotification(String method, JsonObject params) throws IOException {
        var message = new JsonObject();
        message.addProperty("jsonrpc", JSON_RPC);
        message.addProperty("method", method);
        message.add("params", params);
        writeMessage(message);
    }

    private String readMessageBody() throws IOException {
        var headers = new HashMap<String, String>();
        String line;
        while ((line = readAsciiLine()) != null) {
            if (line.isEmpty()) {
                break;
            }
            var separator = line.indexOf(':');
            if (separator <= 0) {
                continue;
            }
            var key = line.substring(0, separator).trim();
            var value = line.substring(separator + 1).trim();
            headers.put(key, value);
        }

        if (line == null && headers.isEmpty()) {
            return null;
        }

        var contentLengthValue = headers.get("Content-Length");
        if (contentLengthValue == null) {
            return null;
        }
        var contentLength = Integer.parseInt(contentLengthValue);
        var payload = in.readNBytes(contentLength);
        if (payload.length != contentLength) {
            return null;
        }
        return new String(payload, StandardCharsets.UTF_8);
    }

    private void writeMessage(JsonObject message) throws IOException {
        var body = GSON.toJson(message);
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        writeAsciiLine("Content-Length: " + bytes.length);
        writeAsciiLine("");
        out.write(bytes);
        out.flush();
    }

    private String readAsciiLine() throws IOException {
        var buffer = new ByteArrayOutputStream(128);
        while (true) {
            var next = in.read();
            if (next == -1) {
                return buffer.size() == 0 ? null : buffer.toString(StandardCharsets.US_ASCII);
            }
            if (next == '\n') {
                var bytes = buffer.toByteArray();
                var length = bytes.length > 0 && bytes[bytes.length - 1] == '\r'
                        ? bytes.length - 1
                        : bytes.length;
                return new String(bytes, 0, length, StandardCharsets.US_ASCII);
            }
            buffer.write(next);
        }
    }

    private void writeAsciiLine(String line) throws IOException {
        out.write(line.getBytes(StandardCharsets.US_ASCII));
        out.write('\r');
        out.write('\n');
    }

    private static String readString(JsonElement element) {
        return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
    }
}
