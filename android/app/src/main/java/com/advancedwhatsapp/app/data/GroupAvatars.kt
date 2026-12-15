package com.advancedwhatsapp.app.data

import android.content.Context
import android.net.ConnectivityManager
import com.advancedwhatsapp.app.AppState
import com.advancedwhatsapp.app.gateway.GatewayClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fotos de perfil de los grupos. El gateway solo baja las de los contactos, así que la app le pide las de los grupos que
 * no tienen foto: pocas por vez (y menos con datos móviles) y una sola vez por grupo mientras corre el proceso.
 */
object GroupAvatars {
    const val PER_ROUND = 10
    const val PER_ROUND_METERED = 3
    const val EVERY_MS = 10 * 60_000L

    private val asked = HashSet<String>()
    private var last = 0L

    /** Los grupos de [chats] sin foto que todavía no se pidieron, hasta [max]. Pura, para probarla. */
    fun pick(chats: List<Chat>, asked: Set<String>, max: Int): List<String> =
        chats.asSequence().filter { it.isGroup && it.avatarPath.isNullOrBlank() && it.jid !in asked }.take(max).map { it.jid }.toList()

    fun tick(context: Context, now: Long = System.currentTimeMillis()) {
        if (now - last < EVERY_MS || !AppState.connection.value.isConnected) return
        last = now
        val metered = (context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.isActiveNetworkMetered == true
        val jids = pick(Db.getChats("", ChatFilter.Groups, 200), asked, if (metered) PER_ROUND_METERED else PER_ROUND)
        if (jids.isEmpty()) return
        asked.addAll(jids)
        GatewayClient.post("/group-avatars", JSONObject().put("jids", JSONArray(jids)).put("limit", jids.size))
    }
}
