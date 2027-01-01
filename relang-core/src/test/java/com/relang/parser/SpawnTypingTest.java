package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.DiagnosticCodes;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SpawnTypingTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "spawn.re").build());
    }

    private static TypeError reject(String text) {
        return assertThrows(ReLangTypeCheckException.class, () -> check(text)).getErrors().getFirst();
    }

    @Test
    void createsWorkWithoutInheritingTheChildsWaitOrSnapshotReads() {
        var checked = check("""
                fn delay(): Int { await timer(1ms); 1 }
                fn child(n: Int = delay()): String { await timer(1ms); self.id }
                fn immediate() = spawn child(2)
                fn defaults() = spawn child()
                fn argument() = spawn child(delay())
                """);
        var effects = FunctionEffects.analyze(checked);
        var immediate = effects.function("immediate");
        assertTrue(immediate.proven());
        assertFalse(immediate.pure());
        assertFalse(immediate.maySuspend());
        assertFalse(immediate.readsSnapshot());
        assertTrue(effects.function("defaults").maySuspend());
        assertTrue(effects.function("argument").maySuspend());
        assertEquals("Awaitable<String, *String>", checked.functions().get("immediate").returnType().displayName());
    }

    @Test
    void reusesArgumentChecksAndPositionalNameExemptions() {
        var checked = check("""
                type AccountId { n: Int }
                type WalletId { n: Int }
                fn pay(sender: AccountId, amount: Float, recipient: AccountId) = amount
                fn fund(sender: AccountId, amount: Float, recipient: WalletId) = amount
                let sender = AccountId(1)
                let recipient = AccountId(2)
                spawn pay(sender, 1.0, recipient)
                spawn pay(recipient, 1.0, recipient: sender)
                spawn fund(recipient, 1.0, WalletId(3))
                spawn pay(recipient, 1.0, sender)
                """);
        assertEquals(1, checked.warnings().size());
        var warning = checked.warnings().getFirst();
        assertEquals(DiagnosticCodes.TYPE_REPEATED_POSITIONAL_TYPES, warning.code());
        assertEquals("Use labels in source order: sender: recipient, amount: 1.0, recipient: sender.", warning.help());
        var mismatch = reject("fn pay(amount: Float) = amount\nspawn pay(42)");
        assertEquals(2, mismatch.line());
        assertEquals("42", mismatch.sourceSnippet());
        assertEquals("Float", mismatch.expected());
        for (var call : List.of("pay(amount: 2.0, 3.0)", "pay(2.0, amount: 2.0)", "pay(x: 2.0)", "pay()")) {
            reject("fn pay(amount: Float) = amount\nspawn " + call);
        }
    }

    @Test
    void checksEveryDeclaredAlternativeEvenWhenNoHandleWasProvided() {
        for (var source : List.of(
                "fn child(xs: [*Int]) = 1\nspawn child([])",
                "fn child(x: (*Int)? = none) = 1\nspawn child()",
                "fn child() = timer(1s)\nspawn child()",
                "type Box { tasks: [*Int] }\nfn child(): Box = Box([])\nspawn child()")) {
            var error = reject(source);
            assertEquals(DiagnosticCodes.TYPE_NOT_TRANSFERABLE.value(), error.code());
            assertEquals("child", error.sourceSnippet());
        }
    }

    @Test
    void preventsEarlyReturnFromAnOmittedParentDefault() {
        var prefix = "fn child(x: !Int, n: Int = x catch return) = n\n";
        check(prefix + "spawn child(1, 2)");
        assertTrue(reject(prefix + "spawn child(1)").message().contains("before the child"));
    }

    @Test
    void requiresANamedFunctionIncludingAcrossImports() {
        assertThrows(ReLangSyntaxException.class, () -> check("spawn { 42 }"));
        assertEquals("timer", reject("spawn timer(1ms)").sourceSnippet());
        assertEquals("Box", reject("type Box { n: Int }\nspawn Box(1)").sourceSnippet());
        var library = "type Box { n: Int } type Alias = Box fn wrap(n: Int) = Box(n)";
        var wrong = "import Alias as Make from lib\nfn main() = spawn Make(1)";
        var error = assertThrows(ModuleLinker.LinkException.class, () ->
                ModuleLinker.link("main", Map.of("main", wrong, "lib", library), List.of()));
        var diagnostic = error.diagnostics().getFirst();
        assertTrue(diagnostic.message().contains("named function"));
        assertEquals("fn main() = spawn ".length(), error.locations().at(diagnostic.primaryRange()).range().startColumn());
        var valid = "import * as L from lib\nfn main() = spawn L.wrap(1)";
        var linked = ModuleLinker.link("main", Map.of("main", valid, "lib", library), List.of());
        assertEquals("lib.wrap", linked.checked().callSignatures().entrySet().stream()
                .filter(entry -> entry.getKey().SPAWN() != null).findFirst().orElseThrow().getValue().name());
    }
}
