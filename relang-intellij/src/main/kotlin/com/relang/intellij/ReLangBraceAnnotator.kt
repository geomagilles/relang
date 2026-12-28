package com.relang.intellij

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement

class ReLangBraceAnnotator : Annotator {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        if (element !== element.containingFile) return
        val name = element.containingFile.name
        if (!name.endsWith(".re") && !name.endsWith(".relang")) return

        // Parentheses are optional after if. Leave expression diagnostics to the parser.
        val stack = ArrayDeque<Pair<Char, Int>>()
        fun error(index: Int, message: String) {
            holder.newAnnotation(HighlightSeverity.ERROR, message)
                .range(TextRange(index, index + 1))
                .create()
        }
        forEachDelimiter(element.text) { index, token ->
            when (token) {
                '{' -> stack.addLast('}' to index)
                '(' -> stack.addLast(')' to index)
                '[' -> stack.addLast(']' to index)
                else -> if (stack.lastOrNull()?.first == token) stack.removeLast()
                        else error(index, "Unmatched closing delimiter '$token'")
            }
        }
        for ((expected, index) in stack) error(index, "Missing closing delimiter '$expected'")
    }
}

/** Ignore delimiters in line comments and quoted literals, including escaped quotes. */
internal fun forEachDelimiter(text: CharSequence, visit: (Int, Char) -> Unit) {
    var index = 0
    var quoted = false
    while (index < text.length) {
        val token = text[index++]
        when {
            token == '\n' || token == '\r' -> quoted = false
            quoted && token == '\\' && text.getOrNull(index) == '"' -> index++
            quoted && token == '\\' && text.getOrNull(index) == '\\' -> index++
            token == '"' -> quoted = !quoted
            quoted -> continue
            token == '/' && text.getOrNull(index) == '/' ->
                while (index < text.length && text[index] !in "\r\n") index++
            token in "(){}[]" -> visit(index - 1, token)
        }
    }
}
