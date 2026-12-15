package com.advancedwhatsapp.app.data

/** Las novedades por versión, de assets/CHANGELOG.md: cada versión empieza con «## X.Y.Z». */
object Changelog {
    const val ASSET = "CHANGELOG.md"

    data class Release(val version: String, val body: String)

    private val HEADING = Regex("^##\\s+(\\d+\\.\\d+\\.\\d+)\\s*$")

    fun parse(text: String): List<Release> {
        val out = ArrayList<Release>()
        var version = ""
        val body = StringBuilder()
        fun close() {
            if (version.isNotEmpty()) out.add(Release(version, body.toString().trim()))
            body.clear()
        }
        for (line in text.lineSequence()) {
            val m = HEADING.find(line.trimEnd())
            if (m != null) {
                close()
                version = m.groupValues[1]
            } else if (version.isNotEmpty()) {
                val clean = line.trimEnd()
                // Una viñeta escrita en varios renglones se vuelve a unir: en el celu corta la pantalla, no el archivo
                val continued = clean.startsWith("  ") && !clean.trimStart().startsWith("- ") &&
                    body.isNotBlank() && !body.endsWith("\n\n")
                if (continued) {
                    body.setLength(body.length - 1)
                    body.append(' ').appendLine(clean.trimStart())
                } else {
                    body.appendLine(clean)
                }
            }
        }
        close()
        return out
    }

    fun compare(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    /** Lo que hay que mostrar al abrir la versión [current] habiendo visto [seen] ("" = solo la actual). */
    fun since(releases: List<Release>, seen: String, current: String): List<Release> =
        if (seen.isEmpty()) releases.filter { it.version == current }
        else releases.filter { compare(it.version, seen) > 0 && compare(it.version, current) <= 0 }
}
