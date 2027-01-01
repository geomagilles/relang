package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.relang.module.ModuleBundle;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HttpBindingTest {
    private static final Path ROOT = Path.of("../examples/bindings").toAbsolutePath().normalize();

    private static Map<String, String> sources() throws IOException {
        return ModuleBundle.load(ROOT, ROOT.resolve("fetch.relang"), Map.of()).sources();
    }

    @Test
    void directAndImportedCallsProduceNominalResponses() throws IOException {
        var sources = sources();
        var local = ModuleLinker.link("http", Map.of("http", sources.get("http")), List.of()).checked();
        assertResponse(local, "http.HttpResponse");
        var linked = ModuleLinker.link("fetch", sources, List.of()).checked();
        assertResponse(linked, "http.HttpResponse");
        var effects = FunctionEffects.analyze(linked);
        assertFalse(effects.function("http.get").pure());
        assertFalse(effects.function("http.get").maySuspend());
        assertTrue(effects.function("fetch.load").maySuspend());
    }

    private static void assertResponse(CheckedSource source, String name) {
        assertTrue(source.warnings().isEmpty(), source.warnings()::toString);
        var call = source.callSignatures().keySet().stream()
                .filter(c -> c.ID().getText().equals("boundAction")).findFirst().orElseThrow();
        var result = assertInstanceOf(ReLangType.AwaitableType.class, source.typeOf(call));
        assertEquals(new ReLangType.UserType(name), result.inner());
    }

    @Test
    void onlyHttpMayBindGetAndItsRecordMustMatch() throws IOException {
        var sources = sources();
        var adapter = sources.get("http");
        for (var invalid : List.of(
                adapter.replace("body: Bytes", "body: String"),
                adapter.replace("headers: Json", "headers: Json, extra: Int"),
                adapter.replace("type HttpResponse", "signal HttpResponse"),
                adapter.replace("\"http.get\"", "url"),
                adapter.replace("http.get", "http.post"))) {
            var failure = assertThrows(ModuleLinker.LinkException.class, () ->
                    ModuleLinker.link("fetch", Map.of("http", invalid, "fetch", sources.get("fetch")), List.of()));
            assertEquals("http", failure.locations().at(failure.diagnostics().getFirst().primaryRange()).module());
        }
        for (var call : List.of("boundAction(\"http.get\", url)", "request((NAME), url, 1, 1s)")) {
            var caller = "const NAME = \"http.get\"\nfn send(url: String) = " + call;
            var failure = assertThrows(ModuleLinker.LinkException.class, () ->
                    ModuleLinker.link("fetch", Map.of("fetch", caller), List.of()));
            assertTrue(failure.diagnostics().getFirst().message().contains("http adapter"));
        }
    }

    @Test
    void invalidUrlTypePointsToArgumentInCaller() throws IOException {
        var sources = sources();
        var caller = sources.get("fetch").replace("get(url)", "get(42)");
        var failure = assertThrows(ModuleLinker.LinkException.class, () ->
                ModuleLinker.link("fetch", Map.of("http", sources.get("http"), "fetch", caller), List.of()));
        var diagnostic = failure.diagnostics().getFirst();
        assertEquals("RL2001", diagnostic.code().value());
        assertTrue(diagnostic.help().contains("String"));
        var location = failure.locations().at(diagnostic.primaryRange());
        assertEquals("fetch", location.module());
        assertEquals(caller.lines().filter(line -> line.contains("get(42)")).findFirst().orElseThrow().indexOf("42"),
                location.range().startColumn());
    }

    @Test
    void httpErrorsExposeTypedFieldsButCannotBeConstructed() {
        var detail = """
                fn code(e: HttpStatus): Int = e.status
                fn text(e: HttpStatus): String = e.statusText
                fn headers(e: HttpStatus): Json = e.headers
                fn body(e: HttpStatus): Bytes? = e.body
                fn partial(e: InvalidResponse): Bytes? = e.partialData
                fn message(e: InvalidResponse): String = e.message
                """;
        ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", detail, "error.re").build());
        for (var type : List.of("HttpStatus", "InvalidResponse")) {
            for (var bad : List.of(type + "()", "type " + type + " { reason: String }")) {
                assertThrows(ReLangTypeCheckException.class, () ->
                        ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", bad, "error.re").build()));
            }
        }
    }
}
