package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.DraftStore
import com.advancedwhatsapp.app.data.Drafts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DraftsTest {
    // org.json no corre en los tests de la JVM: un formato de línea alcanza para probar la tienda
    private val encode = { m: Map<String, String> -> m.entries.joinToString("\n") { "${it.key}=${it.value}" } }
    private val decode = { s: String -> s.lines().filter { "=" in it }.associate { it.substringBefore('=') to it.substringAfter('=') } }

    @Test
    fun sobreviveYUnTextoEnBlancoLoBorra() {
        val file = Files.createTempDirectory("aw").resolve("borradores.json").toFile()
        val store = DraftStore(file, decode, encode)
        assertTrue(store.put("a", "hola"))
        assertFalse(store.put("a", "hola"))
        store.save()
        store.put("a", "hola che")
        store.save()   // pisa el archivo que ya estaba
        assertEquals("hola che", DraftStore(file, decode, encode).get("a"))
        assertTrue(store.put("a", "   "))
        assertFalse(store.put("a", ""))
        store.save()
        assertEquals(emptyMap<String, String>(), DraftStore(file, decode, encode).all())
        assertEquals(DraftStore.MAX_LEN, store.apply { put("b", "x".repeat(DraftStore.MAX_LEN + 10)) }.get("b").length)
    }

    @Test
    fun elTextoQueLlegaNoPisaLoEscrito() {
        assertEquals("nuevo", Drafts.merge("", "nuevo"))
        assertEquals("mío\nnuevo", Drafts.merge("mío ", "nuevo"))
        assertEquals("ya tiene nuevo", Drafts.merge("ya tiene nuevo", "nuevo"))
        assertEquals("mío", Drafts.merge("mío", "  "))
        assertEquals("uno dos tres", Drafts.preview("  uno\n\ndos   tres "))
    }
}
