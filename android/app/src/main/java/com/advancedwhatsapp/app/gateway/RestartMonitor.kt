package com.advancedwhatsapp.app.gateway

/** Reinicios recientes de Node: avisa cuando son más de [limit] dentro de la ventana, una sola vez por tanda. */
class RestartMonitor(private val limit: Int = 3, private val windowMs: Long = 10 * 60_000L) {
    private val times = ArrayDeque<Long>()
    private var warnedAt: Long? = null

    /** Anota un reinicio ocurrido en [now] (reloj que no salta). Devuelve cuántos van y si toca avisar. */
    fun record(now: Long): Pair<Int, Boolean> {
        times.addLast(now)
        while (times.first() <= now - windowMs) times.removeFirst()
        val warn = times.size > limit && warnedAt.let { it == null || now - it >= windowMs }
        if (warn) warnedAt = now
        return times.size to warn
    }
}
