package com.relang.intellij

import com.intellij.lang.ASTNode
import com.intellij.lang.folding.FoldingBuilderEx
import com.intellij.lang.folding.FoldingDescriptor
import com.intellij.openapi.editor.Document
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement

class ReLangFoldingBuilder : FoldingBuilderEx() {
    override fun buildFoldRegions(
        root: PsiElement,
        document: Document,
        quick: Boolean,
    ): Array<FoldingDescriptor> {
        val fileName = root.containingFile.name
        if (!fileName.endsWith(".re") && !fileName.endsWith(".relang")) {
            return emptyArray()
        }

        val text = document.charsSequence
        val stack = ArrayDeque<Int>()
        val descriptors = mutableListOf<FoldingDescriptor>()

        forEachDelimiter(text) { index, token ->
            when (token) {
                '{' -> stack.addLast(index)
                '}' -> {
                    if (stack.isEmpty()) {
                        return@forEachDelimiter
                    }
                    val start = stack.removeLast()
                    if (spansMultipleLines(document, start, index)) {
                        descriptors.add(FoldingDescriptor(root.node, TextRange(start, index + 1)))
                    }
                }
            }
        }

        return descriptors.toTypedArray()
    }

    override fun getPlaceholderText(node: ASTNode): String = "{...}"

    override fun isCollapsedByDefault(node: ASTNode): Boolean = false

    private fun spansMultipleLines(document: Document, startOffset: Int, endOffset: Int): Boolean {
        val startLine = document.getLineNumber(startOffset)
        val endLine = document.getLineNumber(endOffset)
        return endLine > startLine
    }
}
