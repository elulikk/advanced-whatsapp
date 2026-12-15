package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.ai.ReplyCache
import com.advancedwhatsapp.app.data.Changelog
import com.advancedwhatsapp.app.data.FolderRules
import com.advancedwhatsapp.app.data.Organization
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfTest {
    @Test
    fun cuentaTodasLasCarpetasEnUnaConsulta() {
        val sql = Organization.folderCountsSql(
            listOf(FolderRules(kind = FolderRules.KIND_GROUP), FolderRules(), FolderRules(tabs = setOf(1L))),
            " AND jid NOT IN ('x')", now = 100,
        )
        assertEquals(3, Regex("SUM\\(CASE").findAll(sql).count())
        assertTrue(sql.indexOf("@g.us") < sql.indexOf("1 = 0") && sql.indexOf("1 = 0") < sql.indexOf("tab_id IN (1)"))
        assertTrue(sql.endsWith("unread_count != 0 AND jid NOT IN ('x')"))
    }

    @Test
    fun lasNovedadesUnenLosRenglonesPartidos() {
        val body = Changelog.parse("## 1.0.0\n\n- uno\n  sigue\n- dos\n\n## 0.9.0\n- tres\n").first().body
        assertEquals("- uno sigue\n- dos", body)
    }

    @Test
    fun sinResponderSoloRecalculaSiCambioElChat() {
        val cache = ReplyCache()
        var calls = 0
        fun ask(jid: String, stamp: String) = cache.get(jid, stamp) { calls++; calls.toLong() to true }
        assertEquals(1L, ask("a", "v1").first)
        assertEquals(1L, ask("a", "v1").first)
        assertEquals(2L, ask("b", "v1").first)
        assertEquals(3L, ask("a", "v2").first)
        assertEquals(3, calls)
    }
}
