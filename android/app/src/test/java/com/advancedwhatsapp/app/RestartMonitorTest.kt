package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.gateway.RestartMonitor
import org.junit.Assert.assertEquals
import org.junit.Test

class RestartMonitorTest {
    private val min = 60_000L

    @Test fun avisaAlCuartoEnDiezMinutosYNoRepite() {
        val m = RestartMonitor()
        assertEquals(listOf(false, false, false, true, false), (0..4).map { m.record(it * min).second })
    }

    @Test fun losViejosNoCuentanYDespuesPuedeVolverAAvisar() {
        val m = RestartMonitor()
        assertEquals(listOf(false, false, false, false), listOf(0L, 6, 12, 18).map { m.record(it * min).second })
        assertEquals(listOf(false, true), listOf(19L, 20).map { m.record(it * min).second })
        assertEquals(1, m.record(60 * min).first)
    }
}
