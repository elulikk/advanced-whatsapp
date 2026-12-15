package com.advancedwhatsapp.app

import com.advancedwhatsapp.app.data.Albums
import com.advancedwhatsapp.app.data.AutoDownload
import com.advancedwhatsapp.app.data.AutoDownload.MODE_ALWAYS
import com.advancedwhatsapp.app.data.AutoDownload.MODE_OFF
import com.advancedwhatsapp.app.data.AutoDownload.MODE_WIFI
import com.advancedwhatsapp.app.data.Message
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Álbumes (fotos seguidas en un globo, como app/albums.py) y reglas de la descarga automática. */
class AlbumsAutoDownloadTest {
    private val utc = ZoneId.of("UTC")
    private val noon = 1_800_000_000L - 1_800_000_000L % 86_400 + 12 * 3600   // mediodía UTC

    private fun msg(
        id: String, ts: Long, type: String = "image", fromMe: Boolean = false, sender: String = "ana@s.whatsapp.net",
        quoted: String? = null,
    ) = Message(
        id = id, chatJid = "ana@s.whatsapp.net", senderJid = sender, senderName = "Ana", fromMe = fromMe, text = "",
        mediaType = type, mediaPath = null, mediaRaw = "{}", quotedText = quoted, quotedSender = null, timestamp = ts,
        status = "delivered", transcript = null, summary = null, edited = false,
    )

    // ── Álbumes ──
    @Test
    fun consecutivePhotosBecomeOneAlbum() {
        val ms = listOf(msg("t", noon - 100, "text"), msg("a", noon), msg("b", noon + 5), msg("c", noon + 30), msg("z", noon + 40, "text"))
        val albums = Albums.group(ms, utc)
        assertEquals(listOf("a"), albums.keys.toList())
        assertEquals(listOf("a", "b", "c"), albums["a"]!!.map { it.id })
    }

    @Test
    fun aSinglePhotoIsNotAnAlbum() {
        assertTrue(Albums.group(listOf(msg("a", noon), msg("t", noon + 1, "text"), msg("b", noon + 2)), utc).isEmpty())
    }

    @Test
    fun albumBreaksOnGapSenderDirectionReplyAndDay() {
        // Más de un minuto entre fotos
        assertTrue(Albums.group(listOf(msg("a", noon), msg("b", noon + 61)), utc).isEmpty())
        // Otra persona del grupo
        assertTrue(Albums.group(listOf(msg("a", noon), msg("b", noon + 1, sender = "beto@s.whatsapp.net")), utc).isEmpty())
        // Una mía y una de ellos
        assertTrue(Albums.group(listOf(msg("a", noon), msg("b", noon + 1, fromMe = true)), utc).isEmpty())
        // Respuesta a otro mensaje
        assertTrue(Albums.group(listOf(msg("a", noon), msg("b", noon + 1, quoted = "hola")), utc).isEmpty())
        // Cruza la medianoche
        val midnight = noon + 12 * 3600
        assertTrue(Albums.group(listOf(msg("a", midnight - 10), msg("b", midnight + 10)), utc).isEmpty())
    }

    @Test
    fun twoAlbumsInARow() {
        val ms = listOf(msg("a", noon), msg("b", noon + 1), msg("c", noon + 200), msg("d", noon + 201), msg("e", noon + 202))
        val albums = Albums.group(ms, utc)
        assertEquals(listOf("a", "c"), albums.keys.toList())
        assertEquals(3, albums["c"]!!.size)
    }

    @Test
    fun myOwnPhotosGroupToo() {
        val ms = listOf(msg("a", noon, fromMe = true, sender = ""), msg("b", noon + 3, fromMe = true, sender = "otro"))
        assertEquals(2, Albums.group(ms, utc)["a"]!!.size)
    }

    // ── Descarga automática ──
    private fun should(type: String, jid: String = "ana@s.whatsapp.net", mode: String = MODE_ALWAYS, wifi: Boolean = false,
                       audio: Boolean = true, video: Boolean = true, size: Long? = null) =
        AutoDownload.shouldDownload(type, jid, mode, wifi, audio, video, size)

    @Test
    fun photosFollowTheNetworkMode() {
        assertTrue(should("image", mode = MODE_ALWAYS, wifi = false))
        assertFalse(should("image", mode = MODE_WIFI, wifi = false))
        assertTrue(should("image", mode = MODE_WIFI, wifi = true))
        assertFalse(should("image", mode = MODE_OFF, wifi = true))
    }

    @Test
    fun groupsAndOtherChatsAreNotAutoDownloadedButStickersAlways() {
        assertFalse(should("image", jid = "123@g.us", wifi = true))
        assertFalse(should("image", jid = "status@broadcast", wifi = true))
        assertTrue(should("image", jid = "123@lid"))
        assertTrue(should("sticker", jid = "123@g.us", mode = MODE_OFF))
    }

    @Test
    fun voiceNotesAndShortVideos() {
        assertTrue(should("audio"))
        assertFalse(should("audio", audio = false))
        assertFalse(should("audio", mode = MODE_WIFI, wifi = false))
        // Videos: solo con Wi-Fi, con tamaño conocido y de hasta 15 MB
        assertTrue(should("video", wifi = true, size = 5_000_000))
        assertFalse(should("video", wifi = false, size = 5_000_000))
        assertFalse(should("video", wifi = true, size = 20_000_000))
        assertFalse(should("video", wifi = true, size = null))
        assertFalse(should("video", wifi = true, size = 5_000_000, video = false))
        assertFalse(should("document", wifi = true))
    }

    @Test
    fun fileLengthReadsTheFormatsBaileysUses() {
        assertEquals(1234L, AutoDownload.fileLength("""{"message":{"videoMessage":{"fileLength":1234}}}"""))
        assertEquals(98765L, AutoDownload.fileLength("""{"message":{"videoMessage":{"fileLength":"98765"}}}"""))
        assertEquals(5_000_000L, AutoDownload.fileLength("""{"fileLength":{"low":5000000,"high":0,"unsigned":true}}"""))
        assertEquals((1L shl 32) + 7, AutoDownload.fileLength("""{"fileLength":{"low":7,"high":1,"unsigned":true}}"""))
        assertNull(AutoDownload.fileLength("""{"message":{"videoMessage":{}}}"""))
        assertNull(AutoDownload.fileLength(null))
    }
}
