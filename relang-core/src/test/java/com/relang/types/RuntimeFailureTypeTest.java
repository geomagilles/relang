package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RuntimeFailureTypeTest {
    private static void check(String code) {
        ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", code, "failure.re").build());
    }

    private static void rejects(String code, String snippet, String diagnostic) {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(code), code).getErrors().getFirst();
        assertEquals(snippet, error.sourceSnippet(), code);
        assertEquals(diagnostic, error.code(), code);
    }

    @Test
    void reservedNamesCannotBeConstructedOrShadowed() {
        for (var name : List.of("Failure", "FailureMeta", "ExecutionRef", "CancellationReason", "CompensationError",
                "ActionFailed", "ActionTimedOut", "ActionCanceled", "FunctionFailed", "FunctionPanicked",
                "FunctionTimedOut", "FunctionCanceled", "AndFailed", "OrFailed", "CompensationFailed",
                "DispatchError", "HostError", "HttpStatus", "InvalidResponse")) {
            rejects(name + "(\"forged\")", name, "RL2004");
            rejects("type " + name + " {}", name, "RL2020");
            rejects("signal " + name + " {}", name, "RL2020");
            rejects("type " + name + " = Int", name, "RL2020");
            rejects("fn " + name + "() = 0", name, "RL2020");
        }
        assertThrows(ModuleLinker.LinkException.class, () -> ModuleLinker.link("main",
                Map.of("main", "fn ActionFailed() = 0"), List.of()));
        rejects("type Alias = FailureMeta; Alias()", "Alias", "RL2004");
        assertThrows(ReLangTypeCheckException.class, () -> check("json(\"{}\") as ExecutionRef"));
    }

    @Test
    void exhaustivelyInspectOnlyTheActiveVariantsFields() {
        check("""
                fn describe(f: Failure): String = match f {
                    a: ActionFailed -> match a.actionError {
                        e: HttpStatus -> e.statusText,
                        e: InvalidResponse -> e.message,
                        e: InvalidRequest -> e.reason,
                        e: HostError -> e.reason,
                        e: DispatchError -> e.reason,
                        e: ProviderUnavailable -> e.reason
                    },
                    a: ActionTimedOut -> a.actionType,
                    a: ActionCanceled -> a.reason.code,
                    a: FunctionFailed -> a.cause.meta.sourceId,
                    a: FunctionPanicked -> a.panicId,
                    a: FunctionTimedOut -> a.functionName,
                    a: FunctionCanceled -> a.meta.execution.executionId,
                    a: AndFailed -> a.cause.meta.id,
                    a: OrFailed -> a.causes[0].meta.id,
                    a: CompensationFailed -> a.failures[0].cause.meta.id
                }
                fn forward(f: AndFailed): Failure = f
                fn inspect(f: Failure): FailureMeta = if f is AndFailed { f.cause.meta } else { f.meta }
                """);
        rejects("fn f(a: Failure) = a.cause", "a.cause", "RL2010");
        rejects("fn f(a: ActionTimedOut) = a.actionError", "a.actionError", "RL2010");
        rejects("fn f(a: Failure) = a.meta.sourceId == none", "a.meta.sourceId == none", "RL2006");
    }

    @Test
    void propagationPreservesTheDeclaredAndInferredFailureAlternatives() {
        check("""
                fn explicit(x: Int | ActionFailed): Int | ActionFailed { x catch return; 1 }
                fn inferred(x: Int | ActionFailed) = x catch return
                fn several(x: Int? | ActionFailed | ActionTimedOut) = x catch return
                let first: Int | ActionFailed = explicit(1)
                let second: Int | ActionFailed = inferred(1)
                let third: Int? | ActionFailed | ActionTimedOut = several(none)
                """);
        var code = "fn wrong(x: Int | ActionTimedOut): Int | ActionFailed { x catch return; 1 }";
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(code)).getErrors().getFirst();
        assertEquals("RL2001", error.code());
        assertEquals("return", error.sourceSnippet());
        assertTrue(error.message().contains("would return ActionTimedOut"), error::message);
    }

    @Test
    void opaqueReplyCanPropagateFailuresOutsideTheKnownVariants() {
        var source = """
                fn g(x: Int | ActionFailed, c: Bool) {
                    let r = await request("a", 1, 1, 5ms)
                    let y = if c { x } else { r }
                    y catch return
                    1
                }
                """;
        var arms = "match g(1, false) { n: Int -> 1, e: ActionFailed -> 2";
        rejects(source + arms + " }", "match", "RL2028");
        check(source + arms + ", is Failure -> 3 }");
        var checked = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", source, "opaque.re").build());
        assertEquals("Failure | Int", checked.functions().get("g").returnType().displayName());
    }

    @Test
    void unwrappingAPlainOptionalCanPanicButCannotReturnFailure() {
        rejects("none!", "none!", "RL2006");
        rejects("let missing: None = none; missing!", "missing!", "RL2006");
        check("fn unwrap(value: Int?): Int = value!");
        check("fn keep(value: Int? | Failure): Int? | Failure = value!");
        rejects("fn reject(value: Int? | Failure): Int? = value!", "value!", "RL2001");
    }
}
