package com.advancedwhatsapp.app.data

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.advancedwhatsapp.app.App
import com.advancedwhatsapp.app.BuildConfig
import com.advancedwhatsapp.app.Prefs
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class UpdateInfo(
    val version: String, val tag: String, val notes: String, val pageUrl: String,
    val assetName: String, val assetUrl: String, val assetSize: Long, val sha256Url: String,
)

class UpdateException(message: String) : Exception(message)

/**
 * Actualizaciones desde GitHub Releases (mismo repo y convención que la PC, ver docs/ARQUITECTURA.md):
 * release con tag `android-v<versión>` y asset `AdvancedWhatsapp-Android-<versión>.apk` (+ `.apk.sha256` opcional).
 * Todo es bloqueante: se llama desde hilos, nunca desde el principal.
 */
object Updater {
    const val DEFAULT_REPO = "elulikk/advanced-whatsapp"
    const val TAG_PREFIX = "android-v"
    const val CHECK_INTERVAL_MS = 3 * 3600 * 1000L   // cada 3 h, como ERIK
    private val ASSET = Regex("^AdvancedWhatsapp-Android-(\\d+\\.\\d+\\.\\d+(?:[-+][0-9A-Za-z.\\-+]*)?)\\.apk$")

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    // ── Lógica pura (probada en UpdaterTest) ──

    /** Versión del nombre de un asset de APK, o null si no es el esperado. */
    fun versionOfAsset(name: String): String? = ASSET.matchEntire(name)?.groupValues?.get(1)

    /** Mayor, menor, parche; una versión final le gana a su pre-release (1.0.0 > 1.0.0-beta). */
    private fun parse(v: String): List<Long>? {
        val m = Regex("(\\d+)\\.(\\d+)(?:\\.(\\d+))?(?:-([0-9A-Za-z.\\-]+))?").find(v) ?: return null
        val pre = m.groupValues[4]
        val nums = listOf(1, 2, 3).map { m.groupValues[it].toLongOrNull() ?: 0L }
        return nums + (if (pre.isEmpty()) 1L else 0L)
    }

    fun isNewer(candidate: String, current: String): Boolean {
        val a = parse(candidate) ?: return false
        val b = parse(current) ?: return false
        for (i in a.indices) if (a[i] != b[i]) return a[i] > b[i]
        // Misma base y ambas pre-release: se comparan como texto (beta.2 > beta.1)
        val pa = Regex("-([0-9A-Za-z.\\-]+)").find(candidate)?.groupValues?.get(1).orEmpty()
        val pb = Regex("-([0-9A-Za-z.\\-]+)").find(current)?.groupValues?.get(1).orEmpty()
        return pa.isNotEmpty() && pa > pb
    }

    fun parseSha256(text: String): String =
        Regex("\\b([0-9a-fA-F]{64})\\b").find(text)?.groupValues?.get(1)?.lowercase().orEmpty()

    fun normalizeRepo(repo: String): String {
        val r = repo.trim().removePrefix("https://github.com/").removePrefix("http://github.com/")
            .trim('/').removeSuffix(".git")
        return if (Regex("[\\w.\\-]+/[\\w.\\-]+").matches(r)) r else ""
    }

    // ── Red ──

    val repo: String get() = normalizeRepo(Prefs.updateRepo).ifEmpty { DEFAULT_REPO }

    private fun get(url: String): okhttp3.Response = http.newCall(
        Request.Builder().url(url).header("User-Agent", "AdvancedWhatsapp-Updater")
            .header("Accept", "application/vnd.github+json").build()
    ).execute()

    /** La versión nueva (si la hay) o null. Lanza UpdateException con un mensaje listo para mostrar. */
    fun check(): UpdateInfo? {
        val body = try {
            get("https://api.github.com/repos/$repo/releases?per_page=30").use { r ->
                when {
                    r.code == 404 -> throw UpdateException(
                        "No se encontraron releases: hace falta que el repositorio $repo sea público para buscar actualizaciones.")
                    r.code == 403 || r.code == 429 -> throw UpdateException("GitHub limitó las consultas por ahora. Probá más tarde.")
                    !r.isSuccessful -> throw UpdateException("GitHub respondió con el error ${r.code}.")
                    else -> r.body?.string().orEmpty()
                }
            }
        } catch (e: UpdateException) {
            throw e
        } catch (e: Exception) {
            throw UpdateException("No se pudo conectar con GitHub. Revisá tu conexión a internet.")
        }
        val releases = try { JSONArray(body) } catch (e: Exception) { throw UpdateException("La respuesta de GitHub no se pudo leer.") }
        var best: UpdateInfo? = null
        for (i in 0 until releases.length()) {
            val rel = releases.optJSONObject(i) ?: continue
            if (rel.optBoolean("draft") || rel.optBoolean("prerelease")) continue
            val tag = rel.optString("tag_name")
            if (!tag.startsWith(TAG_PREFIX)) continue
            val assets = rel.optJSONArray("assets") ?: continue
            var apk: JSONObject? = null
            var version = ""
            for (j in 0 until assets.length()) {
                val a = assets.optJSONObject(j) ?: continue
                versionOfAsset(a.optString("name"))?.let { apk = a; version = it }
                if (apk != null) break
            }
            val a = apk ?: continue
            val url = a.optString("browser_download_url")
            if (url.isEmpty()) continue
            var sha = ""
            for (j in 0 until assets.length()) {
                val s = assets.optJSONObject(j) ?: continue
                if (s.optString("name").equals(a.optString("name") + ".sha256", ignoreCase = true)) sha = s.optString("browser_download_url")
            }
            if (best == null || isNewer(version, best.version)) {
                best = UpdateInfo(version, tag, rel.optString("body").trim(), rel.optString("html_url"),
                    a.optString("name"), url, a.optLong("size"), sha)
            }
        }
        return best?.takeIf { isNewer(it.version, BuildConfig.VERSION_NAME) }
    }

    private val dir: File get() = File(App.instance.cacheDir, "updates").apply { mkdirs() }

    /** Baja el APK a la caché de la app, verifica tamaño y SHA-256 (si el release lo trae) y devuelve el archivo. */
    fun download(info: UpdateInfo, progress: (Long, Long) -> Unit): File {
        dir.listFiles()?.forEach { it.delete() }
        val expected = if (info.sha256Url.isEmpty()) "" else try {
            get(info.sha256Url).use { parseSha256(it.body?.string().orEmpty()) }
        } catch (e: Exception) { "" }
        if (info.sha256Url.isNotEmpty() && expected.isEmpty()) throw UpdateException("No se pudo leer el archivo de verificación (.sha256).")
        val dest = File(dir, info.assetName)
        val part = File(dir, info.assetName + ".part")
        try {
            get(info.assetUrl).use { r ->
                if (!r.isSuccessful) throw UpdateException("No se pudo bajar la actualización (error ${r.code}).")
                val body = r.body ?: throw UpdateException("La descarga vino vacía.")
                val total = body.contentLength().takeIf { it > 0 } ?: info.assetSize
                var done = 0L
                var last = 0L
                body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (now - last > 150) { last = now; progress(done, total) }
                        }
                    }
                }
                progress(done, total)
            }
            if (info.assetSize > 0 && part.length() != info.assetSize) throw UpdateException("La descarga quedó incompleta.")
            if (expected.isNotEmpty() && sha256(part) != expected) throw UpdateException("La descarga está dañada: no coincide el SHA-256 del release.")
            if (!part.renameTo(dest)) throw UpdateException("No se pudo guardar la actualización.")
            return dest
        } catch (e: UpdateException) {
            part.delete(); throw e
        } catch (e: Exception) {
            part.delete(); throw UpdateException("No se pudo bajar la actualización: ${e.message}")
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun canInstall(): Boolean = App.instance.packageManager.canRequestPackageInstalls()

    /** Pantalla de Android para habilitar «instalar apps desconocidas» de Advanced WhatsApp. */
    fun askInstallPermission() {
        logged("Updater") {
            App.instance.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${App.instance.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    // ── Estado compartido con las pantallas (Compose lo observa) ──
    var available by mutableStateOf<UpdateInfo?>(null)
        private set

    /** El APK de [available] ya bajado y verificado, listo para instalar. */
    var ready by mutableStateOf<File?>(null)
        private set
    var progress by mutableStateOf<Float?>(null)
        private set
    var working by mutableStateOf(false)
        private set

    /** Último aviso o problema, para mostrar junto al botón. */
    var message by mutableStateOf("")

    private val busy = AtomicBoolean()

    private fun readyFile(info: UpdateInfo): File? =
        File(dir, info.assetName).takeIf { it.isFile && (info.assetSize <= 0 || it.length() == info.assetSize) }

    /** Lo que encontró una búsqueda: queda guardado para mostrarlo apenas se abra la app, aun sin conexión. */
    fun found(info: UpdateInfo?) {
        available = info
        ready = info?.let(::readyFile)
        Prefs.updateFound = if (info == null) "" else JSONObject().put("version", info.version).put("tag", info.tag)
            .put("notes", info.notes).put("page", info.pageUrl).put("asset", info.assetName).put("url", info.assetUrl)
            .put("size", info.assetSize).put("sha", info.sha256Url).toString()
    }

    /** Al arrancar: recupera la versión pendiente y borra los APK que ya no sirven (son 60 a 80 MB cada uno). */
    fun restore() {
        dir.listFiles()?.forEach { f ->
            val version = versionOfAsset(f.name)
            if (version == null || !isNewer(version, BuildConfig.VERSION_NAME)) f.delete()
        }
        val saved = Prefs.updateFound
        if (saved.isEmpty()) return
        val o = logged("Updater") { JSONObject(saved) }.getOrNull() ?: return
        val info = UpdateInfo(
            o.optString("version"), o.optString("tag"), o.optString("notes"), o.optString("page"), o.optString("asset"),
            o.optString("url"), o.optLong("size"), o.optString("sha"),
        )
        found(info.takeIf { isNewer(it.version, BuildConfig.VERSION_NAME) })
    }

    /** Se puede bajar sola: con Wi-Fi (red sin medidor), o con datos si el usuario lo permitió. */
    private fun canDownloadNow(): Boolean =
        Prefs.updateOverData || !App.instance.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    /** Baja la versión pendiente sin cortar el uso. Bloqueante; si falla, todo queda como estaba. */
    private fun fetch(info: UpdateInfo): File {
        readyFile(info)?.let { return it }
        progress = 0f
        try {
            return download(info) { done, total -> if (total > 0) progress = done.toFloat() / total }
        } finally {
            progress = null
        }
    }

    /** La deja lista en segundo plano, si la red lo permite. Se llama al encontrarla y al volver a la app. */
    fun prepare() {
        val info = available ?: return
        if (ready != null || !canDownloadNow() || !busy.compareAndSet(false, true)) return
        working = true
        try {
            ready = fetch(info)
            message = ""
        } catch (e: UpdateException) {
            AwLog.w("Updater", "No se pudo preparar la ${info.version}: ${e.message}")
            message = e.message.orEmpty()
        } finally {
            working = false
            busy.set(false)
        }
    }

    /** El botón «Actualizar»: baja lo que falte y pide la instalación. No bloquea. */
    fun update() {
        val info = available ?: return
        if (!canInstall()) {
            message = "Permití instalar desde Advanced WhatsApp y volvé a tocar «Actualizar»."
            askInstallPermission()
            return
        }
        if (!busy.compareAndSet(false, true)) return
        working = true
        message = ""
        thread(name = "update-install") {
            try {
                val apk = fetch(info)
                ready = apk
                message = "Instalando ${info.version}…"
                Prefs.updateInstalling = info.version
                UpdateInstaller.install(App.instance, apk)
            } catch (e: UpdateException) {
                message = e.message.orEmpty()
            } catch (e: Exception) {
                AwLog.w("Updater", "No se pudo instalar la ${info.version}", e)
                message = "No se pudo instalar: ${e.message}"
            } finally {
                working = false
                busy.set(false)
            }
        }
    }

    /** El archivo bajado no sirve: se borra y se vuelve a bajar la próxima. */
    fun discardDownload() {
        ready?.delete()
        ready = null
    }

    /** Busca (al abrir y cada 3 h), deja la versión lista y avisa con una notificación una vez por versión. */
    fun autoCheck() {
        if (!Prefs.autoUpdate) return
        val info = try { check() } catch (e: UpdateException) { return }
        found(info)
        if (info == null) return
        prepare()
        if (Prefs.updateNotified != info.version) {
            Prefs.updateNotified = info.version
            com.advancedwhatsapp.app.notify.Notifier.updateAvailable(info.version, ready != null)
        }
    }
}
