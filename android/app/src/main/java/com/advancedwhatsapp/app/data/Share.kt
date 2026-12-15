package com.advancedwhatsapp.app.data

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.advancedwhatsapp.app.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Un archivo que llegó de otra app, ya copiado a la nuestra. */
data class SharedFile(val file: File, val name: String, val mime: String?) {
    val kind: String get() = Share.kindOf(mime)
}

/** Lo compartido hacia la app; [target] es el chat elegido en el menú de compartir de Android, si hubo. */
data class Shared(val text: String, val files: List<SharedFile>, val target: String? = null)

object Share {
    private val PHOTOS = setOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif")

    /** Cómo se manda: foto, video o archivo (los GIF van como archivo para no perder la animación). */
    fun kindOf(mime: String?): String = when {
        mime in PHOTOS -> "image"
        mime?.startsWith("video/") == true -> "video"
        else -> "document"
    }

    /**
     * Solo contenido de otras apps: con un file:// o con nuestro propio proveedor, una app maliciosa podría hacer
     * que se manden archivos privados de esta (la sesión de WhatsApp, por ejemplo).
     */
    fun isSafe(scheme: String?, authority: String?, ownPackage: String): Boolean {
        val owner = authority?.substringAfterLast('@').orEmpty()
        return scheme == "content" && owner.isNotEmpty() && owner != ownPackage && !owner.startsWith("$ownPackage.")
    }
}

/** Lo que está esperando que se elija un chat. Vive con el proceso: girar el celular no lo pierde ni lo duplica. */
object ShareInbox {
    var pending by mutableStateOf<Shared?>(null)
        private set
    var preparing by mutableStateOf(false)
        private set
    var sending by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** Los chats a los que ya salió todo; la pantalla lo consume y cierra. */
    var delivered by mutableStateOf<List<String>?>(null)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val done = HashSet<String>()   // «chat#n» ya enviados: reintentar no duplica

    fun receive(text: String, uris: List<Uri>, target: String?) {
        if (sending || preparing || (text.isBlank() && uris.isEmpty())) return
        discard()
        preparing = true
        scope.launch {
            val pkg = App.instance.packageName
            val files = ArrayList<SharedFile>()
            var failed = 0
            withContext(Dispatchers.IO) {
                uris.take(PhotoQueue.MAX).forEach { uri ->
                    try {
                        require(Share.isSafe(uri.scheme, uri.authority, pkg)) { "origen no permitido" }
                        val mime = App.instance.contentResolver.getType(uri)
                        val (file, name) = Actions.importUri(uri)
                        files += SharedFile(file, name, mime)
                    } catch (e: Exception) {
                        AwLog.w("Compartir", "No se pudo leer un archivo compartido", e)
                        failed++
                    }
                }
            }
            preparing = false
            if (files.isEmpty() && text.isBlank()) error = "No se pudo leer lo que compartiste."
            else if (failed > 0) error = "No se pudieron leer $failed archivo(s)."
            pending = Shared(text, files, target)
        }
    }

    fun send(jids: List<String>, text: String) {
        val what = pending ?: return
        if (sending || jids.isEmpty() || (text.isBlank() && what.files.isEmpty())) return
        sending = true
        error = null
        scope.launch {
            val failure = withContext(Dispatchers.IO) {
                try {
                    jids.forEach { jid -> sendTo(jid, what.files, text.trim()) }
                    null
                } catch (e: Exception) {
                    e.message ?: "No se pudo enviar"
                }
            }
            sending = false
            if (failure == null) delivered = jids
            else error = if (done.isEmpty()) failure else "Salieron ${done.size}; el resto no: $failure"
        }
    }

    private fun sendTo(jid: String, files: List<SharedFile>, text: String) {
        if (files.isEmpty()) {
            if ("$jid#0" !in done) Actions.sendText(jid, text)
            done += "$jid#0"
            return
        }
        files.forEachIndexed { i, f ->
            if ("$jid#$i" in done) return@forEachIndexed
            Actions.sendFile(jid, f.file, f.kind, if (i == 0) text else "", f.name, f.mime, null)
            done += "$jid#$i"
        }
    }

    /** Cerrar la pantalla: lo que no llegó a salir se borra. */
    fun discard() {
        if (sending) return
        if (done.isEmpty()) pending?.files?.forEach { it.file.delete() }
        done.clear()
        pending = null
        error = null
        delivered = null
    }
}
