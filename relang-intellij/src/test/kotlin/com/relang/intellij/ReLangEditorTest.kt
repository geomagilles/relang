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
            val token = myFixture.editor.highlighter.createIterator(offset)
            assertEquals(literal, offset, token.start)
            assertEquals(literal, offset + literal.length, token.end)
            val scope = (token.tokenType as TextMateElementType).scope
            assertEquals(literal, "constant.numeric.duration.relang", scope.scopeName.toString())
            offset = token.end + 1
        }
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
