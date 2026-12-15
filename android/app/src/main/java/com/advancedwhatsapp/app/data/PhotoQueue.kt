package com.advancedwhatsapp.app.data

/**
 * Las fotos que esperan en la vista previa antes de enviarse, como un solo texto (una ruta por línea) para que
 * sobrevivan si Android cierra la pantalla mientras la cámara está abierta.
 */
object PhotoQueue {
    const val MAX = 30

    fun list(queue: String): List<String> = queue.split('\n').filter { it.isNotEmpty() }

    fun join(paths: List<String>): String = paths.joinToString("\n")

    /** Suma una foto al final (si ya estaba, queda como está). */
    fun add(queue: String, path: String): String {
        val paths = list(queue)
        return join(if (path in paths) paths else paths + path)
    }

    fun remove(queue: String, path: String): String = join(list(queue) - path)
}
