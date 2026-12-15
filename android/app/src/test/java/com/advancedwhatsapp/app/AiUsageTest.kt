package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.ai.AiUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Costo estimado y agrupado del uso de la IA (igual que tests de app/ai/usage.py). */
class AiUsageTest {
    private val prices = AiUsage.parsePrices("Gemini-2.5-Flash=0.3;2.5\nbasura\nroto=1;x")

    @Test fun preciosIdaYVuelta() {
        assertEquals(mapOf("gemini-2.5-flash" to (0.3 to 2.5)), prices)
        assertEquals(prices, AiUsage.parsePrices(AiUsage.formatPrices(prices)))
    }

    @Test fun sinPrecioNoSeInventa() {
        assertEquals(0.0028, AiUsage.cost("gemini-2.5-flash", 1000, 1000, prices)!!, 1e-9)
        assertNull(AiUsage.cost("otro-modelo", 1000, 1000, prices))
    }

    @Test fun agrupaPorCostoYCuentaFallidas() {
        val rows = listOf(
            AiUsage.Call("pulir", "Gemini", "a", 10, 5, null, true),
            AiUsage.Call("pulir", "Gemini", "a", 0, 0, null, false),
            AiUsage.Call("resumir", "Claude", "b", 100, 50, 0.5, true),
        )
        val groups = AiUsage.summarize(rows) { it.function }
        assertEquals(listOf("resumir", "pulir"), groups.map { it.key })
        assertEquals(2, groups[1].calls)
        assertEquals(1, groups[1].failed)
        assertEquals(2, groups[1].unpriced)
        assertEquals(15L, groups[1].tokensIn + groups[1].tokensOut)
    }
}
