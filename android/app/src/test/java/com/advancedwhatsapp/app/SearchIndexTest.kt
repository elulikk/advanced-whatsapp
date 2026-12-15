package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.SearchIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchIndexTest {
    @Test fun consultaSinOperadores() {
        assertEquals("factura* luz*", SearchIndex.ftsQuery("  Factura \"luz\" -"))
        assertEquals("a* or* b*", SearchIndex.ftsQuery("a OR (b)"))
        assertEquals("uno* OR dos*", SearchIndex.ftsQuery("uno dos", any = true))
        assertNull(SearchIndex.ftsQuery("¿?!"))
    }

    @Test fun recorteAlrededorDeLoBuscado() {
        val body = "x".repeat(200) + " la dirección es San Martín 123 " + "y".repeat(200)
        val s = SearchIndex.snippet(body, "direccion")
        assertTrue(s.startsWith("…") && s.endsWith("…"))
        assertTrue("dirección" in s)
        assertEquals("corto", SearchIndex.snippet("corto", "nada"))
    }
}
