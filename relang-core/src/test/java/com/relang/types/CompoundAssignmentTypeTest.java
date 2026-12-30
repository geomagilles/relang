package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.CheckedSource;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CompoundAssignmentTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "compound.re").build());
    }

    private static TypeError rejects(String code, String snippet, String text) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        assertEquals(1, failure.getErrors().size(), failure::getMessage);
        var error = failure.getErrors().getFirst();
        assertEquals(code, error.code(), failure::getMessage);
        assertEquals(snippet, error.sourceSnippet());
        return error;
    }

    @Test
    void checksTheArithmeticResultAgainstTheSlotAndCountsEachWrite() {
        for (var op : List.of("+=", "-=", "*=", "/=", "%=")) {
            var checked = check("fn f() { var x = 1; x " + op + " 3 }");
            assertEquals("Unit", checked.functions().get("f").returnType().displayName());
            assertTrue(checked.warnings().isEmpty(), op);
            var error = rejects("RL2006", op, "var x = 1;\n  x " + op + " 3.0");
            assertEquals(new SourceRange(2, 4, 2, 6), error.toDiagnostic().primaryRange());
        }
        check("var d: Duration = 5ms; d *= 3; d /= 2; d += 1ms; d -= 2ms");
        check("var s = \"A\"; s += \"B\"");
        check("fn f(t: Timestamp) { var x = t; x += 2ms; x -= 1ms }");
        check("var x = 1.0; x /= 2.0");
        rejects("RL2006", "%=", "var x = 1.0; x %= 2.0");
        rejects("RL2006", "*=", "var d = 5ms; d *= 1ms");
        rejects("RL2006", "+=", "var x = 1.0; x += 1");
        var mismatch = rejects("RL2001", "-=", "fn f(t: Timestamp) { var x = t; x -= t }");
        assertEquals("Timestamp", mismatch.expected());
        assertEquals("Duration", mismatch.actual());
        assertEquals(1, mismatch.notes().size());
    }

    @Test
    void immutableTargetsPointToTheNameAndOnlyLocalsOfferAnEdit() {
        var local = rejects("RL2026", "sum", "let sum = 1;\n  sum += 2");
        assertEquals(new SourceRange(2, 2, 2, 5), local.toDiagnostic().primaryRange());
        assertEquals("var", local.fixes().getFirst().edits().getFirst().newText());
        assertTrue(rejects("RL2012", "n", "fn f(n: Int) { n += 1 }").fixes().isEmpty());
        assertTrue(rejects("RL2026", "n", "for n in [1] { n -= 1 }").fixes().isEmpty());
        var constant = Map.of("main", "const n = 2\nfn f() { n *= 2 }");
        var failure = assertThrows(ModuleLinker.LinkException.class, () -> ModuleLinker.link("main", constant, List.of()));
        var error = failure.diagnostics().getFirst();
        assertEquals("RL2026", error.code().value());
        assertTrue(error.fixes().isEmpty());
        var shadow = check("var n = 1; if true { var n = 2; n += 3 }; n");
        assertEquals(1, shadow.warnings().size());
        assertEquals("RL2027", shadow.warnings().getFirst().code().value());
        assertEquals(new SourceRange(1, 4, 1, 5), shadow.warnings().getFirst().primaryRange());
    }

    @Test
    void immutableImportedConstantUsesTheLocalSpelling() {
        var files = Map.of("cfg", "const value = 2", "main", "import value as n from cfg\nfn f() { n += 1 }");
        var failure = assertThrows(ModuleLinker.LinkException.class, () -> ModuleLinker.link("main", files, List.of()));
        var error = failure.diagnostics().getFirst();
        assertEquals("RL2026", error.code().value());
        assertEquals("Cannot reassign constant 'n'", error.message());
        assertEquals(new SourceRange(2, 9, 2, 10), failure.locations().at(error.primaryRange()).range());
    }

    @Test
    void readsUnderTheGuardBeforeInnerWritesAndInvalidatesItAfterwards() {
        var prefix = "var x: Int? = 1; if x != none { ";
        check(prefix + "x += if true { x = none; 3 } else { 2 } }");
        rejects("RL2006", "+=", "var x: Int? = 1; x += 2");
        rejects("RL2006", "x + 1", prefix + "x += 2; x + 1 }");
        rejects("RL2006", "+=", prefix + "for i in [1, 2] { x += i; x = none } }");
        rejects("RL2002", "missing", "var x = 1; x += missing");
        rejects("RL2006", "2 * false", "var x = 1; x += 2 * false");
    }

    @Test
    void earlyReturnsContributeToTheFunctionButNotTheOperandType() {
        var checked = check("""
                fn update(stop: Bool): Int {
                    var total = 10
                    total += if stop { total = 40; return total } else { total = 40; 3 }
                    return total
                }
                fn exit(stop: Bool) {
                    var total = 10
                    total += if stop { total = 40; return total } else { return 7 }
                }
                """);
        assertTrue(checked.warnings().isEmpty());
        assertEquals("Int", checked.functions().get("exit").returnType().displayName());
    }
}
