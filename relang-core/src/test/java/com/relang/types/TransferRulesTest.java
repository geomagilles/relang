package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.module.EntryContract;
import com.relang.parser.ModuleLinker;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import com.relang.parser.ReLangTypeChecker.ParamSignature;
import com.relang.parser.TransferRules;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TransferRulesTest {
    private static final String FAMILY = """
            type State = Ready | Waiting
            type Ready {}
            type Waiting { pending: [*Timestamp] }
            """;

    private static void check(String text, FunctionSignature... builtins) {
        var source = Source.newBuilder("relang", text, "transfer.re").build();
        ReLangTypeChecker.parseAndCheck(source, List.of(builtins));
    }

    private static void rejects(String text, String at, FunctionSignature... builtins) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text, builtins), text);
        var error = failure.getErrors().getFirst();
        assertEquals("RL2030", error.code(), text);
        assertEquals(at, error.sourceSnippet(), text);
    }

    @Test
    void examinesTheEntirePayloadEvenWhenNoHandleIsPresent() {
        for (var code : List.of(
                "let data: [*Int] = []",
                "let data: Int | *Timestamp = 42",
                "let data: (*Int)? = none",
                "let data: Map<String, [*Int]> = {}",
                "type Box { values: [*Int] } let data = (Box([]) & 1)",
                FAMILY + "let data: State = Ready()")) {
            rejects(code + "; request(\"save\", data, 1, 1h)", "data");
        }
        rejects("request(timeout: 1h, attempts: 1, name: \"save\", argument: timer(1m))", "timer(1m)");
        rejects("signal Update { packet: [Packet?] } type Packet { next: Packet?, state: State } " + FAMILY,
                "[Packet?]");
    }

    @Test
    void unresolvedFieldsDoNotImplyHandlesInDependentSignals() {
        for (var source : List.of(
                "type P { x: Missing } signal S { p: P } 1",
                "type P { x: Map<Missing, Int> } signal S { p: P } 1",
                "type P { x: Missing, next: P? } type Outer { ps: [P]? } signal S { p: Outer } signal T { p: P } 1",
                "type State = A | B type A {} type B { x: Missing } signal S { p: State } 1")) {
            var errors = assertThrows(ReLangTypeCheckException.class, () -> check(source)).getErrors();
            assertEquals(1, errors.size(), source);
            assertEquals("RL2009", errors.getFirst().code(), source);
            assertEquals("Missing", errors.getFirst().sourceSnippet(), source);
        }
        var invalid = "type P { x: Missing, h: [*Int] } signal S { p: P } 1";
        var errors = assertThrows(ReLangTypeCheckException.class, () -> check(invalid)).getErrors();
        assertTrue(errors.stream().anyMatch(e -> e.code().equals("RL2030") && e.sourceSnippet().equals("P")));
    }

    private static FunctionSignature dispatchSignature() {
        var unknown = new ReLangType.UnknownType();
        return new FunctionSignature("dispatch", List.of(
                new ParamSignature("action", new ReLangType.StringType(), null),
                new ParamSignature("argument", unknown, null)), 2, new ReLangType.AwaitableType(unknown), null);
    }

    @Test
    void optionalHandleListsRetainTheirInspectionMethods() {
        for (var expression : List.of("[none, h, k]", "[h, none, k]", "[h, k, none]")) {
            var source = "let h = timer(1s); let k = dispatch(\"echo\", 2); let xs = " + expression
                    + "; for x in xs { if x != none { x.isResolved() } }; 1";
            check(source, dispatchSignature());
        }
    }

    @Test
    void distinguishesRuntimeDispatchFromInlineCallsAndLocalStorage() {
        var dispatch = dispatchSignature();
        rejects(FAMILY + "let value: State = Ready(); dispatch(\"save\", value)", "value", dispatch);
        check("fn dispatch(action: String, argument: *Timestamp) = argument dispatch(\"local\", timer(1h))");
        check("fn inline(h: *Timestamp): *Timestamp = h let t = timer(1s); (inline(t) & t)");
        check("signal Update { payload: Packet } type Packet { children: [Packet?], data: Map<Int, Float> }");
        check("let reply = await dispatch(\"read\", 1); request(\"write\", reply, 1, 1h)", dispatch);
        rejects("let reply = await dispatch(\"read\", 1); request(\"write\", (reply & timer(1m)), 1, 1h)",
                "(reply & timer(1m))", dispatch);
    }

    @Test
    void entrySelectionChecksBothDirectionsButLeavesInlineHelpersAlone() {
        var source = FAMILY + """
                fn receiveState(value: State) = 1
                fn returnState(): State = Ready()
                fn inline(t: *Timestamp): *Timestamp = t
                fn main(): Ready = Ready()
                """;
        var linked = ModuleLinker.link("app", Map.of("app", source), List.of());
        for (var name : List.of("receiveState", "returnState", "inline")) {
            assertThrows(IllegalArgumentException.class, () -> EntryContract.select(linked, "app", "app." + name));
        }
        assertEquals("app.main", EntryContract.select(linked, "app", "app.main").selector());
    }

    @Test
    void restoredSignaturesRejectUnresolvedAndForgedDeclarations() {
        var integer = new ReLangType.IntType();
        var handle = new ReLangType.AwaitableType(integer);
        for (var type : List.of(new ReLangType.UserType("Missing"), new ReLangType.UnknownType(),
                new ReLangType.MapType(handle, integer), new ReLangType.ListType(handle))) {
            assertFalse(TransferRules.transferable(type, Map.of()));
            assertThrows(IllegalArgumentException.class, () -> new EntryContract.Parameter(type, true, Map.of()));
        }
    }
}
