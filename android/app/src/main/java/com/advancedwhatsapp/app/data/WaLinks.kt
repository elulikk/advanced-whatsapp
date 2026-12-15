package com.advancedwhatsapp.app.data

import com.advancedwhatsapp.app.gateway.GatewayClient
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder

/**
 * Enlaces de WhatsApp que se abren en la app (traducción de app/wa_links.py): whatsapp://send?phone=…&text=…,
 * https://wa.me/54…?text=… y api/web.whatsapp.com/send. El texto queda como borrador: nunca se manda solo.
 */
object WaLinks {
    /** [phone] son solo dígitos y puede venir vacío (enlaces para «compartir por WhatsApp»). */
    data class Link(val phone: String, val text: String)

    private val URI = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):(?://)?([^/?#]*)([^?#]*)(?:\\?([^#]*))?.*$", RegexOption.DOT_MATCHES_ALL)
    private val WEB_HOSTS = setOf("wa.me", "www.wa.me", "api.whatsapp.com", "web.whatsapp.com", "whatsapp.com", "www.whatsapp.com")

    private fun decode(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (e: IllegalArgumentException) {
        s   // un % suelto: se deja tal cual
    }

    fun parse(uri: String): Link? {
        val m = URI.find(uri.trim()) ?: return null
        val (scheme, host, path, query) = m.destructured
        val web = scheme.lowercase() in setOf("http", "https") && host.lowercase() in WEB_HOSTS
        if (!web && scheme.lowercase() != "whatsapp") return null
        val params = query.split('&').filter { it.isNotEmpty() }
            .associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=', "")) }
        var phone = params["phone"].orEmpty()
        if (phone.isEmpty() && host.lowercase() in setOf("wa.me", "www.wa.me")) phone = decode(path.trim('/').substringBefore('/'))
        phone = phone.filter(Char::isDigit)
        if (phone.length !in 7..15) phone = ""
        return Link(phone, params["text"].orEmpty().trim())
    }

    /**
     * Los números que vale la pena buscar, el más probable primero. Un celular argentino escrito sin el 9
     * (54 11 7817-9021, como lo arman muchas tiendas) en WhatsApp es 549 11 7817-9021.
     */
    fun candidates(phone: String): List<String> {
        val digits = phone.filter(Char::isDigit)
        if (digits.isEmpty()) return emptyList()
        val argentine = digits.startsWith("54") && !digits.startsWith("549") && digits.length == 12
        return if (argentine) listOf("549" + digits.substring(2), digits) else listOf(digits)
    }

    /**
     * El chat donde abrir el enlace: el que ya existe o uno nuevo con el número que WhatsApp confirma (si no
     * responde, con el más probable). Consulta la red: llamar desde un hilo, nunca desde la interfaz.
     */
    fun resolveChat(phone: String): String? {
        val numbers = candidates(phone)
        if (numbers.isEmpty()) return null
        Db.chatForNumbers(numbers)?.let { return it }
        val confirmed = try {
            val res = GatewayClient.post("/check-number", JSONObject().put("phones", JSONArray(numbers)))
            if (res.optBoolean("exists")) res.optString("jid") else ""
        } catch (e: Exception) {
            AwLog.w("Enlaces", "WhatsApp no confirmó el número del enlace", e)
            ""
        }
        val jid = confirmed.ifEmpty { "${numbers[0]}@s.whatsapp.net" }
        if (Db.getChat(jid) == null) Db.openChat(jid, null, jid.substringBefore('@'))
        return jid
    }
}
