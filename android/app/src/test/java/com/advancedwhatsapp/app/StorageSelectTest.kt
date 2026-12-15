package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.MediaCleanup
import com.advancedwhatsapp.app.data.MediaCleanup.Entry
import org.junit.Assert.assertEquals
import org.junit.Test

class StorageSelectTest {
    private fun e(id: String, jid: String, type: String, ts: Long, removable: Boolean = true) =
        Entry(id, jid, jid, type, "/x/$id", 100, ts, removable)

    private val all = listOf(
        e("1", "a", "image", 30), e("2", "a", "video", 10), e("3", "b", "image", 20), e("4", "a", "image", 5, removable = false),
    )

    @Test
    fun `borrar por tipo y chat solo toca lo que se puede volver a bajar`() {
        assertEquals(listOf("1"), MediaCleanup.select(all, "a", "image").map { it.id })
        assertEquals(listOf("3", "1"), MediaCleanup.select(all, null, "image").map { it.id })
    }

    @Test
    fun `sin filtros salen todos los borrables, los mas viejos primero`() {
        assertEquals(listOf("2", "3", "1"), MediaCleanup.select(all, null, null).map { it.id })
        assertEquals(listOf("2", "1"), MediaCleanup.select(all, "a", null).map { it.id })
    }
}
