package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ModuleSourceTest {
    private static CheckedSource check(String text) {
        return ModuleSource.check("shop.orders", text, List.of());
    }

    private static TypeError rejects(String code, String program) {
        var error = assertThrows(ReLangTypeCheckException.class, () -> check(program), program).getErrors().getFirst();
        assertEquals(code, error.code(), program);
        return error;
    }

    @Test
    void standaloneModuleChecksPrivateVariantsBeforeExportingAliases() {
        var declarations = "private sealed type S = A private type A: S {} private type Internal = A ";
        check(declarations + "fn local(): S = Internal()");
        assertEquals("Alias", rejects("RL2020", declarations + "type Alias = Internal").sourceSnippet());
    }

    @Test
    void publicEntryCanUsePrivateMembersDeclaredLater() {
        var text = """
                fn total(): Int = helper()
                private fn helper() = N
                private const N: Int = 3
                private type Order { n: Int }
                private signal Update { value: Order }
                """;
        var checked = check(text);
        assertEquals("shop/orders.relang", checked.source().getName());
        assertEquals(text, checked.source().getCharacters().toString());
        assertEquals("Int", ModuleSource.entry(checked, "total").returnType().displayName());
        var read = checked.constantReads().entrySet().iterator().next();
        assertEquals(2, read.getKey().start.getLine());
        assertEquals(3, read.getValue().start.getLine());
        assertEquals("3", read.getValue().getText());
        assertEquals("Int", checked.typeOf(read.getValue()).displayName());
        for (var entry : List.of("helper", "N", "Order", "Update", "timer", "missing", "")) {
            assertThrows(IllegalArgumentException.class, () -> ModuleSource.entry(checked, entry), entry);
        }
    }

    @Test
    void linkedBuiltinsAreCallableButCannotBeEntriesOrHiddenByDeclarations() {
        var builtin = new ReLangTypeChecker.FunctionSignature("host", List.of(), 0, ReLangType.IntType.INSTANCE, null);
        var checked = ModuleSource.check("orders", "fn total() = host()", List.of(builtin));
        assertEquals("Int", ModuleSource.entry(checked, "total").returnType().displayName());
        assertThrows(IllegalArgumentException.class, () -> ModuleSource.entry(checked, "host"));
        assertThrows(ReLangTypeCheckException.class,
                () -> ModuleSource.check("orders", "const host = 1", List.of(builtin)));
    }

    @Test
    void constantsResolveLexicallyIncludingDefaultsTemplatesAndCasts() {
        var checked = check("""
                const N = 3
                fn a(N: Int = N) = N
                fn b() { let N = true; N }
                fn c() = "$N"
                fn d() = N as Float
                fn e() { for N in [true] { N }; N }
                """);
        assertEquals(4, checked.constantReads().size());
        assertEquals("Bool", ModuleSource.entry(checked, "b").returnType().displayName());
        assertEquals("Int", ModuleSource.entry(checked, "e").returnType().displayName());
        var error = rejects("RL2026", "const N = 1\nfn f() { N = 2 }");
        assertEquals(2, error.line());
        assertTrue(error.fixes().isEmpty());
    }

    @Test
    void allScalarKindsAndEscapedDollarAreValid() {
        for (var value : List.of("1", "2.0", "3s", "b\"hi\"", "true", "false", "unit", "none", "\"\\$x\"")) {
            var checked = check("const X = " + value + "\nfn read() = X");
            assertEquals(1, checked.constantReads().size(), value);
        }
        check("const X: Int? = none\nfn read(): Int? = X");
        rejects("RL2001", "const N: Float = 3");
        rejects("RL2001", "const N: Int = none");
    }

    @Test
    void evenUnusedConstantsMustBeLiteralAndNonInterpolated() {
        for (var value : List.of("\"$x\"", "\"${1}\"", "timer(1s)", "N", "[3]", "1 + 1", "-1", "(1)")) {
            var error = rejects("RL2020", "const N = 1\nconst X = " + value);
            assertEquals(2, error.line());
            assertEquals(10, error.column());
        }
    }

    @Test
    void moduleMembersShareOneNamespace() {
        for (var program : List.of("const N = 1 const N = 2", "fn f() = 0 const f = 2",
                "const X = 1 type X {}", "signal X {} type X {}", "type X {} fn X() = 2",
                "private fn f() = 1 fn f() = 2", "const timer = 0", "private type X {} const X = 1",
                "private const X = 1 fn X() = 0", "fn X() = 0 private signal X {}")) {
            rejects("RL2020", program);
        }
    }

    @Test
    void duplicateModuleFieldsCannotConcealHandleTypes() {
        for (var kind : List.of("type", "signal", "private type", "private signal")) {
            for (var fields : List.of("h: *Int,\nh: Int", "h: Int,\nh: *Int")) {
                var error = rejects("RL2020", kind + " Box { " + fields + " } fn run(b: Box) = 1");
                assertEquals(2, error.line());
                assertTrue(error.message().contains("Field 'h'"));
            }
        }
        check("type A { h: *Int } signal B { h: Int }");
        rejects("RL2030", "type A { h: Int } signal B { h: *Int }");
    }

    @Test
    void moduleTypesCannotShadowIntrinsicTypes() {
        for (var name : List.of("Int", "Float", "Bool", "String", "Unit", "None", "Bytes",
                "Duration", "Timestamp", "Json", "Failure")) {
            rejects("RL2020", "type " + name + " { h: *Int }");
        }
        rejects("RL2020", "private signal Int { h: *Int }");
        rejects("RL2020", "private sealed type Int = I private type I: Int {}");
        check("type Product { h: Int } fn read(p: Product) = p.h");
        ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang",
                "type Int { h: Int } let x: Int = 1; Int(h: x)", "script.re").build());
        var collision = assertThrows(ReLangTypeCheckException.class, () -> ReLangTypeChecker.parseAndCheck(
                Source.newBuilder("relang", "type None { h: Int }", "script.re").build()));
        assertEquals("None", collision.getErrors().getFirst().sourceSnippet());
    }

    @Test
    void modulesRejectTopLevelExecutionAndUnlinkedImports() {
        for (var command : List.of("let x = 1", "timer(1s)", "return", "3", "checkpoint")) {
            var error = assertThrows(ReLangSyntaxException.class,
                    () -> check("fn f() = 1\n" + command)).getErrors().getFirst();
            assertEquals(2, error.line());
            assertEquals("RL1001", error.code());
        }
        assertThrows(ReLangSyntaxException.class, () -> check("import x from other"));
        assertThrows(ReLangSyntaxException.class, () -> check("export x from other"));
        var script = ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang",
                "let const = 1; let private = 2; const + private", "orders.re").build());
        assertEquals(3, script.tree().command().size());
        assertThrows(ReLangSyntaxException.class, () -> ReLangTruffleParser.parseAntlr(
                Source.newBuilder("relang", "fn f() = 0 type X {}", "orders.re").build()));
        assertThrows(IllegalArgumentException.class, () -> ModuleSource.entry(script, "timer"));
    }

    @Test
    void topLevelExpectationsRespectSourceKindAndScriptDeclarationOrder() {
        for (var prefix : List.of("", "type Order {}", "fn f(): Int = 1", "let x = 1")) {
            var source = Source.newBuilder("relang", prefix + "\n  }", "orders.re").build();
            var error = assertThrows(ReLangSyntaxException.class,
                    () -> ReLangTruffleParser.parseAntlr(source)).getErrors().getFirst();
            assertEquals("RL1001", error.code());
            assertEquals(2, error.line());
            var message = error.message();
            assertTrue(message.contains("'fn'"), message);
            assertFalse(message.contains("'private'"), message);
            assertFalse(message.contains("'const'"), message);
            for (var keyword : List.of("'sealed'", "'type'", "'signal'")) {
                assertEquals(prefix.isEmpty() || prefix.startsWith("type"), message.contains(keyword), message);
            }
        }
        var module = assertThrows(ReLangSyntaxException.class,
                () -> check("fn f(): Int = 1\n  }")).getErrors().getFirst().message();
        for (var keyword : List.of("'private'", "'const'", "'type'")) {
            assertTrue(module.contains(keyword), module);
        }
    }

    @Test
    void everyDottedSegmentMustBeAnIdentifier() {
        ModuleSource.validateName("shop_2._east.try");
        for (var module : List.of("", ".", "a.", ".a", "a..b", "a-b", "a/b", "a\\b", "a.3b", "a. b",
                "a.é", "a.fn", "private", "const", "catch", "wait", "a.import", "a._")) {
            assertThrows(IllegalArgumentException.class, () -> ModuleSource.validateName(module), module);
        }
    }
}
