package com.advancedwhatsapp.app.data

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.advancedwhatsapp.app.App
import com.advancedwhatsapp.app.Prefs
import com.advancedwhatsapp.app.gateway.GatewayException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors

/**
 * Descarga automática de multimedia, como WhatsApp: las fotos (y si se quiere las notas de voz y los videos cortos)
 * de los chats individuales se bajan solas al llegar y al verlas en el chat. Los grupos no, salvo los stickers,
 * que se bajan siempre como antes. Dos trabajadores: no compite con la recepción de mensajes.
 * Lo que se baja queda en la carpeta de la app (no se copia a Descargas: eso sigue siendo al tocar la foto).
 */
object AutoDownload {
    const val MODE_ALWAYS = "always"
    const val MODE_WIFI = "wifi"
    const val MODE_OFF = "off"
    val MODES = listOf(MODE_ALWAYS, MODE_WIFI, MODE_OFF)
    const val VIDEO_MAX_BYTES = 15L * 1024 * 1024
    private const val TAG = "AutoDownload"

    fun modeLabel(mode: String) = when (mode) {
        MODE_ALWAYS -> "Con Wi-Fi y datos"
        MODE_WIFI -> "Solo con Wi-Fi"
        else -> "Nunca"
    }

    // ── Lógica pura (probada en AutoDownloadTest) ──

    /** ¿Se baja solo? `unmetered` = Wi-Fi (red sin medir); `sizeBytes` solo hace falta para los videos. */
    fun shouldDownload(
        mediaType: String, chatJid: String, mode: String, unmetered: Boolean,
        audio: Boolean, video: Boolean, sizeBytes: Long?,
    ): Boolean {
        if (mediaType == "sticker") return true
        if (mode != MODE_ALWAYS && mode != MODE_WIFI) return false
        if (!isIndividual(chatJid)) return false
        val networkOk = mode == MODE_ALWAYS || unmetered
        return when (mediaType) {
            "image" -> networkOk
            "audio" -> audio && networkOk
            "video" -> video && unmetered && sizeBytes != null && sizeBytes in 1..VIDEO_MAX_BYTES
            else -> false
        }
    }

    private fun isIndividual(jid: String) = jid.endsWith("@s.whatsapp.net") || jid.endsWith("@lid")

    /** Tamaño declarado del archivo dentro del media_raw (número, texto o Long de protobuf {low, high}), o null. */
    fun fileLength(raw: String?): Long? {
        if (raw.isNullOrEmpty()) return null
        val m = FILE_LENGTH.find(raw) ?: return null
        m.groupValues[2].takeIf { it.isNotEmpty() }?.let { return it.toLongOrNull() }
        val obj = m.groupValues[1]
        val low = LOW.find(obj)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val high = HIGH.find(obj)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        return (high shl 32) or (low and 0xFFFFFFFFL)
    }

    private val FILE_LENGTH = Regex("\"fileLength\"\\s*:\\s*(\"?(\\d+)\"?|\\{[^}]*\\})")
    private val LOW = Regex("\"low\"\\s*:\\s*(-?\\d+)")
    private val HIGH = Regex("\"high\"\\s*:\\s*(-?\\d+)")

    // ── Cola ──

    private val worker = Executors.newFixedThreadPool(2) { r -> Thread(r, "auto-download").apply { isDaemon = true } }

    /** Ids ya pedidos en este arranque: lo que falla no se reintenta en bucle (queda el botón «Descargar»). */
    private val tried: MutableSet<String> = Collections.synchronizedSet(HashSet())

    /** Ids bajándose ahora: la burbuja muestra la ruedita en vez del botón. */
    val inFlight = MutableStateFlow<Set<String>>(emptySet())

    private fun network(): NetworkCapabilities? {
        val cm = App.instance.getSystemService(ConnectivityManager::class.java) ?: return null
        return cm.getNetworkCapabilities(cm.activeNetwork ?: return null)
    }

    fun allowed(m: Message, caps: NetworkCapabilities? = network()): Boolean = caps != null && shouldDownload(
        m.mediaType, m.chatJid, Prefs.autoDownloadMode,
        unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
        audio = Prefs.autoDownloadAudio, video = Prefs.autoDownloadVideo,
        sizeBytes = if (m.mediaType == "video") fileLength(m.mediaRaw) else null,
    )

    /** Encola la descarga si corresponde. Devuelve true si quedó en cola. Se puede llamar desde cualquier hilo. */
    fun request(m: Message): Boolean {
        if (m.mediaRaw == null || m.mediaPath?.let { File(it).exists() } == true) return false
        if (!allowed(m)) return false
        if (!tried.add(m.id)) return false
        inFlight.update { it + m.id }
        worker.execute {
            try {
                Actions.downloadMedia(m)
                if (m.mediaType == "image") logged(TAG) { com.advancedwhatsapp.app.notify.Notifier.refreshIfShown(m.chatJid) }
            } catch (e: Exception) {
                AwLog.w(TAG, "No se pudo bajar ${m.id} (${m.mediaType}): ${e.message}")
                // El gateway todavía no atendía: se puede volver a intentar cuando se vea de nuevo
                if (e is GatewayException && e.unreachable) tried.remove(m.id)
            } finally {
                inFlight.update { it - m.id }
            }
        }
        return true
    }

    /** Mensaje nuevo que llegó por el webhook. */
    fun onIncoming(id: String) {
        try {
            Db.getMessage(id)?.let { request(it) }
        } catch (e: Exception) {
            AwLog.w(TAG, "No se pudo encolar $id: ${e.message}")
        }
    }
}
