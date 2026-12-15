package com.advancedwhatsapp.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Que no vuelvan los errores tragados: cada runCatching tiene que hacer algo con el error o decir por qué no. */
class NoSwallowedErrorsTest {
    private fun closingBrace(text: String, from: Int): Int {
        var depth = 0
        for (i in text.indexOf('{', from) until text.length) {
            if (text[i] == '{') depth++
            if (text[i] == '}' && --depth == 0) return i
        }
        return text.length - 1
    }

    @Test
    fun ningunRunCatchingDescartaElError() {
        val root = File("src/main/java")
        val handled = Regex("^\\s*\\.(onFailure|getOrElse|fold|exceptionOrNull)\\b")
        val bad = ArrayList<String>()
        var files = 0
        root.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            files++
            val text = file.readText().replace("\r\n", "\n")
            Regex("\\brunCatching\\s*\\{").findAll(text).forEach { m ->
                val start = text.lastIndexOf('\n', m.range.first) + 1
                val end = text.indexOf('\n', m.range.first).let { if (it < 0) text.length else it }
                val previous = text.substring(text.lastIndexOf('\n', maxOf(0, start - 2)) + 1, start)
                val explained = "esperable:" in text.substring(start, end) || "esperable:" in previous
                val after = text.substring(minOf(text.length, closingBrace(text, m.range.first) + 1))
                if (!explained && !handled.containsMatchIn(after)) {
                    bad += "${file.relativeTo(root).path}:${text.substring(0, m.range.first).count { it == '\n' } + 1}"
                }
            }
        }
        assert(files > 50) { "No se encontraron las fuentes en ${root.absolutePath}" }
        assertEquals("Usá logged(\"Lugar\") { } o explicá con «esperable:»", emptyList<String>(), bad)
    }
}
