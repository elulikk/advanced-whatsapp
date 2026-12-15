package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.Videos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideosTest {
    @Test
    fun reconoceLosVideosPorLaExtension() {
        assertTrue(Videos.isVideo("/data/media/abc.MP4"))
        assertTrue(Videos.isVideo("clip.3gp"))
        assertFalse(Videos.isVideo("foto.jpg"))
        assertFalse(Videos.isVideo("sin_extension"))
    }

    @Test
    fun leeLaDuracionDelMensaje() {
        val raw = """{"key":{"id":"1"},"message":{"videoMessage":{"mimetype":"video/mp4","seconds":75}}}"""
        assertEquals(75, Videos.seconds(raw))
        assertEquals(0, Videos.seconds("""{"message":{"audioMessage":{"seconds":9}}}"""))
        assertEquals(0, Videos.seconds(null))
    }

    @Test
    fun tamanoLegible() {
        assertEquals("3,2 MB", Videos.sizeLabel(3_355_443L))
        assertEquals("850 KB", Videos.sizeLabel(870_400L))
        assertEquals("", Videos.sizeLabel(null))
    }
}
