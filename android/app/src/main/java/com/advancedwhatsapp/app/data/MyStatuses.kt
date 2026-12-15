package com.advancedwhatsapp.app.data

import com.advancedwhatsapp.app.gateway.GatewayClient
import org.json.JSONObject
import java.io.File

/** Un estado propio de la cola del gateway (la misma que usa la PC): programado, publicándose o ya publicado. */
data class MyStatus(
    val id: String,
    val type: String,          // text, image o video
    val text: String,
    val background: String?,
    val at: Long,
    val state: String,         // pending, sending, sent, failed, expired o canceled
    val error: String?,
    val sentAt: Long,
    val messageId: String?,
    val recipients: Int,
    val attempts: Int,
)

/** Alguien que vio uno de mis estados. */
data class StatusViewer(val name: String, val at: Long)

/** Publicar estados desde el teléfono. Bloqueante: usar desde Dispatchers.IO. */
object MyStatuses {
    /** Los mismos colores de fondo que en la PC. */
    val BACKGROUNDS = listOf("#005c4b", "#1e6fd9", "#7e3fbf", "#c2185b", "#e0582a", "#6d4c41", "#4f6a78", "#a87b12")
    const val MAX_TEXT = 700
    const val MAX_VIDEO_BYTES = 64L * 1024 * 1024   // más que eso WhatsApp lo rechaza o el celu se queda sin memoria

    fun isVideo(mime: String?) = mime?.startsWith("video/") == true

    fun sizeLabel(bytes: Long): String = if (bytes >= 1024 * 1024) "%.1f MB".format(bytes / 1048576.0) else "${maxOf(bytes / 1024, 1)} KB"

    /** «Lo vieron 3 personas». */
    fun viewsLabel(n: Int): String = when (n) {
        0 -> "Todavía no lo vio nadie"
        1 -> "Lo vio 1 persona"
        else -> "Lo vieron $n personas"
    }

    /** Quién vio un estado publicado (el más reciente primero); null si el gateway ya no lo tiene. */
    fun viewers(messageId: String): List<StatusViewer>? {
        val items = GatewayClient.get("/my-statuses").optJSONArray("items") ?: return null
        for (i in 0 until items.length()) {
            val it = items.getJSONObject(i)
            if (it.optString("id") != messageId) continue
            val list = it.optJSONArray("viewers")
            return List(list?.length() ?: 0) { n ->
                val v = list!!.getJSONObject(n)
                StatusViewer(v.optString("name").ifBlank { "Alguien" }, v.optLong("ts"))
            }
        }
        return null
    }

    /** La cola y a cuánta gente le llega un estado. */
    fun list(): Pair<List<MyStatus>, Int> {
        val res = GatewayClient.get("/status-schedule")
        val items = res.optJSONArray("items")
        val all = List(items?.length() ?: 0) { toStatus(items!!.getJSONObject(it)) }
        return visible(all, System.currentTimeMillis() / 1000) to res.optInt("audience")
    }

    private fun toStatus(s: JSONObject) = MyStatus(
        id = s.getString("id"),
        type = s.optString("type"),
        text = s.optString("text"),
        background = s.text("background"),
        at = s.optLong("at"),
        state = s.optString("state"),
        error = s.text("error"),
        sentAt = s.optLong("sent_at"),
        messageId = s.text("message_id"),
        recipients = s.optInt("recipients"),
        attempts = s.optInt("attempts"),
    )

    /** [photo] queda copiada en el gateway, así que el temporal se puede borrar apenas responde. Con [at] null sale ya. */
    fun publish(text: String, background: String, photo: File?, at: Long?, video: Boolean = false) {
        val type = if (photo == null) "text" else if (video) "video" else "image"
        val body = JSONObject().put("type", type).put("text", text.trim())
        if (photo == null) body.put("background", background) else body.put("media_path", photo.absolutePath)
        if (at != null) body.put("at", at)
        GatewayClient.post("/status-schedule", body)
    }

    /** Cambia la hora; con la hora actual sirve para reintentar uno que falló o venció. */
    fun reschedule(id: String, at: Long) {
        GatewayClient.post("/status-schedule/update", JSONObject().put("id", id).put("at", at))
    }

    /** Lo quita de la lista (si estaba pendiente, ya no sale). No borra lo publicado. */
    fun remove(id: String) {
        GatewayClient.post("/status-schedule/remove", JSONObject().put("id", id))
    }

    /** Borra un estado publicado para todos y lo quita de la lista. */
    fun deletePublished(s: MyStatus) {
        GatewayClient.post("/my-statuses/delete", JSONObject().put("id", s.messageId ?: ""))
        remove(s.id)
    }

    private fun JSONObject.text(k: String): String? = if (isNull(k)) null else optString(k).ifEmpty { null }

    // ── Lógica pura (probada en MyStatusesTest) ──

    /** Sin los cancelados ni los publicados hace más de un día; primero lo pendiente, por hora. */
    fun visible(all: List<MyStatus>, now: Long): List<MyStatus> =
        all.filter { it.state != "canceled" && !(it.state == "sent" && now - it.sentAt > 24 * 3600) }
            .sortedWith(compareBy<MyStatus> { it.state == "sent" }.thenBy { if (it.state == "sent") -it.sentAt else it.at })

    /** Hay algo por salir en el próximo minuto: conviene refrescar seguido. */
    fun busy(items: List<MyStatus>, now: Long): Boolean =
        items.any { it.state == "sending" || (it.state == "pending" && it.at <= now + 60 && it.attempts == 0) }
}
