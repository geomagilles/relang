package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.TypeError;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SealedVariantTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "family.re").build());
    }

    private static TypeError rejects(String text, String at) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var error = failure.getErrors().getFirst();
        assertEquals("RL2020", error.code(), text);
        assertEquals(at, error.sourceSnippet(), text);
        assertEquals(text.lastIndexOf(at), error.column(), text);
        return error;
    }

    @Test
    void declarationsMayPrecedeOrFollowTheFamily() {
        var checked = check("""
                type A: Alias {}
                sealed type S = A | B
                type Alias = S
                type B: S { n: Int }
                fn pick(first: Bool): S = if first { A() } else { B(2) }
                let s: Alias = pick(false); s
                """);
        var types = new ReLangTypeChecker().collectTypes(checked.tree());
        for (var name : List.of("A", "B")) {
            assertEquals("S", types.get(name).sealedParent());
            assertTrue(checked.constructors().containsKey(name));
        }
        assertFalse(checked.constructors().containsKey("S"));
    }

    @Test
    void eachMemberNamesOneConcreteRecordOfThisFamily() {
        assertEquals("Missing record declaration for variant 'Missing' of sealed type 'S'",
                rejects("sealed type S = Missing", "Missing").message());
        rejects("type A: S {} sealed type S = A | A", "A");
        rejects("type A {} sealed type S = A", "A");
        assertEquals("Signal 'A' cannot be a variant of sealed type 'S'",
                rejects("signal A: S {} sealed type S = A", "A").message());
        rejects("type A: S {} type T = A sealed type S = A | T", "T");
        rejects("sealed type S = S", "S");
        rejects("sealed type S = A type A: S {} sealed type T = A", "A");
        rejects("sealed type S = A type A: S {} type A: S {}", "A");
    }

    @Test
    void parentsCannotExtendClosedGroupsOrOtherRecords() {
        assertEquals("Sealed type 'S' does not list record 'B'",
                rejects("sealed type S = A type A: S {} type B: S {}", "S").message());
        assertEquals("Unknown parent type 'Unknown'", rejects("type A: Unknown {}", "Unknown").message());
        assertEquals("Parent type 'Base' is not sealed",
                rejects("type Base {} type A: Base {}", "Base").message());
        rejects("sealed type S = A type A: S {} type T = S type B: T {}", "T");
    }

    @Test
    void scriptCompletionRecognizesAliasesDespiteUnresolvedCalls() {
        var source = Source.newBuilder("relang", """
                sealed type S = A
                type A: S {}
                type Alias = A
                type Other {}
                fn second(): S = incomplete()
                fn third(): S = second()
                """, "script.re").build();
        assertEquals(Map.of("A", "S", "Alias", "S"), ReLangTypeChecker.variantParents(source));
        assertThrows(ReLangTypeCheckException.class, () -> ReLangTypeChecker.parseAndCheck(source));
    }

    @Test
    void rejectOpenDeclarationsAndLegacyConstruction() {
        for (var text : List.of("sealed S type A: S {}", "sealed type S =", "sealed type S = A |",
                "sealed type S = A type A: S {} A {}")) {
            assertThrows(ReLangSyntaxException.class, () -> check(text), text);
        }
        rejects("sealed type S = A type A: S {} S()", "S()");
    }
}
