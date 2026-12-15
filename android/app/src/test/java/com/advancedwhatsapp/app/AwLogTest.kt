package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.AwLog
import com.advancedwhatsapp.app.data.Changelog
import com.advancedwhatsapp.app.data.LogReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class AwLogTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val today = LocalDate.of(2026, 12, 15)

    private fun file(path: String, text: String = "x") = File(tmp.root, path).apply { parentFile?.mkdirs(); writeText(text) }

    @Test
    fun rutaDelDiaComoEnLaPc() {
        assertEquals("2026/12_DICIEMBRE/15.txt", AwLog.relativePath(today))
        assertEquals("2026/03_MARZO/05_gateway.txt", AwLog.relativePath(LocalDate.of(2026, 3, 5), gateway = true))
    }

    @Test
    fun cadaLineaConSuHoraYElDetalleCorrido() {
        assertEquals("09:05:07 [ERROR] Gateway: falló\n    detalle\n", AwLog.format(LocalTime.of(9, 5, 7), "ERROR", "Gateway", "falló\ndetalle\n"))
    }

    @Test
    fun unMensajeRepetidoSeAnotaUnaVezPorMinuto() {
        val d = AwLog.Dedupe(60_000)
        assertEquals(0, d.admit("a", 0))
        assertNull(d.admit("a", 1_000))
        assertNull(d.admit("a", 2_000))
        assertEquals(0, d.admit("b", 2_000))
        assertEquals(2, d.admit("a", 61_000))
    }

    @Test
    fun borraLosDiasViejosYListaLosQueQuedan() {
        file(AwLog.relativePath(today))
        file(AwLog.relativePath(today.minusDays(3), gateway = true))
        file(AwLog.relativePath(today.minusDays(90)))
        assertEquals(1, AwLog.prune(tmp.root, today))
        assertEquals(listOf(today, today.minusDays(3)), AwLog.days(tmp.root))
    }

    @Test
    fun rotaElRegistroDelGatewayDeOtroDia() {
        val zone = ZoneId.of("UTC")
        val log = file("gateway.log", "ayer\n")
        log.setLastModified(today.minusDays(1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli())
        val logs = File(tmp.root, "logs")
        AwLog.rotateGateway(log, logs, today, zone)
        assertFalse(log.exists())
        assertEquals("ayer\n", File(logs, AwLog.relativePath(today.minusDays(1), gateway = true)).readText())
    }

    @Test
    fun soloErroresConSuDetalle() {
        val lines = listOf("10:00:00 [INFO] App: arranca", "10:00:01 [ERROR] X: falló", "    at Foo", "10:00:02 [INFO] App: ok")
        assertEquals(lines.subList(1, 3), LogReader.filter(lines, onlyErrors = true, query = ""))
        assertEquals(listOf("    at Foo"), LogReader.filter(lines, onlyErrors = false, query = "foo"))
    }

    @Test
    fun novedadesPorVersion() {
        val all = Changelog.parse("# Título\n\n## 0.6.16\n\n- tres\n\n## 0.6.15\n- dos\n## 0.6.9\n- uno\n")
        assertEquals(listOf("0.6.16", "0.6.15", "0.6.9"), all.map { it.version })
        assertEquals("- tres", all[0].body)
        assertEquals(listOf("0.6.16"), Changelog.since(all, "", "0.6.16").map { it.version })
        assertEquals(listOf("0.6.16", "0.6.15"), Changelog.since(all, "0.6.9", "0.6.16").map { it.version })
        assertTrue(Changelog.since(all, "0.6.16", "0.6.16").isEmpty())
    }
}
