package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecordDecodingTypeTest {
    private static CheckedSource check(String source) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", source, "decode.re").build());
    }

    private static String rejects(String source, String target) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(source), source);
        var error = failure.getErrors().getFirst();
        assertEquals("RL2022", error.code(), source);
        assertEquals(target, error.sourceSnippet(), source);
        return error.help();
    }

    @Test
    void infersConcreteTypesThroughAliasesAndRecursiveFields() {
        var checked = check("""
                type Raw = Json
                type User { id: Int, name: String?, active: Bool, tags: [Raw], children: [Profile?]? }
                type Profile { score: Float?, parent: User? }
                type Alias = User
                sealed type State = Ready
                type Ready: State { n: Int }
                fn strict(j: Raw) = j as Alias
                fn safe(j: Json?) = j as? User
                fn missing() = ({ "id": 7, "extra": 0 }) as? User
                fn variant(j: Json) = (j as Ready).n
                """);
        var functions = checked.functions();
        assertEquals("User", functions.get("strict").returnType().displayName());
        assertEquals("User?", functions.get("safe").returnType().displayName());
        assertEquals("User?", functions.get("missing").returnType().displayName());
        assertEquals("Int", functions.get("variant").returnType().displayName());
    }

    @Test
    void rejectsUnsupportedFieldsEvenInsideRecursiveOptionalsAndLists() {
        for (var field : List.of("*Int", "Map<String, Int>", "Int & String", "Int | Bool",
                "Duration", "Timestamp", "Bytes", "Unit", "Failure", "None")) {
            for (var op : List.of("as", "as?")) {
                var help = rejects("""
                        type Root { children: [Nested?]? }
                        type Nested { parent: Root?, payload: %s }
                        type Alias = Root
                        fn decode(j: Json) = j %s Alias
                        """.formatted(field, op), "Alias");
                assertTrue(help.contains("Nested.payload"), help);
            }
        }
    }

    @Test
    void requiresJsonAndAConcreteRecord() {
        var strict = rejects("type User {} fn decode(j: Json?) = j as User", "User");
        assertTrue(strict.contains("as?"));
        for (var op : List.of("as", "as?")) {
            rejects("signal Ping {} fn decode(j: Json) = j " + op + " Ping", "Ping");
            rejects("sealed type S = A type A: S {} fn decode(j: Json) = j " + op + " S", "S");
            rejects("type User {} fn decode(j: String) = j " + op + " User", "User");
            assertTrue(rejects("type User {} fn decode(j: Json) = j " + op + " [User]", "[User]")
                    .contains("record"));
        }
    }
}
