package com.advancedwhatsapp.app.data

import android.database.sqlite.SQLiteDatabase
import androidx.compose.runtime.mutableStateMapOf
import java.text.Normalizer

/**
 * Índice de texto (FTS4) de los mensajes: texto, transcripción y lo leído en las fotos. Lo mantienen disparadores, así
 * que vale para todo lo que escribe en «messages»; lo anterior se indexa por tandas en segundo plano.
 * No depende del rowid de los mensajes: [fts_ids] da a cada uno un número propio.
 */
object SearchIndex {
    private const val BATCH = 1000
    private const val SNIPPET = 90

    /** Con esto en true el índice está completo; mientras tanto se busca como antes, recorriendo los mensajes. */
    @Volatile var ready = false
        private set

    /** Mensaje al que hay que ir al abrir un chat desde los resultados (chat → id). */
    val focus = mutableStateMapOf<String, String>()

    private fun body(p: String) = "TRIM(COALESCE($p.text, '') || ' ' || COALESCE($p.transcript, '') || ' ' || " +
        "COALESCE($p.image_ocr, '') || ' ' || COALESCE($p.image_desc, ''))"

    private fun reindex() =
        "DELETE FROM messages_fts WHERE docid = (SELECT docid FROM fts_ids WHERE id = new.id); " +
            "INSERT INTO fts_ids(id) SELECT new.id WHERE NOT EXISTS (SELECT 1 FROM fts_ids WHERE id = new.id); " +
            "INSERT INTO messages_fts(docid, body) SELECT docid, ${body("new")} FROM fts_ids " +
            "WHERE id = new.id AND ${body("new")} != '';"

    /** Tablas y disparadores (se puede llamar en cada arranque). Rápido: no indexa nada. */
    fun create(d: SQLiteDatabase) {
        d.execSQL("CREATE TABLE IF NOT EXISTS fts_ids (docid INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE)")
        d.execSQL("CREATE TABLE IF NOT EXISTS fts_state (k TEXT PRIMARY KEY, v INTEGER NOT NULL)")
        d.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS messages_fts USING fts4(body, tokenize=unicode61)")
        d.execSQL("CREATE TRIGGER IF NOT EXISTS fts_insert AFTER INSERT ON messages BEGIN ${reindex()} END")
        d.execSQL(
            "CREATE TRIGGER IF NOT EXISTS fts_update AFTER UPDATE OF text, transcript, image_ocr, image_desc ON messages " +
                "BEGIN ${reindex()} END",
        )
        d.execSQL(
            "CREATE TRIGGER IF NOT EXISTS fts_delete AFTER DELETE ON messages BEGIN " +
                "DELETE FROM messages_fts WHERE docid = (SELECT docid FROM fts_ids WHERE id = old.id); " +
                "DELETE FROM fts_ids WHERE id = old.id; END",
        )
        ready = state(d, "done") == 1L
    }

    private fun state(d: SQLiteDatabase, k: String): Long =
        d.rawQuery("SELECT v FROM fts_state WHERE k = ?", arrayOf(k)).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }

    private fun put(d: SQLiteDatabase, k: String, v: Long) =
        d.execSQL("INSERT OR REPLACE INTO fts_state (k, v) VALUES (?, ?)", arrayOf<Any>(k, v))

    /** Indexa lo que ya había, de a tandas cortas para no trabar la app. Bloqueante; sigue donde quedó. */
    fun fill(d: SQLiteDatabase) {
        while (!ready) {
            d.beginTransactionNonExclusive()
            try {
                val from = state(d, "row")
                val to = d.rawQuery(
                    "SELECT MAX(r) FROM (SELECT rowid AS r FROM messages WHERE rowid > ? ORDER BY rowid LIMIT $BATCH)",
                    arrayOf(from.toString()),
                ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L }
                if (to == 0L) {
                    put(d, "done", 1)
                } else {
                    val range = "m.rowid > $from AND m.rowid <= $to AND ${body("m")} != '' " +
                        "AND NOT EXISTS (SELECT 1 FROM fts_ids f WHERE f.id = m.id)"
                    val last = d.rawQuery("SELECT COALESCE(MAX(docid), 0) FROM fts_ids", null).use { it.moveToFirst(); it.getLong(0) }
                    d.execSQL("INSERT INTO fts_ids(id) SELECT m.id FROM messages m WHERE $range")
                    d.execSQL(
                        "INSERT INTO messages_fts(docid, body) SELECT f.docid, ${body("m")} FROM fts_ids f " +
                            "JOIN messages m ON m.id = f.id WHERE f.docid > $last",
                    )
                    put(d, "row", to)
                }
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }
            ready = state(d, "done") == 1L
            if (!ready) Thread.sleep(50)   // que respiren las escrituras que están llegando
        }
    }

    // ── Lógica pura (probada en SearchIndexTest) ──

    fun words(text: String): List<String> = Regex("[\\p{L}\\p{N}]+").findAll(text.lowercase()).map { it.value }.toList()

    /** Consulta FTS por comienzos de palabra: todas ([any] = false) o cualquiera. Null si no hay nada que buscar. */
    fun ftsQuery(text: String, any: Boolean = false): String? =
        words(text).take(24).takeIf { it.isNotEmpty() }?.joinToString(if (any) " OR " else " ") { "$it*" }

    /** Sin acentos ni mayúsculas, con el mismo largo que el original (para recortar en el mismo lugar). */
    fun fold(text: String): String = String(CharArray(text.length) { i ->
        Normalizer.normalize(text[i].toString(), Normalizer.Form.NFD)[0].lowercaseChar()
    })

    /** El pedazo del mensaje donde aparece la primera palabra buscada. */
    fun snippet(body: String, query: String): String {
        val flat = body.replace(Regex("\\s+"), " ").trim()
        val folded = fold(flat)
        val at = words(query).map { folded.indexOf(fold(it)) }.filter { it >= 0 }.minOrNull() ?: 0
        val start = (at - SNIPPET / 3).coerceAtLeast(0)
        val end = (start + SNIPPET).coerceAtMost(flat.length)
        return (if (start > 0) "…" else "") + flat.substring(start, end) + (if (end < flat.length) "…" else "")
    }
}
