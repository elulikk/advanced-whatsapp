package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.DbFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DbFilesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(name: String, text: String = name) = File(tmp.root, name).apply { writeText(text) }
    private fun names() = tmp.root.list().orEmpty().sorted()

    @Test
    fun instalacionNuevaUsaElNombreNuevo() {
        assertEquals(DbFiles.NAME, DbFiles.migrate(tmp.root))
        assertTrue(names().isEmpty())
    }

    @Test
    fun renombraLaBaseConSuWalYShm() {
        file("magsapp.db", "datos")
        file("magsapp.db-wal", "pendiente")
        file("magsapp.db-shm")
        assertEquals(DbFiles.NAME, DbFiles.migrate(tmp.root))
        assertEquals(listOf("advancedwhatsapp.db", "advancedwhatsapp.db-shm", "advancedwhatsapp.db-wal"), names())
        assertEquals("datos", File(tmp.root, DbFiles.NAME).readText())
        assertEquals("pendiente", File(tmp.root, DbFiles.NAME + "-wal").readText())
    }

    @Test
    fun siYaExisteLaNuevaNoTocaNada() {
        file("advancedwhatsapp.db", "nueva")
        file("magsapp.db", "vieja")
        assertEquals(DbFiles.NAME, DbFiles.migrate(tmp.root))
        assertEquals("nueva", File(tmp.root, DbFiles.NAME).readText())
    }

    @Test
    fun terminaUnRenombreQueQuedoAMitad() {
        file("magsapp.db", "datos")
        file("advancedwhatsapp.db-wal", "pendiente")   // se alcanzó a renombrar solo el -wal
        assertEquals(DbFiles.NAME, DbFiles.migrate(tmp.root))
        assertEquals("pendiente", File(tmp.root, DbFiles.NAME + "-wal").readText())
        assertEquals("datos", File(tmp.root, DbFiles.NAME).readText())
    }

    @Test
    fun siFallaDejaTodoComoEstaba() {
        file("magsapp.db")
        file("magsapp.db-wal")
        val name = DbFiles.migrate(tmp.root) { a, b -> a.name != "magsapp.db" && a.renameTo(b) }
        assertEquals(DbFiles.OLD_NAME, name)
        assertEquals(listOf("magsapp.db", "magsapp.db-wal"), names())
        assertFalse(File(tmp.root, DbFiles.NAME).exists())
    }
}
