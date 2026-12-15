package com.advancedwhatsapp.app.data

import androidx.compose.runtime.mutableStateMapOf
import com.advancedwhatsapp.app.App
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors

/**
 * Lo escrito y sin enviar en cada chat, en borradores.json con el mismo formato que app/drafts.py de la PC
 * ({"jid": "texto"}, escritura atómica). Un texto en blanco borra el borrador.
 */
class DraftStore(
    private val file: File,
    decode: (String) -> Map<String, String> = ::draftsFromJson,
    private val encode: (Map<String, String>) -> String = ::draftsToJson,
) {
    private val texts = LinkedHashMap<String, String>()

    init {
        if (file.isFile) {
            try {
                texts.putAll(decode(file.readText()).filterValues { it.isNotBlank() })
            } catch (e: Exception) {
                AwLog.w("Borradores", "No se pudo leer ${file.name}: se empieza de cero", e)
            }
        }
    }

    @Synchronized fun get(jid: String): String = texts[jid].orEmpty()

    @Synchronized fun all(): Map<String, String> = LinkedHashMap(texts)

    /** true si cambió algo y hay que volver a guardar. */
    @Synchronized fun put(jid: String, text: String): Boolean {
        val clean = text.take(MAX_LEN)
        if (clean.isBlank()) return texts.remove(jid) != null
        return texts.put(jid, clean) != clean
    }

    fun save() {
        val tmp = File(file.path + ".tmp")
        file.parentFile?.mkdirs()
        tmp.writeText(encode(all()))
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        const val MAX_LEN = 20000   // como en la PC: un texto gigante pegado por error no se guarda entero
    }
}

private fun draftsFromJson(s: String): Map<String, String> {
    val o = JSONObject(s)
    return o.keys().asSequence().mapNotNull { k -> (o.opt(k) as? String)?.let { k to it } }.toMap()
}

private fun draftsToJson(m: Map<String, String>): String = JSONObject(m).toString()

object Drafts {
    private val store by lazy { DraftStore(File(App.dataDir, "borradores.json")) }
    private val writer = Executors.newSingleThreadExecutor()   // el disco, fuera del hilo de la pantalla

    /** Lo que muestra la lista de chats; es estado de Compose, así la fila se actualiza sola. */
    val previews by lazy {
        mutableStateMapOf<String, String>().apply { putAll(store.all().mapValues { preview(it.value) }) }
    }

    /** Texto que llegó de afuera (enlace, compartir) y espera que se abra su chat. */
    val incoming = mutableStateMapOf<String, String>()

    fun get(jid: String): String = store.get(jid)

    fun set(jid: String, text: String) {
        if (jid.isEmpty() || !store.put(jid, text)) return
        val short = preview(store.get(jid))
        if (short.isEmpty()) previews.remove(jid) else previews[jid] = short
        writer.execute {
            try {
                store.save()
            } catch (e: IOException) {
                AwLog.w("Borradores", "No se pudo guardar: el borrador queda en memoria", e)
            }
        }
    }

    fun preview(text: String): String = text.trim().replace(Regex("\\s+"), " ").take(200)

    /** Como la PC: el texto que llega no pisa lo escrito, va abajo (y no se repite). */
    fun merge(current: String, extra: String): String {
        val now = current.trim()
        return when {
            extra.isBlank() -> current
            now.isEmpty() -> extra
            extra in now -> current
            else -> "$now\n$extra"
        }
    }
}
