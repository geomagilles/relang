package com.relang.lsp;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class InterpreterDiagnosticsTest {
    @Test
    void publishesAndClearsTheSameErrorsAsBothInterpreters() throws Exception {
        var address = InetAddress.getLoopbackAddress();
        try (var listener = new ServerSocket(0, 1, address);
             var executor = Executors.newSingleThreadExecutor();
             var client = new Socket(address, listener.getLocalPort())) {
            client.setSoTimeout(5000);
            var server = executor.submit(() -> {
                try (var socket = listener.accept(); var session = new ReLangLspSession(socket)) {
                    session.run();
                }
                return null;
            });
            var init = exchange(client, """
                    {"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}
                    """);
            assertEquals("relang-lsp", init.getAsJsonObject("result").getAsJsonObject("serverInfo").get("name").getAsString());
            var invalid = "let t = timer(1s);\nlet bad: Int = t.id;";
            var document = new JsonObject();
            document.addProperty("uri", "file:///timer.re");
            document.addProperty("text", invalid);
            var open = exchange(client, """
                    {"jsonrpc":"2.0","method":"textDocument/didOpen","params":{"textDocument":%s}}
                    """.formatted(document));
            assertEquals("textDocument/publishDiagnostics", open.get("method").getAsString());
            var diagnostics = open.getAsJsonObject("params").getAsJsonArray("diagnostics");
            assertEquals(1, diagnostics.size(), diagnostics.toString());
            var error = diagnostics.get(0).getAsJsonObject();
            var start = error.getAsJsonObject("range").getAsJsonObject("start");
            assertEquals(1, start.get("line").getAsInt());
            var fixed = invalid.replace("Int", "String");
            for (var backend : new String[]{"ast", "bytecode"}) {
                try (var context = Context.newBuilder("relang").option("relang.Backend", backend).build()) {
                    var failure = assertThrows(PolyglotException.class, () -> context.eval("relang", invalid));
                    assertTrue(failure.getMessage().contains(error.get("code").getAsString()), failure.getMessage());
                    assertTrue(failure.getMessage().contains(":2:" + (start.get("character").getAsInt() + 1)), failure.getMessage());
                    assertTrue(context.eval("relang", fixed).isString());
                }
            }
            document.addProperty("text", fixed);
            var change = exchange(client, """
                    {"jsonrpc":"2.0","method":"textDocument/didChange","params":{"textDocument":%s,"contentChanges":[%s]}}
                    """.formatted(document, document));
            assertTrue(change.getAsJsonObject("params").getAsJsonArray("diagnostics").isEmpty());
            exchange(client, """
                    {"jsonrpc":"2.0","id":2,"method":"shutdown"}
                    """);
            send(client, """
                    {"jsonrpc":"2.0","method":"exit"}
                    """);
            server.get(5, TimeUnit.SECONDS);
        }
    }

    private static void send(Socket client, String message) throws IOException {
        var bytes = message.getBytes(UTF_8);
        var out = client.getOutputStream();
        out.write(("Content-Length: " + bytes.length + "\r\n\r\n").getBytes(UTF_8));
        out.write(bytes);
        out.flush();
    }

    private static JsonObject exchange(Socket client, String message) throws IOException {
        send(client, message);
        var in = client.getInputStream();
        var header = new StringBuilder();
        while (!header.toString().endsWith("\r\n\r\n")) {
            int value = in.read();
            if (value == -1) fail("Missing LSP response");
            header.append((char) value);
        }
        int count = Integer.parseInt(header.toString().split("\r\n")[0].substring("Content-Length: ".length()));
        return JsonParser.parseString(new String(in.readNBytes(count), UTF_8)).getAsJsonObject();
    }
}
