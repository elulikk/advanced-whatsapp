package com.advancedwhatsapp.app.data

import android.util.Log
import org.json.JSONException
import java.io.File
import java.io.FileNotFoundException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors

/**
 * Registro de la app, con la misma estructura que el de la PC (app/logger.py): data/logs/AÑO/MM_MES/DD.txt, un archivo
 * por día y cada línea con su hora. Un mismo mensaje repetido se anota una vez por minuto (con la cuenta de los que se
 * saltearon) y los días de más de [KEEP_DAYS] se borran solos. Se escribe en un hilo aparte: no frena la pantalla.
 * No anotar textos de mensajes ni datos de contactos: solo ids y errores.
 */
object AwLog {
    const val KEEP_DAYS = 60L
    const val GATEWAY_LIMIT_BYTES = 5L * 1024 * 1024
    private const val REPEAT_MS = 60_000L

    private val MONTHS = listOf(
        "ENERO", "FEBRERO", "MARZO", "ABRIL", "MAYO", "JUNIO", "JULIO",
        "AGOSTO", "SEPTIEMBRE", "OCTUBRE", "NOVIEMBRE", "DICIEMBRE",
    )
    private val DAY_FILE = Regex("(\\d{4})/(\\d{2})_[A-Z]+/(\\d{2})(_gateway)?\\.txt$")

    /** Deja pasar un mismo mensaje una vez por [intervalMs]; devuelve cuántos se saltearon, o null si toca saltear este. */
    class Dedupe(private val intervalMs: Long = REPEAT_MS) {
        private class Seen(var at: Long, var skipped: Int)

        private val seen = object : LinkedHashMap<String, Seen>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Seen>?) = size > 300
        }

        @Synchronized
        fun admit(key: String, now: Long): Int? {
            val s = seen[key]
            if (s == null) {
                seen[key] = Seen(now, 0)
                return 0
            }
            if (now - s.at < intervalMs) {
                s.skipped++
                return null
            }
            val skipped = s.skipped
            s.at = now
            s.skipped = 0
            return skipped
        }
    }

    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "awlog").apply { isDaemon = true } }
    private val dedupe = Dedupe()
    @Volatile private var root: File? = null

    fun init(logsDir: File) {
        root = logsDir
    }

    fun i(tag: String, msg: String) = add("INFO", tag, msg, null)
    fun w(tag: String, msg: String, error: Throwable? = null) = add("AVISO", tag, msg, error)
    fun e(tag: String, msg: String, error: Throwable? = null) = add("ERROR", tag, msg, error)

    private fun add(level: String, tag: String, msg: String, error: Throwable?) {
        val detail = if (error != null) "$msg\n${error.stackTraceToString()}" else msg
        when (level) {
            "ERROR" -> Log.e(tag, detail)
            "AVISO" -> Log.w(tag, detail)
            else -> Log.i(tag, msg)
        }
        val dir = root ?: return
        val skipped = dedupe.admit("$level|$tag|$msg", System.currentTimeMillis()) ?: return
        val day = LocalDate.now()
        val line = format(LocalTime.now(), level, tag, if (skipped > 0) "$detail (repetido $skipped veces más)" else detail)
        writer.execute { append(dir, day, line) }
    }

    /** Lo que atrapó [logged]. Una cancelación o un archivo que todavía no existe no son errores. */
    fun failure(where: String, error: Throwable) {
        if (root == null || error is CancellationException || error is FileNotFoundException) return
        if (error is JSONException) {
            // Su mensaje trae el texto que se estaba leyendo (puede ser de un chat): solo va dónde pasó
            w(where, "JSON inválido\n" + error.stackTrace.take(8).joinToString("\n") { "\tat $it" })
        } else {
            w(where, "Falló: ${error.javaClass.simpleName}", error)
        }
    }

    /** Un error que tumba la app: se escribe en el momento, porque el proceso se muere enseguida. */
    fun crash(tag: String, error: Throwable) {
        Log.e(tag, "La app se cerró por un error", error)
        val dir = root ?: return
        append(dir, LocalDate.now(), format(LocalTime.now(), "ERROR", tag, "La app se cerró por un error\n${error.stackTraceToString()}"))
    }

    private fun append(dir: File, day: LocalDate, line: String) {
        try {
            val f = File(dir, relativePath(day))
            f.parentFile?.mkdirs()
            f.appendText(line)
        } catch (e: Exception) {
            Log.w("AwLog", "No se pudo escribir el registro: ${e.message}")
        }
    }

    /** «10:05:09 [ERROR] Tag: mensaje», con las líneas siguientes (el detalle del error) corridas a la derecha. */
    fun format(time: LocalTime, level: String, tag: String, detail: String): String {
        val hour = "%02d:%02d:%02d".format(time.hour, time.minute, time.second)
        return "$hour [$level] $tag: ${detail.trimEnd().replace("\n", "\n    ")}\n"
    }

    fun relativePath(day: LocalDate, gateway: Boolean = false): String {
        val suffix = if (gateway) "_gateway" else ""
        return "%d/%02d_%s/%02d%s.txt".format(day.year, day.monthValue, MONTHS[day.monthValue - 1], day.dayOfMonth, suffix)
    }

    private fun dayOf(f: File): LocalDate? {
        val m = DAY_FILE.find(f.path.replace('\\', '/')) ?: return null
        val (year, month, day) = m.destructured
        return runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.getOrNull()   // esperable: nombre de archivo ajeno en la carpeta del registro
    }

    /** Días que tienen registro, del más nuevo al más viejo. */
    fun days(dir: File): List<LocalDate> =
        dir.walkTopDown().filter { it.isFile }.mapNotNull { dayOf(it) }.distinct().sortedDescending().toList()

    /** Borra los días de más de [keepDays] (y las carpetas que queden vacías). Devuelve cuántos archivos borró. */
    fun prune(dir: File, today: LocalDate = LocalDate.now(), keepDays: Long = KEEP_DAYS): Int {
        val limit = today.minusDays(keepDays)
        var removed = 0
        dir.walkBottomUp().forEach { f ->
            if (f.isFile) {
                if (dayOf(f)?.isBefore(limit) == true && f.delete()) removed++
            } else if (f != dir && f.list()?.isEmpty() == true) {
                f.delete()
            }
        }
        return removed
    }

    /**
     * El gateway escribe siempre en data/gateway.log: antes de arrancarlo, si es de otro día o pasa de
     * [GATEWAY_LIMIT_BYTES], se guarda como logs/AÑO/MM_MES/DD_gateway.txt (agregando si ese día ya tenía uno).
     */
    fun rotateGateway(log: File, dir: File, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()) {
        if (!log.exists() || log.length() == 0L) return
        val day = Instant.ofEpochMilli(log.lastModified()).atZone(zone).toLocalDate()
        if (day == today && log.length() <= GATEWAY_LIMIT_BYTES) return
        try {
            val target = File(dir, relativePath(day, gateway = true))
            target.parentFile?.mkdirs()
            java.io.FileOutputStream(target, true).use { out -> log.inputStream().use { it.copyTo(out) } }
            if (!log.delete()) log.writeText("")
        } catch (e: Exception) {
            w("AwLog", "No se pudo rotar gateway.log: ${e.message}")
        }
    }
}

/**
 * runCatching que deja rastro: el error queda en el registro en vez de perderse. Donde el fallo es esperable y
 * frecuente se usa runCatching con un comentario «esperable:» (NoSwallowedErrorsTest lo exige).
 */
inline fun <T> logged(where: String, block: () -> T): Result<T> =
    runCatching(block).onFailure { AwLog.failure(where, it) }   // esperable: acá es donde se anota
