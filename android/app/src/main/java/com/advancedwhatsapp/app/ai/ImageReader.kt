package com.advancedwhatsapp.app.ai

import com.advancedwhatsapp.app.data.AwLog
import android.graphics.Bitmap
import com.advancedwhatsapp.app.Prefs
import com.advancedwhatsapp.app.data.Db
import com.advancedwhatsapp.app.data.Photos
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Leer imágenes con IA: descripción corta + texto (OCR) de una foto YA descargada, con el modelo con visión del
 * proveedor configurado. Se guarda en la base (image_desc / image_ocr) y entra en las búsquedas igual que las
 * transcripciones. Corre en el proceso del gateway, con 2 trabajadores como máximo. Nunca baja una foto para leerla.
 * Las lecturas automáticas que fallan se recuerdan (también tras reiniciar) y no se reintentan solas.
 */
object ImageReader {
    private const val TAG = "ImageReader"
    private const val BACKLOG_DAYS = 3L
    private const val BACKLOG_LIMIT = 15
    private const val FAILED_KEEP = 300
    private const val MAX_SIDE = 1568
    private const val MAX_FILE_BYTES = 25L * 1024 * 1024
    const val NO_TEXT = "NINGUNO"

    const val PROMPT = "Mirá esta imagen de un chat de WhatsApp y respondé en español rioplatense, con exactamente este formato:\n" +
        "DESCRIPCION: <una o dos oraciones cortas que digan qué se ve>\n" +
        "TEXTO: <todo el texto legible que aparezca en la imagen, transcripto tal cual y en el mismo orden; si no hay texto, escribí $NO_TEXT>\n" +
        "No agregues nada más ni uses markdown."

    private val workers = Executors.newFixedThreadPool(2) { r -> Thread(r, "image-read").apply { isDaemon = true } }
    private val inFlight = HashSet<String>()
    private val backlogDone = AtomicBoolean(false)

    /** Ids en lectura ahora (para el «Leyendo imagen…» de la burbuja) y último error por id. */
    private val _working = MutableStateFlow<Set<String>>(emptySet())
    val working: StateFlow<Set<String>> = _working
    private val _errors = MutableStateFlow<Map<String, String>>(emptyMap())
    val errors: StateFlow<Map<String, String>> = _errors

    fun available() = AiService.visionProviders().isNotEmpty()

    private fun failedIds(): List<String> = Prefs.getString("auto_read_failed").split(',').filter { it.isNotEmpty() }

    private fun markFailed(id: String) {
        Prefs.putString("auto_read_failed", (failedIds() + id).distinct().takeLast(FAILED_KEEP).joinToString(","))
    }

    private fun autoAi() = Prefs.autoReadImages && available()
    private fun autoLocal() = Prefs.autoOcr && LocalOcr.available

    /**
     * Lectura automática de una foto recién descargada o enviada: con IA si está activada y, si no, solo el texto en el
     * celular. No hace nada con los dos ajustes apagados (por defecto).
     */
    fun autoEnqueue(id: String): Boolean {
        val ai = autoAi()
        if (!ai && !autoLocal()) return false
        synchronized(inFlight) { if (id in failedIds()) return false }
        return enqueue(id, auto = true, local = !ai)
    }

    /** Lectura con IA pedida con el botón de la burbuja (o «Rehacer»): también reintenta las que fallaron. */
    fun readNow(id: String) = enqueue(id, auto = false, local = false)

    /** Solo el texto, sin IA (botón «Leer texto»). */
    fun readTextNow(id: String) = enqueue(id, auto = false, local = true)

    private fun enqueue(id: String, auto: Boolean, local: Boolean): Boolean {
        synchronized(inFlight) {
            if (!inFlight.add(id)) return false
        }
        _working.update { it + id }
        _errors.update { it - id }
        workers.execute {
            try {
                // Ajuste apagado mientras esperaba en la cola: se descarta (solo las automáticas)
                if (auto && !(if (local) Prefs.autoOcr else Prefs.autoReadImages)) return@execute
                val m = Db.getMessage(id) ?: return@execute
                val file = m.mediaPath?.let { File(it) }?.takeIf { it.isFile }
                    ?: throw IllegalStateException("La imagen no está descargada")
                if (local) {
                    if (auto && !m.imageOcr.isNullOrBlank()) return@execute
                    val text = LocalOcr.read(file)
                    when {
                        text.isNotEmpty() -> Db.setImageRead(id, m.imageDesc.orEmpty(), text)
                        auto -> markFailed(id)   // sin texto: que no la vuelva a leer en cada arranque
                        else -> throw IllegalStateException("No se encontró texto en la imagen")
                    }
                } else if (!auto || (m.imageDesc.isNullOrBlank() && m.imageOcr.isNullOrBlank())) {
                    val (desc, ocr) = read(file)
                    Db.setImageRead(id, desc, ocr)
                }
            } catch (e: Exception) {
                AwLog.w(TAG, "No se pudo leer $id: ${e.message}")
                if (auto) markFailed(id)
                _errors.update { it + (id to (e.message ?: "error").lineSequence().first().take(160)) }
            } finally {
                synchronized(inFlight) { inFlight.remove(id) }
                _working.update { it - id }
            }
        }
        return true
    }

    /** Encola las fotos recientes ya descargadas y sin leer. Una vez por arranque, o de nuevo con [force]. */
    fun backlogOnce(force: Boolean = false) {
        if (!autoAi() && !autoLocal()) return
        if (!force && !backlogDone.compareAndSet(false, true)) return
        workers.execute {
            try {
                val since = System.currentTimeMillis() / 1000 - BACKLOG_DAYS * 86400
                Db.imagesPendingRead(since, BACKLOG_LIMIT).forEach { autoEnqueue(it.id) }
            } catch (e: Exception) {
                AwLog.w(TAG, "Pendientes: ${e.message}")
            }
        }
    }

    /** Descripción y texto de la imagen. Bloqueante; lanza una excepción si ningún proveedor pudo. */
    fun read(file: File): Pair<String, String> {
        if (file.length() > MAX_FILE_BYTES) throw IllegalStateException("La imagen es demasiado grande para leerla")
        val bitmap = Photos.decode(file, MAX_SIDE) ?: throw IllegalStateException("No se pudo abrir la imagen")
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        val answer = AiService.askImage(PROMPT, out.toByteArray())
        if (AiService.isError(answer)) throw IllegalStateException(answer.trim().lineSequence().first())
        val parsed = parseReading(answer)
        if (parsed.first.isEmpty() && parsed.second.isEmpty()) throw IllegalStateException("La IA no devolvió nada legible")
        return parsed
    }

    private val DESC_RE = Regex("DESCRIPCI[ÓO]N\\s*:\\s*(.*?)(?:\\n\\s*TEXTO\\s*:|$)", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TEXT_RE = Regex("TEXTO\\s*:\\s*(.*)$", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val NONE_RE = Regex("[\\W_]*(ninguno|ninguna|no hay texto|sin texto|none|n/a)[\\W_]*", RegexOption.IGNORE_CASE)

    /**
     * (descripción, texto) a partir de la respuesta de la IA. Tolera que no respete el formato (sin etiquetas, todo
     * es descripción) y guarda «NINGUNO» como texto vacío.
     */
    fun parseReading(raw: String): Pair<String, String> {
        val text = raw.trim().removePrefix("```").removeSuffix("```").trim()
        val d = DESC_RE.find(text)?.groupValues?.get(1)?.trim()
        val t = TEXT_RE.find(text)?.groupValues?.get(1)?.trim()
        val desc = d ?: if (t != null) "" else text
        val ocr = if (t == null || NONE_RE.matches(t)) "" else t
        return desc to ocr
    }
}
