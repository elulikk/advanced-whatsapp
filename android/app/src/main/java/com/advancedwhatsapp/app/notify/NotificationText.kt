package com.advancedwhatsapp.app.notify

/**
 * Texto legible de un mensaje para la notificación, como en WhatsApp: «📷 Foto: pie», «🎤 Audio 0:12», «📹 Video circular»...
 * Sin dependencias de Android (se prueba en los tests de unidad). La duración y el tipo fino (nota de voz, GIF, video
 * circular) salen del mensaje crudo de Baileys que se guarda para bajar el archivo (media_raw).
 */
object NotificationText {
    const val MAX_CHARS = 300

    fun describe(mediaType: String, text: String, mediaRaw: String? = null, transcript: String? = null): String {
        val t = text.trim()
        val out = when (mediaType) {
            "text" -> t
            "image" -> label(if (viewOnce(mediaRaw)) "📷 Foto (ver una vez)" else "📷 Foto", t)
            "video" -> {
                val kind = when {
                    mediaRaw?.contains("\"ptvMessage\"") == true -> "📹 Video circular"
                    flag(mediaRaw, "gifPlayback") -> "👾 GIF"
                    viewOnce(mediaRaw) -> "🎥 Video (ver una vez)"
                    else -> "🎥 Video"
                }
                label(withDuration(kind, mediaRaw), t)
            }
            "audio" -> {
                val heard = transcript?.trim().orEmpty()
                if (heard.isNotEmpty() && !heard.startsWith("(")) "🎤 " + clip(heard)
                else withDuration(if (flag(mediaRaw, "ptt") || mediaRaw == null) "🎤 Audio" else "🎵 Audio", mediaRaw)
            }
            "document" -> "📄 " + t.ifEmpty { "Documento" }
            "sticker" -> "🎨 Sticker"
            "location" -> if (t.startsWith("📍")) t else label("📍 Ubicación", t)
            "contact" -> if (t.startsWith("👤") || t.startsWith("👥")) t else label("👤 Contacto", t)
            "poll" -> t.ifEmpty { "📊 Encuesta" }
            "revoked" -> "🚫 Mensaje eliminado"
            else -> t
        }
        return clip(out).ifEmpty { "Mensaje" }
    }

    /** 12 -> «0:12», 754 -> «12:34», 3725 -> «1:02:05». */
    fun duration(seconds: Int): String {
        val h = seconds / 3600
        val m = seconds % 3600 / 60
        val s = seconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /** Segundos del audio o video según el mensaje crudo; null si no los trae. */
    fun rawSeconds(raw: String?): Int? {
        if (raw.isNullOrEmpty()) return null
        return SECONDS.find(raw)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
    }

    private fun withDuration(kind: String, raw: String?): String = rawSeconds(raw)?.let { "$kind ${duration(it)}" } ?: kind

    private fun label(kind: String, caption: String) = if (caption.isEmpty()) kind else "$kind: $caption"

    private fun flag(raw: String?, name: String) = raw != null && Regex("\"$name\"\\s*:\\s*true").containsMatchIn(raw)

    private fun viewOnce(raw: String?) = raw != null && (raw.contains("\"viewOnceMessage") || flag(raw, "viewOnce"))

    private fun clip(s: String) = if (s.length > MAX_CHARS) s.take(MAX_CHARS).trimEnd() + "…" else s

    private val SECONDS = Regex("\"seconds\"\\s*:\\s*(\\d+)")
}
