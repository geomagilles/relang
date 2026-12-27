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

    fun testDurationScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/durations.re").readText().trim()
        myFixture.configureByText("durations.re", source)
        var offset = 0
        for (literal in source.split(';')) {
            assertScope(offset, literal, "constant.numeric.duration")
            offset += literal.length + 1
        }
    }

    fun testScalarScopes() {
        val source = Path.of(System.getProperty("relang.grammar"), "test/scalars.re").readText().trim()
        myFixture.configureByText("scalars.re", source)
        for ((token, scope) in listOf(
            "1_2.5e+0_1" to "constant.numeric.float",
            "42e0" to "constant.numeric.float",
            "\\x41" to "constant.character.escape",
            "9_007_199_254_740_993" to "constant.numeric.integer",
            "as" to "keyword.operator.cast",
            "Float" to "support.type"
        )) {
            assertScope(source.indexOf(token), token, scope)
        }
    }

    private fun assertScope(offset: Int, text: String, expected: String) {
        val token = myFixture.editor.highlighter.createIterator(offset)
        assertEquals(text, offset, token.start)
        assertEquals(text, offset + text.length, token.end)
        val scope = (token.tokenType as TextMateElementType).scope
        assertEquals(text, "$expected.relang", scope.scopeName.toString())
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
