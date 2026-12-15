package com.advancedwhatsapp.app.data

import android.database.sqlite.SQLiteDatabase

/** Un tag visual de chat. Mismas tablas (`tags`, `chat_tags`) y mismos campos que app/tags.py de la PC. */
data class Tag(
    val id: Long,
    val name: String,
    val shape: String,
    val color: Long,        // ARGB
    val text: String,
    val textColor: Long,
    val expireMode: String, // none | hours | days | inactive
    val expireValue: Int,
    val expireBusiness: Boolean,
)

/** Vencimiento de una asignación; es la misma cuenta que `expires_at` de la PC. Pura, para poder probarla. */
object TagExpiry {
    /** `ts` + `days` días; con [business] solo cuentan lunes a viernes (se conserva la hora del día). */
    fun addDays(ts: Long, days: Int, business: Boolean, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long {
        if (!business) return ts + days * 86400L
        val cal = java.util.Calendar.getInstance(zone).apply { timeInMillis = ts * 1000 }
        var counted = 0
        while (counted < days) {
            cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
            val d = cal.get(java.util.Calendar.DAY_OF_WEEK)
            if (d != java.util.Calendar.SATURDAY && d != java.util.Calendar.SUNDAY) counted++
        }
        return cal.timeInMillis / 1000
    }

    /** Momento (segundos) en que vence la asignación, o null si es fija. */
    fun expiresAt(mode: String, value: Int, business: Boolean, assignedAt: Long, lastMessageTime: Long): Long? {
        if (value <= 0) return null
        return when (mode) {
            "hours" -> assignedAt + value * 3600L
            "days" -> addDays(assignedAt, value, business)
            "inactive" -> addDays(maxOf(assignedAt, lastMessageTime), value, business)
            else -> null
        }
    }
}

object Tags {
    val SHAPES = listOf(
        "circle" to "Círculo", "square" to "Cuadrado", "diamond" to "Rombo", "triangle" to "Triángulo",
        "hexagon" to "Hexágono", "octagon" to "Octógono", "star" to "Estrella", "heart" to "Corazón",
        "house" to "Casa", "alert" to "Advertencia", "exclaim" to "Admiración",
    )
    val COLORS = listOf(
        0xFF2F7BF5, 0xFF53BDEB, 0xFF1FA37F, 0xFF7BC96F, 0xFFF5D76E, 0xFFD9A33A, 0xFFF08A4B,
        0xFFE5534B, 0xFFD6457A, 0xFFA36BE0, 0xFF8A979E,
    )

    private const val DEFAULTS_VERSION = 3

    // Los que trae la app (los mismos que la PC; se pueden borrar y no vuelven)
    private val DEFAULTS = listOf(
        listOf("Familia", "house", 0xFFFF8A3D, "", "none", 0, 0),
        listOf("Amigo", "star", 0xFFFFC233, "", "none", 0, 0),
        listOf("Pareja", "heart", 0xFFE8325A, "", "none", 0, 0),
        listOf("Trabajo", "square", 0xFF3B9AE1, "T", "none", 0, 0),
        listOf("Cliente", "circle", 0xFF25B88F, "$", "none", 0, 0),
        listOf("Urgente", "alert", 0xFFFF5A1F, "", "hours", 24, 0),
        listOf("Pendiente", "exclaim", 0xFFD9A33A, "", "inactive", 7, 1),
    )

    @Volatile private var cache: List<Tag>? = null

    /** Crea las tablas y deja los tags de fábrica la primera vez (idempotente). */
    fun create(d: SQLiteDatabase) {
        d.execSQL(
            """CREATE TABLE IF NOT EXISTS tags (
                id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL DEFAULT '', shape TEXT NOT NULL DEFAULT 'circle',
                color TEXT NOT NULL DEFAULT '#2f7bf5', text TEXT DEFAULT '', text_color TEXT DEFAULT '#ffffff',
                expire_mode TEXT NOT NULL DEFAULT 'none', expire_value INTEGER DEFAULT 0,
                fx_bg TEXT DEFAULT '', fx_bg_strength INTEGER DEFAULT 18, fx_text TEXT DEFAULT '', fx_header TEXT DEFAULT '',
                sort_order INTEGER DEFAULT 0, created_at INTEGER DEFAULT 0,
                expire_business INTEGER DEFAULT 0, fx_row TEXT DEFAULT '', fx_name TEXT DEFAULT '')"""
        )
        d.execSQL(
            """CREATE TABLE IF NOT EXISTS chat_tags (
                chat_jid TEXT NOT NULL, tag_id INTEGER NOT NULL, assigned_at INTEGER NOT NULL,
                PRIMARY KEY (chat_jid, tag_id), FOREIGN KEY (tag_id) REFERENCES tags(id) ON DELETE CASCADE)"""
        )
        d.execSQL("CREATE INDEX IF NOT EXISTS idx_chat_tags_tag ON chat_tags(tag_id)")
        d.execSQL("CREATE TABLE IF NOT EXISTS tag_meta (key TEXT PRIMARY KEY, value TEXT)")
        val installed = d.rawQuery("SELECT value FROM tag_meta WHERE key = 'defaults_version'", null).use { it.moveToFirst() }
        if (!installed) {
            DEFAULTS.forEachIndexed { i, t ->
                d.execSQL(
                    "INSERT INTO tags (name, shape, color, text, expire_mode, expire_value, expire_business, sort_order, created_at) VALUES (?,?,?,?,?,?,?,?,?)",
                    arrayOf(t[0], t[1], hex(t[2] as Long), t[3], t[4], t[5], t[6], i, System.currentTimeMillis() / 1000),
                )
            }
            d.execSQL("INSERT OR REPLACE INTO tag_meta (key, value) VALUES ('defaults_version', '$DEFAULTS_VERSION')")
        }
    }

    fun hex(argb: Long) = "#%06x".format(argb and 0xFFFFFF)

    fun parseColor(s: String?, fallback: Long = 0xFF2F7BF5): Long {
        val t = s?.trim()?.removePrefix("#") ?: return fallback
        if (t.length != 6) return fallback
        return t.toLongOrNull(16)?.let { 0xFF000000 or it } ?: fallback
    }

    private fun changed(jid: String = "") {
        cache = null
        Db.changed(jid)
    }

    /** Todos los tags, el primero es el más importante. */
    fun list(): List<Tag> = cache ?: Db.raw().rawQuery("SELECT * FROM tags ORDER BY sort_order, id", null).use { c ->
        buildList {
            while (c.moveToNext()) {
                add(
                    Tag(
                        c.getLong(c.getColumnIndexOrThrow("id")), c.getString(c.getColumnIndexOrThrow("name")).orEmpty(),
                        c.getString(c.getColumnIndexOrThrow("shape")).orEmpty().ifEmpty { "circle" },
                        parseColor(c.getString(c.getColumnIndexOrThrow("color"))),
                        c.getString(c.getColumnIndexOrThrow("text")).orEmpty(),
                        parseColor(c.getString(c.getColumnIndexOrThrow("text_color")), 0xFFFFFFFF),
                        c.getString(c.getColumnIndexOrThrow("expire_mode")).orEmpty().ifEmpty { "none" },
                        c.getInt(c.getColumnIndexOrThrow("expire_value")),
                        c.getInt(c.getColumnIndexOrThrow("expire_business")) != 0,
                    ),
                )
            }
        }
    }.also { cache = it }

    fun create(name: String, shape: String, color: Long, text: String = ""): Long {
        val order = Db.raw().rawQuery("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM tags", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        Db.raw().execSQL(
            "INSERT INTO tags (name, shape, color, text, sort_order, created_at) VALUES (?,?,?,?,?,?)",
            arrayOf(name.trim().ifEmpty { "Tag" }, shape, hex(color), text.take(2), order, System.currentTimeMillis() / 1000),
        )
        val id = Db.raw().rawQuery("SELECT last_insert_rowid()", null).use { it.moveToFirst(); it.getLong(0) }
        changed()
        return id
    }

    /** Cambia nombre, forma, color y letra de un tag (lo demás —vencimiento, efectos de la PC— se conserva). */
    fun update(id: Long, name: String, shape: String, color: Long, text: String) {
        Db.raw().execSQL(
            "UPDATE tags SET name = ?, shape = ?, color = ?, text = ? WHERE id = ?",
            arrayOf(name.trim().ifEmpty { "Tag" }, shape, hex(color), text.take(2), id),
        )
        changed()
    }

    // ── Copias de seguridad y sincronización: mismo formato que _collect_tags/_apply_tags de app/backup_sections.py ──

    /** Columnas de `tags` que viajan en las copias (TAG_FIELDS de la PC); las que Android no usa se conservan igual. */
    val BACKUP_FIELDS = listOf(
        "name", "shape", "color", "text", "text_color", "expire_mode", "expire_value", "expire_business",
        "fx_bg", "fx_bg_strength", "fx_text", "fx_header", "fx_row", "fx_name",
    )
    private val INT_FIELDS = setOf("expire_value", "expire_business", "fx_bg_strength")

    fun backupCollect(): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        val names = HashMap<Long, String>()
        val d = Db.raw()
        d.rawQuery("SELECT id, ${BACKUP_FIELDS.joinToString(",")} FROM tags ORDER BY sort_order, id", null).use { c ->
            var i = 0
            while (c.moveToNext()) {
                val low = c.getString(1).orEmpty().trim().lowercase()
                if (low.isEmpty()) { i++; continue }
                names[c.getLong(0)] = low
                val row = LinkedHashMap<String, Any?>()
                BACKUP_FIELDS.forEachIndexed { n, f -> row[f] = if (f in INT_FIELDS) c.getInt(n + 1) else c.getString(n + 1).orEmpty() }
                row["order"] = i++
                out["tag:$low"] = row
            }
        }
        d.rawQuery("SELECT chat_jid, tag_id, assigned_at FROM chat_tags", null).use { c ->
            while (c.moveToNext()) {
                val low = names[c.getLong(1)] ?: continue
                out["assign:${c.getString(0)}|$low"] = mapOf("at" to c.getLong(2))
            }
        }
        return out
    }

    fun backupApply(changes: Map<String, Any?>): Set<String> {
        val done = HashSet<String>()
        val d = Db.raw()
        val existing = HashMap<String, Long>()
        d.rawQuery("SELECT id, name FROM tags", null).use { c ->
            while (c.moveToNext()) existing[c.getString(1).orEmpty().trim().lowercase()] = c.getLong(0)
        }
        val orders = ArrayList<Pair<Int, Long>>()
        for ((key, value) in changes) {
            if (!key.startsWith("tag:")) continue
            val low = key.removePrefix("tag:")
            if (value == null) {
                existing.remove(low)?.let {
                    d.execSQL("DELETE FROM chat_tags WHERE tag_id = ?", arrayOf(it))
                    d.execSQL("DELETE FROM tags WHERE id = ?", arrayOf(it))
                }
                done += key
                continue
            }
            val m = value as? Map<*, *> ?: continue
            val cols = BACKUP_FIELDS.filter { m.containsKey(it) }
            val args = cols.map { f -> if (f in INT_FIELDS) ((m[f] as? Number)?.toInt() ?: 0) else (m[f] as? String).orEmpty() }
            val id = existing[low]
            if (id != null) {
                if (cols.isNotEmpty()) d.execSQL("UPDATE tags SET ${cols.joinToString(",") { "$it = ?" }} WHERE id = ?", (args + id).toTypedArray())
            } else {
                val all = if ("name" in cols) cols else listOf("name") + cols
                val vals = if ("name" in cols) args else listOf(low) + args
                d.execSQL(
                    "INSERT INTO tags (${all.joinToString(",")}, sort_order, created_at) VALUES (${all.joinToString(",") { "?" }}, 0, ?)",
                    (vals + (System.currentTimeMillis() / 1000)).toTypedArray(),
                )
                existing[low] = d.rawQuery("SELECT last_insert_rowid()", null).use { it.moveToFirst(); it.getLong(0) }
            }
            (m["order"] as? Number)?.let { orders += it.toInt() to existing.getValue(low) }
            done += key
        }
        orders.forEach { (o, id) -> d.execSQL("UPDATE tags SET sort_order = ? WHERE id = ?", arrayOf(o, id)) }
        for ((key, value) in changes) {
            if (!key.startsWith("assign:") || '|' !in key) continue
            val jid = key.removePrefix("assign:").substringBeforeLast('|')
            val id = existing[key.substringAfterLast('|')]
            if (value == null) {
                if (id != null) d.execSQL("DELETE FROM chat_tags WHERE chat_jid = ? AND tag_id = ?", arrayOf(jid, id))
                done += key
            } else if (id != null && value is Map<*, *>) {
                val at = (value["at"] as? Number)?.toLong()?.takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000)
                d.execSQL("INSERT OR REPLACE INTO chat_tags (chat_jid, tag_id, assigned_at) VALUES (?,?,?)", arrayOf(jid, id, at))
                done += key
            }
        }
        if (done.isNotEmpty()) changed()
        return done
    }

    fun delete(id: Long) {
        Db.raw().execSQL("DELETE FROM chat_tags WHERE tag_id = ?", arrayOf(id))
        Db.raw().execSQL("DELETE FROM tags WHERE id = ?", arrayOf(id))
        changed()
    }

    fun assign(jid: String, id: Long) {
        Db.raw().execSQL("INSERT OR REPLACE INTO chat_tags (chat_jid, tag_id, assigned_at) VALUES (?,?,?)", arrayOf(jid, id, System.currentTimeMillis() / 1000))
        changed(jid)
    }

    fun remove(jid: String, id: Long) {
        Db.raw().execSQL("DELETE FROM chat_tags WHERE chat_jid = ? AND tag_id = ?", arrayOf(jid, id))
        changed(jid)
    }

    /** jid -> tags del chat, en orden de prioridad. */
    fun forChats(jids: List<String>): Map<String, List<Tag>> {
        if (jids.isEmpty()) return emptyMap()
        val byId = list().withIndex().associate { it.value.id to it }
        val out = HashMap<String, MutableList<Tag>>()
        jids.chunked(400).forEach { chunk ->
            Db.raw().rawQuery(
                "SELECT chat_jid, tag_id FROM chat_tags WHERE chat_jid IN (${chunk.joinToString(",") { "?" }})", chunk.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    val t = byId[c.getLong(1)] ?: continue
                    out.getOrPut(c.getString(0)) { mutableListOf() }.add(t.value)
                }
            }
        }
        return out.mapValues { (_, l) -> l.sortedBy { byId[it.id]?.index ?: 0 } }
    }

    fun forChat(jid: String): List<Tag> = forChats(listOf(jid))[jid].orEmpty()

    /** Tags que tienen al menos un chat (los que valen como filtro de la lista). */
    fun inUse(): List<Tag> {
        val used = Db.raw().rawQuery("SELECT DISTINCT tag_id FROM chat_tags", null).use { c -> buildSet { while (c.moveToNext()) add(c.getLong(0)) } }
        return list().filter { it.id in used }
    }

    /** Borra las asignaciones vencidas. Devuelve cuántas. */
    fun purgeExpired(now: Long = System.currentTimeMillis() / 1000): Int {
        val tags = list().associateBy { it.id }
        if (tags.values.none { it.expireMode != "none" && it.expireValue > 0 }) return 0
        val gone = ArrayList<Pair<String, Long>>()
        Db.raw().rawQuery(
            "SELECT ct.chat_jid, ct.tag_id, ct.assigned_at, COALESCE(c.last_message_time, 0) FROM chat_tags ct LEFT JOIN chats c ON c.jid = ct.chat_jid", null,
        ).use { c ->
            while (c.moveToNext()) {
                val tag = tags[c.getLong(1)]
                val exp = if (tag == null) now else TagExpiry.expiresAt(tag.expireMode, tag.expireValue, tag.expireBusiness, c.getLong(2), c.getLong(3))
                if (exp != null && exp <= now) gone.add(c.getString(0) to c.getLong(1))
            }
        }
        gone.forEach { (jid, id) -> Db.raw().execSQL("DELETE FROM chat_tags WHERE chat_jid = ? AND tag_id = ?", arrayOf(jid, id)) }
        if (gone.isNotEmpty()) changed()
        return gone.size
    }
}
