package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.ChatFilter
import com.advancedwhatsapp.app.data.Db
import com.advancedwhatsapp.app.data.Tags
import com.advancedwhatsapp.app.data.TagExpiry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class TagsTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private fun at(y: Int, m: Int, d: Int): Long =
        Calendar.getInstance(utc).apply { clear(); set(y, m - 1, d, 12, 0) }.timeInMillis / 1000

    @Test
    fun `las horas y los dias corridos suman directo`() {
        assertEquals(1000L + 24 * 3600, TagExpiry.expiresAt("hours", 24, false, 1000, 0))
        assertEquals(1000L + 3 * 86400, TagExpiry.expiresAt("days", 3, false, 1000, 0))
    }

    @Test
    fun `un tag fijo o sin valor no vence`() {
        assertNull(TagExpiry.expiresAt("none", 5, false, 1000, 0))
        assertNull(TagExpiry.expiresAt("days", 0, false, 1000, 0))
    }

    @Test
    fun `los dias habiles se saltean el fin de semana`() {
        // viernes 2026-12-11 + 1 día hábil = lunes 2026-12-14
        assertEquals(at(2026, 12, 14), TagExpiry.addDays(at(2026, 12, 11), 1, true, utc))
        // lunes + 5 hábiles = lunes siguiente
        assertEquals(at(2026, 12, 21), TagExpiry.addDays(at(2026, 12, 14), 5, true, utc))
    }

    @Test
    fun `inactivo cuenta desde el ultimo mensaje si es mas nuevo que el tag`() {
        assertEquals(5000L + 7 * 86400, TagExpiry.expiresAt("inactive", 7, false, 1000, 5000))
        assertEquals(9000L + 7 * 86400, TagExpiry.expiresAt("inactive", 7, false, 9000, 5000))
    }

    @Test
    fun `el color se lee y se escribe como en la PC`() {
        assertEquals("#ff8a3d", Tags.hex(0xFFFF8A3D))
        assertEquals(0xFFFF8A3D, Tags.parseColor("#ff8a3d"))
        assertEquals(0xFF2F7BF5, Tags.parseColor("roto"))
    }

    @Test
    fun `filtrar por tag mira la tabla chat_tags`() {
        val sql = Db.filterSql(ChatFilter.WithTag(7), searching = false)
        assertTrue("chat_tags" in sql && "tag_id = 7" in sql)
    }
}
