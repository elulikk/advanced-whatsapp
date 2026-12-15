package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.MyStatus
import com.advancedwhatsapp.app.data.MyStatuses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MyStatusesTest {
    private val now = 1_000_000L

    private fun st(id: String, state: String, at: Long = now, sentAt: Long = 0, attempts: Int = 0) =
        MyStatus(id, "text", "hola", null, at, state, null, sentAt, null, 0, attempts)

    @Test fun primeroLoPendienteYSinLoViejo() {
        val list = MyStatuses.visible(
            listOf(
                st("publicado", "sent", sentAt = now - 60), st("viejo", "sent", sentAt = now - 90_000),
                st("despues", "pending", at = now + 500), st("antes", "pending", at = now + 100), st("x", "canceled"),
            ),
            now,
        )
        assertEquals(listOf("antes", "despues", "publicado"), list.map { it.id })
    }

    @Test fun refrescaSeguidoSoloSiAlgoEstaPorSalir() {
        assertTrue(MyStatuses.busy(listOf(st("a", "sending")), now))
        assertTrue(MyStatuses.busy(listOf(st("a", "pending", at = now + 30)), now))
        assertFalse(MyStatuses.busy(listOf(st("a", "pending", at = now + 3600)), now))
        assertFalse(MyStatuses.busy(listOf(st("a", "failed"), st("b", "pending", attempts = 1)), now))
    }
}
