package com.relang.lsp;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class ReLangLspSessionTest {
    private static final String URI = "file:///example.re";
    private static final Gson GSON = new Gson();
    private Socket socket;

    @Test
    void fullSyncDiagnosticsAndQuickFixesOverTcp() throws Exception {
        try (var tasks = Executors.newSingleThreadExecutor();
             var listener = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress());
             var client = new Socket(listener.getInetAddress(), listener.getLocalPort())) {
            socket = client;
            client.setSoTimeout(10000);
            var server = tasks.submit(() -> {
                try (var session = new ReLangLspSession(listener.accept())) {
                    session.run();
                }
                return null;
            });
            send("initialize", 1, Map.of("capabilities", Map.of()));
            var caps = receive().getAsJsonObject("result").getAsJsonObject("capabilities");
            assertEquals(1, caps.getAsJsonObject("textDocumentSync").get("change").getAsInt());
            assertTrue(caps.get("codeActionProvider").getAsBoolean());
            send("initialized", null, Map.of());
            send("textDocument/didOpen", null, Map.of("textDocument",
                    Map.of("uri", URI, "version", 1, "languageId", "relang", "text", "let n = 1")));
            assertTrue(diagnostics(1).isEmpty());

            change(2, "let n = ");
            assertTrue(diagnostics(2).getFirst().get("code").getAsString().startsWith("RL1"));
            change(3, Files.readString(Path.of("../conformance/diagnostics/type/program.re")));
            assertEquals("RL2001", diagnostics(3).getFirst().get("code").getAsString());

            var source = "let smile = \"😄\"; missing";
            change(4, source);
            var diagnostic = diagnostics(4).getFirst();
            assertEquals("RL2002", diagnostic.get("code").getAsString());
            var range = diagnostic.getAsJsonObject("range");
            assertEquals(source.indexOf("missing"), range.getAsJsonObject("start").get("character").getAsInt());
            assertEquals(source.length(), range.getAsJsonObject("end").get("character").getAsInt());
            send("textDocument/codeAction", 2, Map.of("textDocument", Map.of("uri", URI),
                    "range", range, "context", Map.of("diagnostics", java.util.List.of(diagnostic))));
            var action = receive().getAsJsonArray("result").get(0).getAsJsonObject();
            assertEquals("quickfix", action.get("kind").getAsString());
            var edit = action.getAsJsonObject("edit").getAsJsonObject("changes")
                    .getAsJsonArray(URI).get(0).getAsJsonObject();
            var insertion = edit.getAsJsonObject("range");
            assertEquals(insertion.get("start"), insertion.get("end"));
            var offset = insertion.getAsJsonObject("start").get("character").getAsInt();
            assertEquals(source.indexOf("missing"), offset);
            change(5, source.substring(0, offset) + edit.get("newText").getAsString() + source.substring(offset));
            assertTrue(diagnostics(5).isEmpty());

            change(6, Files.readString(Path.of("../conformance/diagnostics/overflow/program.re")));
            var overflow = diagnostics(6).getFirst();
            assertEquals("RL2021", overflow.get("code").getAsString());
            var start = overflow.getAsJsonObject("range").getAsJsonObject("start");
            assertEquals(0, start.get("line").getAsInt());
            assertEquals(0, start.get("character").getAsInt());
            change(7, Files.readString(Path.of("../conformance/primitives/minimum/program.re")));
            assertTrue(diagnostics(7).isEmpty());

            var minutes = Files.readString(Path.of("../conformance/diagnostics/minute-overflow/program.re")).strip();
            change(8, minutes);
            assertError(8, "RL2021", 0, 16);
            var prefix = "let smile = \"😄\"; ";
            change(9, prefix + minutes);
            assertError(9, "RL2021", prefix.length(), 16);
            change(10, Files.readString(Path.of("../relang-textmate/test/durations.re")));
            assertTrue(diagnostics(10).isEmpty());

            change(11, "42 as");
            assertTrue(diagnostics(11).getFirst().get("code").getAsString().startsWith("RL1"));
            change(12, prefix + Files.readString(Path.of("../conformance/diagnostics/required-int/program.re")));
            assertError(12, "RL2001", prefix.length() + 13, 4);
            change(13, Files.readString(Path.of("../conformance/diagnostics/byte-escape/program.re")));
            assertError(13, "RL1001", 0, 7);
            change(14, Files.readString(Path.of("../conformance/diagnostics/cast-target/program.re")));
            assertError(14, "RL2022", 6, 3);
            change(15, Files.readString(Path.of("../relang-textmate/test/scalars.re")));
            assertTrue(diagnostics(15).isEmpty());

            change(16, Files.readString(Path.of("../conformance/diagnostics/interpolation-expression/program.re")));
            assertError(16, "RL2014", 5, 1);
            change(17, Files.readString(Path.of("../conformance/diagnostics/interpolation-lexer/program.re")));
            assertError(17, "RL2014", 6, 1);
            change(18, Files.readString(Path.of("../relang-textmate/test/interpolation.re")));
            assertTrue(diagnostics(18).isEmpty());

            send("textDocument/didClose", null, Map.of("textDocument", Map.of("uri", URI)));
            assertTrue(receive().getAsJsonObject("params").getAsJsonArray("diagnostics").isEmpty());
            send("shutdown", 3, Map.of());
            assertTrue(receive().get("result").isJsonNull());
            send("exit", null, Map.of());
            server.get(5, TimeUnit.SECONDS);
        }
    }

    private void assertError(int version, String code, int offset, int width) throws IOException {
        var errors = diagnostics(version);
        assertEquals(1, errors.size(), errors.toString());
        var error = errors.getFirst();
        assertEquals(code, error.get("code").getAsString());
        assertEquals(GSON.toJsonTree(Map.of(
                "start", Map.of("line", 0, "character", offset),
                "end", Map.of("line", 0, "character", offset + width))), error.get("range"));
    }

    private void change(int version, String text) throws IOException {
        send("textDocument/didChange", null, Map.of("textDocument", Map.of("uri", URI, "version", version),
                "contentChanges", java.util.List.of(Map.of("text", text))));
    }

    private java.util.List<JsonObject> diagnostics(int version) throws IOException {
        var message = receive();
        assertEquals("textDocument/publishDiagnostics", message.get("method").getAsString());
        var params = message.getAsJsonObject("params");
        assertEquals(URI, params.get("uri").getAsString());
        assertEquals(version, params.get("version").getAsInt());
        return params.getAsJsonArray("diagnostics").asList().stream().map(e -> e.getAsJsonObject()).toList();
    }

    private void send(String method, Integer id, Map<String, ?> params) throws IOException {
        var message = new JsonObject();
        message.addProperty("jsonrpc", "2.0");
        if (id != null) message.addProperty("id", id);
        message.addProperty("method", method);
        message.add("params", GSON.toJsonTree(params));
        var body = GSON.toJson(message).getBytes(UTF_8);
        var out = socket.getOutputStream();
        out.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(US_ASCII));
        out.write(body);
        out.flush();
    }

    private JsonObject receive() throws IOException {
        var input = new DataInputStream(socket.getInputStream());
        var header = new StringBuilder();
        while (!header.toString().endsWith("\r\n\r\n")) header.append((char) input.readUnsignedByte());
        int length = Integer.parseInt(header.toString().substring("Content-Length: ".length()).trim());
        return JsonParser.parseString(new String(input.readNBytes(length), UTF_8)).getAsJsonObject();
    }
}
