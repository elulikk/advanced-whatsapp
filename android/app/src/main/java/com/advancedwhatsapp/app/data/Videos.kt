package com.advancedwhatsapp.app.data

/** Lo que se sabe de un video sin abrirlo. */
object Videos {
    private val EXTENSIONS = setOf("mp4", "m4v", "mov", "3gp", "mkv", "webm", "avi")
    private val SECONDS = Regex("\"seconds\"\\s*:\\s*(\\d+)")

    fun isVideo(name: String) = name.substringAfterLast('.', "").lowercase() in EXTENSIONS

    /** Duración declarada por WhatsApp en el video recibido; 0 si no se conoce (por ejemplo, los que mandé yo). */
    fun seconds(raw: String?): Int {
        val start = raw?.indexOf("\"videoMessage\"") ?: return 0
        if (start < 0) return 0
        return SECONDS.find(raw, start)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    /** «3,2 MB», «850 KB»; vacío si no se conoce el tamaño. */
    fun sizeLabel(bytes: Long?): String = when {
        bytes == null || bytes <= 0 -> ""
        bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024.0)).replace('.', ',')
        else -> "${(bytes / 1024).coerceAtLeast(1)} KB"
    }
}
