package com.relang.types;

import com.oracle.truffle.api.source.Source;
import com.relang.bytecode.StepProgram;
import com.relang.diagnostics.DiagnosticSeverity;
import com.relang.proto.StepProtos.ActionTimeout;
import com.relang.proto.StepProtos.StepRequest;
import com.relang.proto.StepProtos.Tick;
import com.relang.diagnostics.SourceRange;
import com.relang.parser.CheckedSource;
import com.relang.parser.ReLangTruffleParser;
import com.relang.parser.ReLangType;
import com.relang.parser.ReLangTypeCheckException;
import com.relang.parser.ReLangTypeChecker;
import com.relang.parser.ReLangTypeChecker.FunctionSignature;
import com.relang.parser.ReLangTypeChecker.ParamSignature;
import com.relang.parser.TypeError;
import org.graalvm.polyglot.Context;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FunctionContractTest {
    private static final String SEED = "fn seed(): Int | Failure = 17";

    /** Exercise the inferred early return with a real operation and a fresh program after suspension. */
    private static void assertPropagatedTimeout(String declarations, String call) throws Exception {
        var source = declarations.replace(SEED, """
                fn seed(): Int | Failure {
                    let result: Int | Failure = await dispatch("probe", 1)
                    result
                }
                """) + "match " + call + " { f: ActionTimedOut -> f.meta.sourceId, _ -> \"unexpected\" }";
        var bytes = StepProgram.compile(source);
        var first = StepProgram.load(bytes).step(StepRequest.newBuilder().setStart("run").setNowMillis(1)
                .addActionTimeouts(ActionTimeout.newBuilder().setActionName("probe").setTimeoutMillis(2)).build());
        assertEquals(1, first.getCommandsCount());
        var done = StepProgram.load(bytes).step(StepRequest.newBuilder().setState(first.getState()).setNowMillis(3)
                .setTick(Tick.newBuilder().setFiredAt(3)).build());
        assertEquals(first.getCommands(0).getOperationId(), done.getState().getResult().getStringValue());
    }

    @Test
    void requiredParametersCanFollowDefaults() {
        var declaration = "fn f(a: Int = 1, b: Int): Int = a + b\n";
        assertDoesNotThrow(() -> check(declaration + "f(b: 2)"));
        var error = rejection(declaration + "f(a: 2)").getFirst();
        assertEquals("RL2003", error.code());
        assertTrue(error.message().contains("'b'"));
    }

    @Test
    void optionalParametersWithoutDefaultsAreRequired() {
        assertEquals("RL2003", rejection("fn f(n: Int?): Int? = n\nf()").getFirst().code());
        assertDoesNotThrow(() -> check("fn f(n: Int?): Int? = n\nf(none)"));
    }

    @Test
    void forwardReturnTypesDoNotDependOnDeclarationOrder() {
        for (var declarations : List.of(
                "fn f() = g()\nfn g() = 42\n",
                "fn g() = 42\nfn f() = g()\n")) {
            assertEquals("RL2001", rejection(declarations + "fn h(): Float = f()").getFirst().code());
            assertDoesNotThrow(() -> check(declarations + "fn h(): Float = f() as Float"));
        }
        for (var declarations : List.of(
                "fn f() = g()\nfn g() = true\n",
                "fn g() = true\nfn f() = g()\n")) {
            assertEquals("RL2001", rejection(declarations + "fn h(): Int = f()").getFirst().code());
        }
    }

    @Test
    void blockFallthroughAndExplicitExitsAreChecked() {
        var error = rejection("fn f(): Int { true }").getFirst();
        assertEquals("RL2001", error.code());
        assertEquals(new SourceRange(1, 14, 1, 18), error.toDiagnostic().primaryRange());
        assertEquals("RL2001", rejection("fn f(): Int { let n = 7 }").getFirst().code());
        assertDoesNotThrow(() -> check("fn f(): Int { let n = 7; n }"));
        assertDoesNotThrow(() -> check("fn f(b: Bool): Int { if b { return 1 } else { 2 } }"));
        assertDoesNotThrow(() -> check("fn f(b: Bool): Int { if b { return 1 } else { return 2 } }"));
        assertEquals("RL2001", rejection("fn f(b: Bool): Int { if b { return 1 } }").getFirst().code());
        assertEquals("RL2001", rejection("fn f(b: Bool) { if b { return true }; 2 }\nfn g(): Int = f(false)")
                .getFirst().code());
        assertEquals("RL2001", rejection("fn f(): Int { let n: Int? = 7; } f()").getFirst().code());
    }

    @Test
    void onlyEvaluatedBooleanOperandsContributeFailureExits() {
        var seed = "fn seed(): Bool | Failure = true; ";
        for (var operand : List.of("(false) and", "true or")) {
            assertDoesNotThrow(() -> check(seed + "fn f() { " + operand + " (seed() catch return); 1 } fn g(): Int = f()"));
            assertEquals("RL2002", rejection("fn f() { " + operand + " missing; 1 }").getFirst().code());
        }
        for (var operand : List.of("true and", "false or")) {
            assertEquals("RL2001", rejection(seed + "fn f() { " + operand + " (seed() catch return); 1 } fn g(): Int = f()")
                    .getFirst().code());
        }
    }

    @Test
    void onlyReachableWhileBodiesContributeExits() {
        var seed = SEED + "; ";
        var caller = " fn g(): Int = f()";
        assertDoesNotThrow(() -> check(seed + "fn f() { while false { (seed() catch return) }; 1 }" + caller));
        assertDoesNotThrow(() -> check("fn f() { while (false) { return none }; 1 }" + caller));
        assertDoesNotThrow(() -> check(
                "fn f() { while (if true { return 1 } else { false }) { return none }; \"x\" }" + caller));
        assertEquals("RL2002", rejection("fn f() { while false { missing }; 1 }").getFirst().code());
        assertEquals("RL2001", rejection(seed + "fn f(b: Bool) { while b { (seed() catch return) }; 1 } fn g(): Int = f(true)")
                .getFirst().code());
    }

    @Test
    void terminatingReceiversSkipPredicateExitsButKeepDiagnostics() {
        var seed = SEED + "; ";
        var caller = " 1 } fn g(): Int = f()";
        for (var method : List.of("any", "all", "find")) {
            var skipped = seed + "fn f() { [(if true { return 1 } else { 0 })]." + method;
            assertDoesNotThrow(() -> check(skipped + " { (seed() catch return) == 1 };" + caller));
            assertEquals("RL2002", rejection(skipped + " { missing };" + caller).getFirst().code());
            assertEquals("RL2001", rejection(seed + "fn f() { [1]." + method + " { (seed() catch return) == it };" + caller)
                    .getFirst().code());
        }
    }

    @Test
    void listsThatExitBeforeProducingAnElementAcceptContextualTypes() {
        var prefix = "fn h(x: Int): Bool = x == 1; fn f() { ";
        var first = "(if true { return 1 } else { 0 })";
        var suffix = "; 1 } f()";
        for (var method : List.of("any", "all", "find")) {
            for (var items : List.of(first, first + ", 2", "2, " + first)) {
                assertDoesNotThrow(() -> check(prefix + "[" + items + "]." + method + " { h(it) }" + suffix));
            }
        }
        assertDoesNotThrow(() -> check(prefix + "let xs = [" + first + "]; let y: [Int] = xs" + suffix));
        assertEquals("RL2001", rejection(prefix + "[true, " + first + "].any { h(it) }" + suffix).getFirst().code());
    }

    @Test
    void aReturningDefaultSkipsLaterDefaultsOnlyWhenOmitted() throws Exception {
        var foo = "fn foo(a: Int = if true { return 1 } else { 2 }, b: Int = (seed() catch return)) = a\n";
        var seed = SEED + "\n";
        var caller = "fn g(): Int = foo()\n";
        for (var source : List.of(seed + foo + caller, caller + foo + seed)) {
            assertDoesNotThrow(() -> check(source + "g()"));
            assertEquals("RL2001", rejection(source + "fn h(): Int = foo(a: 2)").getFirst().code());
            try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
                assertEquals(1, context.eval("relang", source + "g()").asInt());
                assertPropagatedTimeout(source, "foo(a: 2)");
            }
        }
    }

    @Test
    void rangeBoundsStopInferenceInEvaluationOrder() {
        var prefix = SEED + "; fn f() { for i in ";
        var terminal = "(if true { return 1 } else { 0 })";
        var caller = " } fn g(): Int = f()";
        for (var op : List.of("..", "..=")) {
            for (var bounds : List.of(terminal + op + "5", "0" + op + terminal, terminal + op + "(seed() catch return)")) {
                assertDoesNotThrow(() -> check(prefix + bounds + " { (seed() catch return) }; 1" + caller));
            }
            assertDoesNotThrow(() -> check(prefix + terminal + op + "(seed() catch return) { i }" + caller));
            assertEquals("RL2002", rejection(prefix + terminal + op + "missing { i }" + caller).getFirst().code());
            assertEquals("RL2002", rejection(prefix + terminal + op + "5 { missing }" + caller).getFirst().code());
            assertEquals("RL2001", rejection(prefix + "0" + op + "5 { (seed() catch return) }; 1" + caller).getFirst().code());
        }
    }

    @Test
    void breaksAfterAnEarlierReturnDoNotExitTheLoop() {
        var first = "(if true { return 1 } else { 0 })";
        var later = "(if true { break; 0 } else { 0 })";
        var prefix = "fn take(a: Int, b: Int): Int = a; fn f(): Int { while true { ";
        for (var expression : List.of("(" + first + " & " + later + ")", first + " + " + later,
                "take(b: " + first + ", a: " + later + ")", "[" + first + ", " + later + "]")) {
            assertDoesNotThrow(() -> check(prefix + expression + "; } }"));
            assertEquals("RL2001", rejection(prefix + expression.replace(first, "0") + "; } }").getFirst().code());
        }
    }

    @Test
    void unreachableReturnsDoNotConstrainInferredResults() {
        var body = "{ if true { return 1 } else { return false } }";
        assertDoesNotThrow(() -> check("fn f() " + body + " let n: Int = f()"));
        assertDoesNotThrow(() -> check("fn f() { return 1; return false } let n: Int = f()"));
        assertEquals("RL2001", rejection("fn f(): Int " + body).getFirst().code());
        assertEquals("RL2002", rejection("fn f() " + body.replace("false", "missing")).getFirst().code());
        assertEquals("RL2001", rejection("fn f() " + body + " let n: Bool = f()").getFirst().code());
    }

    @Test
    void deadBranchTailsDoNotSupplyValues() {
        var error = rejection("fn f(flag: Bool): Float { if flag { return 1.0; true } else { 2 } } f(true)").getFirst();
        assertEquals("Int", error.toDiagnostic().actual());
        assertEquals("2", error.sourceSnippet());
        assertDoesNotThrow(() -> check("fn f(flag: Bool): Int { if flag { return 7; true } else { 8 } } f(true) as Float"));
    }

    @Test
    void groupedTrueAndInnerLoopBreaksDoNotInventFallthrough() {
        try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
            for (var source : List.of(
                    "fn f(): Int { if ((true)) { return 42; } } f()",
                    "fn f(): Int { while ((true)) { return 42; } } f()",
                    "fn f(): Int { while true { while true { break; }; return 42; } } f()")) {
                assertEquals(42, context.eval("relang", source).asInt(), source);
            }
        }
        assertEquals("RL2001", rejection("fn f(): Int { while ((true)) { break; } }").getFirst().code());
        assertEquals("RL2001", rejection(
                "fn f(): Int { while true { while (if true { break; false } else { false }) { } } } f()")
                .getFirst().code());
        assertEquals("RL2001", rejection(
                "fn f(): Int { while true { for i in (if true { break; 1 } else { 1 })..2 { } } } f()")
                .getFirst().code());
    }

    @Test
    void unknownAnnotationsAreRejectedAtTheTypeName() {
        var error = rejection("fn f(n: Misspelled): Int = 1").getFirst();
        assertEquals("RL2009", error.code());
        assertEquals(new SourceRange(1, 8, 1, 18), error.toDiagnostic().primaryRange());
    }

    @Test
    void repeatedPositionalTypesSuggestOrderedLabelsWithoutRewritingValues() {
        var declaration = "fn pick(a: Int, s: String, b: Int, tail: Bool): Int = a\n";
        var warnings = check(declaration + "pick(1, \"x\", 2, true)").warnings();
        assertEquals(1, warnings.size());
        var warning = warnings.getFirst();
        assertEquals(DiagnosticSeverity.WARNING, warning.severity());
        assertEquals(List.of(new SourceRange(2, 5, 2, 6), new SourceRange(2, 13, 2, 14)),
                warning.notes().stream().map(note -> note.range()).toList());
        assertEquals("Use labels in source order: a: 1, s: \"x\", b: 2, tail: true.", warning.help());
        assertTrue(warning.fixes().isEmpty());
        assertTrue(check(declaration + "pick(1, \"x\", b: 2, tail: true)").warnings().isEmpty());
    }

    @Test
    void onlyBareExactNamesSilenceTheWholeAliasGroup() {
        var prefix = """
                type Centimes = Int
                type Book { prix: Centimes }
                fn ligne(prix: Centimes, quantite: Int): Centimes = prix * quantite
                let prix = 1250
                let quantite = 2
                """;
        var exact = prefix + "ligne(prix, quantite)";
        assertTrue(check(exact).warnings().isEmpty());
        try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
            assertEquals(2500, context.eval("relang", exact).asInt());
        }
        var bindings = prefix + "let q = 2; let Prix = prix; let book = Book(prix); ";
        for (var args : List.of("quantite, prix", "prix, q", "Prix, quantite", "(prix), quantite",
                "book.prix, quantite", "prix, quantite + 1", "1250, 2")) {
            var warnings = check(bindings + "ligne(" + args + ")").warnings();
            assertEquals(1, warnings.size(), args);
            assertEquals("RL2023", warnings.getFirst().code().value(), args);
            assertEquals(2, warnings.getFirst().notes().size(), args);
        }
        assertTrue(check(bindings + "ligne(prix: Prix, quantite: q)").warnings().isEmpty());
    }

    @Test
    void transferNamesAreCheckedInSourceOrderForConstructorsAndFunctions() {
        var declarations = """
                type AccountId { value: String }
                type Id = AccountId
                type Transfer { sender: AccountId, amount: Int, recipient: Id }
                fn transfer(sender: AccountId, amount: Int, recipient: Id): Transfer =
                    Transfer(sender, amount, recipient)
                let alice = AccountId("alice")
                let bob = AccountId("bob")
                let sender = alice
                let recipient = bob
                """;
        for (var name : List.of("Transfer", "transfer")) {
            var call = declarations + name;
            assertTrue(check(call + "(sender, 100, recipient)").warnings().isEmpty(), name);
            assertTrue(check(call + "(alice, 100, recipient: bob)").warnings().isEmpty(), name);
            for (var args : List.of("recipient, 100, sender", "alice, 100, bob")) {
                var warnings = check(call + "(" + args + ")").warnings();
                assertEquals(1, warnings.size(), args);
                var warning = warnings.getFirst();
                assertEquals("RL2023", warning.code().value());
                assertEquals(List.of("Argument 1 binds to 'sender' (AccountId)",
                                "Argument 3 binds to 'recipient' (AccountId)"),
                        warning.notes().stream().map(note -> note.message()).toList());
            }
        }
    }

    @Test
    void exemptGroupsOnlyNeedLabelsAfterTheFirstAffectedArgument() {
        var prefix = """
                fn f(x: Int, a: String, y: Int, b: String): Int = x - y
                let x = 5; let y = 2; let a = "a"; let other = "b"
                """;
        var warnings = check(prefix + "f(x, a, y, other)").warnings();
        assertEquals(1, warnings.size());
        var warning = warnings.getFirst();
        assertEquals(List.of(new SourceRange(3, 5, 3, 6), new SourceRange(3, 11, 3, 16)),
                warning.notes().stream().map(note -> note.range()).toList());
        assertEquals("Use labels in source order: a: a, y: y, b: other.", warning.help());
        try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
            assertEquals(-3, context.eval("relang", prefix + "f(y, a, x, other)").asInt());
        }
    }

    @Test
    void invalidCallsDoNotWarn() {
        var tree = ReLangTruffleParser.parseAntlr(source(
                "fn f(a: Int, b: Int, c: Bool): Int = a\nf(1, 2, 3)"));
        var checker = new ReLangTypeChecker();
        assertEquals("RL2001", checker.check(tree).getFirst().code());
        assertTrue(checker.getWarnings().isEmpty());
    }

    @Test
    void optionalAlternativesNormalizeWithinUnions() {
        var code = "fn pick(a: Bool? | Int, b: Bool | Int | None): Unit = unit\npick(1, 1)";
        var warning = check(code).warnings().getFirst();
        assertEquals("RL2023", warning.code().value());
        assertEquals(List.of("Argument 1 binds to 'a' (Bool | Int | None)",
                "Argument 2 binds to 'b' (Bool | Int | None)"),
                warning.notes().stream().map(note -> note.message()).toList());
    }

    @Test
    void numericAlternativesRequireOneKnownTypeForBinaryArithmetic() {
        var declarations = "fn n(b: Bool) = if b { 1 } else { 1.0 }\n";
        assertDoesNotThrow(() -> check(declarations + "n(false) == n(true); -n(true)"));
        for (var expr : List.of("n(false) < 2", "n(false) == 1",
                "n(true) + 2.0", "n(true) + 1", "2 * n(false)", "n(true) / n(false)")) {
            assertEquals("RL2006", rejection(declarations + expr).getFirst().code(), expr);
        }
        assertEquals("RL2001", rejection(declarations + "fn f(): Int = -n(false)").getFirst().code());
    }

    @Test
    void anUnverifiedFunctionResultCannotFillAnOrdinaryTypedSlot() {
        var declarations = "fn read() = await request(\"echo\", 0, 1, 1h)\nfn accept(n: Int): Int = n\n";
        for (var body : List.of("fn h(): Int = read()", "accept(read())",
                "let value = read(); let n: Int = value",
                "fn h(b: Bool): Int = if b { read() } else { await request(\"echo\", 0, 1, 1h) }")) {
            assertEquals("RL2001", rejection(declarations + body).getFirst().code());
        }
        assertDoesNotThrow(() -> check(declarations + "accept(await request(\"echo\", 0, 1, 1h))"));
    }

    @Test
    void aggregateTypingDistinguishesUnverifiedValuesFromContextualEmptyListsAndLegacyInputs() {
        var declarations = """
                fn read() = await request("echo", 0, 1, 1h)
                fn list(n: [Int]): Int = 1
                fn pair(n: Int & Int): Int = 1
                """;
        for (var code : List.of("list([read()])", "list([read(), 1])", "list([1, read()])", "pair((1 & read()))",
                "list([read(), await request(\"echo\", 0, 1, 1h)])", "let values = [read()]; list(values)")) {
            assertEquals("RL2001", rejection(declarations + code).getFirst().code(), code);
        }
        for (var code : List.of("list([])", "let values = []; list(values)", "fn empty() = []; list(empty())",
                "list([await request(\"echo\", 0, 1, 1h), 1])", "pair((1 & await request(\"echo\", 0, 1, 1h)))")) {
            assertDoesNotThrow(() -> check(declarations + code), code);
        }
    }

    @Test
    void onlyTrustedRuntimeHandlesRetainDeferredValidationThroughAFunction() {
        var declarations = """
                fn echo(value: Int) = request("echo", value, 1, 1s)
                fn listen(value: Int) { let requestHandle = echo(value); return requestHandle; }
                fn untyped(value: Int) = await listen(value)
                """;
        assertDoesNotThrow(() -> check(declarations + "let reply: Int | Failure = await listen(1)"));
        assertEquals("RL2001", rejection(declarations + "let reply: Int | Failure = untyped(1)").getFirst().code());
    }

    @Test
    void defaultFailureContributesToInferenceAndOnlyRunsWhenOmitted() throws Exception {
        var seed = SEED + "\n";
        var source = seed + "fn foo(a: Int = (seed() catch return)) = a\n";
        assertEquals("Failure | Int", check(source + "foo()").functions().get("foo").returnType().displayName());
        assertDoesNotThrow(() -> check(source + "fn supplied(): Int = foo(a: 7)\nsupplied()"));
        assertEquals("RL2001", rejection(source + "fn omitted(): Int = foo()").getFirst().code());
        assertEquals("RL2001", rejection(seed + "fn foo(a: Int = (seed() catch return)): Int = a").getFirst().code());
        assertDoesNotThrow(() -> check("fn recursiveDefault(a: Int = recursiveDefault(1)) = a\nrecursiveDefault()"));
        try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
            assertPropagatedTimeout(source, "foo()");
            assertEquals(7, context.eval("relang", source + "foo(7)").asInt());
        }
    }

    @Test
    void partialOmissionContributesOnlyTheDefaultsActuallyUsed() throws Exception {
        var seed = SEED + "\n";
        var foo = "fn foo(a: Int = (seed() catch return), b: Int = 0) = a + b\n";
        var caller = "fn bridge() = foo(a: 7)\nfn supplied(): Int = bridge()\n";
        for (var declarations : List.of(seed + foo + caller, caller + foo + seed)) {
            var supplied = check(declarations + "supplied()");
            assertEquals("Failure | Int", supplied.functions().get("foo").returnType().displayName());
            assertEquals("Int", supplied.functions().get("bridge").returnType().displayName());
            assertEquals("RL2001", rejection(declarations + "fn omitted(): Int = foo(b: 2)").getFirst().code());
            try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
                assertEquals(7, context.eval("relang", declarations + "supplied()").asInt());
                assertPropagatedTimeout(declarations, "foo(b: 2)");
            }
        }
    }

    @Test
    void interpolationInAnOmittedDefaultContributesItsEarlyReturn() {
        var declarations = """
                fn render(s: String = "${if true { return true } else { return false }}") = 3
                fn supplied(): Int = render("present")
                """;
        assertEquals("Bool | Int", check(declarations + "render()").functions().get("render").returnType().displayName());
        assertEquals("RL2001", rejection(declarations + "fn omitted(): Int = render()").getFirst().code());
    }

    @Test
    void recursiveDefaultsPropagateKnownFailureAcrossDeclarationOrders() throws Exception {
        var seed = SEED + "\n";
        var left = "fn left(flag: Bool, v: Int = if flag { right(false) catch return } else { (seed() catch return) }) = v\n";
        var right = "fn right(flag: Bool, v: Int = if flag { left(false) catch return } else { 42 }) = v\n";
        var helpers = """
                fn startLeft() = left(true)
                fn startRight() = right(true)
                fn receiveRight(): Int | Failure = startRight()
                """;
        try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
            for (var pair : List.of(left + right, right + left)) {
                var declarations = seed + pair + helpers;
                var checked = check(declarations + "receiveRight()");
                assertEquals("Failure | Int", checked.functions().get("startRight").returnType().displayName());
                assertEquals("RL2001", rejection(declarations + "fn required(): Int = startRight()").getFirst().code());
                assertPropagatedTimeout(declarations, "receiveRight()");
                assertEquals(42, context.eval("relang", declarations + "startLeft()").asInt());
            }
        }
    }

    @Test
    void recursiveDefaultsWithoutFailureKeepTheirIntResult() {
        var left = "fn left(flag: Bool, v: Int = if flag { right(false) } else { 7 }) = v\n";
        var right = "fn right(flag: Bool, v: Int = if flag { left(false) } else { 42 }) = v\n";
        try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
            for (var pair : List.of(left + right, right + left)) {
                var code = pair + "fn receiveRight(): Int = right(true)\nreceiveRight()";
                assertEquals("Int", check(code).functions().get("right").returnType().displayName());
                assertEquals(7, context.eval("relang", code).asInt());
            }
        }
    }

    @Test
    void anIndirectDefaultDependencyDoesNotBlockBodyInference() {
        var caller = "fn a() = b(1)\n";
        try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
            for (var defaultValue : List.of("a()", "[a()]?[0]!")) {
                var callee = "fn b(x: Int = " + defaultValue + ") = x\n";
                for (var declarations : List.of(caller + callee, callee + caller)) {
                    assertEquals(1, context.eval("relang", declarations + "a()").asInt());
                    assertEquals(1, context.eval("relang", declarations + "b()").asInt());
                }
            }
        }
    }

    @Test
    void coordinationAcceptsBranchesThatAlwaysProduceHandles() {
        var declaration = "let a = if false { timer(1s) } else { request(\"echo\", 2, 1, 1h) };\n";
        try (var context = Context.newBuilder("relang").allowAllAccess(true).option("engine.WarnInterpreterOnly", "false").build()) {
            assertEquals(2, com.relang.TestEvents.echo(context, declaration + "await (a or request(\"echo\", 3, 1, 1h))", 1).asInt());
            assertEquals("(2 & 3)", com.relang.TestEvents.echo(context, declaration + "await (a and request(\"echo\", 3, 1, 1h))", 2).toString());
        }
    }

    @Test
    void realFunctionSlotsRequireExactNumericTypes() {
        var scale = "fn scale(x: Float): Float = x\n";
        var count = "fn count(x: Int): Int = x\n";
        for (var code : List.of(scale + "scale(42)", scale + "scale(x: 42)",
                "fn scale(x: Float = 42): Float = x", "fn scale(): Float = 42",
                count + "count(42.0)", count + "count(x: 42.0)",
                "fn count(x: Int = 42.0): Int = x", "fn count(): Int = 42.0")) {
            assertEquals("RL2001", rejection(code).getFirst().code(), code);
        }
        try (var context = Context.newBuilder("relang").option("engine.WarnInterpreterOnly", "false").build()) {
            assertEquals(42.0, context.eval("relang", scale + "scale(42 as Float)").asDouble());
            assertEquals(42.0, context.eval("relang", scale + "scale(x: 42.0)").asDouble());
        }
    }

    @Test
    void runtimeOverloadsResolveByNamesAndExactStaticTypes() {
        var asInt = runtime("value", new ReLangType.IntType());
        var asFloat = runtime("value", new ReLangType.FloatType());
        var booleanLabel = runtime("flag", new ReLangType.BoolType());
        var builtins = List.of(asFloat, booleanLabel, asInt);
        assertEquals(asInt, ReLangTypeChecker.parseAndCheck(source("probe(1)"), builtins)
                .callSignatures().values().iterator().next());
        assertEquals(asFloat, ReLangTypeChecker.parseAndCheck(source("probe(1 as Float)"), builtins)
                .callSignatures().values().iterator().next());
        assertEquals(booleanLabel, ReLangTypeChecker.parseAndCheck(source("probe(flag: true)"), builtins)
                .callSignatures().values().iterator().next());
        var mismatch = assertThrows(ReLangTypeCheckException.class, () -> ReLangTypeChecker.parseAndCheck(
                source("probe(1)"), List.of(asFloat, booleanLabel)));
        assertEquals("RL2024", mismatch.getErrors().getFirst().code());
        var ambiguous = assertThrows(ReLangTypeCheckException.class, () -> ReLangTypeChecker.parseAndCheck(
                source("probe(1)"), List.of(asInt, runtime("other", new ReLangType.IntType()))));
        assertEquals("RL2025", ambiguous.getErrors().getFirst().code());
        var unknown = assertThrows(ReLangTypeCheckException.class, () -> ReLangTypeChecker.parseAndCheck(
                source("probe(flag: await request(\"echo\", 0, 1, 1h))"), builtins));
        assertEquals("RL2024", unknown.getErrors().getFirst().code());

        var floatList = runtime("value", new ReLangType.ListType(new ReLangType.FloatType()));
        var listOverloads = List.of(floatList, runtime("value", new ReLangType.StringType()));
        assertEquals(floatList, ReLangTypeChecker.parseAndCheck(source("probe([])"), listOverloads)
                .callSignatures().values().iterator().next());
        var reassignedList = assertThrows(ReLangTypeCheckException.class, () -> ReLangTypeChecker.parseAndCheck(
                source("var values = []; values = [1]; probe(values)"), listOverloads));
        assertEquals("RL2024", reassignedList.getErrors().getFirst().code());
    }

    @Test
    void missingRuntimeParameterNamePreventsExemption() {
        var ints = new ReLangType.IntType();
        var probe = new FunctionSignature("probe", List.of(
                new ParamSignature("first", ints, null), new ParamSignature(null, ints, null),
                new ParamSignature("tail", ints, null)), 3, ints, null);
        var call = source("let first = 1; let last = 2; probe(first, last, tail: 3)");
        var warnings = ReLangTypeChecker.parseAndCheck(call, List.of(probe)).warnings();
        assertEquals(1, warnings.size());
        assertEquals("RL2023", warnings.getFirst().code().value());
        assertEquals(2, warnings.getFirst().notes().size());
        assertFalse(warnings.getFirst().help().contains("null:"));
        assertThrows(ReLangTypeCheckException.class, () -> ReLangTypeChecker.parseAndCheck(
                source("probe(1, 2, unknown: 3)"), List.of(probe)));
    }

    @Test
    void selectedRuntimeSignatureWarnsOnceForAllRepeatedGroups() {
        var ints = new ReLangType.IntType();
        var floats = new ReLangType.FloatType();
        var bools = new ReLangType.BoolType();
        var selected = new FunctionSignature("probe", List.of(
                new ParamSignature("first", ints, null), new ParamSignature("enabled", bools, null),
                new ParamSignature("last", ints, null), new ParamSignature("visible", bools, null),
                new ParamSignature("tail", floats, null), new ParamSignature("omitted", ints, null, true)),
                5, ints, null);
        var other = runtime("only", floats);
        var exact = source("""
                let first = 1; let last = 2; let enabled = true; let visible = false
                probe(first, enabled, last, visible, 3.0)
                """);
        assertTrue(ReLangTypeChecker.parseAndCheck(exact, List.of(other, selected)).warnings().isEmpty());
        var checked = ReLangTypeChecker.parseAndCheck(source("probe(1, true, 2, false, 3.0)"), List.of(other, selected));
        assertEquals(selected, checked.callSignatures().values().iterator().next());
        assertEquals(1, checked.warnings().size());
        var warning = checked.warnings().getFirst();
        assertEquals(List.of("Argument 1 binds to 'first' (Int)", "Argument 2 binds to 'enabled' (Bool)",
                "Argument 3 binds to 'last' (Int)", "Argument 4 binds to 'visible' (Bool)"),
                warning.notes().stream().map(note -> note.message()).toList());
        assertEquals("Use labels in source order: first: 1, enabled: true, last: 2, visible: false, tail: 3.0.", warning.help());
    }

    private static FunctionSignature runtime(String label, ReLangType type) {
        return new FunctionSignature("probe", List.of(new ParamSignature(label, type, null)), 1, type, null);
    }

    private static CheckedSource check(String code) {
        return ReLangTypeChecker.parseAndCheck(source(code));
    }

    private static List<TypeError> rejection(String code) {
        return assertThrows(ReLangTypeCheckException.class, () -> check(code)).getErrors();
    }

    private static Source source(String code) {
        return Source.newBuilder("relang", code, "function-contract.re").build();
    }
}
