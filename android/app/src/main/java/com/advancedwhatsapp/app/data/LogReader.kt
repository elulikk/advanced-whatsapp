package com.advancedwhatsapp.app.data

import java.io.File
import java.time.LocalDate

/** Lee los registros para mostrarlos (Acerca de › Ver registro). Bloqueante: usar desde Dispatchers.IO. */
object LogReader {
    const val MAX_LINES = 3000

    /** El archivo del día pedido: el de la app o el del gateway (el de hoy todavía está en data/gateway.log). */
    fun file(dataDir: File, day: LocalDate, gateway: Boolean, today: LocalDate = LocalDate.now()): File =
        if (gateway && day == today) File(dataDir, "gateway.log")
        else File(File(dataDir, "logs"), AwLog.relativePath(day, gateway))

    /** Las últimas [MAX_LINES] líneas, sin cargar el archivo entero en memoria. */
    fun tail(f: File, max: Int = MAX_LINES): List<String> {
        if (!f.exists()) return emptyList()
        val last = ArrayDeque<String>()
        f.useLines { lines ->
            for (line in lines) {
                if (last.size == max) last.removeFirst()
                last.addLast(line)
            }
        }
        return last.toList()
    }

    /** «Solo errores» (con el detalle que sigue a cada uno) y búsqueda de texto. */
    fun filter(lines: List<String>, onlyErrors: Boolean, query: String): List<String> {
        var out = lines
        if (onlyErrors) {
            var inside = false
            out = lines.filter { line ->
                if (!line.startsWith(" ") && !line.startsWith("\t")) inside = isError(line)
                inside
            }
        }
        val q = query.trim()
        return if (q.isEmpty()) out else out.filter { it.contains(q, ignoreCase = true) }
    }

    private fun isError(line: String) =
        "[ERROR]" in line || "[AVISO]" in line || "❌" in line || "⚠" in line || line.contains("error", ignoreCase = true)
}
