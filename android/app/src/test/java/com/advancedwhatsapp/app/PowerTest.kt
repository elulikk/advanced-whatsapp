package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.gateway.Power
import com.advancedwhatsapp.app.gateway.PowerMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerTest {
    @Test
    fun `sin modo guardado vale el comportamiento de siempre`() {
        assertEquals(PowerMode.Instant, Power.resolve(null, legacyKeepCpu = true))
        assertEquals(PowerMode.Saver, Power.resolve(null, legacyKeepCpu = false))
        assertEquals(PowerMode.Balanced, Power.resolve("equilibrado", legacyKeepCpu = true))
        assertEquals(PowerMode.Instant, Power.resolve("roto", legacyKeepCpu = true))
    }

    @Test
    fun `el wakelock solo con pantalla prendida en equilibrado`() {
        assertTrue(Power.holdsWakeLock(PowerMode.Instant, screenOn = false))
        assertTrue(Power.holdsWakeLock(PowerMode.Balanced, screenOn = true))
        assertFalse(Power.holdsWakeLock(PowerMode.Balanced, screenOn = false))
        assertFalse(Power.holdsWakeLock(PowerMode.Saver, screenOn = true))
    }

    @Test
    fun `solo equilibrado usa el despertador`() {
        assertEquals(listOf(PowerMode.Balanced), PowerMode.entries.filter { Power.usesAlarm(it) })
    }

    @Test
    fun `el vigilante se espacia solo conectado y con la pantalla apagada`() {
        assertEquals(30_000L, Power.watchdogDelay("connected", screenOn = true))
        assertEquals(120_000L, Power.watchdogDelay("connected", screenOn = false))
        assertEquals(30_000L, Power.watchdogDelay("paused", screenOn = false))
        assertEquals(4_000L, Power.watchdogDelay("connecting", screenOn = false))
    }

    @Test
    fun `cada modo se explica`() {
        PowerMode.entries.forEach { assertTrue(it.about.length > 60) }
    }
}
