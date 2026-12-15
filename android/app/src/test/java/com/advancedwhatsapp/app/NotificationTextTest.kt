package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.notify.NotificationText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationTextTest {
    private val voice = """{"key":{"id":"A"},"message":{"audioMessage":{"mimetype":"audio/ogg","seconds":12,"ptt":true}}}"""
    private val song = """{"message":{"audioMessage":{"seconds":215,"ptt":false}}}"""

    @Test fun textoCompletoSinTocar() {
        val largo = "Hola, ¿cómo andás? Te escribo para contarte que mañana no voy a poder ir."
        assertEquals(largo, NotificationText.describe("text", largo))
    }

    @Test fun textoMuyLargoSeCorta() {
        val out = NotificationText.describe("text", "a".repeat(500))
        assertEquals(NotificationText.MAX_CHARS + 1, out.length)
        assertTrue(out.endsWith("…"))
    }

    @Test fun vacioDiceMensaje() = assertEquals("Mensaje", NotificationText.describe("text", "  "))

    @Test fun audios() {
        assertEquals("🎤 Audio 0:12", NotificationText.describe("audio", "🎵 Nota de voz", voice))
        assertEquals("🎵 Audio 3:35", NotificationText.describe("audio", "🎵 Nota de voz", song))
        assertEquals("🎤 Audio", NotificationText.describe("audio", "🎵 Nota de voz"))
        assertEquals("🎤 Llego en diez", NotificationText.describe("audio", "", voice, "Llego en diez"))
        // «(sin voz)» y otros avisos entre paréntesis no son una transcripción
        assertEquals("🎤 Audio 0:12", NotificationText.describe("audio", "", voice, "(no se pudo transcribir)"))
    }

    @Test fun fotosYVideos() {
        assertEquals("📷 Foto", NotificationText.describe("image", ""))
        assertEquals("📷 Foto: Mirá esto", NotificationText.describe("image", "Mirá esto"))
        assertEquals("🎥 Video 0:34", NotificationText.describe("video", "", """{"message":{"videoMessage":{"seconds":34}}}"""))
        assertEquals("📹 Video circular 0:05", NotificationText.describe("video", "", """{"message":{"ptvMessage":{"seconds":5}}}"""))
        assertEquals("👾 GIF", NotificationText.describe("video", "", """{"message":{"videoMessage":{"gifPlayback":true}}}"""))
    }

    @Test fun otrosTiposSinPrefijoRepetido() {
        assertEquals("📍 Ubicación: Plaza", NotificationText.describe("location", "📍 Ubicación: Plaza"))
        assertEquals("👤 Contacto: Ana", NotificationText.describe("contact", "👤 Contacto: Ana"))
        assertEquals("📄 factura.pdf", NotificationText.describe("document", "factura.pdf"))
        assertEquals("🎨 Sticker", NotificationText.describe("sticker", "🎨 Sticker"))
        assertEquals("📊 Encuesta", NotificationText.describe("poll", ""))
    }

    @Test fun duraciones() {
        assertEquals("0:12", NotificationText.duration(12))
        assertEquals("12:34", NotificationText.duration(754))
        assertEquals("1:02:05", NotificationText.duration(3725))
        assertNull(NotificationText.rawSeconds(null))
        assertNull(NotificationText.rawSeconds("""{"seconds":0}"""))
    }
}
