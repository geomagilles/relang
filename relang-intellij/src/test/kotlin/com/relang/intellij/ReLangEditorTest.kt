package com.relang.intellij

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.plugins.textmate.language.syntax.lexer.TextMateElementType
import java.nio.file.Path
import kotlin.io.path.readBytes
import kotlin.io.path.readText

class ReLangEditorTest : BasePlatformTestCase() {
    fun testPackagedBundleMatchesSharedSources() {
        val source = Path.of(System.getProperty("relang.grammar"))
        for (name in listOf("package.json", "language-configuration.json", "syntaxes/relang.tmLanguage.json")) {
            val resource = requireNotNull(ReLangTextMateBundleProvider::class.java.getResource("/$name"))
            assertTrue(resource.toString(), resource.toString().contains("/plugin-under-test/"))
            assertTrue(name, source.resolve(name).readBytes().contentEquals(resource.readBytes()))
        }
    }

    fun testModuleAndScriptScopes() {
        val source = Path.of(System.getProperty("relang.grammar")).parent
            .resolve("conformance/modules/named/orders.relang").readText().trim()
        myFixture.configureByText("orders.relang", source + "<caret>")
        assertScope(0, "const", "keyword.declaration")
        assertScope(source.indexOf("total"), "total", "entity.name.function")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.type("}")
        assertFalse(myFixture.doHighlighting(HighlightSeverity.ERROR).isEmpty())
        com.intellij.openapi.fileEditor.FileEditorManager.getInstance(project).closeFile(myFixture.file.virtualFile)
        myFixture.configureByText("orders.re", "let n = 3; n")
        assertScope(0, "let", "keyword.declaration")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testComparisonOperatorsAndExplicitCasts() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/equality.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("equality.re", source)
        for (operator in listOf("==", "!=", "<", "<=", ">", ">=")) {
            assertScope(source.indexOf(" $operator ") + 1, operator, "keyword.operator.comparison")
        }
        assertScope(source.indexOf("as Float"), "as", "keyword.operator.cast")
        assertScope(source.indexOf("as Int"), "as", "keyword.operator.cast")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testFallibleDefaults() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/fallible.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("fallible.re", source)
        assertScope(source.indexOf('!'), "!", "keyword.operator.bang")
        assertScope(source.indexOf("catch"), "catch", "keyword.control")
        assertScope(source.indexOf("await"), "await", "keyword.control")
        assertScope(source.indexOf("return"), "return", "keyword.control")
        assertScope(source.indexOf("problem"), "problem", "variable.other")
        assertScope(source.lastIndexOf("catch"), "catch", "keyword.control")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.configureByText("partial.re", "read(42) catch (0<caret>")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testFailureScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/failures.re").readText().trim()
        myFixture.configureByText("failures.re", source)
        for (name in listOf("Failure", "AndFailed", "FailureMeta")) {
            assertScope(source.indexOf(name), name, "support.type")
        }
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testImmediateMapScopesAndIncompleteBody() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/immediate-map.re").readText().trim()
        myFixture.configureByText("immediate-map.re", source.dropLast(1) + "<caret>")
        assertScope(source.indexOf("map"), "map", "entity.name.function.call")
        assertScope(source.lastIndexOf("fetch"), "fetch", "entity.name.function.call")
        assertScope(source.indexOf("it)"), "it", "variable.other")
        assertEquals("Missing closing delimiter '}'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type("}")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testPredicateScopesAndIncompleteBody() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/immediate-predicates.re").readText().trim()
        myFixture.configureByText("immediate-predicates.re", source.dropLast(1) + "<caret>")
        for (method in listOf("filter", "find", "any", "all")) {
            assertScope(source.indexOf(".$method") + 1, method, "entity.name.function.call")
        }
        assertEquals("Missing closing delimiter '}'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type("}")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testDispatchLimitAndIncompleteArgumentList() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/dispatch-limit.re").readText().trim()
        myFixture.configureByText("dispatch-limit.re", source.dropLast(1) + "<caret>")
        assertScope(source.indexOf("concurrency"), "concurrency", "entity.name.function.call")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testFoldSortScopesAndIncompleteKey() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/fold-sort.re").readText().trim()
        myFixture.configureByText("fold-sort.re", source.dropLast(1) + "<caret>")
        for (method in listOf("reduce", "sorted", "sortedBy")) {
            assertScope(source.indexOf(".$method") + 1, method, "entity.name.function.call")
        }
        assertEquals("Missing closing delimiter '}'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type("}")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testRandomCallScopesAndIncompleteArgumentList() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/random.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("random.re", source.substringBefore("random(") + "random(<caret>")
        assertScope(source.indexOf("random"), "random", "entity.name.function.call")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testSpawnScopesAndIncompleteArgument() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/spawn.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("spawn.re", source.dropLast(1) + "<caret>")
        assertScope(source.indexOf("spawn"), "spawn", "keyword.control")
        assertScope(source.lastIndexOf("child"), "child", "entity.name.function.call")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testHttpBindingScopes() {
        val grammar = Path.of(System.getProperty("relang.grammar"))
        val source = grammar.resolve("test/http-errors.re").readText().trim()
        myFixture.configureByText("http-errors.re", source)
        for (name in listOf("HttpStatus", "InvalidResponse")) {
            assertScope(source.indexOf(name), name, "support.type")
        }
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        val caller = grammar.parent.resolve("examples/bindings/fetch.relang").readText().substringBefore("get(url)")
        myFixture.configureByText("fetch.relang", caller + "get(url<caret>")
        assertScope(caller.length, "get", "entity.name.function.call")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testPaymentBindingScopes() {
        val grammar = Path.of(System.getProperty("relang.grammar"))
        val source = grammar.resolve("test/payment-errors.re").readText().trim()
        myFixture.configureByText("payment-errors.re", source)
        for (name in listOf("ProviderUnavailable", "InvalidRequest")) {
            assertScope(source.indexOf(name), name, "support.type")
        }
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        val caller = grammar.parent.resolve("relang-lsp/src/test/resources/transfer.relang").readText().trim()
        myFixture.configureByText("transfer.relang", caller.dropLast(1) + "<caret>")
        assertScope(caller.indexOf("transfer"), "transfer", "entity.name.function.call")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testMapAccessScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/map-access.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("map-access.re", source)
        assertScope(source.indexOf("Map"), "Map", "support.type")
        assertScope(source.indexOf("?["), "?[", "keyword.operator.optional-access")
        assertScope(source.indexOf("?."), "?.", "keyword.operator.optional-access")
        assertScope(source.indexOf("??"), "??", "keyword.operator.coalesce")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testListAccessAndSliceScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/list-access.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("list-access.re", source)
        assertScope(source.indexOf("]?") + 1, "?", "keyword.operator.optional")
        assertScope(source.indexOf("?["), "?[", "keyword.operator.optional-access")
        assertScope(source.lastIndexOf("?["), "?[", "keyword.operator.optional-access")
        assertScope(source.indexOf("?."), "?.", "keyword.operator.optional-access")
        assertScope(source.indexOf("??"), "??", "keyword.operator.coalesce")
        assertScope(source.indexOf("..="), "..=", "keyword.operator.range")
        assertScope(source.lastIndexOf(".."), "..", "keyword.operator.range")
        assertScope(source.indexOf("[.."), "[", "punctuation.section.brackets.begin")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.configureByText("partial.re", "items?[0<caret>")
        val error = myFixture.doHighlighting(HighlightSeverity.ERROR).single()
        assertEquals("Missing closing delimiter ']'", error.description)
        assertEquals(6, error.startOffset)
        myFixture.type("]")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testImplicitWaitUsesOrdinaryCallSyntax() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/effects.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("effects.re", source)
        assertScope(source.indexOf("rows"), "rows", "entity.name.function")
        assertScope(source.lastIndexOf("rows"), "rows", "entity.name.function.call")
        assertScope(source.lastIndexOf("read"), "read", "entity.name.function.call")
        assertScope(source.indexOf("await"), "await", "keyword.control")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.configureByText("partial.re", source.take(source.lastIndexOf("rows") + 5) + "<caret>")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testListAwait() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/list-await.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("list-await.re", source)
        assertScope(source.indexOf("Awaitable"), "Awaitable", "support.type")
        assertScope(source.indexOf("await tasks"), "await", "keyword.control")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.configureByText("partial.re", "let h = timer(1ms); await [h, h<caret>")
        assertEquals("Missing closing delimiter ']'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type("]")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testRace() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/race.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("race.re", source)
        assertScope(source.indexOf("or b"), "or", "keyword.operator.logical")
        assertScope(source.indexOf("wait race"), "wait", "keyword.control")
        assertScope(source.indexOf("await hidden"), "await", "keyword.control")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.configureByText("partial.re", source.take(source.indexOf("a or b")) + "(a or b<caret>")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testJoin() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/join.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("join.re", source)
        assertScope(source.indexOf("and b"), "and", "keyword.operator.logical")
        assertScope(source.indexOf("wait pair"), "wait", "keyword.control")
        assertScope(source.indexOf("await hidden"), "await", "keyword.control")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.configureByText("partial.re", source.take(source.indexOf("a and b")) + "(a and b<caret>")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testExplicitCancellation() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/cancel.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("cancel.re", source)
        assertScope(source.indexOf("cancel"), "cancel", "entity.name.function.call")
        assertScope(source.lastIndexOf("cancel"), "cancel", "entity.name.function.call")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.configureByText("partial.re", source.take(source.indexOf("cancel(") + 7) + "<caret>")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testWaitAndAwait() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/wait-await.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("wait-await.re", source)
        assertScope(source.indexOf("wait alarm"), "wait", "keyword.control")
        assertScope(source.indexOf("await selected"), "await", "keyword.control")
        assertScope(source.lastIndexOf("wait alarm"), "wait", "keyword.control")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.configureByText("partial.re", source.take(source.indexOf("wait alarm")) + "wait (alarm<caret>")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testHandleSourcesAndIdentity() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/handle-sources.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("handle-sources.re", source)
        assertScope(source.indexOf("Awaitable"), "Awaitable", "support.type")
        assertScope(source.indexOf("=="), "==", "keyword.operator.comparison")
        assertScope(source.indexOf("!="), "!=", "keyword.operator.comparison")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.configureByText("partial.re", source.take(source.indexOf("1ms") + 3) + "<caret>")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testOptionalUnwrapAndFallibleType() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/unwrap.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("unwrap.re", source)
        for (index in source.indices.filter { source[it] == '!' }) {
            assertScope(index, "!", "keyword.operator.bang")
        }
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.configureByText("partial.re", "(item!.count!<caret>")
        assertEquals("Missing closing delimiter ')'", myFixture.doHighlighting(HighlightSeverity.ERROR).single().description)
        myFixture.type(")")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testOptionalAccessAndCastDefault() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/optionals.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("optionals.re", source)
        assertScope(source.indexOf('?'), "?", "keyword.operator.optional")
        assertScope(source.indexOf(")?") + 1, "?", "keyword.operator.optional")
        assertScope(source.indexOf("?."), "?.", "keyword.operator.optional-access")
        assertScope(source.indexOf("as?"), "as?", "keyword.operator.cast")
        assertScope(source.indexOf("??"), "??", "keyword.operator.coalesce")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testMatchPatternsAndTypeTests() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/match.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("match.re", source)
        assertScope(source.indexOf("is not"), "is", "keyword.operator.type-test")
        assertScope(source.indexOf("not"), "not", "keyword.operator.logical")
        assertScope(source.indexOf("match"), "match", "keyword.control")
        assertScope(source.indexOf("is Approved"), "is", "keyword.operator.type-test")
        assertScope(source.indexOf("->"), "->", "keyword.operator.arrow")
        assertScope(source.indexOf("rejection:"), "rejection", "variable.other")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testUnionAliasAndRecordConstructor() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/variants.re").readText().trim()
        myFixture.configureByText("variants.re", source)
        assertScope(source.indexOf("type"), "type", "keyword.declaration.type")
        assertScope(source.indexOf("Decision"), "Decision", "entity.name.type")
        assertScope(source.indexOf('|'), "|", "keyword.operator.union")
        assertScope(source.indexOf("Approved {"), "Approved", "entity.name.type")
        assertScope(source.indexOf("Approved("), "Approved", "entity.name.function.call")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testConstructorCallsAndRecordBindings() {
        val fixtures = Path.of(System.getProperty("relang.grammar"), "test")
        val source = fixtures.resolve("records.re").readText().trim()
        myFixture.configureByText("records.re", source)
        assertScope(source.indexOf("Point"), "Point", "entity.name.type")
        assertScope(source.indexOf("Point("), "Point", "entity.name.function.call")
        assertScope(source.indexOf("{ x }") + 2, "x", "variable.other")
        assertScope(source.indexOf("{ y }") + 2, "y", "variable.other")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        val arms = fixtures.resolve("record-fields.re").readText().trim()
        // Preserve UTF-16 offsets around IDEA 2024.3's TextMate surrogate-pair bug.
        myFixture.configureByText("record-fields.re", arms.replace("😀", "ok"))
        assertScope(arms.indexOf("User("), "User", "entity.name.function.call")
        assertScope(arms.indexOf("->"), "->", "keyword.operator.arrow")
        assertScope(arms.indexOf("{ name }") + 2, "name", "variable.other")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testProductBindingsAndAbsence() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/products.re").readText().trim()
        myFixture.configureByText("products.re", source + "<caret>")
        assertScope(source.indexOf("Pair"), "Pair", "entity.name.type")
        assertScope(source.indexOf("None"), "None", "support.type")
        assertScope(source.indexOf("none"), "none", "constant.language")
        assertScope(source.indexOf('|'), "|", "keyword.operator.union")
        for (i in source.indices.filter { source[it] == '&' }) assertScope(i, "&", "keyword.operator.product")
        for (name in listOf("left", "right", "price", "count")) {
            assertScope(source.indexOf(name), name, "variable.other")
        }
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        for (access in listOf("ShellOutputMode.None", "x.None", "x. None")) {
            myFixture.configureByText("qualified.re", access)
            assertScope(access.indexOf('.'), ".", "punctuation.accessor")
            assertScope(access.indexOf("None"), "None", "variable.other")
        }
    }

    fun testCompoundAssignmentScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/compound-assignment.re").readText().trim()
        myFixture.configureByText("compound-assignment.re", source)
        for (op in listOf("=", "+=", "-=", "*=", "/=", "%=")) {
            assertScope(source.indexOf(op), op, "keyword.operator.assignment")
        }
        assertScope(source.indexOf('*'), "*", "keyword.operator.arithmetic")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testSafeArithmeticAndParseScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/arithmetic.re").readText().trim()
        myFixture.configureByText("arithmetic.re", source + "<caret>")
        assertScope(source.indexOf("Int"), "Int", "support.type")
        assertScope(source.indexOf("parse("), "parse", "entity.name.function.call")
        assertScope(source.lastIndexOf("Duration?") + "Duration".length, "?", "keyword.operator.optional")
        val operators = Regex("[-+*/%][?]").findAll(source).toList()
        assertEquals(7, operators.size)
        for (op in operators) assertScope(op.range.first, op.value, "keyword.operator.arithmetic")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.type(")")
        assertEquals(source.length, myFixture.doHighlighting(HighlightSeverity.ERROR).single().startOffset)
        myFixture.performEditorAction(com.intellij.openapi.actionSystem.IdeActions.ACTION_EDITOR_BACKSPACE)
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testOrdinaryIdentifiers() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/identifiers.re").readText()
        myFixture.configureByText("identifiers.re", source)
        for (name in listOf("pending", "resolved")) {
            assertScope(source.indexOf(name), name, "entity.name.function")
            assertScope(source.lastIndexOf(name), name, "entity.name.function.call")
        }
        assertScope(source.indexOf("checkpoint"), "checkpoint", "variable.other")
        assertScope(source.lastIndexOf("checkpoint"), "checkpoint", "variable.other")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testModuleImportScopes() {
        val dir = Path.of(System.getProperty("relang.grammar"), "test/modules")
        val source = dir.resolve("main.relang").readText().trim()
        myFixture.configureByText("main.relang", source + "<caret>")
        for (word in listOf("import", "as", "from")) {
            assertScope(source.indexOf(word), word, "keyword.control.module")
        }
        assertScope(source.indexOf("catalog"), "catalog", "entity.name.namespace")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.type("}")
        assertFalse(myFixture.doHighlighting(HighlightSeverity.ERROR).isEmpty())
        myFixture.configureByText("catalog.relang", dir.resolve("catalog.relang").readText())
        assertScope(0, "export", "keyword.control.module")
        assertScope("export price from ".length, "shop.items", "entity.name.namespace")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testDurationScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/durations.re").readText().trim()
        myFixture.configureByText("durations.re", source)
        var offset = 0
        for (literal in source.split(';')) {
            assertScope(offset, literal, "constant.numeric.duration")
            offset += literal.length + 1
        }
    }

    fun testTransferScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/transfer.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("transfer.re", source)
        assertScope(source.indexOf("signal"), "signal", "keyword.declaration.type")
        assertScope(source.indexOf("Update"), "Update", "entity.name.type")
        assertScope(source.indexOf("Int"), "Int", "support.type")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testRecordDecodingScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/record-decoding.re").readText().trim()
            .replace("😀", "ok")
        myFixture.configureByText("record-decoding.re", source)
        assertScope(source.indexOf("Json"), "Json", "support.type")
        assertScope(source.indexOf("as? User"), "as?", "keyword.operator.cast")
        assertScope(source.indexOf("as User"), "as", "keyword.operator.cast")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testNumericCastScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/casts.re").readText().trim()
        myFixture.configureByText("casts.re", source)
        assertScope(source.indexOf("as?"), "as?", "keyword.operator.cast")
        assertScope(source.indexOf("as Whole"), "as", "keyword.operator.cast")
        assertScope(source.indexOf("1e30"), "1e30", "constant.numeric.float")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        myFixture.configureByText("removed.re", "42 as! Int")
        assertScope(3, "as!", "invalid.illegal.cast")
    }

    fun testScalarScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/scalars.re").readText().trim()
        myFixture.configureByText("scalars.re", source)
        for ((token, scope) in listOf(
            "1_2.5e+0_1" to "constant.numeric.float",
            "42e0" to "constant.numeric.float",
            "\\x41" to "constant.character.escape",
            "9_007_199_254_740_993" to "constant.numeric.integer",
            "18446744073709551616" to "constant.numeric.integer",
            "9223372036854775808ms" to "constant.numeric.duration",
            "as" to "keyword.operator.cast",
            "Float" to "support.type"
        )) {
            assertScope(source.indexOf(token), token, scope)
        }
    }

    fun testListIterationAndLineBoundaries() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/statements.re").readText().trim()
        myFixture.configureByText("statements.re", source)
        for (token in listOf("for", "in", "if", "continue", "return")) {
            assertScope(source.indexOf(token), token, "keyword.control")
        }
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
        val lines = "7 -\n2\n-3"
        myFixture.configureByText("minus.re", lines)
        assertScope(lines.indexOf('-'), "-", "keyword.operator.arithmetic")
        assertScope(lines.lastIndexOf('-'), "-", "keyword.operator.arithmetic")
    }

    fun testBindingScopesAfterChangingTheDeclaration() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/bindings.re").readText().trim()
        val keyword = source.indexOf("var")
        myFixture.configureByText("bindings.re", source.replace("var", "<selection>let</selection>"))
        assertScope(keyword, "let", "keyword.declaration")
        myFixture.type("var")
        myFixture.checkResult(source)
        assertScope(0, "let", "keyword.declaration")
        assertScope(keyword, "var", "keyword.declaration")
        assertScope(source.indexOf("count"), "count", "variable.other")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testFunctionDefaultAndNamedArgumentScopes() {
        val source = "fn add(a: Int = 1, b: Int): Int = a + b;\nadd(b: 2)"
        myFixture.configureByText("defaults.re", source)
        assertScope(source.indexOf("add"), "add", "entity.name.function")
        assertScope(source.indexOf('1'), "1", "constant.numeric.integer")
        assertScope(source.lastIndexOf("add"), "add", "entity.name.function.call")
        assertScope(source.lastIndexOf(':'), ":", "punctuation.separator.colon")
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testExecutionFieldsAndShadowedSelfRemainIdentifiers() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/self.re").readText().trim()
        myFixture.configureByText("self.re", source)
        assertScope(source.indexOf("self:"), "self", "variable.other")
        val accesses = Regex("self[.]([a-zA-Z]+)").findAll(source).toList()
        assertEquals(listOf("id", "id", "parentId", "createdAt"), accesses.map { it.groupValues[1] })
        for (access in accesses) {
            val offset = access.range.first
            assertScope(offset, "self", "variable.other")
            assertScope(offset + 4, ".", "punctuation.accessor")
            assertScope(offset + 5, access.groupValues[1], "variable.other")
        }
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testInterpolationScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/interpolation.re").readText().trim()
        myFixture.configureByText("interpolation.re", source)
        assertInterpolationScopes(source)
        assertScope(source.indexOf('{', source.indexOf("true")), "{", "punctuation.section.block.begin")
        assertScope(source.indexOf('}'), "}", "punctuation.section.block.end")
        assertScope(source.lastIndexOf('}') - 1, "}", "punctuation.section.block.end")
    }

    fun testInterpolationOffsetsAfterEmoji() {
        // IDEA 2024.3 skips adjacent matches after a surrogate pair. Check UTF-16
        // positions separately from the tightly nested ASCII delimiters above.
        val source = "let n = 2; \"😀\$n = \${  n  } and \\\$name\""
        myFixture.configureByText("unicode.re", source)
        assertInterpolationScopes(source)
        assertScope(source.indexOf("  n") + 2, "n", "variable.other")
    }

    private fun assertInterpolationScopes(source: String) {
        val short = source.indexOf('$')
        assertScope(short, "$", "punctuation.section.interpolation.begin")
        assertScope(short + 1, "n", "variable.other")
        assertScope(source.indexOf("\${"), "\${", "punctuation.section.interpolation.begin")
        assertScope(source.lastIndexOf('}'), "}", "punctuation.section.interpolation.end")
        assertScope(source.indexOf('\\'), "\\$", "constant.character.escape")
    }

    private fun assertScope(offset: Int, text: String, expected: String) {
        val token = myFixture.editor.highlighter.createIterator(offset)
        assertEquals(text, offset, token.start)
        assertEquals(text, offset + text.length, token.end)
        val scope = (token.tokenType as TextMateElementType).scope
        assertEquals(text, "$expected.relang", scope.scopeName.toString())
    }

    fun testUnfinishedInterpolationEndsAtNewline() {
        val source = "\"\${if true { 1\nlet x = 1 ]"
        myFixture.configureByText("unfinished.re", source)
        assertScope(source.indexOf("let"), "let", "keyword.declaration")
        val error = myFixture.doHighlighting(HighlightSeverity.ERROR).single()
        assertEquals("Unmatched closing delimiter ']'", error.description)
    }

    fun testDiagnosticFixturesAndDelimiterCorrection() {
        val root = Path.of(System.getProperty("relang.grammar")).parent.resolve("conformance/diagnostics")
        val source = root.resolve("type-unicode/program.re").readText()
        assertTrue(source.contains("\r\n"))
        // IDEA normalizes line endings in editor documents. Offsets count UTF-16 units.
        val normalized = source.replace("\r\n", "\n").trimEnd()
        // Preserve the exact UTF-16 offsets for TextMate while avoiding IDEA 2024.3's
        // surrogate-pair bug. Exercise the local annotator on the original emoji.
        myFixture.configureByText("type.re", normalized.replace("😀", "ok"))
        assertScope(normalized.indexOf("Int"), "Int", "support.type")
        myFixture.configureByText("unicode.re", normalized + "<caret>")
        myFixture.type(" ]")
        val error = myFixture.doHighlighting(HighlightSeverity.ERROR).single()
        assertEquals(normalized.length + 1, error.startOffset)
        assertEquals(normalized.length + 2, error.endOffset)
        myFixture.performEditorAction(com.intellij.openapi.actionSystem.IdeActions.ACTION_EDITOR_BACKSPACE)
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))

        val nested = root.resolve("interpolation-effect/program.re").readText().trimEnd()
        myFixture.configureByText("nested.re", nested.replace("😀", "ok"))
        assertScope(nested.indexOf('@'), "@", "invalid.illegal.interpolation")
        myFixture.configureByText("nestedUnicode.re", nested)
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testReLangEditing() {
        val plugin = ReLangBraceAnnotator::class.java.getResource("ReLangBraceAnnotator.class").toString()
        assertTrue(plugin, plugin.contains("/plugin-under-test/"))
        val file = myFixture.configureByText("example.re", "if true { 1 }<caret>")
        assertEquals("textmate", file.language.id)
        myFixture.checkHighlighting(false, false, false)

        myFixture.type(" ]")
        val error = myFixture.doHighlighting(HighlightSeverity.ERROR).single()
        assertEquals("Unmatched closing delimiter ']'", error.description)
        myFixture.performEditorAction(com.intellij.openapi.actionSystem.IdeActions.ACTION_EDITOR_BACKSPACE)
        assertEmpty(myFixture.doHighlighting(HighlightSeverity.ERROR))
    }

    fun testFoldingIgnoresStringsAndComments() {
        val source = "fn value() {\n  let x = \"}\" // }\n  x\n}"
        val file = myFixture.configureByText("example.re", source)
        myFixture.checkHighlighting(false, false, false)
        val region = ReLangFoldingBuilder().buildFoldRegions(file, myFixture.editor.document, false).single()
        assertEquals(source.indexOf('{'), region.range.startOffset)
        assertEquals(source.length, region.range.endOffset)
    }
}
