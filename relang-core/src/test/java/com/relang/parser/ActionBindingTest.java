package com.relang.parser;

import com.oracle.truffle.api.source.Source;
import com.relang.module.ModuleBundle;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ActionBindingTest {
    private static final Path ROOT = Path.of("../examples/bindings").toAbsolutePath().normalize();
    private static final String IMPORTS = """
            import * as payments from payments
            import AccountId, PaymentId from payments
            """;

    private static ModuleBundle bundle() throws IOException {
        return ModuleBundle.load(ROOT, ROOT.resolve("checkout.relang"), Map.of());
    }

    private static CheckedSource link(String payments, String main) {
        return ModuleLinker.link("checkout", Map.of("payments", payments, "checkout", main), List.of()).checked();
    }

    @Test
    void canonicalModuleSeparatesCreatingWorkFromAwaitingItsResult() throws IOException {
        var bundle = bundle();
        var source = ModuleLinker.link(bundle.module(), bundle.sources(), List.of()).checked();
        assertTrue(source.warnings().isEmpty(), source.warnings()::toString);
        var effects = FunctionEffects.analyze(source);
        var charge = effects.function("checkout.charge");
        assertTrue(charge.proven());
        assertFalse(charge.pure());
        assertFalse(charge.maySuspend());
        assertTrue(effects.function("checkout.process").maySuspend());
        var call = source.callSignatures().keySet().stream()
                .filter(c -> c.ID().getText().equals("boundAction")).findFirst().orElseThrow();
        var result = assertInstanceOf(ReLangType.AwaitableType.class, source.typeOf(call));
        assertEquals(ReLangType.union(List.of(new ReLangType.UserType("payments.Receipt"),
                new ReLangType.UserType("payments.Declined"))), result.inner());
    }

    @Test
    void reloadingTheProviderContractRechecksTheUnchangedCaller() throws IOException {
        var payments = bundle().sources().get("payments");
        var main = IMPORTS + "fn send(a: AccountId, b: AccountId) = payments.transfer(a, 2, b)";
        var warnings = link(payments, main).warnings();
        assertEquals(1, warnings.size());
        assertEquals("RL2023", warnings.getFirst().code().value());
        assertEquals("Use labels in source order: sender: a, amount: 2, recipient: b.", warnings.getFirst().help());
        assertTrue(link(payments, main.replace("2, b)", "2, recipient: b)")).warnings().isEmpty());
        assertTrue(link(payments, IMPORTS + """
                fn send(sender: AccountId, recipient: AccountId) = payments.transfer(sender, 2, recipient)
                """).warnings().isEmpty());
        var revised = payments.replace("recipient: AccountId", "recipient: PaymentId");
        var failure = assertThrows(ModuleLinker.LinkException.class, () -> link(revised, main));
        var diagnostic = failure.diagnostics().getFirst();
        var location = failure.locations().at(diagnostic.primaryRange());
        assertEquals("checkout", location.module());
        assertEquals(main.lines().toList().getLast().lastIndexOf('b'), location.range().startColumn());
        assertTrue(diagnostic.message().contains("PaymentId"), diagnostic::message);
        assertTrue(link(revised, main.replace("b: AccountId", "b: PaymentId")).warnings().isEmpty());
        assertThrows(ModuleLinker.LinkException.class, () -> link(payments, main.replace("2,", "2.0,")));
    }

    @Test
    void onlyTheLinkedAdapterCanIssuePaymentIntents() throws IOException {
        var payments = bundle().sources().get("payments");
        var adapter = ModuleLinker.link("payments", Map.of("payments", payments), List.of());
        assertTrue(adapter.checked().warnings().isEmpty());
        for (var call : List.of("boundAction(\"payments.charge\", order)",
                "request(\"payments.charge\", order, 1, 1s)")) {
            var main = "import Order from payments\nfn send(order: Order) = " + call;
            var failure = assertThrows(ModuleLinker.LinkException.class, () -> link(payments, main));
            assertTrue(failure.diagnostics().getFirst().message().contains("payments adapter"));
        }
    }

    @Test
    void reservedActionsRemainKnownThroughGroupingAndConstants() throws IOException {
        var payments = bundle().sources().get("payments");
        for (var name : List.of("(\"payments.charge\")", "NAME", "((NAME))")) {
            var source = "import Order from payments\nconst NAME = \"payments.transfer\"\n"
                    + "fn send(order: Order) = request(" + name + ", order, 1, 1s)";
            var failure = assertThrows(ModuleLinker.LinkException.class, () -> link(payments, source), name);
            var diagnostic = failure.diagnostics().getFirst();
            assertTrue(diagnostic.message().contains("payments adapter"), diagnostic::message);
            assertEquals(source.lines().toList().getLast().indexOf(name),
                    failure.locations().at(diagnostic.primaryRange()).range().startColumn());
        }
    }

    @Test
    void rejectsDynamicNamesWrongFamilyAndMalformedShapesBeforeDispatch() throws IOException {
        var sources = bundle().sources();
        var payments = sources.get("payments");
        for (var invalid : List.of(
                payments.replace("\"payments.charge\"", "order.id"),
                payments.replace("payments.charge", "unknown.charge"),
                payments.replace("payments.charge", "payments.transfer"),
                payments.replace("total: Int", "total: Float"),
                payments.replace("reason: String", "reason: Int"),
                payments.replace("reason: String", ""),
                payments.replace("reason: String", "reason: String, extra: Int"),
                payments.replace("type Receipt", "signal Receipt"))) {
            var failure = assertThrows(ModuleLinker.LinkException.class,
                    () -> link(invalid, sources.get("checkout")), invalid);
            assertEquals("payments", failure.locations().at(failure.diagnostics().getFirst().primaryRange()).module());
        }
    }

    @Test
    void paymentErrorsHaveRuntimeOwnedTagsAndReadableFields() {
        for (var type : List.of("ProviderUnavailable", "InvalidRequest")) {
            var detail = "fn detail(e: " + type + "): String = e.reason";
            ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", detail, "error.re").build());
            for (var bad : List.of(type + "(\"forged\")", "type " + type + " { reason: String }")) {
                assertThrows(ReLangTypeCheckException.class, () ->
                        ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", bad, "error.re").build()));
            }
        }
    }
}
