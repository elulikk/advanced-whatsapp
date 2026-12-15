package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.WaLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Los mismos casos que tests/test_wa_links.py de la PC. */
class WaLinksTest {
    private fun link(phone: String, text: String) = WaLinks.Link(phone, text)

    @Test
    fun entiendeLasMismasFormasQueLaPc() {
        assertEquals(link("5491112345678", "Hola che"), WaLinks.parse("whatsapp://send?phone=5491112345678&text=Hola%20che"))
        assertEquals(link("541178179021", "Quiero info"), WaLinks.parse("https://wa.me/541178179021?text=Quiero%20info"))
        assertEquals(link("5491112345678", ""), WaLinks.parse("https://api.whatsapp.com/send?phone=+54%209%2011%201234-5678"))
        assertEquals(link("", "x"), WaLinks.parse("https://web.whatsapp.com/send?phone=123&text=x"))
        assertEquals(link("", "mirá esto 50% off"), WaLinks.parse("https://wa.me/?text=mir%C3%A1%20esto%2050%25%20off"))
    }

    @Test
    fun loDemasNoEsUnEnlaceDeWhatsApp() {
        listOf("advancedwhatsapp://open?chat=1", "https://google.com/wa.me", "", "no es url").forEach { assertNull(it, WaLinks.parse(it)) }
    }

    @Test
    fun agregaEl9DeLosCelularesArgentinos() {
        assertEquals(listOf("5491178179021", "541178179021"), WaLinks.candidates("541178179021"))
        assertEquals(listOf("5491178179021"), WaLinks.candidates("5491178179021"))
        assertEquals(emptyList<String>(), WaLinks.candidates(""))
    }
}
