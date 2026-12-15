package com.advancedwhatsapp.app.data

import java.time.Instant
import java.time.ZoneId

/**
 * Álbumes: fotos seguidas del mismo remitente que el chat muestra como un solo globo, como WhatsApp.
 * Misma regla que app/albums.py en la PC: no hace falta guardar la relación del álbum, alcanza con juntar las fotos
 * consecutivas del mismo remitente mandadas con poca diferencia de tiempo, el mismo día y sin ser respuesta a otro mensaje.
 */
object Albums {
    const val GAP_SECONDS = 60L
    const val MIN = 2

    private fun isPhoto(m: Message) = m.mediaType == "image"

    private fun sameDay(a: Long, b: Long, zone: ZoneId): Boolean =
        Instant.ofEpochSecond(a).atZone(zone).toLocalDate() == Instant.ofEpochSecond(b).atZone(zone).toLocalDate()

    /** `m` sigue el álbum que viene de `prev`. */
    fun joins(prev: Message, m: Message, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (!isPhoto(prev) || !isPhoto(m) || !m.quotedText.isNullOrBlank()) return false
        if (prev.fromMe != m.fromMe) return false
        if (!prev.fromMe && prev.senderJid.orEmpty() != m.senderJid.orEmpty()) return false
        val gap = m.timestamp - prev.timestamp
        return gap in 0..GAP_SECONDS && sameDay(prev.timestamp, m.timestamp, zone)
    }

    /** {id de la primera foto: fotos del álbum} para cada tanda de [MIN] o más fotos seguidas (mensajes de más viejo a más nuevo). */
    fun group(messages: List<Message>, zone: ZoneId = ZoneId.systemDefault()): Map<String, List<Message>> {
        val albums = LinkedHashMap<String, List<Message>>()
        var i = 0
        val n = messages.size
        while (i < n) {
            if (!isPhoto(messages[i])) {
                i++
                continue
            }
            var j = i + 1
            while (j < n && joins(messages[j - 1], messages[j], zone)) j++
            if (j - i >= MIN) albums[messages[i].id] = messages.subList(i, j).toList()
            i = j
        }
        return albums
    }
}
