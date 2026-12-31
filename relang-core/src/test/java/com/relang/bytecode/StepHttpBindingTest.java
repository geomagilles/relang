package com.relang.bytecode;

import com.relang.module.ModuleBundle;
import com.relang.nodes.*;
import com.relang.proto.StepProtos.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StepHttpBindingTest {
    private static final String URL = "https://example.test/ok";

    private static byte[] compile() throws IOException {
        var root = Path.of("../examples/bindings").toAbsolutePath().normalize();
        return StepProgram.compileModule(ModuleBundle.load(root, root.resolve("fetch.relang"), Map.of()), "fetch.load");
    }

    private static StepRequest.Builder start(String url) {
        return StepRequest.newBuilder().setStart("run").setNowMillis(1).addArguments(StateValueCodec.toProto(url));
    }

    private static StepResponse send(byte[] module, StepRequest.Builder request) throws IOException {
        return StepWire.response(StepProgram.load(module).step(StepWire.request(request.build())));
    }

    @Test
    void directAdapterUsesTheSameProviderResponseAsAnImport() throws Exception {
        var source = java.nio.file.Files.readString(Path.of("../examples/bindings/http.relang"))
                + "\nfn run(url: String): HttpResponse | Failure = await get(url)";
        var module = StepProgram.compileModule("http", source, "http.run");
        var first = send(module, start(URL));
        var id = first.getCommands(0).getOperationId();
        var value = StateValueCodec.toProto(HttpBinding.fixture("run", id, 2, URL));
        var done = send(module, StepRequest.newBuilder().setState(first.getState()).setNowMillis(2)
                .setCompletion(Completion.newBuilder().setOperationId(id).setValue(value)));
        assertEquals(value, done.getState().getResult());
    }

    @Test
    void bothOutcomesRequireOneStrictHeaderObject() throws Exception {
        var fields = new LinkedHashMap<>(((ReLangRecord) HttpBinding.fixture("run", "id", 1, URL)).getFields());
        for (var json : List.of("{x:'ok'}", "{", "[]", "{}{}", "{\"x\":[true]}")) {
            fields.put("headers", new ReLangJson(json));
            fields.put("status", 200L);
            assertThrows(IllegalArgumentException.class, () -> ActionBinding.checkReply("http.get", URL,
                    new ReLangRecord("http.HttpResponse", fields)));
            fields.put("status", 404L);
            assertThrows(IllegalArgumentException.class, () -> ReLangFailure.create("ActionFailed", "run", "id", 1,
                    Map.of("actionName", "http.get", "actionType", "http",
                            "actionError", new ReLangRecord("HttpStatus", fields))));
        }
        fields.put("status", 299L);
        fields.put("headers", new ReLangJson("{\"x\":[\"a\",\"b\"]}"));
        ActionBinding.checkReply("http.get", URL, new ReLangRecord("http.HttpResponse", fields));
    }

    @Test
    void rejectsMalformedRepliesAndAcceptsOnlySuccessStatusesAsData() throws Exception {
        var module = compile();
        var first = send(module, start(URL));
        var id = first.getCommands(0).getOperationId();
        var original = (ReLangRecord) HttpBinding.fixture("run", id, 2, URL);
        for (var field : Map.<String, Object>of("status", 404L, "statusText", 42L,
                "body", "hello", "headers", new ReLangJson("{\"x\":[1]}"), "extra", true).entrySet()) {
            var fields = new LinkedHashMap<>(original.getFields());
            fields.put(field.getKey(), field.getValue());
            var value = StateValueCodec.toProto(new ReLangRecord("http.HttpResponse", fields));
            var event = StepRequest.newBuilder().setState(first.getState()).setNowMillis(2)
                    .setCompletion(Completion.newBuilder().setOperationId(id).setValue(value));
            assertEquals("INVALID_VALUE", send(module, event.setValidateOnly(true)).getInvalidReply());
            assertThrows(StepException.class, () -> send(module, event.setValidateOnly(false)));
        }
        assertThrows(IllegalArgumentException.class, () -> ReLangFailure.create("ActionFailed", "run", id, 2,
                Map.of("actionName", "http.get", "actionType", "http",
                        "actionError", new ReLangRecord("HttpStatus", original.getFields()))));
    }

    @Test
    void rejectsInvalidUrlsLocallyAndRejectsTamperedPendingState() throws Exception {
        var module = compile();
        var first = send(module, start(URL).addActionTimeouts(ActionTimeout.newBuilder()
                .setActionName("http").setTimeoutMillis(50).setMaxAttempts(2)));
        assertEquals(51, first.getCommands(0).getDeadlineMillis());
        assertEquals(2, first.getCommands(0).getMaxAttempts());
        for (var url : List.of("file:///etc", "https://", "relative", "https://example.test:65536")) {
            var done = send(module, start(url));
            assertEquals(0, done.getCommandsCount());
            var failure = (ReLangFailure) StateValueCodec.fromProto(done.getState().getResult(), null);
            assertEquals("http", failure.member("actionType"));
            assertEquals("InvalidRequest", ((ReLangRecord) failure.member("actionError")).getTypeName());
            StepProgram.load(module).validate(done.getState());
            var broken = first.getState().toBuilder();
            broken.getOperationsBuilder(0).getCommandBuilder().setArgument(StateValueCodec.toProto(url));
            assertThrows(StepException.class, () -> StepProgram.load(module).validate(broken.build()));
        }
        for (var version : List.of("http-v0", "http-v2", "payments-v1")) {
            var broken = first.getState().toBuilder();
            broken.getOperationsBuilder(0).getCommandBuilder().setBindingVersion(version);
            assertThrows(StepException.class, () -> StepProgram.load(module).validate(broken.build()));
        }
    }
}
