package com.advancedwhatsapp.app.ai

import android.database.sqlite.SQLiteDatabase
import com.advancedwhatsapp.app.App
import com.advancedwhatsapp.app.Prefs
import com.advancedwhatsapp.app.data.AwLog
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToLong

/**
 * Registro del uso de la IA, con el mismo esquema que app/ai/usage.py de la PC (data/uso_ia.db, aparte de la base de
 * los chats). El costo se estima con los precios que se cargan en la pantalla «Uso de IA»; un modelo sin precio queda
 * con costo desconocido: no se inventa. Anotar nunca falla ni frena.
 */
object AiUsage {
    val FUNCTIONS = linkedMapOf(
        "resumir" to "Resumir mensajes", "pulir" to "Pulir borrador", "sugerir" to "Respuestas rápidas",
        "lo_que_te_perdiste" to "Lo que te perdiste", "traducir" to "Traducir", "buscar" to "Búsqueda por significado",
        "analizar" to "Análisis del contacto", "leer_imagen" to "Leer fotos", "transcribir" to "Transcribir audios",
        "prueba" to "Prueba de conexión", "otra" to "Otras",
    )

    data class Call(
        val function: String, val provider: String, val model: String, val tokensIn: Long, val tokensOut: Long,
        val costUsd: Double?, val ok: Boolean,
    )

    data class Group(
        val key: String, val calls: Int, val failed: Int, val tokensIn: Long, val tokensOut: Long, val cost: Double,
        val unpriced: Int,
    )

    /** Precios por modelo (en minúsculas): USD por millón de tokens de entrada y de salida. */
    fun parsePrices(text: String): Map<String, Pair<Double, Double>> = text.lineSequence().mapNotNull { line ->
        val model = line.substringBeforeLast('=', "").trim().lowercase()
        val parts = line.substringAfterLast('=').split(';').map { it.trim().toDoubleOrNull() }
        val input = parts.getOrNull(0)
        val output = parts.getOrNull(1)
        if (model.isEmpty() || input == null || output == null) null else model to (input to output)
    }.toMap()

    fun formatPrices(prices: Map<String, Pair<Double, Double>>): String =
        prices.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}=${it.value.first};${it.value.second}" }

    fun cost(model: String, tokensIn: Long, tokensOut: Long, prices: Map<String, Pair<Double, Double>>): Double? {
        val (input, output) = prices[model.trim().lowercase()] ?: return null
        return (tokensIn * input + tokensOut * output).roundToLong() / 1_000_000.0
    }

    /** Agrupa las llamadas; primero lo que más costó y después lo más usado. */
    fun summarize(rows: List<Call>, key: (Call) -> String): List<Group> = rows.groupBy(key).map { (k, calls) ->
        Group(
            k, calls.size, calls.count { !it.ok }, calls.sumOf { it.tokensIn }, calls.sumOf { it.tokensOut },
            calls.sumOf { it.costUsd ?: 0.0 }, calls.count { it.costUsd == null },
        )
    }.sortedWith(compareByDescending<Group> { it.cost }.thenByDescending { it.calls })

    private val writer by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "uso-ia").apply { isDaemon = true } } }

    private val db: SQLiteDatabase by lazy {
        App.dataDir.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(File(App.dataDir, "uso_ia.db"), null).apply {
            enableWriteAheadLogging()
            execSQL(
                "CREATE TABLE IF NOT EXISTS calls (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, " +
                    "function TEXT NOT NULL, provider TEXT NOT NULL, model TEXT NOT NULL, " +
                    "tokens_in INTEGER NOT NULL DEFAULT 0, tokens_out INTEGER NOT NULL DEFAULT 0, cost_usd REAL, " +
                    "seconds REAL NOT NULL DEFAULT 0, ok INTEGER NOT NULL DEFAULT 1)",
            )
            execSQL("CREATE INDEX IF NOT EXISTS idx_calls_ts ON calls(ts)")
        }
    }

    fun prices(): Map<String, Pair<Double, Double>> = parsePrices(Prefs.aiPrices)

    fun record(function: String, provider: String, model: String, tokensIn: Long, tokensOut: Long, seconds: Double, ok: Boolean) {
        val at = System.currentTimeMillis() / 1000
        writer.execute {
            try {
                db.execSQL(
                    "INSERT INTO calls (ts, function, provider, model, tokens_in, tokens_out, cost_usd, seconds, ok) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    arrayOf<Any?>(at, function, provider, model, tokensIn, tokensOut,
                        cost(model, tokensIn, tokensOut, prices()), seconds, if (ok) 1 else 0),
                )
            } catch (e: Exception) {
                AwLog.w("AiUsage", "No se pudo anotar una llamada de $provider/$model", e)
            }
        }
    }

    /** Las llamadas desde [since] (segundos). Bloqueante. */
    fun calls(since: Long): List<Call> = db.rawQuery(
        "SELECT function, provider, model, tokens_in, tokens_out, cost_usd, ok FROM calls WHERE ts >= ?",
        arrayOf(since.toString()),
    ).use { c ->
        val out = ArrayList<Call>(c.count)
        while (c.moveToNext()) {
            out += Call(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4),
                if (c.isNull(5)) null else c.getDouble(5), c.getInt(6) != 0)
        }
        out
    }

    fun modelsSeen(): List<String> = db.rawQuery("SELECT DISTINCT model FROM calls ORDER BY model", null).use { c ->
        buildList { while (c.moveToNext()) add(c.getString(0)) }
    }

    /** Guarda los precios y recalcula el costo de lo ya anotado de esos modelos. Bloqueante. */
    fun savePrices(table: Map<String, Pair<Double, Double>>) {
        Prefs.aiPrices = formatPrices(table)
        table.forEach { (model, price) ->
            db.execSQL(
                "UPDATE calls SET cost_usd = (tokens_in * ? + tokens_out * ?) / 1000000.0 WHERE LOWER(model) = ?",
                arrayOf<Any>(price.first, price.second, model),
            )
        }
    }
}
