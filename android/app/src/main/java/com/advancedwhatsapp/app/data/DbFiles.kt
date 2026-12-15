package com.advancedwhatsapp.app.data

import java.io.File

/**
 * Nombre del archivo de la base. Hasta la 0.6.14 se llamaba «magsapp.db»: al actualizar se renombra antes de abrirla,
 * con sus archivos -wal/-shm (ahí puede haber mensajes que todavía no pasaron a la base).
 * La entrada «db/magsapp.db» de las copias de seguridad no cambia: es el formato que comparte con la PC (app/backup.py).
 */
object DbFiles {
    const val NAME = "advancedwhatsapp.db"
    const val OLD_NAME = "magsapp.db"

    /** El archivo principal va último: si la app se corta a mitad, en el próximo arranque se termina de renombrar. */
    private val SUFFIXES = listOf("-wal", "-shm", "-journal", "")

    /**
     * Deja la base con el nombre nuevo dentro de [dir] y devuelve el nombre que hay que abrir. Si algo no se puede
     * renombrar, deshace lo hecho y devuelve el viejo: se sigue usando como estaba.
     */
    fun migrate(dir: File, rename: (File, File) -> Boolean = { a, b -> a.renameTo(b) }): String {
        if (File(dir, NAME).exists() || !File(dir, OLD_NAME).exists()) return NAME
        val done = ArrayList<Pair<File, File>>()
        for (suffix in SUFFIXES) {
            val from = File(dir, OLD_NAME + suffix)
            if (!from.exists()) continue
            val to = File(dir, NAME + suffix)
            if (!rename(from, to)) {
                done.asReversed().forEach { (old, new) -> rename(new, old) }
                return OLD_NAME
            }
            done.add(from to to)
        }
        return NAME
    }
}
