package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangParser;
import com.relang.parser.ReLangSyntaxException;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeChecker;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RecordConstructionTypeTest {
    @Test
    void unionCallSuggestsAnAlternative() {
        var error = assertThrows(ReLangTypeCheckException.class,
                () -> check("type A {} type B {} type S = A | B S()")).getErrors().getFirst();
        assertEquals("RL2004", error.code());
        assertTrue(error.message().contains("`S` has no constructor"));
        assertTrue(error.help().contains("alternative"));
    }

    private static final String POINT = "type P { x: Int, y: Int = 2, z: Int? } ";

    private static CheckedSource check(String text) {
        return ReLangTypeChecker.parseAndCheck(Source.newBuilder("relang", text, "record.re").build());
    }

    private static void rejects(String code, String text, String at) {
        var failure = assertThrows(ReLangTypeCheckException.class, () -> check(text), text);
        var error = failure.getErrors().getFirst();
        assertEquals(code, error.code(), text);
        assertEquals(at, error.sourceSnippet(), text);
    }

    @Test
    void fieldsActAsParametersButConstructorsAreNotFunctions() {
        var checked = check(POINT + "type Pair = P let p = Pair(y: 3, x: 1); let { x, z } = p; x");
        var signature = checked.constructors().get("P");
        assertFalse(checked.functions().containsKey("P"));
        assertNotNull(signature.declarationRange());
        assertEquals(1, signature.requiredCount());
        assertEquals(List.of("x", "y", "z"), signature.params().stream().map(p -> p.name()).toList());
        assertEquals(List.of(false, true, true), signature.params().stream().map(p -> p.hasDefault()).toList());
        var init = (ReLangParser.StatementLetContext) checked.tree().command(0).statement();
        var call = assertInstanceOf(ReLangParser.ExprCallContext.class, init.expr());
        assertEquals(signature, checked.callSignatures().get(call));
        assertEquals(List.of(1, 0), call.callArguments().callArg().stream().map(checked.argumentIndices()::get).toList());
        var local = (ReLangParser.StatementLetContext) checked.tree().command(1).statement();
        assertEquals(signature.returnType(), checked.typeOf(local.recordBinding()));
        check(POINT + "P(1); P(1, y: 3); P(x: 1, z: none)");
        check("type Marker {} Marker()");
        check("type State = Ready type Ready {} signal Seen { item: State } Seen(Ready())");
        check("type P { x: Int y: Int = x + 1, z: Int? = y } P(1)");
        check("type Box { values: [Int?] } Box([none])");
        rejects("RL2011", "type Box { values: [Int?] } Box()", "Box");
    }

    @Test
    void diagnosesBindingAndTypeErrorsAtTheRelevantField() {
        rejects("RL2011", POINT + "P(y: 3)", "P");
        rejects("RL2011", POINT + "\"missing: ${P()}\"", "P");
        rejects("RL2010", POINT + "P(1, missing: 2)", "missing: 2");
        rejects("RL2016", POINT + "P(1, x: 3)", "x: 3");
        rejects("RL2016", POINT + "P(x: 1, x: 3)", "x: 3");
        rejects("RL2016", POINT + "P(x: 1, 3)", "3");
        rejects("RL2003", POINT + "P(1, 2, 3, 4)", "P(1, 2, 3, 4)");
        rejects("RL2001", POINT + "P(1.0)", "1.0");
        rejects("RL2001", "type Box { f: Float = 2 } Box(2.0)", "2");
        rejects("RL2002", "type Box { f: Int = g, g: Int = 2 } Box()", "g");
        rejects("RL2002", "type Box { f: Int = n } fn make(n: Int) = Box()", "n");
        rejects("RL2001", "type A {} type B {} type Box { a: A } Box(B())", "B()");
        rejects("RL2004", "type S = A | Int type A {} S()", "S()");
        rejects("RL2020", "type P { x: Int, x: Bool }", "x: Bool");
        rejects("RL2020", "type P {} fn P() = 0", "fn P() = 0");
        rejects("RL2020", "type P {} type A = P fn A() = 0", "fn A() = 0");
    }

    @Test
    void defaultsCannotExitTheConstructorOrReplaceSuppliedFields() {
        rejects("RL2020", "type P { x: Int = if true { return P(x: 3) } else { 1 }, y: Int = 5 } P(y: 9).y",
                "return P(x: 3)");
        rejects("RL2020", "type P { x: Int = load() catch return } fn load(): !Int = 7; P()", "return");
        rejects("RL2020", "type P { x: String = \"${load() catch return}\" } fn load(): !Int = 7; P()", "return");
        check("type P { x: Int = load()! } fn load(): Int? = none; P()");
        check("type P { x: Int = load() } fn load(): Int { return 7 } P()");
        check("type P { x: Int } fn make(): P { P(if true { return P(3) } else { 1 }) }");
    }

    @Test
    void destructuresNominalRecordsInListsAndNestedProducts() {
        check(POINT + "type Pair = P let points = [P(1), P(2)]; for { y, x } in points { x + y }");
        check(POINT + "let ({ x } & b) = (P(1) & 2); x + b");
        check(POINT + "for (b & { y }) in [(3 & P(1))] { y + b }");
        check("signal Seen { id: Int } let { id } = Seen(1); id + 1");
        check(POINT + "var { x } = P(1); x = x + 1");
        rejects("RL2010", POINT + "for { w } in [P(1)] { w }", "w");
        rejects("RL2020", POINT + "for { x, x } in [P(1)] { x }", "x");
        rejects("RL2020", POINT + "let (x & { x }) = (1 & P(2))", "x");
        check(POINT + "type Pair = P let { x }: Pair = P(1); x");
        rejects("RL2001", POINT + "type Q { x: Int } let { x }: Q = P(1)", "P(1)");
        rejects("RL2001", POINT + "for { x } in [1] { x }", "{ x }");
        rejects("RL2001", POINT + "fn f(p: P?) { let { x } = p; x }", "{ x }");
        rejects("RL2001", POINT + "type Q { x: Int } fn f(p: P | Q) { let { x } = p; x }", "{ x }");
        rejects("RL2001", "type S = A | B type A { x: Int } type B { x: Int } "
                + "fn f(s: S) { let { x } = s; x }", "{ x }");
    }

    @Test
    void cannotInferARecordFromAnUnknownHostResult() {
        var host = new ReLangTypeChecker.FunctionSignature("read", List.of(), 0, new ReLangType.UnknownType(), null);
        var source = Source.newBuilder("relang", POINT + "let { x } = read()", "record.re").build();
        var failure = assertThrows(ReLangTypeCheckException.class,
                () -> ReLangTypeChecker.parseAndCheck(source, List.of(host)));
        var error = failure.getErrors().getFirst();
        assertEquals("RL2001", error.code());
        assertEquals("{ x }", error.sourceSnippet());
    }

    @Test
    void aRecordBindingAnnotationDoesNotDecodeJson() {
        var prefix = POINT + "fn read(reply: Json): Int { let { x }: P = ";
        rejects("RL2001", prefix + "reply; x }", "reply");
        check(prefix + "reply as P; x }");
    }

    @Test
    void rejectsPrefixedAndEmptyBindings() {
        for (var source : List.of("let P { x } = P(1)", "var P { x } = P(1)",
                "for P { x } in [P(1)] { x }", "let (P { x } & b) = (P(1) & 2)", "let {} = P(1)")) {
            assertThrows(ReLangSyntaxException.class, () -> check(POINT + source), source);
        }
    }

    @Test
    void warnsOnceForRepeatedExplicitPositionalTypes() {
        assertTrue(check(POINT + "P(1); P(1, y: 2); P(y: 2, x: 1)").warnings().isEmpty());
        var warnings = check(POINT + "P(1, 2)").warnings();
        assertEquals(1, warnings.size());
        assertEquals("RL2023", warnings.getFirst().code().value());
        assertTrue(warnings.getFirst().help().contains("x: 1, y: 2"));
        var domain = "type AccountId { n: Int } type PaymentId { n: Int } type Id = AccountId ";
        var repeated = domain + "type Transfer { a: AccountId, b: PaymentId, c: Id, ok: Bool } ";
        var warning = check(repeated + "Transfer(AccountId(1), PaymentId(2), Id(3), true)").warnings().getFirst();
        assertEquals(2, warning.notes().size());
        assertTrue(warning.help().contains("c: Id(3), ok: true"));
        assertTrue(check(domain + "type Tx { a: AccountId, b: PaymentId } Tx(Id(1), PaymentId(2))").warnings().isEmpty());
    }

    @Test
    void recordBracesOnlyBindAndControlBlocksKeepTheirOwner() {
        assertThrows(ReLangSyntaxException.class, () -> check(POINT + "P { x: 1 }"));
        rejects("RL2019", POINT + "P { x }", "{ x }");
        rejects("RL2019", POINT + "P(1) { x }", "{ x }");
        rejects("RL2019", "fn f() = 1; f { x -> x }", "{ x -> x }");
        check(POINT + "let ok = true; if ok { P(1) }; while ok { break }");
        check(POINT + "let points = [P(1)]; for p in points { p.x }");
        check(POINT + "let xs = [P(1)]; xs.any { it.x == 1 }; \"${P(2).x} ${xs.any { it.x == 1 }}\"");
    }
}
