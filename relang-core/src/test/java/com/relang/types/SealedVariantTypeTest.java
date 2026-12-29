package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SealedVariantTypeTest {
    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "family.re").build());
    }

    private static void rejects(String text, String at) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var error = failure.getErrors().getFirst();
        assertEquals("RL2020", error.code(), text);
        assertEquals(at, error.sourceSnippet(), text);
        assertEquals(text.lastIndexOf(at), error.column(), text);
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
        rejects("sealed type S = Missing", "Missing");
        rejects("type A: S {} sealed type S = A | A", "A");
        rejects("type A {} sealed type S = A", "A");
        rejects("signal A: S {} sealed type S = A", "A");
        rejects("type A: S {} type T = A sealed type S = A | T", "T");
        rejects("sealed type S = S", "S");
        rejects("sealed type S = A type A: S {} sealed type T = A", "A");
        rejects("sealed type S = A type A: S {} type A: S {}", "A");
    }

    @Test
    void parentsCannotExtendClosedGroupsOrOtherRecords() {
        rejects("sealed type S = A type A: S {} type B: S {}", "S");
        rejects("type A: Unknown {}", "Unknown");
        rejects("type Base {} type A: Base {}", "Base");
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
