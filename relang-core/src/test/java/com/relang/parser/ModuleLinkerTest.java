package com.relang.parser;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ModuleLinkerTest {
    @Test
    void decodingUsesCanonicalImportedFieldsAndReportsTheLocalTarget() {
        var main = """
                import * as Data from lib
                import Alias as Profile from lib
                fn strict(j: Json) = j as Data.User
                fn safe(j: Json?) = j as? Profile
                """;
        var lib = "type User { ids: [Int] } type Alias = User";
        var linked = ModuleLinker.link("main", Map.of("main", main, "lib", lib), List.of());
        assertEquals("lib.User", linked.checked().functions().get("main.strict").returnType().displayName());
        assertEquals("lib.User?", linked.checked().functions().get("main.safe").returnType().displayName());
        var failure = rejects(Map.of("main", main, "lib", lib.replace("[Int]", "[*Int]")));
        var error = failure.diagnostics().getFirst();
        assertEquals("RL2022", error.code().value());
        var location = failure.locations().at(error.primaryRange());
        assertEquals("main", location.module());
        assertEquals("fn strict(j: Json) = j as ".length(), location.range().startColumn());
        assertEquals("fn strict(j: Json) = j as Data.User".length(), location.range().endColumn());
    }

    @Test
    void namespaceFoldingNeverTurnsAReservedMemberIntoAnIdentifier() {
        var main = "import * as D from lib\nfn main(): Int = D.wait()";
        rejects(Map.of("lib", "fn wait(): Int = 42", "main", main));
        var direct = rejects(Map.of("lib", "fn run(): Int = 42", "main", main));
        assertEquals("RL1001", direct.diagnostics().getFirst().code().value());
        var nested = rejects(Map.of("lib", "export * as N from inner", "inner", "fn run(): Int = 42",
                "main", main.replace("D.wait", "D.N.wait")));
        var location = nested.locations().at(nested.diagnostics().getFirst().primaryRange());
        assertEquals("main", location.module());
        assertEquals("fn main(): Int = D.N.".length(), location.range().startColumn());
    }

    @Test
    void optionalMembersKeepTheirNameEvenWhenTheyLookLikeAnImportedPath() {
        var linked = ModuleLinker.link("main", Map.of("main", """
                import * as Geo from lib
                type Box { Geo: Geo.Point }
                fn read(b: Box?) = (b?.Geo ?? Geo.Point(0)).x
                fn label(b: Box?) = "${b?.Geo?.x ?? 0}"
                """, "lib", "type Point { x: Int }"), List.of());
        assertEquals("Int", linked.checked().functions().get("main.read").returnType().displayName());
    }

    @Test
    void catchAllHelpPreservesTheLocalSpellingOfAnImportedType() {
        var checked = ModuleLinker.link("main", Map.of("main", """
                import Flag as Enabled from lib
                fn inspect() = match (1 & true) { (Int & Enabled) -> 1, _ -> 0 }
                """, "lib", "type Flag = Bool"), List.of()).checked();
        var warning = checked.warnings().getFirst();
        assertEquals("RL2029", warning.code().value());
        assertTrue(warning.help().contains("is Enabled"));
    }

    @Test
    void constructorsAndRecordBindingsResolveThroughImportsWithoutBecomingEntries() {
        var lib = "private const BASE = 4\ntype Point { x: Int = BASE, y: Int = x }\ntype Alias = Point";
        var linked = ModuleLinker.link("main", Map.of("main", """
                import * as Geo from lib
                import Alias as P from lib
                fn viaAlias() = P(y: 2)
                fn extract() { let Geo.Point { x } = P(); x }
                fn loop() { for Geo.Alias { y } in [Geo.Point()] { y } }
                fn nested() { let (Geo.Point { x } & n) = (P() & 1); x + n }
                fn text() = "${Geo.Point().x}"
                """, "lib", lib), List.of());
        var checked = linked.checked();
        var signature = checked.constructors().get("lib.Point");
        assertEquals("lib.Point", checked.functions().get("main.viaAlias").returnType().displayName());
        assertEquals("Int", checked.functions().get("main.extract").returnType().displayName());
        assertTrue(checked.callSignatures().values().stream().allMatch(signature::equals));
        assertThrows(IllegalArgumentException.class, () -> linked.entry("P"));
        rejects(Map.of("main", "import Point as P from lib\nfn P() = 1", "lib", lib));
        rejects(Map.of("main", "import * as Geo from lib\nfn f() = Geo.Secret()", "lib", "private type Secret {}"));
        rejects(Map.of("main", "import * as Geo from lib\nfn f() { let Geo.Secret { n } = Geo.Point(); n }",
                "lib", lib + "\nprivate type Secret { n: Int }"));
    }

    @Test
    void localCollectionsCanShadowNamespacesInsideParenthesizedLambdas() {
        var linked = ModuleLinker.link("main", Map.of("main", """
                import * as data from config
                fn local(data: [Int]) = (data.any { it == 1 })
                type Box { data: [Int], ok: Bool = data.any { it == 1 } }
                """, "config", "const n = 1"), List.of());
        assertEquals("Bool", linked.checked().functions().get("main.local").returnType().displayName());
    }

    @Test
    void linksAliasesAndReexportsWithTheOriginalInferredType() {
        var sources = Map.of("main", "import price as cost from shop.items\nfn run() = cost()",
                "shop.items", "export value as price from rates",
                "rates", "private const N: Int = 3\nfn value() = N");
        var linked = ModuleLinker.link("main", sources, List.of());
        assertEquals("main.run", linked.entry("run"));
        assertEquals("Int", linked.checked().functions().get("main.run").returnType().displayName());
        assertEquals("rates.value", linked.symbol("cost"));
        assertEquals("rates", linked.locations().definition("main", 2, 12).module());
        assertEquals(2, linked.locations().definition("main", 2, 12).range().startLine());
        assertEquals("rates.value", ModuleLinker.link("shop.items",
                Map.of("shop.items", sources.get("shop.items"), "rates", sources.get("rates")), List.of()).entry("price"));
    }

    private static ModuleLinker.LinkException rejects(Map<String, String> sources) {
        return assertThrows(ModuleLinker.LinkException.class, () -> ModuleLinker.link("main", sources, List.of()));
    }

    @Test
    void declarationsCannotLeakAcrossFilesOrThroughWildcards() {
        for (var body : List.of("import hidden from a", "export hidden from a",
                "import * as a from a\nfn run() = a.hidden()", "import * from a\nfn run() = hidden()",
                "import * as a from a\nfn run() = \"${a.hidden()}\"")) {
            rejects(Map.of("main", body, "a", "private fn hidden() = 1"));
        }
        rejects(Map.of("main", "import work from a\nfn hidden() = 1", "a", "fn work() = hidden()"));
        rejects(Map.of("main", "import * from a\nimport * from b", "a", "fn x() = 1", "b", "type x {}"));
        rejects(Map.of("main", "import * as a from x\nconst a = 1", "x", "fn f() = 1"));
        rejects(Map.of("main", "import x as timer from a", "a", "fn x() = 1"));
        rejects(Map.of("main", "import A as Int from a", "a", "type A {}"));
        rejects(Map.of("main", "import A as None from a", "a", "type A {}"));
    }

    @Test
    void rejectsCyclesMissingDependenciesAndIncompleteDirectives() {
        assertTrue(rejects(Map.of("main", "export * from b", "b", "import * from main"))
                .getMessage().contains("Cyclic"));
        assertTrue(rejects(Map.of("main", "import x from missing"))
                .getMessage().contains("Missing module 'missing'"));
        var failure = rejects(Map.of("main", "import x\nfn run() = 1"));
        assertTrue(failure.getMessage().contains("RL1001"), failure.getMessage());
        assertEquals(List.of("a", "shop.b"), ModuleLinker.dependencies("main",
                "// import y from ignored\nimport x from a\nexport * from shop.b\nconst N = \"import * from c\""));
        rejects(Map.of("main", "import * from a\nfn bad() =", "a", "const N = 3"));
        ModuleLinker.link("main", Map.of("main", "import * from a\nfn run() = 1", "a", ""), List.of());
    }

    @Test
    void singleImportUsesLocalConstantsAndMaintainsLexicalShadowing() {
        var linked = ModuleLinker.link("main", Map.of("main", """
                import N from proxy
                fn show(N: Int = N) = N
                fn hidden() { let N = true; N }
                fn inline() = "$N"
                fn read() = N
                """, "proxy", "export * from source", "source", "const N: Int = 3"), List.of());
        assertEquals("Bool", linked.checked().functions().get("main.hidden").returnType().displayName());
        assertEquals("Int", linked.checked().functions().get("main.read").returnType().displayName());
        assertEquals(3, linked.checked().constantReads().size());
        assertEquals("source", linked.locations().definition("main", 4, 16).module());
        assertNull(linked.locations().definition("main", 2, 22));
        assertNull(linked.symbol("missing"));
        assertThrows(IllegalArgumentException.class, () -> linked.entry("N"));
    }

    @Test
    void namespaceCoversCallsInterpolationConstantsAndNominalTypes() {
        var linked = ModuleLinker.link("main", Map.of("main", """
                import * as L from left
                import * as R from right
                fn sum() = L.load(L.Box(n: L.N)) + R.load(R.Box(n: true))
                fn use(x: L.Box) { let b: L.Box = x; L.load(b) }
                fn text() = "${L.load(L.Box(n: 1))}"
                """, "left", """
                type Box { n: Int }
                const N = 1
                fn load(b: Box) = privateLoad(b.n)
                private fn privateLoad(n: Int) = n
                """, "right", """
                type Box { n: Bool }
                fn load(b: Box) = privateLoad(b.n)
                private fn privateLoad(n: Bool) = if n { 1 } else { 2 }
                """), List.of());
        assertEquals("Int", linked.checked().functions().get("main.sum").returnType().displayName());
        assertEquals("left.Box", linked.checked().functions().get("main.use").params().getFirst().type().displayName());
        assertEquals("right", linked.locations().definition("main", 3, 42).module());
        assertEquals("left", linked.locations().definition("main", 5, 20).module());
        assertThrows(IllegalArgumentException.class, () -> linked.entry("L.load"));
    }

    @Test
    void checksCallerAgainAfterDependencyChangesAndPreservesOriginalLocations() {
        var root = "// 😀\r\nimport f from sub.b\r\nfn run(): Int = f()";
        var linked = ModuleLinker.link("main", Map.of("main", root, "sub.b", "fn f() = 1"), List.of());
        assertEquals("Int", linked.checked().functions().get("sub.b.f").returnType().displayName());
        var changed = rejects(Map.of("main", root, "sub.b", "fn f() = 1.0"));
        assertTrue(changed.getMessage().contains("main.relang:3:17"), changed.getMessage());
        var wrongLiteral = rejects(Map.of("main", root, "sub.b", "// 😀\r\nconst N: Float = 1\r\nfn f() = 1"));
        assertTrue(wrongLiteral.getMessage().contains("sub/b.relang:2:18"), wrongLiteral.getMessage());
        var syntax = rejects(Map.of("main", root, "sub.b", "// 😀\r\nfn f() = }"));
        assertTrue(syntax.getMessage().contains("sub/b.relang:2:10"), syntax.getMessage());
        var wrongArg = rejects(Map.of("main", root.replace("= f()", "= f(1)"), "sub.b", "fn f(value: Float) = 1"));
        assertTrue(wrongArg.getMessage().contains("sub/b.relang:1:"), wrongArg.getMessage());
    }

    @Test
    void addingAVariantRequiresClientsToRecheckTheirArms() {
        var client = """
                import * as D from lib
                import Denied as No from lib
                fn info(x: D.Decision): String = match x {
                    is D.Approved -> x.name
                    denied: No -> denied.reason
                }
                """;
        var lib = """
                sealed type Decision = Approved | Declined
                type Approved: Decision { name: String }
                type Declined: Decision { reason: String }
                type Denied = Declined
                """;
        ModuleLinker.link("main", Map.of("main", client, "lib", lib), List.of());
        var changed = lib.replace("| Declined", "| Declined | Pending") + "type Pending: Decision {}";
        var failure = rejects(Map.of("main", client, "lib", changed));
        var error = failure.diagnostics().getFirst();
        assertEquals("RL2028", error.code().value());
        assertTrue(error.message().contains("lib.Pending"), error::message);
        assertEquals("main", failure.locations().at(error.primaryRange()).module());
        for (var fallback : List.of("_", "is D.Decision", "is D.Pending")) {
            var updated = client.replace("}", fallback + " -> \"later\" }");
            ModuleLinker.link("main", Map.of("main", updated, "lib", changed), List.of());
        }
    }

    @Test
    void sealedVariantsStayInOneFileWithTheSameVisibility() {
        rejects(Map.of("main", "import T from shared\ntype V: T {}", "shared", "sealed type T = Native\ntype Native: T {}"));
        var mismatch = rejects(Map.of("main", "private sealed type T = V\ntype V: T {}"));
        assertTrue(mismatch.getMessage().contains("different visibility"));
        var unknown = rejects(Map.of("main", "type A: Nope {}"));
        assertTrue(unknown.getMessage().contains("Unknown parent type 'Nope'"));
        var ordinary = rejects(Map.of("main", "import Base from shared\ntype V: Base {}", "shared", "type Base {}"));
        assertTrue(ordinary.getMessage().contains("Parent type 'shared.Base' is not sealed"));
        assertEquals(4, ordinary.diagnostics().getFirst().primaryRange().endColumn()
                - ordinary.diagnostics().getFirst().primaryRange().startColumn());
        ModuleLinker.link("main", Map.of("main", "import * from shared\nfn f(x: V) = x",
                "shared", "sealed type T = V\ntype V: T {}"), List.of());
    }

    @Test
    void completionChecksTypesWithoutResolvingExpressions() {
        var main = """
                import * as D from lib
                private type Decision = D.Decision
                type Box { Declined: Int = unknown() }
                fn unicode() = "😀"
                fn second(): Decision = D.De
                fn third(): Decision = second()
                fn read(D: Box): Int = D.Declined
                """;
        var lib = "sealed type Decision = Declined type Declined: Decision {} type Refused = Declined";
        var files = Map.of("main", main, "lib", lib);
        rejects(files);
        var completion = ModuleLinker.completion("main", files, List.of());
        assertEquals("lib.Decision", completion.nominalName(completion.symbol("Decision")));
        assertEquals("lib.Decision", completion.sealedParent(completion.visibleSymbols("D").get("Refused")));
        assertTrue(completion.shadowed(main.codePointCount(0, main.indexOf("D.Declined"))));
        assertFalse(completion.shadowed(main.codePointCount(0, main.indexOf("D.De\n"))));
        var finished = main.replace("unknown()", "1").replace("D.De\n", "D.Declined()\n");
        var linked = ModuleLinker.link("main", Map.of("main", finished, "lib", lib), List.of());
        assertEquals(completion.visibleSymbols("D"), linked.visibleSymbols("D"));
        assertTrue(linked.completion().shadowed(finished.codePointCount(0, finished.lastIndexOf("D.Declined"))));
        assertThrows(ModuleLinker.LinkException.class, () -> ModuleLinker.completion("main",
                Map.of("main", main, "lib", lib.replace("= Declined type", "= Missing type")), List.of()));
    }

    @Test
    void aliasesCannotPublishPrivateSealedConstructorsOrGroups() {
        var lib = """
                private sealed type S = A
                private type A: S {}
                private type Variant = A
                private type Family = S
                fn local(): Family = Variant()
                """;
        ModuleLinker.link("main", Map.of("main", "import local from lib", "lib", lib), List.of());
        for (var target : List.of("A", "S", "Variant", "Family", "A | Variant")) {
            var error = rejects(Map.of("main", "import Alias from lib", "lib", lib + "type Alias = " + target));
            assertTrue(error.getMessage().contains("exposes private"), error.getMessage());
        }
    }

    @Test
    void qualifiedParentErrorSpansTheOriginalPath() {
        for (var spelling : List.of("L . S", "L.\n S")) {
            var error = rejects(Map.of("main", "import * as L from lib\ntype Added: " + spelling + " {}",
                    "lib", "sealed type S = A type A: S {}"));
            var range = error.diagnostics().getFirst().primaryRange();
            assertEquals(com.relang.diagnostics.SourceRange.fromSnippet(2, 12, spelling), range);
        }
    }

    @Test
    void namespaceLookupRespectsVisibilityEvenBeforeFirstUse() {
        var lib = """
                sealed type S = A | B
                type A: S {}
                type B: S {}
                type Alias = B
                private sealed type Hidden = Secret
                private type Secret: Hidden {}
                """;
        var linked = ModuleLinker.link("main", Map.of(
                "main", "import * as Shop from api\nimport Alias as Local from lib\nprivate type Private {}",
                "api", "export * as Orders from lib", "lib", lib), List.of());
        assertEquals(Map.of("Local", "lib.Alias", "Private", "main.Private"), linked.visibleSymbols(""));
        assertEquals(Map.of("A", "lib.A", "B", "lib.B", "S", "lib.S", "Alias", "lib.Alias"),
                linked.visibleSymbols("Shop.Orders"));
        assertTrue(linked.visibleSymbols("Orders").isEmpty());
        assertEquals("lib.B", linked.nominalName(linked.symbol("Local")));
        assertEquals("lib.S", linked.sealedParent(linked.symbol("Local")));
        assertNull(linked.sealedParent("lib.S"));
        assertEquals("lib.Hidden", linked.sealedParent("lib.Secret"));
        assertEquals(2, linked.locations().definition("lib", 1, 16).range().startLine());
        rejects(Map.of("main", "import A from lib\nsealed type T = A", "lib", lib));
        rejects(Map.of("main", "import Secret from lib\nfn f() = Secret()", "lib", lib));
        rejects(Map.of("main", "sealed type S = A\nprivate type A: S {}"));
    }

    @Test
    void aliasesCannotBypassSealedFamilyBoundariesOrSplitReexports() {
        var declarations = "sealed type Status = Paid\ntype S = Status\ntype Paid: S { id: Int }";
        var linked = ModuleLinker.link("main", Map.of(
                "main", "import Status, Paid from lib\nfn value(): Status = Paid(id: 1)",
                "lib", declarations), List.of());
        var types = new ReLangTypeChecker().collectTypes(linked.checked().tree());
        assertEquals("lib.Status", types.get("lib.Paid").sealedParent());
        rejects(Map.of("main", "private sealed type Status = Paid\ntype S = Status\ntype Paid: S { id: Int }"));
        rejects(Map.of("main", "import Status from lib\ntype S = Status\ntype Paid: S { id: Int }",
                "lib", "sealed type Status = Existing type Existing: Status {}"));
        rejects(Map.of("main", "export S from lib", "lib", declarations));
        ModuleLinker.link("main", Map.of("main", "export S, Paid from lib", "lib", declarations), List.of());
    }

    @Test
    void foreignAliasesAndExplicitReexportsMustExposeTheWholeGroup() {
        var lib = "sealed type S = A | B type A: S {} type B: S {} type First = A";
        var main = "import OnlyA from api\nfn f() = OnlyA()";
        var client = "import * as Api from api\nfn f(x: Api.L.S) = Api.OnlyA()\nfn g() = Api.L.B()";
        for (var shortcut : List.of("type OnlyA = L.A", "export A as OnlyA from lib")) {
            ModuleLinker.link("main", Map.of("main", client, "api", "export * as L from lib\n" + shortcut,
                    "lib", lib), List.of());
        }
        ModuleLinker.link("main", Map.of("main", main, "api", "export * as N from middle\ntype OnlyA = N.L.A",
                "middle", "export * as L from lib", "lib", lib), List.of());
        for (var api : List.of("import A from lib\ntype OnlyA = A",
                "import First from lib\nprivate type Local = First\ntype OnlyA = Local",
                "import * as L from lib\ntype OnlyA = L.First",
                "import A, S from lib\ntype OnlyA = A\ntype Family = S")) {
            var error = rejects(Map.of("main", main, "api", api, "lib", lib));
            assertTrue(error.getMessage().contains("complete sealed group"), error.getMessage());
            var at = error.locations().at(error.diagnostics().getFirst().primaryRange());
            assertEquals("api", at.module());
            assertEquals(5, at.range().endColumn() - at.range().startColumn());
        }
        for (var api : List.of("import A from lib\ntype OnlyA = A\nexport S, B from lib",
                "import * as L from lib\ntype OnlyA = L.First\ntype Other = L.B\ntype Family = L.S",
                "import A from lib\nprivate type Local = A\nfn OnlyA() = Local()")) {
            ModuleLinker.link("main", Map.of("main", main, "api", api, "lib", lib), List.of());
        }
    }

    @Test
    void namespaceCannotCaptureRecordFieldsOfLocalBindings() {
        var linked = ModuleLinker.link("main", Map.of("main", """
                import * as data from config
                type Box { n: Bool, local: Int }
                fn pick(data: Box) = data.n
                fn show(data: Box) = "${data.local}"
                fn choose() { let data = Box(n: true, local: data.n); data.n }
                fn global() = data.n
                """, "config", "const n = 1"), List.of());
        for (var fn : List.of("pick", "choose")) {
            assertEquals("Bool", linked.checked().functions().get("main." + fn).returnType().displayName());
        }
        assertEquals("Int", linked.checked().functions().get("main.global").returnType().displayName());
        assertEquals(2, linked.checked().constantReads().size());
    }

    @Test
    void namespaceMatchingTheDefiningModuleCannotOpenPrivateMembers() {
        rejects(Map.of("main", "import * as other from other\nfn run() = other.hidden()",
                "other", "private fn hidden() = 1"));
        rejects(Map.of("main", "import * as other from other\nfn run() = \"A${other.hidden()}\"",
                "other", "private fn hidden() = 1"));
    }
    @Test
    void emptyFilesAreStillModulesAndCanImportAnEmptyModule() {
        for (var sources : List.of(Map.of("main", ""), Map.of("main", "import * from a", "a", ""))) {
            var linked = ModuleLinker.link("main", sources, List.of());
            assertThrows(IllegalArgumentException.class, () -> linked.entry("run"));
        }
    }

    @Test
    void namespaceFoldingMustNotIntroduceDottedBindingNames() {
        for (var invalid : List.of("fn run(ns.value: Int) = 0", "fn run() { let ns.value = 3; 1 }",
                "fn ns.missing() = 0", "type Box { ns.field: Int }", "import ns.value from pkg")) {
            rejects(Map.of("main", "import * as ns from pkg\n" + invalid, "pkg", "const value = 2"));
        }
    }

    @Test
    void aReexportedNamespaceCannotSelectAnUnrelatedPrivateFunction() {
        var sources = Map.of("main", "import * as data from proxy\nimport * from data\nfn run() = data.secret()",
                "data", "private fn secret() = 3", "proxy", "export * as secret from nested", "nested", "fn x() = 0");
        rejects(sources);
    }

    @Test
    void namespaceReexportsAreExplicitAndPreserveDeclarationIdentity() {
        var linked = ModuleLinker.link("main", Map.of(
                "main", "import * as api from proxy\nfn run() = api.money.price()",
                "proxy", "export * as money from costs", "costs", "fn price() = 1"), List.of());
        assertEquals("costs", linked.locations().definition("main", 2, 23).module());
        assertEquals("Int", linked.checked().functions().get("main.run").returnType().displayName());
    }

    @Test
    void namespacePathsMaySpanLinesAndKeepTheFinalMemberCallable() {
        var prefix = "import * as C from catalog\r\nfn run() = C.\r\n  ";
        for (var member : List.of("PRICE", "price()")) {
            var linked = ModuleLinker.link("main", Map.of("main", prefix + member,
                    "catalog", "const PRICE = 42\nfn price() = PRICE"), List.of());
            assertEquals("catalog", linked.locations().definition("main", 3, 5).module());
            assertNull(linked.locations().definition("main", 3, 7));
            assertEquals("Int", linked.checked().functions().get("main.run").returnType().displayName());
        }
        rejects(Map.of("main", prefix + "price\n()", "catalog", "fn price() = 42"));
    }

    @Test
    void allImportFormsRejectIntrinsicNamesAtTheBinding() {
        for (var directive : List.of("import", "export")) {
            for (var name : List.of("None", "Int", "String", "Duration")) {
                var text = directive + " * as " + name + " from other\nfn run() = " + name + ".answer()";
                var error = rejects(Map.of("main", text, "other", "fn answer() = 42"));
                assertTrue(error.getMessage().contains("main.relang:1:13"), error.getMessage());
                assertTrue(error.getMessage().contains("built-in type '" + name + "'"));
                var wildcard = rejects(Map.of("main", directive + " * from other", "other", "fn " + name + "() = 42"));
                assertTrue(wildcard.getMessage().contains("main.relang:1:1"), wildcard.getMessage());
            }
        }
    }

    @Test
    void namespaceCannotCaptureListTraversals() {
        for (var body : List.of("const N = 1", "const any = true")) {
            var linked = ModuleLinker.link("main", Map.of(
                    "main", """
                            import * as xs from config
                            fn run(xs: [Int]): Bool = xs.any { it == 1 }
                            fn branch(xs: [Int]): Int { if xs.any { it == 1 } { return 1 }; 0 }
                            fn loop(xs: [Int]): Int { while xs.all { n -> n == 1 } { return 2 }; 0 }
                            fn nested(xs: [Int]): Int = if xs.any { it == 1 } { 3 } else { 4 }
                            fn check(xs: [Int]) = xs.all { n -> n == 1 }
                            fn debug(xs: [Int]) = "${xs.any { it == 1 }}"
                            """, "config", body), List.of());
            assertEquals("Bool", linked.checked().functions().get("main.check").returnType().displayName());
        }
    }

    @Test
    void reexportASealedGroupAsAWholeAcrossDirectivesAndAliases() {
        var declarations = "sealed type T = V | W\ntype V: T {}\ntype W: T {}";
        for (var subset : List.of("T", "V", "T, V", "V, W")) {
            var error = rejects(Map.of("main", "export " + subset + " from shared", "shared", declarations));
            assertTrue(error.getMessage().contains("sealed group"), error.getMessage());
        }
        var api = "export T as Family from shared\nexport V, W as Other from shared";
        ModuleLinker.link("main", Map.of("main", "import V from api\nfn run(x: V) = x",
                "api", api, "shared", declarations), List.of());
        ModuleLinker.link("main", Map.of("main", "export * from shared", "shared", declarations), List.of());
    }

    @Test
    void blockBodiesAcceptNamespacedReturnTypesIncludingNestedPaths() {
        var linked = ModuleLinker.link("main", Map.of(
                "main", """
                        import * as M from lib
                        import * as P from proxy
                        fn f(): M.T { M.make() }
                        fn union(): Int | M.T { M.make() }
                        fn handle(value: *M.T): *M.T { value }
                        fn nested(): P.M.T { P.M.make() }
                        fn main(): Int = f().n
                        """,
                "lib", "type T { n: Int }\nfn make() = T(n: 5)",
                "proxy", "export * as M from lib"), List.of());
        var signatures = linked.checked().functions();
        assertEquals("lib.T", signatures.get("main.f").returnType().displayName());
        assertEquals("lib.T", signatures.get("main.nested").returnType().displayName());
        assertEquals(signatures.get("main.handle").params().getFirst().type(),
                signatures.get("main.handle").returnType());
        assertInstanceOf(ReLangType.UnionType.class, signatures.get("main.union").returnType());
    }
}
