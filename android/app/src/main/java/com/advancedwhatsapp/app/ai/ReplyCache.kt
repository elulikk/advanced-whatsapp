package com.advancedwhatsapp.app.ai

import java.util.concurrent.ConcurrentHashMap

/** Lo calculado por chat, válido mientras no cambie su marca (versión de mensajes, hora y texto del último). */
class ReplyCache {
    private val entries = ConcurrentHashMap<String, Pair<String, Pair<Long, Boolean>>>()

    /** (hora del último mensaje, si quedó algo sin responder). [compute] solo corre si cambió [stamp]. */
    fun get(jid: String, stamp: String, compute: () -> Pair<Long, Boolean>): Pair<Long, Boolean> {
        entries[jid]?.let { (saved, value) -> if (saved == stamp) return value }
        return compute().also { entries[jid] = stamp to it }
    }
}
